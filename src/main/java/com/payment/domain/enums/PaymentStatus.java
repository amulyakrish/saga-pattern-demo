package com.payment.domain.enums;

public enum PaymentStatus {
    PENDING,           // Payment initiated but not yet processed
    PROCESSING,        // Payment is being processed
    PENDING_VERIFICATION,  // Timeout occurred, awaiting reconciliation
    SUCCESS,           // Payment confirmed successful
    FAILED,            // Payment failed
    COMPENSATING,      // Executing compensation transaction
    COMPENSATED        // Compensation completed (refund issued)
}
