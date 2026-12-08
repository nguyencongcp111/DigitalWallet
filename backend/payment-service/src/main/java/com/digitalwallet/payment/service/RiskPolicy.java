package com.digitalwallet.payment.service;

import com.digitalwallet.payment.client.FdsClient;
import com.digitalwallet.payment.config.PaymentProperties;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Business decision on top of the FDS score. FDS only advises; Payment decides.
 *  - HIGH                      -> step-up authentication required
 *  - LOW / MEDIUM              -> proceed (MEDIUM is recorded for later review)
 *  - FDS unavailable (NOT_EVALUATED) -> Conditional Fail-open: proceed unless a fallback rule fires,
 *    in which case step-up is required. An unanswered FDS is never treated as "safe" by itself.
 */
public final class RiskPolicy {
    private RiskPolicy() {}

    public static RiskAssessment fromFds(FdsClient.EvaluationResponse r) {
        boolean high = "HIGH".equals(r.riskLevel());
        String model = r.modelName() == null ? null : r.modelName() + ":" + r.modelVersion();
        return new RiskAssessment("EVALUATED", r.riskScore(), r.riskLevel(), model,
                r.reasons() == null ? List.of() : r.reasons(), high);
    }

    public static RiskAssessment fallback(FdsClient.EvaluationRequest f, PaymentProperties.Fds cfg) {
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
        reasons.add("FDS_UNAVAILABLE");
        reasons.addAll(hits);
        return new RiskAssessment("NOT_EVALUATED", null, null, "fallback-rules", reasons, !hits.isEmpty());
    }
}
