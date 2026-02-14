package com.payment.repository;

import com.payment.domain.entity.SagaState;
import com.payment.domain.enums.SagaStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface SagaStateRepository extends JpaRepository<SagaState, String> {

    Optional<SagaState> findByTransactionId(String transactionId);

    List<SagaState> findByStatus(SagaStatus status);

    List<SagaState> findByCompensationRequiredTrue();
}
