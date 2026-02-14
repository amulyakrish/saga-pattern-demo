package com.payment.service;

import com.payment.domain.entity.PaymentEvent;
import com.payment.domain.enums.EventType;
import com.payment.repository.PaymentEventRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class EventPublisher {

    private final PaymentEventRepository eventRepository;

    @Transactional
    public void publishEvent(String transactionId, EventType eventType, String description) {
        log.debug("Publishing event: {} for transaction: {}", eventType, transactionId);
        
        PaymentEvent event = PaymentEvent.create(transactionId, eventType, description);
        eventRepository.save(event);
        
        log.info("Event published: {} - {}", eventType, description);
    }

    @Transactional
    public void publishEvent(String transactionId, EventType eventType, String description, 
                           String eventData) {
        log.debug("Publishing event with data: {} for transaction: {}", eventType, transactionId);
        
        PaymentEvent event = PaymentEvent.builder()
                .transactionId(transactionId)
                .eventType(eventType)
                .description(description)
                .eventData(eventData)
                .build();
        
        eventRepository.save(event);
        
        log.info("Event published: {} - {}", eventType, description);
    }
}
