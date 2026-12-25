package com.digitalwallet.payment.service;

import com.digitalwallet.payment.client.FdsClient;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Keeps the inputs and the outcome of every risk evaluation, to compare models and to retrain later. */
@Component
public class RiskEvaluationRecorder {
    private static final String INSERT = """
        INSERT INTO risk_evaluations (evaluation_id, transaction_id, features, evaluation_status, risk_score, risk_level,
            model, reasons, step_up_required, shadow_score, shadow_level, shadow_model, shadow_reasons)
        VALUES (?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""";

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public RiskEvaluationRecorder(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        // The application mapper drops nulls; here a null means "unknown / no history" and must stay visible.
        this.json = json.copy().setDefaultPropertyInclusion(JsonInclude.Include.ALWAYS);
    }

    public void record(FdsClient.EvaluationRequest features, RiskAssessment decision, FdsClient.Shadow shadow) {
        String input;
        try {
            input = json.writeValueAsString(features);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("features are not serialisable", e);
        }
        jdbc.update(INSERT, UUID.randomUUID(), features.transactionId(), input, decision.evaluationStatus(),
                decision.riskScore(), decision.riskLevel(), decision.model(), String.join(",", decision.reasons()),
                decision.stepUpRequired(),
                shadow == null ? null : shadow.riskScore(), shadow == null ? null : shadow.riskLevel(),
                shadow == null ? null : shadow.modelName() + ":" + shadow.modelVersion(),
                shadow == null ? null : String.join(",", shadow.reasons()));
    }
}
