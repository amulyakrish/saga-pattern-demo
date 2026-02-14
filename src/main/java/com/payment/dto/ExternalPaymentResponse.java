package com.payment.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ExternalPaymentResponse {

    private boolean success;
    private String externalTransactionId;
    private String status;  // SUCCESS, FAILED, PENDING
    private String message;
    private String providerName;
}
