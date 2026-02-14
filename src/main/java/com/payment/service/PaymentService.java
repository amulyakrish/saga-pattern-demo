package com.payment.service;

import com.payment.domain.entity.PaymentTransaction;
import com.payment.domain.enums.PaymentStatus;
import com.payment.dto.PaymentRequest;
import com.payment.dto.PaymentResponse;
import com.payment.repository.PaymentTransactionRepository;
import com.payment.saga.SagaOrchestrator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentService {

    private final PaymentTransactionRepository transactionRepository;
    private final SagaOrchestrator sagaOrchestrator;

    @Transactional
    public PaymentResponse initiatePayment(PaymentRequest request) {
        log.info("Initiating payment for order: {} with method: {}", 
                request.getOrderId(), request.getPaymentMethod());

        // Check for duplicate order
        transactionRepository.findByOrderId(request.getOrderId())
                .ifPresent(existing -> {
                    throw new IllegalArgumentException(
                            "Payment already exists for order: " + request.getOrderId());
                });

        // Create transaction
        PaymentTransaction transaction = PaymentTransaction.builder()
                .orderId(request.getOrderId())
                .amount(request.getAmount())
                .currency(request.getCurrency())
                .paymentMethod(request.getPaymentMethod())
                .customerEmail(request.getCustomerEmail())
                .status(PaymentStatus.PENDING)
                .build();

        transaction = transactionRepository.save(transaction);

        // Execute saga synchronously (waits for payment to complete)
        // NOTE: Currently synchronous - API blocks until payment finishes
        // This is simpler but slow for clients (3-6 seconds for PayPal)
        //
        // For ASYNC execution, you would:
        // 1. Annotate SagaOrchestrator.executePaymentSaga with @Async
        // 2. Change its return type to CompletableFuture<PaymentTransaction>
        // 3. Return PENDING status immediately to client
        // 4. Let saga complete in background
        // 5. Client polls GET /api/payments/{id} for final status
        //
        // Example async code:
        //   CompletableFuture<PaymentTransaction> futureResult = sagaOrchestrator.executePaymentSaga(transaction);
        //   // Return immediately with PENDING status
        //   return mapToResponse(transaction);
        //
        // With async, this method would return instantly, and client would see:
        //   { "status": "PENDING", "message": "Payment is being processed..." }
        // Then client polls every 2 seconds until status becomes SUCCESS/FAILED
        try {
            transaction = sagaOrchestrator.executePaymentSaga(transaction);
        
        } catch (Exception e) {
            log.error("Error executing payment saga", e);
            transaction.markAsFailed("Saga execution failed: " + e.getMessage());
            transaction = transactionRepository.save(transaction);
        }

        return mapToResponse(transaction);
    }

    public PaymentResponse getPaymentStatus(String transactionId) {
        PaymentTransaction transaction = transactionRepository.findById(transactionId)
                .orElseThrow(() -> new IllegalArgumentException("Transaction not found: " + transactionId));

        return mapToResponse(transaction);
    }

    public List<PaymentResponse> getAllPayments() {
        return transactionRepository.findAll().stream()
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    public List<PaymentResponse> getPaymentsByStatus(PaymentStatus status) {
        return transactionRepository.findByStatus(status).stream()
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    private PaymentResponse mapToResponse(PaymentTransaction transaction) {
        return PaymentResponse.builder()
                .transactionId(transaction.getId())
                .orderId(transaction.getOrderId())
                .amount(transaction.getAmount())
                .currency(transaction.getCurrency())
                .status(transaction.getStatus())
                .externalTransactionId(transaction.getExternalTransactionId())
                .message(getStatusMessage(transaction))
                .createdAt(transaction.getCreatedAt())
                .updatedAt(transaction.getUpdatedAt())
                .build();
    }

    private String getStatusMessage(PaymentTransaction transaction) {
        return switch (transaction.getStatus()) {
            case SUCCESS -> "Payment completed successfully";
            case PENDING -> "Payment is being processed";
            case PROCESSING -> "Payment in progress";
            case PENDING_VERIFICATION -> 
                "Payment status unknown - verification in progress";
            case FAILED -> "Payment failed: " + 
                (transaction.getErrorMessage() != null ? transaction.getErrorMessage() : "Unknown error");
            case COMPENSATING -> "Refund in progress";
            case COMPENSATED -> "Payment refunded";
        };
    }
}
