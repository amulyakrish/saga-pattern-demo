package com.payment.saga;

import com.payment.domain.entity.PaymentTransaction;
import com.payment.domain.entity.SagaState;
import com.payment.domain.enums.EventType;
import com.payment.domain.enums.PaymentStatus;
import com.payment.domain.enums.SagaStatus;
import com.payment.dto.ExternalPaymentResponse;
import com.payment.repository.PaymentTransactionRepository;
import com.payment.repository.SagaStateRepository;
import com.payment.service.EventPublisher;
import com.payment.service.PaymentStrategyResolver;
import com.payment.strategy.PaymentProcessingException;
import com.payment.strategy.PaymentStrategy;
import com.payment.strategy.PaymentTimeoutException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Saga Orchestrator - Coordinates the payment workflow
 * 
 * This implements the orchestration-based saga pattern where
 * a central coordinator manages the workflow and compensations
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SagaOrchestrator {

    private final PaymentTransactionRepository transactionRepository;
    private final SagaStateRepository sagaStateRepository;
    private final PaymentStrategyResolver strategyResolver;
    private final EventPublisher eventPublisher;

    /**
     * Execute payment saga
     * Handles the complete payment workflow including timeout scenarios
     */
    @Transactional
    public PaymentTransaction executePaymentSaga(PaymentTransaction transaction) {
        log.info("Starting payment saga for transaction: {}", transaction.getId());

        // Step 1: Initialize Saga
        SagaState saga = initializeSaga(transaction);

        try {
            // Step 2: Execute Payment
            saga = updateSagaStatus(saga, SagaStatus.PAYMENT_INITIATED, "Initiating payment");
            transaction.setStatus(PaymentStatus.PROCESSING);
            transaction = transactionRepository.save(transaction);
            
            eventPublisher.publishEvent(transaction.getId(), EventType.PAYMENT_PROCESSING,
                    "Payment processing started with " + transaction.getPaymentMethod());

            // Step 3: Call payment strategy
            PaymentStrategy strategy = strategyResolver.resolveStrategy(transaction.getPaymentMethod());
            ExternalPaymentResponse response = strategy.executePayment(transaction);

            // Step 4: Handle Success
            if (response.isSuccess()) {
                return handlePaymentSuccess(transaction, saga, response);
            } else {
                return handlePaymentFailure(transaction, saga, response.getMessage());
            }

        } catch (PaymentTimeoutException e) {
            // THE KEY SCENARIO: Timeout occurred
            // Payment may have succeeded at provider side, needs verification
            return handlePaymentTimeout(transaction, saga, e);

        } catch (PaymentProcessingException e) {
            // Payment definitively failed
            return handlePaymentFailure(transaction, saga, e.getMessage());

        } catch (Exception e) {
            // Unexpected error
            log.error("Unexpected error in payment saga", e);
            return handlePaymentFailure(transaction, saga, "Unexpected error: " + e.getMessage());
        }
    }

    private SagaState initializeSaga(PaymentTransaction transaction) {
        SagaState saga = SagaState.builder()
                .transactionId(transaction.getId())
                .status(SagaStatus.STARTED)
                .currentStep("Saga initialized")
                .build();
        
        saga = sagaStateRepository.save(saga);
        
        eventPublisher.publishEvent(transaction.getId(), EventType.PAYMENT_INITIATED,
                "Payment saga started");
        
        log.info("Saga initialized: {}", saga.getId());
        return saga;
    }

    private PaymentTransaction handlePaymentSuccess(PaymentTransaction transaction, 
                                                   SagaState saga,
                                                   ExternalPaymentResponse response) {
        log.info("Payment successful for transaction: {}", transaction.getId());

        transaction.markAsSuccess(response.getExternalTransactionId());
        transaction = transactionRepository.save(transaction);

        updateSagaStatus(saga, SagaStatus.PAYMENT_COMPLETED, "Payment completed successfully");
        updateSagaStatus(saga, SagaStatus.COMPLETED, "Saga completed");

        eventPublisher.publishEvent(transaction.getId(), EventType.PAYMENT_SUCCESS,
                "Payment completed successfully. External ID: " + response.getExternalTransactionId());

        return transaction;
    }

    private PaymentTransaction handlePaymentTimeout(PaymentTransaction transaction,
                                                   SagaState saga,
                                                   PaymentTimeoutException e) {
        log.warn("Payment timeout for transaction: {} - marking for reconciliation", 
                transaction.getId());

        // Mark as PENDING_VERIFICATION - we don't know the actual status
        transaction.markAsPendingVerification();
        transaction = transactionRepository.save(transaction);

        updateSagaStatus(saga, SagaStatus.PAYMENT_TIMEOUT, "Payment request timed out");
        updateSagaStatus(saga, SagaStatus.PENDING_RECONCILIATION, 
                "Awaiting reconciliation with payment provider");

        eventPublisher.publishEvent(transaction.getId(), EventType.PAYMENT_TIMEOUT,
                "Payment timeout - status unknown, will verify with provider. Error: " + e.getMessage());

        // Reconciliation service will pick this up and verify with provider
        return transaction;
    }

    private PaymentTransaction handlePaymentFailure(PaymentTransaction transaction,
                                                   SagaState saga,
                                                   String errorMessage) {
        log.error("Payment failed for transaction: {} - {}", transaction.getId(), errorMessage);

        transaction.markAsFailed(errorMessage);
        transaction = transactionRepository.save(transaction);

        updateSagaStatus(saga, SagaStatus.FAILED, "Payment failed: " + errorMessage);

        eventPublisher.publishEvent(transaction.getId(), EventType.PAYMENT_FAILED,
                "Payment failed: " + errorMessage);

        return transaction;
    }

    private SagaState updateSagaStatus(SagaState saga, SagaStatus status, String step) {
        saga.updateStatus(status, step);
        saga = sagaStateRepository.save(saga);
        log.debug("Saga status updated: {} - {}", status, step);
        return saga;
    }

    /**
     * Update transaction after reconciliation
     */
    @Transactional
    public void updateAfterReconciliation(PaymentTransaction transaction, 
                                         ExternalPaymentResponse verificationResponse) {
        log.info("Updating transaction after reconciliation: {}", transaction.getId());

        SagaState saga = sagaStateRepository.findByTransactionId(transaction.getId())
                .orElseThrow(() -> new IllegalStateException("Saga not found"));

        if ("SUCCESS".equals(verificationResponse.getStatus())) {
            // Payment was actually successful at provider!
            transaction.markAsSuccess(verificationResponse.getExternalTransactionId());
            transaction = transactionRepository.save(transaction);

            updateSagaStatus(saga, SagaStatus.RECONCILED, "Reconciliation confirmed payment success");
            updateSagaStatus(saga, SagaStatus.COMPLETED, "Saga completed after reconciliation");

            eventPublisher.publishEvent(transaction.getId(), 
                    EventType.RECONCILIATION_COMPLETED,
                    "Reconciliation confirmed: Payment was successful at provider");

        } else if ("FAILED".equals(verificationResponse.getStatus()) 
                || "NOT_FOUND".equals(verificationResponse.getStatus())) {
            // Payment actually failed or not found at provider
            transaction.markAsFailed("Reconciliation confirmed: " + verificationResponse.getMessage());
            transaction = transactionRepository.save(transaction);

            updateSagaStatus(saga, SagaStatus.RECONCILED, "Reconciliation confirmed payment failure");
            updateSagaStatus(saga, SagaStatus.FAILED, "Saga failed after reconciliation");

            eventPublisher.publishEvent(transaction.getId(),
                    EventType.RECONCILIATION_COMPLETED,
                    "Reconciliation confirmed: Payment failed or not found at provider");
        }
    }
}
