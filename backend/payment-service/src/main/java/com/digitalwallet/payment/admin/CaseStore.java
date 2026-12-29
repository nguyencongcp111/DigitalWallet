package com.digitalwallet.payment.admin;

import com.digitalwallet.payment.admin.AdminViews.Group;
import com.digitalwallet.payment.admin.AdminViews.Label;
import com.digitalwallet.payment.admin.AdminViews.LabelEntry;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** SQL of the labelling queue. */
@Component
class CaseStore {
    /**
     * Every transfer with one evaluation: the one its blind label was given on, or the latest while there is no label.
     */
    private static final String CASES = """
        WITH cases AS (
            SELECT t.transaction_id, t.amount, t.fee, t.created_at, t.status, t.initiator_account_id, t.receiver_wallet_id,
                   e.evaluation_id, e.features, e.evaluation_status, e.created_at AS evaluated_at, e.step_up_required,
                   e.model, e.risk_score, e.risk_level, e.reasons,
                   e.shadow_model, e.shadow_score, e.shadow_level, e.shadow_reasons,
                   b.label AS first_label,
                   (SELECT c.label FROM risk_labels c WHERE c.transaction_id = t.transaction_id
                    ORDER BY c.created_at DESC, c.blind LIMIT 1) AS current_label,
                   CASE WHEN e.risk_level = 'HIGH' AND e.shadow_level = 'HIGH' THEN 'BOTH_HIGH'
                        WHEN e.risk_level = 'HIGH' OR e.shadow_level = 'HIGH' THEN 'DISAGREE'
                        ELSE 'CONTROL' END AS case_group
            FROM transactions t
            LEFT JOIN risk_labels b ON b.transaction_id = t.transaction_id AND b.blind
            JOIN risk_evaluations e ON e.evaluation_id = COALESCE(b.evaluation_id,
                (SELECT l.evaluation_id FROM risk_evaluations l WHERE l.transaction_id = t.transaction_id
                 ORDER BY l.created_at DESC, l.evaluation_id DESC LIMIT 1))
            WHERE t.transaction_type = 'TRANSFER')
        """;
    /**
     * 26 of 256 random id prefixes, about 10% of the transfers nobody raised; stable between requests. It follows the
     * evaluation id, which is never sent out: the transaction id is on the page and would tell which cases were raised.
     */
    private static final String OPEN = """
        first_label IS NULL AND evaluation_status = 'EVALUATED' AND shadow_score IS NOT NULL
        AND (case_group <> 'CONTROL' OR CAST(evaluation_id AS VARCHAR(36)) < '1a')""";
    private static final String NEWEST_FIRST = " ORDER BY created_at DESC, transaction_id";

    record Scored(String name, BigDecimal score, String level, List<String> reasons) {}

    record CaseRow(UUID transactionId, BigDecimal amount, BigDecimal fee, Instant createdAt, String status, UUID initiator,
                   UUID receiverWallet, UUID evaluationId, String features, Instant evaluatedAt, boolean stepUp, Scored rules,
                   Scored model, Label firstLabel, Label currentLabel, Group group) {}

    record Completed(Instant at, BigDecimal amount, UUID receiverWallet) {}

    /** Null: no filter. Levels and model version restrict the list to the cases the comparison counts. */
    record Filter(Label label, Group group, String rulesLevel, String modelLevel, String version) {}

    private final JdbcTemplate jdbc;

