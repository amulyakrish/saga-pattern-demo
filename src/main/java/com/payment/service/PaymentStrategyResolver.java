package com.payment.service;

import com.payment.domain.entity.PaymentTransaction;
import com.payment.domain.enums.PaymentMethod;
import com.payment.dto.ExternalPaymentResponse;
import com.payment.strategy.PaymentStrategy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentStrategyResolver {

    private final List<PaymentStrategy> paymentStrategies;

    public PaymentStrategy resolveStrategy(PaymentMethod paymentMethod) {
        return paymentStrategies.stream()
                .filter(strategy -> strategy.supports(paymentMethod.name()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                    "No payment strategy found for: " + paymentMethod));
    }

    public ExternalPaymentResponse verifyWithProvider(PaymentTransaction transaction) {
        PaymentStrategy strategy = resolveStrategy(transaction.getPaymentMethod());
        return strategy.verifyPaymentStatus(transaction);
    }

    public ExternalPaymentResponse compensateWithProvider(PaymentTransaction transaction) {
        PaymentStrategy strategy = resolveStrategy(transaction.getPaymentMethod());
        return strategy.compensatePayment(transaction);
    }
}
