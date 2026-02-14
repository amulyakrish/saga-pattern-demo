package com.payment.repository;

import com.payment.domain.entity.PaymentTransaction;
import com.payment.domain.enums.PaymentStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface PaymentTransactionRepository extends JpaRepository<PaymentTransaction, String> {

    Optional<PaymentTransaction> findByOrderId(String orderId);

    Optional<PaymentTransaction> findByExternalTransactionId(String externalTransactionId);

    List<PaymentTransaction> findByStatus(PaymentStatus status);

    @Query("SELECT p FROM PaymentTransaction p WHERE p.status = :status " +
           "AND (p.lastReconciliationAttempt IS NULL OR p.lastReconciliationAttempt < :since)")
    List<PaymentTransaction> findByStatusAndLastReconciliationBefore(
            PaymentStatus status, LocalDateTime since);

    @Query("SELECT p FROM PaymentTransaction p WHERE p.status = 'PENDING_VERIFICATION' " +
           "AND p.retryCount < :maxRetries")
    List<PaymentTransaction> findPendingVerificationTransactions(Integer maxRetries);
}
