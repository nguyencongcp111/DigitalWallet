package com.digitalwallet.payment.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.digitalwallet.payment.client.FdsClient;
import com.digitalwallet.payment.config.PaymentProperties;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RiskPolicyTest {
    private final PaymentProperties.Fds cfg = new PaymentProperties.Fds(2000,
            new BigDecimal("10000000"), new BigDecimal("5000000"), 5, new BigDecimal("0.40"), new BigDecimal("0.70"),
            new BigDecimal("1000000"));

    private FdsClient.EvaluationRequest req(String amount, boolean newRecipient, int perHour, String balance) {
        return new FdsClient.EvaluationRequest(UUID.randomUUID(), "TRANSFER", UUID.randomUUID(),
                new BigDecimal(amount), BigDecimal.ZERO, balance == null ? null : new BigDecimal(balance),
                newRecipient, perHour, BigDecimal.ZERO, 10, 30);
    }

    @Test
    void highRiskRequiresStepUp() {
        RiskAssessment r = RiskPolicy.fromFds(new FdsClient.EvaluationResponse(UUID.randomUUID(), "EVALUATED",
                new BigDecimal("0.82"), "HIGH", "rule-based", "1.0.0", List.of("LARGE_AMOUNT"), null), cfg);
        assertThat(r.stepUpRequired()).isTrue();
        assertThat(r.evaluationStatus()).isEqualTo("EVALUATED");
    }

    @Test
    void mediumRiskProceeds() {
        RiskAssessment r = RiskPolicy.fromFds(new FdsClient.EvaluationResponse(UUID.randomUUID(), "EVALUATED",
                new BigDecimal("0.5"), "MEDIUM", "rule-based", "1.0.0", List.of(), null), cfg);
        assertThat(r.stepUpRequired()).isFalse();
    }

    @Test
    void fallbackSmallKnownTransferProceeds() {
        RiskAssessment r = RiskPolicy.fallback(req("200000", false, 0, "5000000"), cfg);
        assertThat(r.evaluationStatus()).isEqualTo("NOT_EVALUATED");
        assertThat(r.stepUpRequired()).isFalse();
        assertThat(r.reasons()).containsExactly("FDS_UNAVAILABLE");
    }

    @Test
    void fallbackLargeAmountRequiresStepUp() {
        RiskAssessment r = RiskPolicy.fallback(req("12000000", false, 0, "50000000"), cfg);
        assertThat(r.stepUpRequired()).isTrue();
        assertThat(r.reasons()).contains("FALLBACK_LARGE_AMOUNT");
    }

    @Test
    void fallbackNewRecipientMidAmountRequiresStepUp() {
        assertThat(RiskPolicy.fallback(req("6000000", true, 0, "50000000"), cfg).stepUpRequired()).isTrue();
        assertThat(RiskPolicy.fallback(req("6000000", false, 0, "50000000"), cfg).stepUpRequired()).isFalse();
    }

    @Test
    void fallbackVelocityAndDrainRequireStepUp() {
        assertThat(RiskPolicy.fallback(req("100000", false, 5, "5000000"), cfg).reasons()).contains("FALLBACK_HIGH_VELOCITY");
        assertThat(RiskPolicy.fallback(req("950000", false, 0, "1000000"), cfg).reasons()).contains("FALLBACK_BALANCE_DRAIN");
    }
}
