package com.payment.controller;

import com.payment.domain.enums.PaymentStatus;
import com.payment.dto.PaymentRequest;
import com.payment.dto.PaymentResponse;
import com.payment.service.CompensationService;
import com.payment.service.PaymentReconciliationService;
import com.payment.service.PaymentService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/api/payments")
@RequiredArgsConstructor
public class PaymentController {

    private final PaymentService paymentService;
    private final PaymentReconciliationService reconciliationService;
    private final CompensationService compensationService;

    /**
     * Initiate a new payment
     */
    @PostMapping
    public ResponseEntity<PaymentResponse> initiatePayment(@Valid @RequestBody PaymentRequest request) {
        log.info("Received payment request for order: {}", request.getOrderId());
        
        PaymentResponse response = paymentService.initiatePayment(request);
        
        HttpStatus status = switch (response.getStatus()) {
            case SUCCESS -> HttpStatus.OK;
            case PENDING, PROCESSING, PENDING_VERIFICATION -> HttpStatus.ACCEPTED;
            case FAILED -> HttpStatus.BAD_REQUEST;
            default -> HttpStatus.OK;
        };
        
        return ResponseEntity.status(status).body(response);
    }

    /**
     * Get payment status by transaction ID
     */
    @GetMapping("/{transactionId}")
    public ResponseEntity<PaymentResponse> getPaymentStatus(@PathVariable String transactionId) {
        log.info("Fetching payment status for transaction: {}", transactionId);
        
        PaymentResponse response = paymentService.getPaymentStatus(transactionId);
        return ResponseEntity.ok(response);
    }

    /**
     * Get all payments
     */
    @GetMapping
    public ResponseEntity<List<PaymentResponse>> getAllPayments(
            @RequestParam(required = false) PaymentStatus status) {
        
        log.info("Fetching payments" + (status != null ? " with status: " + status : ""));
        
        List<PaymentResponse> payments = status != null 
                ? paymentService.getPaymentsByStatus(status)
                : paymentService.getAllPayments();
        
        return ResponseEntity.ok(payments);
    }

    /**
     * Manually trigger reconciliation for a specific transaction
     */
    @PostMapping("/{transactionId}/reconcile")
    public ResponseEntity<Map<String, String>> reconcilePayment(@PathVariable String transactionId) {
        log.info("Manual reconciliation requested for transaction: {}", transactionId);
        
        try {
            reconciliationService.manualReconciliation(transactionId);
            return ResponseEntity.ok(Map.of(
                    "message", "Reconciliation completed",
                    "transactionId", transactionId
            ));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", e.getMessage(),
                    "transactionId", transactionId
            ));
        }
    }

    /**
     * Initiate compensation (refund) for a transaction
     */
    @PostMapping("/{transactionId}/compensate")
    public ResponseEntity<Map<String, String>> compensatePayment(
            @PathVariable String transactionId,
            @RequestParam String reason) {
        
        log.info("Compensation requested for transaction: {} - Reason: {}", transactionId, reason);
        
        try {
            compensationService.compensatePayment(transactionId, reason);
            return ResponseEntity.ok(Map.of(
                    "message", "Compensation initiated",
                    "transactionId", transactionId,
                    "reason", reason
            ));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", e.getMessage(),
                    "transactionId", transactionId
            ));
        }
    }

    /**
     * Health check endpoint
     */
    @GetMapping("/health")
    public ResponseEntity<Map<String, String>> health() {
        return ResponseEntity.ok(Map.of(
                "status", "UP",
                "service", "Payment Service with Saga Pattern"
        ));
    }
}
