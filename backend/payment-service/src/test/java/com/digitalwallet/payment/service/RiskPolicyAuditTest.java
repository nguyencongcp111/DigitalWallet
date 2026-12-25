package com.digitalwallet.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.digitalwallet.payment.client.FdsClient;
import com.digitalwallet.payment.config.PaymentProperties;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Regressions for audit findings BH-04 (untrusted FDS answers) and BH-05 (missing balance feature). */
class RiskPolicyAuditTest {
    private final PaymentProperties.Fds cfg = new PaymentProperties.Fds(2000, new BigDecimal("10000000"),
            new BigDecimal("5000000"), 5, new BigDecimal("0.40"), new BigDecimal("0.70"), new BigDecimal("1000000"));

    private static FdsClient.EvaluationResponse answer(String level, String score) {
        return new FdsClient.EvaluationResponse(UUID.randomUUID(), "EVALUATED",
                score == null ? null : new BigDecimal(score), level, "m", "1", List.of(), null);
    }

    private static FdsClient.EvaluationRequest transfer(String amount, String balance) {
        return new FdsClient.EvaluationRequest(UUID.randomUUID(), "TRANSFER", UUID.randomUUID(), new BigDecimal(amount),
                BigDecimal.ZERO, balance == null ? null : new BigDecimal(balance), false, 0, BigDecimal.ZERO, 10, 30);
    }

    @ParameterizedTest
    @CsvSource({"high,0.95,HIGH,true", "' HIGH ',0.90,HIGH,true", "LOW,0.99,HIGH,true", "MEDIUM,0.75,HIGH,true",
            "LOW,0.45,MEDIUM,false", "low,0.10,LOW,false", "HIGH,0.10,HIGH,true"})
    void levelIsNormalisedAndNeverLowerThanTheScore(String level, String score, String expected, boolean stepUp) {
        RiskAssessment a = RiskPolicy.fromFds(answer(level, score), cfg);
        assertThat(a.riskLevel()).isEqualTo(expected);
        assertThat(a.stepUpRequired()).isEqualTo(stepUp);
    }

    @ParameterizedTest
    @CsvSource({"CRITICAL,0.5", "'',0.5", "LOW,1.70", "LOW,-1", "MEDIUM,"})
    void invalidAnswersAreRejected(String level, String score) {
        assertThatThrownBy(() -> RiskPolicy.fromFds(answer(level, score), cfg))
                .isInstanceOf(RiskPolicy.InvalidFdsResponse.class);
    }

    @Test
    void notEvaluatedAnswerIsRejected() {
        var r = new FdsClient.EvaluationResponse(UUID.randomUUID(), "NOT_EVALUATED", BigDecimal.ZERO, "LOW", "m", "1", List.of(), null);
        assertThatThrownBy(() -> RiskPolicy.fromFds(r, cfg)).isInstanceOf(RiskPolicy.InvalidFdsResponse.class);
    }

    @Test
    void invalidAnswerFallbackIsLabelled() {
        RiskAssessment a = RiskPolicy.fallback(transfer("12000000", "50000000"), cfg, "FDS_INVALID_RESPONSE");
        assertThat(a.evaluationStatus()).isEqualTo("NOT_EVALUATED");
        assertThat(a.reasons()).startsWith("FDS_INVALID_RESPONSE");
        assertThat(a.stepUpRequired()).isTrue();
    }

    @Test
    void missingBalanceRequiresStepUpFromThreshold() {
        RiskAssessment low = new RiskAssessment("EVALUATED", new BigDecimal("0.25"), "LOW", "m", List.of(), false);
        RiskAssessment big = RiskPolicy.applyMissingFeatures(low, transfer("2983000", null), cfg);
        assertThat(big.stepUpRequired()).isTrue();
        assertThat(big.reasons()).contains(RiskPolicy.MISSING_BALANCE);
        RiskAssessment small = RiskPolicy.applyMissingFeatures(low, transfer("500000", null), cfg);
        assertThat(small.stepUpRequired()).isFalse();
        assertThat(small.reasons()).contains(RiskPolicy.MISSING_BALANCE);
    }

    @Test
    void balancePresentOrDepositIsUnchanged() {
        RiskAssessment low = new RiskAssessment("EVALUATED", new BigDecimal("0.25"), "LOW", "m", List.of(), false);
        assertThat(RiskPolicy.applyMissingFeatures(low, transfer("2983000", "3140000"), cfg)).isSameAs(low);
        var deposit = new FdsClient.EvaluationRequest(UUID.randomUUID(), "DEPOSIT", UUID.randomUUID(),
                new BigDecimal("5000000"), BigDecimal.ZERO, null, false, 0, BigDecimal.ZERO, 10, 30);
        assertThat(RiskPolicy.applyMissingFeatures(low, deposit, cfg)).isSameAs(low);
    }
}
