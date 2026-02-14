package com.payment.domain.entity;

import com.payment.domain.enums.SagaStatus;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Table(name = "saga_states")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SagaState {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    @Column(nullable = false, unique = true)
    private String transactionId;  // Links to PaymentTransaction

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SagaStatus status;

    @Column(columnDefinition = "TEXT")
    private String currentStep;

    @Column(columnDefinition = "TEXT")
    private String metadata;  // JSON format for additional data

    @Column
    private Boolean compensationRequired = false;

    @Column
    private String compensationDetails;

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
            status = SagaStatus.STARTED;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public void updateStatus(SagaStatus newStatus, String step) {
        this.status = newStatus;
        this.currentStep = step;
        if (newStatus == SagaStatus.COMPLETED || newStatus == SagaStatus.FAILED) {
            this.completedAt = LocalDateTime.now();
        }
    }

    public void markForCompensation(String details) {
        this.compensationRequired = true;
        this.compensationDetails = details;
    }
}
