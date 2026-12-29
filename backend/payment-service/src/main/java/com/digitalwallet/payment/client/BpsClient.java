package com.digitalwallet.payment.client;

import com.digitalwallet.payment.config.PaymentProperties;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Bank Payment Simulator: the simulated bank partner. */
@Component
public class BpsClient {
    public record Bank(String bankCode, String bankName) {}
    public record LinkResponse(String status, String bankName, String accountHolderName, String linkReference,
                               String reason) {}
    public record PaymentResponse(UUID paymentRequestId, String status, String reference, String failureCode,
                                  String reason) {}

    private final RestClient client;

    public BpsClient(PaymentProperties props) {
        this.client = Remote.client(props.services().bpsUrl(), 2000, 8000, null).mutate()
                .defaultHeader("X-Service-Token",
                        com.digitalwallet.payment.common.Secrets.require("BPS_TOKEN", props.services().bpsToken()))
                .build();   // audit BH-17
    }

    public List<Bank> banks() {
        return Remote.call("bank-payment-simulator", () -> client.get().uri("/api/v1/banks").retrieve()
                .body(new ParameterizedTypeReference<List<Bank>>() {}));
    }

    public LinkResponse requestLink(String bankCode, String accountNumber, String holderName) {
        return Remote.call("bank-payment-simulator", () -> client.post().uri("/api/v1/account-links")
                .body(Map.of("bankCode", bankCode, "accountNumber", accountNumber, "holderName", holderName))
                .retrieve().body(LinkResponse.class));
    }

    /** Idempotent on paymentRequestId (= our transaction id). */
    public PaymentResponse charge(UUID txId, String bankCode, String accountNumber, BigDecimal amount, String description) {
        return Remote.call("bank-payment-simulator", () -> client.post().uri("/api/v1/payments")
                .body(Map.of("paymentRequestId", txId, "bankCode", bankCode, "accountNumber", accountNumber,
                        "amount", amount, "description", description == null ? "" : description))
                .retrieve().body(PaymentResponse.class));
    }

    /** What the bank did with an earlier charge; 404 PAYMENT_NOT_FOUND when it never received one. */
    public PaymentResponse payment(UUID txId) {
        return Remote.call("bank-payment-simulator", () -> client.get().uri("/api/v1/payments/{id}", txId)
                .retrieve().body(PaymentResponse.class));
    }

    public PaymentResponse refund(UUID txId) {
        return Remote.call("bank-payment-simulator", () -> client.post().uri("/api/v1/payments/{id}/refund", txId)
                .retrieve().body(PaymentResponse.class));
    }
}
