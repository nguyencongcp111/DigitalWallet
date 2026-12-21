package com.digitalwallet.payment.service;

import com.digitalwallet.payment.client.FdsClient;
import com.digitalwallet.payment.config.PaymentProperties;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Business decision on top of the FDS score. FDS only advises; Payment decides.
 *  - HIGH                      -> step-up authentication required
 *  - LOW / MEDIUM              -> proceed (MEDIUM is recorded for later review)
 *  - FDS unavailable or its answer invalid (NOT_EVALUATED) -> Conditional Fail-open: proceed unless a fallback
 *    rule fires, in which case step-up is required. An unanswered FDS is never treated as "safe" by itself.
 *  - A required feature is missing (e.g. the sender balance) -> step-up for transfers above a threshold.
 */
public final class RiskPolicy {
    public static final String MISSING_BALANCE = "FEATURE_MISSING_BALANCE";
    private static final List<String> ORDER = List.of("LOW", "MEDIUM", "HIGH");
    private static final Set<String> LEVELS = Set.copyOf(ORDER);

    private RiskPolicy() {}

    /** The FDS answered with something Payment cannot trust (audit BH-04). */
    public static final class InvalidFdsResponse extends RuntimeException {
        public InvalidFdsResponse(String message) { super(message); }
    }

    /**
     * Strict reading of an FDS answer (audit BH-04): the level must be LOW / MEDIUM / HIGH (case-insensitive) and the
     * score must lie in [0, 1]; the effective level is the stricter of the reported level and the level implied by the
     * score, so "LOW" with a score of 0.99 is treated as HIGH.
     */
    public static RiskAssessment fromFds(FdsClient.EvaluationResponse r, PaymentProperties.Fds cfg) {
        if (r == null || !"EVALUATED".equals(r.evaluationStatus())) {
            throw new InvalidFdsResponse("not evaluated");
        }
        String reported = r.riskLevel() == null ? null : r.riskLevel().trim().toUpperCase(Locale.ROOT);
        if (!LEVELS.contains(reported)) throw new InvalidFdsResponse("unknown riskLevel '" + r.riskLevel() + "'");
        BigDecimal score = r.riskScore();
        if (score == null || score.signum() < 0 || score.compareTo(BigDecimal.ONE) > 0) {
            throw new InvalidFdsResponse("riskScore out of range: " + score);
        }
        String byScore = score.compareTo(cfg.thresholdHigh()) >= 0 ? "HIGH"
                : score.compareTo(cfg.thresholdMedium()) >= 0 ? "MEDIUM" : "LOW";
        String level = ORDER.indexOf(byScore) > ORDER.indexOf(reported) ? byScore : reported;
        List<String> reasons = new ArrayList<>(r.reasons() == null ? List.of() : r.reasons());
        if (!level.equals(reported)) reasons.add("LEVEL_RAISED_BY_SCORE");
        String model = r.modelName() == null ? null : r.modelName() + ":" + r.modelVersion();
        return new RiskAssessment("EVALUATED", score, level, model, reasons, "HIGH".equals(level));
    }

    public static RiskAssessment fallback(FdsClient.EvaluationRequest f, PaymentProperties.Fds cfg) {
        return fallback(f, cfg, "FDS_UNAVAILABLE");
    }

    public static RiskAssessment fallback(FdsClient.EvaluationRequest f, PaymentProperties.Fds cfg, String cause) {
        List<String> hits = new ArrayList<>();
        if (f.amount().compareTo(cfg.fallbackStepUpAmount()) >= 0) {
            hits.add("FALLBACK_LARGE_AMOUNT");
        }
        if (f.newRecipient() && f.amount().compareTo(cfg.fallbackNewRecipientAmount()) >= 0) {
            hits.add("FALLBACK_NEW_RECIPIENT_AMOUNT");
        }
        if (f.txCountLastHour() >= cfg.fallbackMaxTxPerHour()) {
            hits.add("FALLBACK_HIGH_VELOCITY");
        }
        if (f.senderBalance() != null && f.senderBalance().signum() > 0
                && f.amount().compareTo(f.senderBalance().multiply(new BigDecimal("0.9"))) >= 0
                && "TRANSFER".equals(f.transactionType())) {
            hits.add("FALLBACK_BALANCE_DRAIN");
        }
        List<String> reasons = new ArrayList<>();
        reasons.add(cause);
        reasons.addAll(hits);
        return new RiskAssessment("NOT_EVALUATED", null, null, "fallback-rules", reasons, !hits.isEmpty());
    }

    /**
     * Audit BH-05: without the sender balance the "balance drain" rule cannot run (in FDS or in the fallback).
     * Record it, and require step-up for transfers from {@code missingBalanceStepUpAmount} upwards.
     */
    public static RiskAssessment applyMissingFeatures(RiskAssessment a, FdsClient.EvaluationRequest f,
                                                      PaymentProperties.Fds cfg) {
        if (!"TRANSFER".equals(f.transactionType()) || f.senderBalance() != null) return a;
        List<String> reasons = new ArrayList<>(a.reasons());
        reasons.add(MISSING_BALANCE);
        boolean stepUp = a.stepUpRequired() || f.amount().compareTo(cfg.missingBalanceStepUpAmount()) >= 0;
        return new RiskAssessment(a.evaluationStatus(), a.riskScore(), a.riskLevel(), a.model(), reasons, stepUp);
    }
}
