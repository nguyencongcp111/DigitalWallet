package com.digitalwallet.payment.admin;

import com.digitalwallet.payment.admin.AdminViews.Outcome;
import com.digitalwallet.payment.admin.AdminViews.StuckItem;
import com.digitalwallet.payment.common.ApiException;
import com.digitalwallet.payment.domain.Transaction;
import com.digitalwallet.payment.service.TransactionExecutor;
import com.digitalwallet.payment.service.TxStore;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Transactions whose automatic retries ran out (audit BH-13). An administrator can only ask for one more attempt;
 * every downstream call is idempotent on the transaction id, so money cannot move twice.
 */
@Service
public class StuckService {
    private static final Logger log = LoggerFactory.getLogger(StuckService.class);

    private final JdbcTemplate jdbc;
    private final TxStore store;
    private final TransactionExecutor executor;
    private final Executor background;
    private final int maxAttempts;

    public StuckService(JdbcTemplate jdbc, TxStore store, TransactionExecutor executor,
                        @Qualifier("txProcessingExecutor") Executor background,
                        @Value("${app.reconciler.max-attempts:10}") int maxAttempts) {
        this.jdbc = jdbc;
        this.store = store;
        this.executor = executor;
        this.background = background;
        this.maxAttempts = maxAttempts;
    }

    /** The longest waiting first. */
    public List<StuckItem> list() {
        return jdbc.query("""
                SELECT t.transaction_id, t.transaction_type, t.amount, t.created_at, t.processing_attempts, t.failure_reason,
                       t.bank_reference, COALESCE(t.review_since, t.updated_at) AS stuck_since, r.retries, r.last_retry
                FROM transactions t
                LEFT JOIN (SELECT transaction_id, count(*) AS retries, max(created_at) AS last_retry FROM admin_actions
                           WHERE action = 'RETRY' GROUP BY transaction_id) r ON r.transaction_id = t.transaction_id
                WHERE t.status = 'NEEDS_REVIEW' ORDER BY stuck_since, t.transaction_id LIMIT 200""", (rs, i) -> {
            String type = rs.getString("transaction_type");
            OffsetDateTime lastRetry = rs.getObject("last_retry", OffsetDateTime.class);
            return new StuckItem(rs.getObject("transaction_id", UUID.class), type, rs.getBigDecimal("amount"),
                    rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                    rs.getObject("stuck_since", OffsetDateTime.class).toInstant(), rs.getInt("processing_attempts"),
                    rs.getString("failure_reason"), "DEPOSIT".equals(type) ? rs.getString("bank_reference") != null : null,
                    rs.getInt("retries"), lastRetry == null ? null : lastRetry.toInstant());
        });
    }

    public long count() {
        return jdbc.queryForObject("SELECT count(*) FROM transactions WHERE status = 'NEEDS_REVIEW'", Long.class);
    }

    /**
     * Only for transactions an administrator retried or can retry: the status of any other one would give away the
     * rules' answer on a case that is not labelled yet.
     */
    public Outcome outcome(UUID transactionId) {
        Long visible = jdbc.queryForObject("""
                SELECT count(*) FROM transactions t WHERE t.transaction_id = ? AND (t.status = 'NEEDS_REVIEW'
                    OR EXISTS (SELECT 1 FROM admin_actions a WHERE a.transaction_id = t.transaction_id AND a.action = 'RETRY'))""",
                Long.class, transactionId);
        if (visible == 0) throw ApiException.notFound("NOT_FOUND", "Không tìm thấy giao dịch cần kiểm tra");
        Transaction t = store.get(transactionId);
        return new Outcome(t.getStatus().name(), t.getFailureReason());
    }

    /** Returns at once; the attempt runs in the background because a downstream timeout can exceed the gateway's. */
    public void retry(UUID transactionId, UUID admin) {
        store.withLock(transactionId, t -> {
            if (!t.retryOnce(maxAttempts)) {
                throw new ApiException(HttpStatus.CONFLICT, "NOT_STUCK", "Giao dịch này không còn chờ kiểm tra");
            }
            jdbc.update("INSERT INTO admin_actions (action_id, transaction_id, action, performed_by) VALUES (?, ?, 'RETRY', ?)",
                    UUID.randomUUID(), transactionId, admin);
            return null;
        });
        try {
            background.execute(() -> executor.execute(transactionId));
        } catch (RejectedExecutionException e) {
            log.warn("Retry of {} not started, the pool is full; the reconciler returns it to review", transactionId);
        }
    }
}
