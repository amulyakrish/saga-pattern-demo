package com.payment.service;

import com.payment.domain.entity.PaymentTransaction;
import com.payment.domain.enums.EventType;
import com.payment.domain.enums.PaymentStatus;
import com.payment.dto.ExternalPaymentResponse;
import com.payment.repository.PaymentTransactionRepository;
import com.payment.saga.SagaOrchestrator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Payment Reconciliation Service
 * 
 * This is the KEY component that solves the timeout problem:
 * - Periodically checks PENDING_VERIFICATION transactions
 * - Verifies actual status with payment provider
 * - Updates local database to match provider's state
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentReconciliationService {

    private final PaymentTransactionRepository transactionRepository;
    private final PaymentStrategyResolver strategyResolver;
    private final SagaOrchestrator sagaOrchestrator;
    private final EventPublisher eventPublisher;

    @Value("${saga.max-retry-attempts:3}")
    private Integer maxRetryAttempts;

    @Value("${saga.reconciliation-interval-ms:10000}")
    private Long reconciliationIntervalMs;

    /**
     * Scheduled job to reconcile pending verification transactions
     * Runs every configured interval (default: 10 seconds)
     */
    @Scheduled(fixedDelayString = "${saga.reconciliation-interval-ms:10000}")
    @Transactional
    public void reconcilePendingTransactions() {
        log.debug("Starting reconciliation job...");

        List<PaymentTransaction> pendingTransactions = 
                transactionRepository.findPendingVerificationTransactions(maxRetryAttempts);

        if (pendingTransactions.isEmpty()) {
            log.debug("No pending verification transactions found");
            return;
        }

        log.info("Found {} transactions pending verification", pendingTransactions.size());

        for (PaymentTransaction transaction : pendingTransactions) {
            try {
                reconcileTransaction(transaction);
            } catch (Exception e) {
                log.error("Error reconciling transaction: {}", transaction.getId(), e);
                // Continue with next transaction
            }
        }

        log.info("Reconciliation job completed");
    }

    /**
     * Reconcile a single transaction with the payment provider
     */
    @Transactional
    public void reconcileTransaction(PaymentTransaction transaction) {
        log.info("Reconciling transaction: {} (Order: {})", 
                transaction.getId(), transaction.getOrderId());

        // Update reconciliation attempt
        transaction.incrementRetryCount();
        transaction.updateLastReconciliationAttempt();
        transactionRepository.save(transaction);

        eventPublisher.publishEvent(transaction.getId(), 
                EventType.RECONCILIATION_STARTED,
                String.format("Reconciliation attempt %d of %d", 
                        transaction.getRetryCount(), maxRetryAttempts));

        try {
            // Query the payment provider for actual status
            ExternalPaymentResponse verificationResponse = 
                    strategyResolver.verifyWithProvider(transaction);

            log.info("Provider verification result for transaction {}: Status = {}, Success = {}",
                    transaction.getId(), 
                    verificationResponse.getStatus(),
                    verificationResponse.isSuccess());

            // Update transaction based on provider's response
            if (verificationResponse.isSuccess()) {
                handleSuccessfulVerification(transaction, verificationResponse);
            } else {
                handleFailedVerification(transaction, verificationResponse);
            }

        } catch (Exception e) {
            log.error("Error verifying with provider for transaction: {}", 
                    transaction.getId(), e);
            
            eventPublisher.publishEvent(transaction.getId(),
                    EventType.EXTERNAL_VERIFICATION_FAILED,
                    "Verification failed: " + e.getMessage());

            // If max retries reached, mark as failed
            if (transaction.getRetryCount() >= maxRetryAttempts) {
                log.error("Max retry attempts reached for transaction: {}", transaction.getId());
                transaction.markAsFailed("Max reconciliation attempts reached. Manual intervention required.");
                transactionRepository.save(transaction);
            }
        }
    }

    private void handleSuccessfulVerification(PaymentTransaction transaction,
                                             ExternalPaymentResponse response) {
        log.info("✓ Payment verified as SUCCESS at provider for transaction: {}", 
                transaction.getId());

        String status = response.getStatus();
        
        if ("SUCCESS".equalsIgnoreCase(status)) {
            // Payment was successful! Update our records
            eventPublisher.publishEvent(transaction.getId(),
                    EventType.EXTERNAL_VERIFICATION_SUCCESS,
                    String.format("Provider confirmed payment success. External ID: %s", 
                            response.getExternalTransactionId()));

            // Update saga and transaction
            sagaOrchestrator.updateAfterReconciliation(transaction, response);

            log.info("✓ Transaction {} successfully reconciled and marked as SUCCESS", 
                    transaction.getId());

        } else if ("REFUNDED".equalsIgnoreCase(status)) {
            // Payment was refunded
            transaction.setStatus(PaymentStatus.COMPENSATED);
            transaction.setExternalTransactionId(response.getExternalTransactionId());
            transactionRepository.save(transaction);

            eventPublisher.publishEvent(transaction.getId(),
                    EventType.EXTERNAL_VERIFICATION_SUCCESS,
                    "Provider confirmed payment was refunded");

        } else if ("PENDING".equalsIgnoreCase(status)) {
            // Still pending at provider, will check again next cycle
            log.info("Payment still PENDING at provider for transaction: {}", transaction.getId());
            
            eventPublisher.publishEvent(transaction.getId(),
                    EventType.EXTERNAL_VERIFICATION_SUCCESS,
                    "Provider reports payment still pending");
        }
    }

    private void handleFailedVerification(PaymentTransaction transaction,
                                         ExternalPaymentResponse response) {
        String status = response.getStatus();
        
        if ("NOT_FOUND".equalsIgnoreCase(status)) {
            log.warn("✗ Payment NOT FOUND at provider for transaction: {}", transaction.getId());
            
            // If we've retried enough times and still not found, mark as failed
            if (transaction.getRetryCount() >= maxRetryAttempts) {
                eventPublisher.publishEvent(transaction.getId(),
                        EventType.EXTERNAL_VERIFICATION_FAILED,
                        "Payment not found at provider after " + maxRetryAttempts + " attempts");

                sagaOrchestrator.updateAfterReconciliation(transaction, response);
            } else {
                // Will retry in next cycle
                log.info("Will retry verification for transaction: {}", transaction.getId());
            }

        } else if ("FAILED".equalsIgnoreCase(status)) {
            log.warn("✗ Payment FAILED at provider for transaction: {}", transaction.getId());
            
            eventPublisher.publishEvent(transaction.getId(),
                    EventType.EXTERNAL_VERIFICATION_FAILED,
                    "Provider confirmed payment failure");

            sagaOrchestrator.updateAfterReconciliation(transaction, response);
        }
    }

    /**
     * Manual reconciliation - can be triggered via API
     */
    @Transactional
    public void manualReconciliation(String transactionId) {
        log.info("Manual reconciliation requested for transaction: {}", transactionId);

        PaymentTransaction transaction = transactionRepository.findById(transactionId)
                .orElseThrow(() -> new IllegalArgumentException("Transaction not found: " + transactionId));

        if (transaction.getStatus() != PaymentStatus.PENDING_VERIFICATION) {
            throw new IllegalStateException(
                    "Transaction is not in PENDING_VERIFICATION status: " + transaction.getStatus());
        }

        reconcileTransaction(transaction);
    }
}
