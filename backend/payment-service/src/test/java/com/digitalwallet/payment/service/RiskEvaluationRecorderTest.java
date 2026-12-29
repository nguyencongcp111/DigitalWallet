package com.digitalwallet.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.digitalwallet.payment.client.FdsClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

class RiskEvaluationRecorderTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final UUID txId = UUID.randomUUID();
    private FdsClient.EvaluationRequest features = features(30, true);

    private FdsClient.EvaluationRequest features(int ageDays, boolean ageKnown) {
        return new FdsClient.EvaluationRequest(txId, "TRANSFER", UUID.randomUUID(), new BigDecimal("100000"), BigDecimal.ZERO,
                new BigDecimal("5000000"), true, 1, new BigDecimal("20000"), 10, ageDays, 0.5, 2, 3, null, ageKnown);
    }

    /** Like the application's mapper (application.yml), which drops nulls. */
    private final ObjectMapper springMapper = new ObjectMapper()
            .setDefaultPropertyInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL);

    private List<Object> record(RiskAssessment decision, FdsClient.Shadow shadow) {
        new RiskEvaluationRecorder(jdbc, springMapper).record(features, decision, shadow);
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).update(anyString(), args.capture());
        return Arrays.asList(args.getValue());
    }

    @Test
    void recordsFeaturesAndDecision() throws Exception {
        List<Object> args = record(
                new RiskAssessment("EVALUATED", new BigDecimal("0.15"), "LOW", "rules:1", List.of("A", "B"), false),
                new FdsClient.Shadow(new BigDecimal("0.8"), "HIGH", "wallet-rf", "1.0.0", List.of("ML_AMOUNT")));
        JsonNode json = new ObjectMapper().readTree((String) args.get(2));
        assertThat(args.get(1)).isEqualTo(txId);
        assertThat(json.get("amount").decimalValue()).isEqualByComparingTo("100000");
        assertThat(json.get("distinctSendersToReceiver24h").asInt()).isEqualTo(3);
        assertThat(json.has("minutesSinceLastDeposit")).as("unknown is stored as null, not left out").isTrue();
        assertThat(json.get("minutesSinceLastDeposit").isNull()).isTrue();
        assertThat(args.subList(3, args.size())).isEqualTo(Arrays.asList("EVALUATED", new BigDecimal("0.15"), "LOW", "rules:1",
                "A,B", false, new BigDecimal("0.8"), "HIGH", "wallet-rf:1.0.0", "ML_AMOUNT"));
    }

    @Test
    void recordsFallbackWithoutScoresOrShadow() {
        List<Object> args = record(new RiskAssessment("NOT_EVALUATED", null, null, "fallback-rules",
                List.of("FDS_UNAVAILABLE"), false), null);
        assertThat(args.subList(3, args.size())).isEqualTo(Arrays.asList("NOT_EVALUATED", null, null, "fallback-rules",
                "FDS_UNAVAILABLE", false, null, null, null, null));
    }

    /** The value FDS was given stays, marked as unknown: it is not evidence of a brand-new account. */
    @Test
    void marksAnAccountAgeThatWasNotKnown() throws Exception {
        features = features(0, false);
        List<Object> args = record(new RiskAssessment("EVALUATED", BigDecimal.ZERO, "LOW", "m", List.of(), false), null);
        JsonNode json = new ObjectMapper().readTree((String) args.get(2));
        assertThat(json.get("accountAgeDays").asInt()).isZero();
        assertThat(json.path("accountAgeKnown").asText()).isEqualTo("false");
        assertThat(springMapper.writeValueAsString(features)).as("FDS receives the same request as before")
                .contains("\"accountAgeDays\":0").doesNotContain("accountAgeKnown");
    }

    @Test
    void featuresContainNoPersonalData() throws Exception {
        List<Object> args = record(new RiskAssessment("EVALUATED", BigDecimal.ZERO, "LOW", "m", List.of(), false), null);
        List<String> keys = new ArrayList<>();
        new ObjectMapper().readTree((String) args.get(2)).fieldNames().forEachRemaining(k -> keys.add(k.toLowerCase()));
        assertThat(keys).hasSize(15).noneMatch(k -> k.contains("name") || k.contains("email") || k.contains("walletnumber")
                || k.contains("description"));
    }
}
