package com.payment.domain.enums;

public enum SagaStatus {
    STARTED,              // Saga initiated
    PAYMENT_INITIATED,    // Payment process started
    PAYMENT_COMPLETED,    // Payment succeeded
    PAYMENT_TIMEOUT,      // Timeout occurred
    PENDING_RECONCILIATION, // Awaiting status verification
    RECONCILED,           // Status verified and updated
    COMPENSATING,         // Executing rollback
    COMPENSATED,          // Rollback completed
    COMPLETED,            // Saga finished successfully
    FAILED                // Saga failed
}