    CaseStore(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    List<CaseRow> open(int limit, long offset) {
        return jdbc.query(CASES + "SELECT * FROM cases WHERE " + OPEN + NEWEST_FIRST + " LIMIT ? OFFSET ?", CaseStore::row,
                limit, offset);
    }

    long countOpen() { return jdbc.queryForObject(CASES + "SELECT count(*) FROM cases WHERE " + OPEN, Long.class); }

    List<CaseRow> labelled(Filter f, int limit, long offset) {
        List<Object> args = new ArrayList<>();
        String where = where(f, args);
        args.add(limit);
        args.add(offset);
        return jdbc.query(CASES + "SELECT * FROM cases" + where + NEWEST_FIRST + " LIMIT ? OFFSET ?", CaseStore::row,
                args.toArray());
    }

    long countLabelled(Filter f) {
        List<Object> args = new ArrayList<>();
        String where = where(f, args);
        return jdbc.queryForObject(CASES + "SELECT count(*) FROM cases" + where, Long.class, args.toArray());
    }

    List<CaseRow> allLabelled() {
        return jdbc.query(CASES + "SELECT * FROM cases WHERE first_label IS NOT NULL" + NEWEST_FIRST, CaseStore::row);
    }

    /** Labelled, or in the open queue. */
    Optional<CaseRow> find(UUID transactionId) {
        return jdbc.query(CASES + "SELECT * FROM cases WHERE transaction_id = ? AND (first_label IS NOT NULL OR (" + OPEN + "))",
                CaseStore::row, transactionId).stream().findFirst();
    }

    /** Completed transfers of one account before {@code until}, newest first. */
    List<Completed> history(UUID account, Instant since, Instant until, int limit) {
        return jdbc.query("""
                SELECT created_at, amount, receiver_wallet_id FROM transactions
                WHERE initiator_account_id = ? AND transaction_type = 'TRANSFER' AND status = 'COMPLETED'
                  AND created_at >= ? AND created_at < ?
                ORDER BY created_at DESC, transaction_id LIMIT ?""",
                (rs, i) -> new Completed(instant(rs, "created_at"), rs.getBigDecimal("amount"),
                        rs.getObject("receiver_wallet_id", UUID.class)), account, utc(since), utc(until), limit);
    }

    List<LabelEntry> labels(UUID transactionId) {
        return jdbc.query("SELECT label, blind, note, created_at FROM risk_labels WHERE transaction_id = ? ORDER BY created_at, blind DESC",
                (rs, i) -> new LabelEntry(Label.valueOf(rs.getString("label")), rs.getBoolean("blind"), rs.getString("note"),
                        instant(rs, "created_at")), transactionId);
    }

    void insertLabel(UUID transactionId, UUID evaluationId, Label label, boolean blind, String note, UUID by, Instant at) {
        jdbc.update("""
                INSERT INTO risk_labels (label_id, transaction_id, evaluation_id, label, blind, note, labelled_by, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)""", UUID.randomUUID(), transactionId, evaluationId, label.name(), blind, note,
                by, utc(at));
    }

    private static String where(Filter f, List<Object> args) {
        StringBuilder sql = new StringBuilder(" WHERE first_label IS NOT NULL");
        and(sql, args, "current_label", f.label());
        and(sql, args, "case_group", f.group());
        and(sql, args, "risk_level", f.rulesLevel());
        and(sql, args, "shadow_level", f.modelLevel());
        and(sql, args, "shadow_model", f.version());
        if (f.rulesLevel() != null || f.modelLevel() != null) sql.append(" AND first_label <> 'UNSURE'");
        return sql.toString();
    }

    /** {@code column} is always a constant of this class; the value is bound. */
    private static void and(StringBuilder sql, List<Object> args, String column, Object value) {
        if (value == null) return;
        sql.append(" AND ").append(column).append(" = ?");
        args.add(value.toString());
    }

    private static CaseRow row(ResultSet rs, int i) throws SQLException {
        return new CaseRow(rs.getObject("transaction_id", UUID.class), rs.getBigDecimal("amount"), rs.getBigDecimal("fee"),
                instant(rs, "created_at"), rs.getString("status"), rs.getObject("initiator_account_id", UUID.class),
                rs.getObject("receiver_wallet_id", UUID.class), rs.getObject("evaluation_id", UUID.class),
                rs.getString("features"), instant(rs, "evaluated_at"), rs.getBoolean("step_up_required"),
                new Scored(rs.getString("model"), rs.getBigDecimal("risk_score"), rs.getString("risk_level"),
                        split(rs.getString("reasons"))),
                new Scored(rs.getString("shadow_model"), rs.getBigDecimal("shadow_score"), rs.getString("shadow_level"),
                        split(rs.getString("shadow_reasons"))),
                label(rs.getString("first_label")), label(rs.getString("current_label")),
                Group.valueOf(rs.getString("case_group")));
    }

    private static Label label(String s) { return s == null ? null : Label.valueOf(s); }

    private static List<String> split(String s) { return s == null || s.isEmpty() ? List.of() : List.of(s.split(",")); }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }

    private static OffsetDateTime utc(Instant i) { return i.atOffset(ZoneOffset.UTC); }
}
