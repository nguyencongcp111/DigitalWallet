package com.digitalwallet.payment.service;

import java.math.BigDecimal;
import java.util.List;

/**
 * Result of the risk step. evaluationStatus is EVALUATED (FDS answered) or NOT_EVALUATED
 * (FDS unavailable: Conditional Fail-open fallback rules were applied instead).
 */
public record RiskAssessment(String evaluationStatus, BigDecimal riskScore, String riskLevel, String model,
                             List<String> reasons, boolean stepUpRequired) {}
