package com.payment.strategy.impl;

import com.payment.domain.entity.PaymentTransaction;
import com.payment.dto.ExternalPaymentResponse;
import com.payment.strategy.PaymentProcessingException;
import com.payment.strategy.PaymentStrategy;
import com.payment.strategy.PaymentTimeoutException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.*;

/**
 * Credit Card Payment Strategy
 * 
 * This implementation simulates a faster, more reliable payment provider
 */
@Slf4j
@Component
public class CreditCardPaymentStrategy implements PaymentStrategy {

    @Value("${payment.strategies.creditcard.timeout-ms:2000}")
    private long timeoutMs;

    @Override
    public ExternalPaymentResponse executePayment(PaymentTransaction transaction) 
            throws PaymentTimeoutException, PaymentProcessingException {
        
        log.info("CreditCard: Processing payment for order: {}", transaction.getOrderId());

        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<ExternalPaymentResponse> future = executor.submit(() -> {
            return processPayment(transaction);
        });

        try {
            ExternalPaymentResponse response = future.get(timeoutMs, TimeUnit.MILLISECONDS);
            log.info("CreditCard: Payment successful for order: {}", transaction.getOrderId());
            return response;

        } catch (TimeoutException e) {
            log.warn("CreditCard: Timeout for order: {}", transaction.getOrderId());
            future.cancel(true);
            throw new PaymentTimeoutException("Credit card processing timeout");

        } catch (InterruptedException | ExecutionException e) {
            log.error("CreditCard: Payment failed for order: {}", transaction.getOrderId(), e);
            throw new PaymentProcessingException("Credit card payment failed", e);

        } finally {
            executor.shutdown();
        }
    }

    private ExternalPaymentResponse processPayment(PaymentTransaction transaction) 
            throws InterruptedException {
        
        // Simulate faster processing (500-1000ms)
        Thread.sleep(500 + (long)(Math.random() * 500));

        String externalTxnId = "CC-" + UUID.randomUUID().toString();

        return ExternalPaymentResponse.builder()
                .success(true)
                .externalTransactionId(externalTxnId)
                .status("SUCCESS")
                .message("Payment processed successfully")
                .providerName("CreditCard")
                .build();
    }

    @Override
    public ExternalPaymentResponse verifyPaymentStatus(PaymentTransaction transaction) {
        log.info("CreditCard: Verifying payment status for order: {}", transaction.getOrderId());
        
        // In real scenario, would query credit card provider's API
        // For simulation, assume successful if we have external transaction ID
        if (transaction.getExternalTransactionId() != null 
                && transaction.getExternalTransactionId().startsWith("CC-")) {
            
            return ExternalPaymentResponse.builder()
                    .success(true)
                    .externalTransactionId(transaction.getExternalTransactionId())
                    .status("SUCCESS")
                    .message("Payment verified")
                    .providerName("CreditCard")
                    .build();
        }

        return ExternalPaymentResponse.builder()
                .success(false)
                .status("NOT_FOUND")
                .message("Payment not found")
                .providerName("CreditCard")
                .build();
    }

    @Override
    public ExternalPaymentResponse compensatePayment(PaymentTransaction transaction) {
        log.info("CreditCard: Initiating refund for transaction: {}", 
                 transaction.getExternalTransactionId());

        try {
            Thread.sleep(800);  // Simulate refund processing

            return ExternalPaymentResponse.builder()
                    .success(true)
                    .externalTransactionId(transaction.getExternalTransactionId())
                    .status("REFUNDED")
                    .message("Refund processed successfully")
                    .providerName("CreditCard")
                    .build();

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ExternalPaymentResponse.builder()
                    .success(false)
                    .status("REFUND_FAILED")
                    .message("Refund processing failed")
                    .providerName("CreditCard")
                    .build();
        }
    }

    @Override
    public boolean supports(String paymentMethod) {
        return "CREDIT_CARD".equalsIgnoreCase(paymentMethod) 
            || "DEBIT_CARD".equalsIgnoreCase(paymentMethod);
    }
}
