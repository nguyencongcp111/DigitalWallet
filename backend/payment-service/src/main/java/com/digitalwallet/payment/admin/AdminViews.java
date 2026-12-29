package com.digitalwallet.payment.admin;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * JSON of the admin API. Null fields are left out, so an unlabelled case has no trace of the hidden fields.
 * No names, e-mails, wallet numbers, account ids or transfer descriptions belong here.
 */
public final class AdminViews {
    private AdminViews() {}

    public enum Label { FRAUD, NORMAL, UNSURE }

    public enum Group { DISAGREE, BOTH_HIGH, CONTROL }

    /** Alert and fraud, alert and normal, no alert and fraud, no alert and normal. */
    public enum Verdict { HIT, FALSE_ALARM, MISS, CLEAR }

    public record PageOf<T>(List<T> items, int page, long total) {}

    /** {@code label} and {@code group} stay null until the case is labelled. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CaseItem(UUID transactionId, BigDecimal amount, Instant createdAt, Boolean newRecipient, Label label,
                           Group group) {}

    /** What a person may see before labelling. Null: unknown or no history. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Evidence(Boolean newRecipient, Double balanceLeftPercent, Double timesAverage30d, Integer txLastHour,
                           BigDecimal amountLast24h, Integer recipients24h, Integer sendersToReceiver24h,
                           Integer accountAgeDays, Double minutesSinceDeposit) {}

    /** {@code recipient} is a letter that only means something inside this case. */
    public record PastTransfer(Instant at, BigDecimal amount, String recipient, boolean sameRecipient) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CaseDetail(UUID transactionId, BigDecimal amount, BigDecimal fee, Instant createdAt, Evidence evidence,
                             List<PastTransfer> history, Reveal reveal) {}

    /** {@code verdict} is judged by the current label; null when that is UNSURE. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Side(String name, BigDecimal score, String level, List<String> reasons, Verdict verdict) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record LabelEntry(Label label, boolean blind, String note, Instant at) {}

    public record Reveal(Group group, Side rules, Side model, String status, boolean stepUp, List<LabelEntry> labels) {}

    /** {@code precision} is null below {@link Comparison#MIN_ALERTS} labelled alerts. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SideCounts(String name, int hits, int falseAlarms, int missesSeen, int alerts, Double precision) {}

    public record Cell(String rules, String model, int count) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ComparisonView(List<String> models, String model, int labelled, SideCounts rules, SideCounts ml,
                                 List<Cell> matrix) {}

    /**
     * {@code bankCharged} is null for transfers: no bank is involved. {@code retries} counts what administrators asked for,
     * {@code attempts} what the system tried by itself.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record StuckItem(UUID transactionId, String type, BigDecimal amount, Instant createdAt, Instant stuckSince,
                            int attempts, String reason, Boolean bankCharged, int retries, Instant lastRetryAt) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Outcome(String status, String failureReason) {}

    public record Summary(long openCases, long labelledCases, long stuck) {}
}
