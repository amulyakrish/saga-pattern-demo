package com.payment.strategy;

import com.payment.domain.entity.PaymentTransaction;
import com.payment.dto.ExternalPaymentResponse;

public interface PaymentStrategy {

    /**
     * Execute payment with the external provider
     * @param transaction The payment transaction to process
     * @return Response from the external provider
     * @throws PaymentTimeoutException if the provider times out
     * @throws PaymentProcessingException if payment fails
     */
    ExternalPaymentResponse executePayment(PaymentTransaction transaction) 
            throws PaymentTimeoutException, PaymentProcessingException;

    /**
     * Verify payment status with the external provider
     * Used for reconciliation after timeout
     * @param transaction The payment transaction to verify
     * @return Current status from the external provider
     */
    ExternalPaymentResponse verifyPaymentStatus(PaymentTransaction transaction);

    /**
     * Initiate refund/compensation with the external provider
     * @param transaction The payment transaction to refund
     * @return Response from the external provider
     */
    ExternalPaymentResponse compensatePayment(PaymentTransaction transaction);

    /**
     * Check if this strategy supports the given payment method
     */
    boolean supports(String paymentMethod);
}
