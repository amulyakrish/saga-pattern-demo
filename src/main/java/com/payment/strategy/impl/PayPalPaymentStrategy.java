package com.payment.strategy.impl;

import com.payment.domain.entity.PaymentTransaction;
import com.payment.dto.ExternalPaymentResponse;
import com.payment.strategy.PaymentProcessingException;
import com.payment.strategy.PaymentStrategy;
import com.payment.strategy.PaymentTimeoutException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;

/**
 * PayPal Payment Strategy
 * 
 * This implementation simulates the timeout scenario:
 * - PayPal API processes payment successfully
 * - But response is slow, causing client-side timeout
 * - Payment actually succeeds at PayPal side
 * - Reconciliation service will later verify and update status
 */
@Slf4j
@Component
public class PayPalPaymentStrategy implements PaymentStrategy {

    @Value("${payment.strategies.paypal.timeout-ms:3000}")
    private long timeoutMs;

    // Simulation: Store "successful" payments that timed out on client side
    // In real scenario, this would be PayPal's actual database
    private final Map<String, String> paypalSuccessfulPayments = new ConcurrentHashMap<>();

    @Override
    public ExternalPaymentResponse executePayment(PaymentTransaction transaction) 
            throws PaymentTimeoutException, PaymentProcessingException {
        
        log.info("PayPal: Processing payment for order: {}", transaction.getOrderId());

        // Simulate external PayPal processing in a separate thread
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<ExternalPaymentResponse> future = executor.submit(() -> {
            return processPaymentInPayPal(transaction);
        });

        try {
            // Wait for response with timeout
            ExternalPaymentResponse response = future.get(timeoutMs, TimeUnit.MILLISECONDS);
            log.info("PayPal: Payment successful for order: {}", transaction.getOrderId());
            return response;

        } catch (TimeoutException e) {
            // THIS IS THE KEY SCENARIO!
            // Client times out, but PayPal might have processed successfully
            log.warn("PayPal: Timeout for order: {} - but PayPal may have processed it!", 
                     transaction.getOrderId());
            
            // Cancel the future, but note: the actual PayPal transaction may have completed
            future.cancel(true);
            
            throw new PaymentTimeoutException(
                "PayPal API timeout - payment status unknown, requires verification");

        } catch (InterruptedException | ExecutionException e) {
            log.error("PayPal: Payment failed for order: {}", transaction.getOrderId(), e);
            throw new PaymentProcessingException("PayPal payment processing failed", e);

        } finally {
            executor.shutdown();
        }
    }

    /**
     * Simulates PayPal's internal processing
     * This takes longer than our timeout, but succeeds!
     */
    private ExternalPaymentResponse processPaymentInPayPal(PaymentTransaction transaction) {
        try {
            // Simulate PayPal processing time (4-6 seconds)
            // This is longer than our client timeout (3 seconds)
            long processingTime = 4000 + (long)(Math.random() * 2000);
            log.debug("PayPal: Processing will take {}ms (timeout is {}ms)", 
                     processingTime, timeoutMs);
            
            Thread.sleep(processingTime);

            // Payment succeeds at PayPal!
            String externalTxnId = "PAYPAL-" + UUID.randomUUID().toString();
            
            // Store in PayPal's "database" (simulated)
            paypalSuccessfulPayments.put(transaction.getOrderId(), externalTxnId);
            paypalSuccessfulPayments.put(externalTxnId, "SUCCESS");

            log.info("PayPal: Transaction {} completed successfully at PayPal side", externalTxnId);

            return ExternalPaymentResponse.builder()
                    .success(true)
                    .externalTransactionId(externalTxnId)
                    .status("SUCCESS")
                    .message("Payment processed successfully by PayPal")
                    .providerName("PayPal")
                    .build();

        } catch (InterruptedException e) {
            // Even if interrupted by timeout, in real scenario PayPal might complete
            // For simulation, we'll still mark as success in 50% of cases
            if (Math.random() > 0.5) {
                String externalTxnId = "PAYPAL-" + UUID.randomUUID().toString();
                paypalSuccessfulPayments.put(transaction.getOrderId(), externalTxnId);
                paypalSuccessfulPayments.put(externalTxnId, "SUCCESS");
                log.warn("PayPal: Thread interrupted but payment completed at PayPal!");
            }
            
            Thread.currentThread().interrupt();
            throw new RuntimeException("Processing interrupted", e);
        }
    }

    @Override
    public ExternalPaymentResponse verifyPaymentStatus(PaymentTransaction transaction) {
        log.info("PayPal: Verifying payment status for order: {}", transaction.getOrderId());

        // Check if payment exists in PayPal's records
        String externalTxnId = paypalSuccessfulPayments.get(transaction.getOrderId());
        
        if (externalTxnId != null) {
            String status = paypalSuccessfulPayments.get(externalTxnId);
            
            log.info("PayPal: Found transaction {} with status: {}", externalTxnId, status);
            
            return ExternalPaymentResponse.builder()
                    .success(true)
                    .externalTransactionId(externalTxnId)
                    .status(status)
                    .message("Payment verified at PayPal")
                    .providerName("PayPal")
                    .build();
        }

        // Check with external transaction ID if available
        if (transaction.getExternalTransactionId() != null) {
            String status = paypalSuccessfulPayments.get(transaction.getExternalTransactionId());
            if (status != null) {
                return ExternalPaymentResponse.builder()
                        .success(true)
                        .externalTransactionId(transaction.getExternalTransactionId())
                        .status(status)
                        .message("Payment verified at PayPal")
                        .providerName("PayPal")
                        .build();
            }
        }

        // Payment not found at PayPal
        log.warn("PayPal: No payment found for order: {}", transaction.getOrderId());
        return ExternalPaymentResponse.builder()
                .success(false)
                .status("NOT_FOUND")
                .message("Payment not found at PayPal")
                .providerName("PayPal")
                .build();
    }

    @Override
    public ExternalPaymentResponse compensatePayment(PaymentTransaction transaction) {
        log.info("PayPal: Initiating refund for transaction: {}", 
                 transaction.getExternalTransactionId());

        // Simulate refund processing
        try {
            Thread.sleep(1000);  // Refund processing time

            // Remove from successful payments (simulate refund)
            paypalSuccessfulPayments.remove(transaction.getOrderId());
            if (transaction.getExternalTransactionId() != null) {
                paypalSuccessfulPayments.put(transaction.getExternalTransactionId(), "REFUNDED");
            }

            return ExternalPaymentResponse.builder()
                    .success(true)
                    .externalTransactionId(transaction.getExternalTransactionId())
                    .status("REFUNDED")
                    .message("Refund processed successfully")
                    .providerName("PayPal")
                    .build();

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ExternalPaymentResponse.builder()
                    .success(false)
                    .status("REFUND_FAILED")
                    .message("Refund processing failed")
                    .providerName("PayPal")
                    .build();
        }
    }

    @Override
    public boolean supports(String paymentMethod) {
        return "PAYPAL".equalsIgnoreCase(paymentMethod);
    }
}
