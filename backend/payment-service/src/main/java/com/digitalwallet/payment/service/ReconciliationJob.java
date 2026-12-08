package com.digitalwallet.payment.service;

import com.digitalwallet.payment.config.PaymentProperties;
import com.digitalwallet.payment.domain.Transaction;
import com.digitalwallet.payment.domain.TransactionRepository;
import com.digitalwallet.payment.domain.TransactionStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Drives stuck transactions to a final state:
 *  - PROCESSING with unknown outcome -> re-execute (all downstream calls are idempotent)
 *  - OTP_VERIFIED interrupted before risk evaluation -> resume
 *  - PENDING_OTP / PENDING_STEP_UP older than the expiry window -> EXPIRED
 */
@Component
public class ReconciliationJob {
    private static final Logger log = LoggerFactory.getLogger(ReconciliationJob.class);

    private final TransactionRepository txs;
    private final TransactionExecutor executor;
    private final PaymentFlowService flow;
    private final TxStore store;
    private final PaymentProperties props;

    public ReconciliationJob(TransactionRepository txs, TransactionExecutor executor, PaymentFlowService flow,
                             TxStore store, PaymentProperties props) {
        this.txs = txs;
        this.executor = executor;
        this.flow = flow;
        this.store = store;
        this.props = props;
    }

    @Scheduled(fixedDelayString = "${app.reconciler.interval-ms}", initialDelay = 10000)
    public void run() {
        Instant now = Instant.now();
        for (Transaction t : txs.findTop50ByStatusAndUpdatedAtBefore(TransactionStatus.PROCESSING, now.minusSeconds(10))) {
            safely(t, () -> {
                store.withLock(t.getId(), x -> { x.touch(); return null; });
                executor.execute(t.getId());
            });
        }
        for (Transaction t : txs.findTop50ByStatusAndUpdatedAtBefore(TransactionStatus.OTP_VERIFIED, now.minusSeconds(30))) {
            safely(t, () -> flow.continueAfterOtp(t.getId()));
        }
        Instant expiry = now.minus(Duration.ofMinutes(props.transactionExpiryMinutes()));
        List<Transaction> stale = txs.findTop100ByStatusInAndCreatedAtBefore(
                List.of(TransactionStatus.PENDING_OTP, TransactionStatus.PENDING_STEP_UP), expiry);
        for (Transaction t : stale) {
            safely(t, () -> store.withLock(t.getId(), x -> {
                if (x.getStatus() == TransactionStatus.PENDING_OTP || x.getStatus() == TransactionStatus.PENDING_STEP_UP) {
                    x.end(TransactionStatus.EXPIRED, "TRANSACTION_EXPIRED", "Giao dịch đã hết hạn");
                }
                return null;
            }));
        }
    }

    private void safely(Transaction t, Runnable r) {
        try {
            r.run();
        } catch (Exception e) {
            log.warn("Reconciliation of {} failed: {}", t.getId(), e.getMessage());
        }
    }
}
