package com.payment.service;

import com.payment.domain.entity.PaymentTransaction;
import com.payment.domain.entity.SagaState;
import com.payment.domain.enums.EventType;
import com.payment.domain.enums.PaymentStatus;
import com.payment.domain.enums.SagaStatus;
import com.payment.dto.ExternalPaymentResponse;
import com.payment.repository.PaymentTransactionRepository;
import com.payment.repository.SagaStateRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Compensation Service - Handles rollback/refund operations
 * 
 * Executes compensating transactions when saga needs to be rolled back
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CompensationService {

    private final PaymentTransactionRepository transactionRepository;
    private final SagaStateRepository sagaStateRepository;
    private final PaymentStrategyResolver strategyResolver;
    private final EventPublisher eventPublisher;

    /**
     * Compensate a payment transaction (issue refund)
     */
    @Transactional
    public void compensatePayment(String transactionId, String reason) {
        log.info("Initiating compensation for transaction: {} - Reason: {}", transactionId, reason);

        PaymentTransaction transaction = transactionRepository.findById(transactionId)
                .orElseThrow(() -> new IllegalArgumentException("Transaction not found: " + transactionId));

        SagaState saga = sagaStateRepository.findByTransactionId(transactionId)
                .orElseThrow(() -> new IllegalStateException("Saga not found for transaction: " + transactionId));

        // Can only compensate successful payments
        if (transaction.getStatus() != PaymentStatus.SUCCESS) {
            throw new IllegalStateException(
                    "Cannot compensate transaction in status: " + transaction.getStatus());
        }

        try {
            // Mark saga as compensating
            saga.updateStatus(SagaStatus.COMPENSATING, "Initiating compensation");
            saga.markForCompensation(reason);
            sagaStateRepository.save(saga);

            // Mark transaction as compensating
            transaction.setStatus(PaymentStatus.COMPENSATING);
            transactionRepository.save(transaction);

            eventPublisher.publishEvent(transactionId, EventType.COMPENSATION_INITIATED,
                    "Compensation initiated: " + reason);

            // Execute compensation with payment provider (refund)
            ExternalPaymentResponse compensationResponse = 
                    strategyResolver.compensateWithProvider(transaction);

            if (compensationResponse.isSuccess()) {
                handleCompensationSuccess(transaction, saga, compensationResponse);
            } else {
                handleCompensationFailure(transaction, saga, compensationResponse);
            }

        } catch (Exception e) {
            log.error("Error during compensation for transaction: {}", transactionId, e);
            handleCompensationFailure(transaction, saga, null);
            throw new RuntimeException("Compensation failed: " + e.getMessage(), e);
        }
    }

    private void handleCompensationSuccess(PaymentTransaction transaction,
                                          SagaState saga,
                                          ExternalPaymentResponse response) {
        log.info("✓ Compensation successful for transaction: {}", transaction.getId());

        transaction.setStatus(PaymentStatus.COMPENSATED);
        transaction.setErrorMessage("Refunded: " + saga.getCompensationDetails());
        transactionRepository.save(transaction);

        saga.updateStatus(SagaStatus.COMPENSATED, "Compensation completed successfully");
        sagaStateRepository.save(saga);

        eventPublisher.publishEvent(transaction.getId(), EventType.COMPENSATION_COMPLETED,
                "Refund processed successfully. External ID: " + response.getExternalTransactionId());
    }

    private void handleCompensationFailure(PaymentTransaction transaction,
                                          SagaState saga,
                                          ExternalPaymentResponse response) {
        String errorMsg = response != null ? response.getMessage() : "Unknown error";
        log.error("✗ Compensation failed for transaction: {} - {}", transaction.getId(), errorMsg);

        transaction.setStatus(PaymentStatus.FAILED);
        transaction.setErrorMessage("Compensation failed: " + errorMsg + ". Manual intervention required.");
        transactionRepository.save(transaction);

        saga.updateStatus(SagaStatus.FAILED, "Compensation failed - manual intervention needed");
        sagaStateRepository.save(saga);

        eventPublisher.publishEvent(transaction.getId(), EventType.COMPENSATION_COMPLETED,
                "Compensation failed: " + errorMsg + ". Manual refund required.");
    }

    /**
     * Compensate all payments that require compensation
     * Can be run as a scheduled job
     */
    @Transactional
    public void compensateAllPending() {
        log.info("Checking for transactions requiring compensation...");

        var sagasRequiringCompensation = sagaStateRepository.findByCompensationRequiredTrue();

        if (sagasRequiringCompensation.isEmpty()) {
            log.debug("No transactions requiring compensation");
            return;
        }

        log.info("Found {} transactions requiring compensation", sagasRequiringCompensation.size());

        for (SagaState saga : sagasRequiringCompensation) {
            try {
                if (saga.getStatus() != SagaStatus.COMPENSATED 
                        && saga.getStatus() != SagaStatus.COMPENSATING) {
                    compensatePayment(saga.getTransactionId(), saga.getCompensationDetails());
                }
            } catch (Exception e) {
                log.error("Error compensating transaction: {}", saga.getTransactionId(), e);
                // Continue with next transaction
            }
        }
    }
}
