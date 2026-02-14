package com.payment.domain.entity;

import com.payment.domain.enums.PaymentMethod;
import com.payment.domain.enums.PaymentStatus;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "payment_transactions")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PaymentTransaction {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    @Column(nullable = false, unique = true)
    private String orderId;

    @Column(nullable = false)
    private BigDecimal amount;

    @Column(nullable = false)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PaymentMethod paymentMethod;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PaymentStatus status;

    @Column(nullable = false)
    private String customerEmail;

    @Column
    private String externalTransactionId;  // ID from PayPal/CC provider

    @Column
    private String externalPaymentUrl;     // URL to check status at provider

    @Column(columnDefinition = "TEXT")
    private String errorMessage;

    @Column
    private Integer retryCount = 0;

    @Column
    private LocalDateTime lastReconciliationAttempt;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    @Column
    private LocalDateTime completedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
        if (status == null) {
            status = PaymentStatus.PENDING;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public void markAsSuccess(String externalTxnId) {
        this.status = PaymentStatus.SUCCESS;
        this.externalTransactionId = externalTxnId;
        this.completedAt = LocalDateTime.now();
    }

    public void markAsFailed(String errorMsg) {
        this.status = PaymentStatus.FAILED;
        this.errorMessage = errorMsg;
        this.completedAt = LocalDateTime.now();
    }

    public void markAsPendingVerification() {
        this.status = PaymentStatus.PENDING_VERIFICATION;
    }

    public void incrementRetryCount() {
        this.retryCount++;
    }

    public void updateLastReconciliationAttempt() {
        this.lastReconciliationAttempt = LocalDateTime.now();
    }
}
