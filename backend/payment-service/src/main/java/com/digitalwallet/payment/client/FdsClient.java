package com.digitalwallet.payment.client;

import com.digitalwallet.payment.config.PaymentProperties;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class FdsClient {
    public record EvaluationRequest(UUID transactionId, String transactionType, UUID accountId, BigDecimal amount,
                                    BigDecimal fee, BigDecimal senderBalance, boolean newRecipient,
                                    int txCountLastHour, BigDecimal amountLast24h, int hourOfDay,
                                    int accountAgeDays) {}

    public record EvaluationResponse(UUID transactionId, String evaluationStatus, BigDecimal riskScore,
                                     String riskLevel, String modelName, String modelVersion,
                                     List<String> reasons) {}

    private final RestClient client;

    public FdsClient(PaymentProperties props) {
        // Short timeout: a slow FDS must never leave a transaction waiting indefinitely.
        this.client = Remote.client(props.services().fdsUrl(), 1000, props.fds().timeoutMs(), null).mutate()
                .defaultHeader("X-Service-Token",
                        com.digitalwallet.payment.common.Secrets.require("FDS_TOKEN", props.services().fdsToken()))
                .build();   // audit BH-17
    }

    public EvaluationResponse evaluate(EvaluationRequest req) {
        return Remote.call("fraud-detection-service", () ->
                client.post().uri("/api/v1/evaluate").body(req).retrieve().body(EvaluationResponse.class));
    }
}
