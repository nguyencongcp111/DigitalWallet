package com.digitalwallet.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.digitalwallet.payment.client.WalletClient;
import com.digitalwallet.payment.common.ApiException;
import com.digitalwallet.payment.domain.LinkedBankAccount;
import com.digitalwallet.payment.domain.Transaction;
import com.digitalwallet.payment.domain.TransactionRepository;
import com.digitalwallet.payment.domain.TransactionStatus;
import com.digitalwallet.payment.service.HistoryService.MonthTotal;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.test.util.ReflectionTestUtils;

@DataJpaTest(properties = {"spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=create-drop",
        "INTERNAL_TOKEN=test-token-0123456789-0123456789-0123456789", "FDS_TOKEN=test-token-0123456789-0123456789-0123456789",
        "BPS_TOKEN=test-token-0123456789-0123456789-0123456789"})
class HistorySummaryTest {
    private static final UUID ME = UUID.randomUUID(), MY_WALLET = UUID.randomUUID();
    private static final UUID OTHER = UUID.randomUUID(), OTHER_WALLET = UUID.randomUUID();
    private static final YearMonth DECEMBER = YearMonth.of(2026, 12);
    private static final Instant MID_DECEMBER = Instant.parse("2026-12-15T05:00:00Z");

    @Autowired TestEntityManager em;
    @Autowired TransactionRepository txs;
    private HistoryService history;

    @BeforeEach
    void service() {
        WalletClient wallets = mock(WalletClient.class);
        when(wallets.byAccount(ME)).thenReturn(new WalletClient.WalletInfo(MY_WALLET, ME, "1111111111", BigDecimal.ZERO, "ACTIVE"));
        history = new HistoryService(txs, wallets, mock(TransactionViews.class), "Asia/Ho_Chi_Minh");
    }

    private void transfer(UUID from, UUID fromWallet, UUID toWallet, String amount, String fee, Instant at, TransactionStatus status) {
        save(Transaction.transfer(from, fromWallet, "1111111111", "A", toWallet, "2222222222", "B", new BigDecimal(amount),
                new BigDecimal(fee), null, UUID.randomUUID().toString()), at, status);
    }

    private void sent(String amount, Instant at, TransactionStatus status) {
        transfer(ME, MY_WALLET, OTHER_WALLET, amount, "0", at, status);
    }

    private void deposited(String amount, Instant at) {
        LinkedBankAccount bank = mock(LinkedBankAccount.class);
        when(bank.getId()).thenReturn(UUID.randomUUID());
        save(Transaction.deposit(ME, bank, MY_WALLET, "1111111111", "A", new BigDecimal(amount), null, UUID.randomUUID().toString()),
                at, TransactionStatus.COMPLETED);
    }

    private void save(Transaction t, Instant at, TransactionStatus status) {
        ReflectionTestUtils.setField(t, "createdAt", at);
        ReflectionTestUtils.setField(t, "status", status);
        em.persistAndFlush(t);
    }

    private MonthTotal december() { return history.summary(ME, 1, DECEMBER).getFirst(); }

    private static void assertTotals(MonthTotal t, String month, String in, String out) {
        assertThat(t.month()).isEqualTo(month);
        assertThat(t.in()).isEqualByComparingTo(in);
        assertThat(t.out()).isEqualByComparingTo(out);
    }

    @Test
    void addsMoneyInAndOutOfOneMonth() {
        deposited("5000000", MID_DECEMBER);
        transfer(OTHER, OTHER_WALLET, MY_WALLET, "200000", "0", MID_DECEMBER, TransactionStatus.COMPLETED);
        transfer(ME, MY_WALLET, OTHER_WALLET, "3000000", "1000", MID_DECEMBER, TransactionStatus.COMPLETED);
        assertTotals(december(), "2026-12", "5200000", "3001000");
    }

    @Test
    void usesTheVietnameseMonth() {
        sent("100000", Instant.parse("2026-11-30T17:30:00Z"), TransactionStatus.COMPLETED);   // 00:30 on 1 December
        sent("7000", Instant.parse("2026-11-30T16:30:00Z"), TransactionStatus.COMPLETED);     // 23:30 on 30 November
        List<MonthTotal> months = history.summary(ME, 2, DECEMBER);
        assertTotals(months.get(0), "2026-12", "0", "100000");
        assertTotals(months.get(1), "2026-11", "0", "7000");
        assertTotals(december(), "2026-12", "0", "100000");   // the first month is cut at the same hour
    }

    @Test
    void countsOnlyCompletedTransactions() {
        for (TransactionStatus s : TransactionStatus.values()) if (s != TransactionStatus.COMPLETED) sent("50000", MID_DECEMBER, s);
        assertTotals(december(), "2026-12", "0", "0");
    }

    @Test
    void ignoresOtherPeople() {
        transfer(OTHER, OTHER_WALLET, UUID.randomUUID(), "900000", "0", MID_DECEMBER, TransactionStatus.COMPLETED);
        assertTotals(december(), "2026-12", "0", "0");
    }

    @Test
    void returnsEveryMonthEvenWhenEmpty() {
        List<MonthTotal> months = history.summary(ME, 6, DECEMBER);
        assertThat(months).extracting(MonthTotal::month)
                .containsExactly("2026-12", "2026-11", "2026-10", "2026-09", "2026-08", "2026-07");
        assertThat(months).allSatisfy(m -> {
            assertThat(m.in()).isZero();
            assertThat(m.out()).isZero();
        });
    }

    @Test
    void refusesAnImpossibleNumberOfMonths() {
        for (int months : new int[] {0, 25}) {
            assertThatThrownBy(() -> history.summary(ME, months)).isInstanceOfSatisfying(ApiException.class, e -> {
                assertThat(e.getStatus().value()).isEqualTo(400);
                assertThat(e.getCode()).isEqualTo("VALIDATION_ERROR");
            });
        }
    }
}
