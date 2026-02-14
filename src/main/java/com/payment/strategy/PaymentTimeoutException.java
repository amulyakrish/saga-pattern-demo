package com.payment.strategy;

public class PaymentTimeoutException extends Exception {
    
    public PaymentTimeoutException(String message) {
        super(message);
    }

    public PaymentTimeoutException(String message, Throwable cause) {
        super(message, cause);
    }
}
