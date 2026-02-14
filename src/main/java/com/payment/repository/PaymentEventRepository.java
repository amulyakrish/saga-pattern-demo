package com.payment.repository;

import com.payment.domain.entity.PaymentEvent;
import com.payment.domain.enums.EventType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface PaymentEventRepository extends JpaRepository<PaymentEvent, Long> {

    List<PaymentEvent> findByTransactionIdOrderByOccurredAtDesc(String transactionId);

    List<PaymentEvent> findByEventType(EventType eventType);
}
