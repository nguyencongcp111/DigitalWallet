package com.digitalwallet.payment.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.digitalwallet.payment.admin.AdminViews.StuckItem;
import com.digitalwallet.payment.common.ApiException;
import com.digitalwallet.payment.domain.Transaction;
import com.digitalwallet.payment.domain.TransactionStatus;
import com.digitalwallet.payment.service.TransactionExecutor;
import com.digitalwallet.payment.service.TxStore;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.util.ReflectionTestUtils;

@Import(TxStore.class)
class StuckServiceTest extends AdminDbTest {
    @Autowired TxStore store;
    private final TransactionExecutor executor = mock(TransactionExecutor.class);
    private final List<Runnable> submitted = new ArrayList<>();
    private StuckService stuck;

    @BeforeEach
    void service() { stuck = new StuckService(jdbc, store, executor, submitted::add, 10); }

    private static Transaction needsReview(Transaction t) {
        ReflectionTestUtils.setField(t, "processingAttempts", 10);
        ReflectionTestUtils.setField(t, "failureCode", "RETRIES_EXHAUSTED");
        ReflectionTestUtils.setField(t, "failureReason", "Đã thử xử lý tự động 10 lần, cần kiểm tra thủ công");
        return t;
    }

    private Transaction stuckTransfer() {
        return needsReview(transfer(id(), UUID.randomUUID(), "4000000", NOW, TransactionStatus.NEEDS_REVIEW));
    }

    @Test
    void summaryNumbersTheMenuAndTheTabs() {
        CaseService cases = mock(CaseService.class);
        when(cases.countOpen()).thenReturn(12L);
        when(cases.countLabelled()).thenReturn(71L);
        save(stuckTransfer());
        assertThat(new AdminStuckController(stuck, cases).summary()).isEqualTo(new AdminViews.Summary(12, 71, 1));
    }

    private long actions(UUID tx) {
        return jdbc.queryForObject("SELECT count(*) FROM admin_actions WHERE transaction_id = ? AND action = 'RETRY' AND performed_by = ?",
                Long.class, tx, ADMIN);
    }

    private static void rejects(Runnable r, int status, String code) {
        assertThatThrownBy(r::run).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.getStatus().value()).isEqualTo(status);
            assertThat(e.getCode()).isEqualTo(code);
        });
    }

    @Test
    void listsOnlyStuckTransactionsOldestFirst() {
        UUID young = save(stuckTransfer());
        Transaction old = needsReview(deposit(id(), NOW.minusSeconds(900), TransactionStatus.NEEDS_REVIEW));
        old.recordBankReference("BPS-1");
        ReflectionTestUtils.setField(old, "updatedAt", NOW.minusSeconds(600));
        save(old);
        save(transfer(id(), UUID.randomUUID(), "1", NOW, TransactionStatus.PROCESSING));
        List<StuckItem> items = stuck.list();
        assertThat(items).extracting(StuckItem::transactionId).containsExactly(old.getId(), young);
        assertThat(items.get(0).bankCharged()).isTrue();
        assertThat(items.get(0).stuckSince()).isEqualTo(NOW.minusSeconds(600));
        assertThat(items.get(0).type()).isEqualTo("DEPOSIT");
        assertThat(items.get(1).bankCharged()).isNull();
        assertThat(items.get(1).attempts()).isEqualTo(10);
        assertThat(items.get(1).reason()).contains("10 lần");
        assertThat(stuck.count()).isEqualTo(2);
    }

    @Test
    void aFailedRetryKeepsTheWaitingTimeAndIsCounted() {
        Transaction old = stuckTransfer();
        ReflectionTestUtils.setField(old, "updatedAt", NOW.minusSeconds(172_800));
        save(old);
        Transaction young = stuckTransfer();
        ReflectionTestUtils.setField(young, "updatedAt", NOW.minusSeconds(60));
        save(young);
        for (int i = 0; i < 2; i++) {
            stuck.retry(old.getId(), ADMIN);
            store.withLock(old.getId(), t -> t.registerRetry(10, Duration.ofSeconds(1), Duration.ofSeconds(1), Instant.now()));
            em.flush();
        }
        List<StuckItem> items = stuck.list();
        assertThat(items).extracting(StuckItem::transactionId).containsExactly(old.getId(), young.getId());
        assertThat(items.get(0).stuckSince()).isEqualTo(NOW.minusSeconds(172_800));
        assertThat(items.get(0).attempts()).isEqualTo(10);
        assertThat(items.get(0).retries()).isEqualTo(2);
        assertThat(items.get(0).lastRetryAt()).isAfterOrEqualTo(NOW);
        assertThat(items.get(1).retries()).isZero();
        assertThat(items.get(1).lastRetryAt()).isNull();
    }

    @Test
    void aDepositTheBankDidNotConfirm() {
        save(needsReview(deposit(id(), NOW, TransactionStatus.NEEDS_REVIEW)));
        assertThat(stuck.list().getFirst().bankCharged()).isFalse();
    }

    @Test
    void retriesExactlyOnce() {
        UUID tx = save(stuckTransfer());
        stuck.retry(tx, ADMIN);
        em.flush();
        assertThat(stuck.outcome(tx).status()).isEqualTo("PROCESSING");
        assertThat(actions(tx)).isEqualTo(1);
        verifyNoInteractions(executor);                 // not inside the request
        assertThat(submitted).hasSize(1);
        submitted.getFirst().run();
        verify(executor).execute(tx);
        rejects(() -> stuck.retry(tx, ADMIN), 409, "NOT_STUCK");
        assertThat(actions(tx)).isEqualTo(1);
        assertThat(submitted).hasSize(1);
    }

    @Test
    void aFullPoolIsLeftToTheReconciler() {
        stuck = new StuckService(jdbc, store, executor, r -> { throw new RejectedExecutionException("full"); }, 10);
        UUID tx = save(stuckTransfer());
        stuck.retry(tx, ADMIN);
        em.flush();
        assertThat(stuck.outcome(tx).status()).isEqualTo("PROCESSING");
        assertThat(actions(tx)).isEqualTo(1);
    }

    @Test
    void theOutcomeCannotBeUsedToReadOtherTransactions() {
        UUID unlabelled = scored("HIGH", "LOW");
        rejects(() -> stuck.outcome(unlabelled), 404, "NOT_FOUND");
        rejects(() -> stuck.outcome(UUID.randomUUID()), 404, "NOT_FOUND");
        rejects(() -> stuck.retry(unlabelled, ADMIN), 409, "NOT_STUCK");
        assertThat(actions(unlabelled)).isZero();
        assertThat(submitted).isEmpty();
        assertThat(stuck.outcome(save(stuckTransfer())).status()).isEqualTo("NEEDS_REVIEW");
    }
}
