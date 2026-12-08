package com.digitalwallet.wallet.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.digitalwallet.wallet.domain.LedgerAccount;
import com.digitalwallet.wallet.domain.LedgerEntry;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LedgerPostingRulesTest {
    private final UUID tx = UUID.randomUUID();
    private final UUID sender = UUID.randomUUID();
    private final UUID receiver = UUID.randomUUID();

    @Test
    void transferWithoutFeeHasTwoBalancedEntries() {
        List<LedgerEntry> e = LedgerPostingRules.transfer(tx, sender, receiver, new BigDecimal("150000.00"), BigDecimal.ZERO);
        assertThat(e).hasSize(2);
        assertThat(e.get(0).getEntryType()).isEqualTo(LedgerEntry.Type.DEBIT);
        assertThat(e.get(0).getLedgerAccountId()).isEqualTo(sender);
        assertThat(e.get(1).getEntryType()).isEqualTo(LedgerEntry.Type.CREDIT);
        assertThat(e.get(1).getLedgerAccountId()).isEqualTo(receiver);
    }

    @Test
    void transferWithFeeCreditsFeeRevenue() {
        List<LedgerEntry> e = LedgerPostingRules.transfer(tx, sender, receiver, new BigDecimal("100000"), new BigDecimal("1100"));
        assertThat(e).hasSize(3);
        assertThat(e.get(0).getAmount()).isEqualByComparingTo("101100");
        assertThat(e.get(2).getLedgerAccountId()).isEqualTo(LedgerAccount.FEE_REVENUE_ID);
        assertThat(e.get(2).getAmount()).isEqualByComparingTo("1100");
    }

    @Test
    void depositDebitsBankSettlement() {
        List<LedgerEntry> e = LedgerPostingRules.deposit(tx, receiver, new BigDecimal("500000"));
        assertThat(e.get(0).getLedgerAccountId()).isEqualTo(LedgerAccount.BANK_SETTLEMENT_ID);
        assertThat(e.get(0).getEntryType()).isEqualTo(LedgerEntry.Type.DEBIT);
        assertThat(e.get(1).getEntryType()).isEqualTo(LedgerEntry.Type.CREDIT);
    }

    @Test
    void unbalancedPostingIsRejected() {
        List<LedgerEntry> bad = List.of(
                new LedgerEntry(tx, sender, LedgerEntry.Type.DEBIT, new BigDecimal("10")),
                new LedgerEntry(tx, receiver, LedgerEntry.Type.CREDIT, new BigDecimal("9")));
        assertThatThrownBy(() -> LedgerPostingRules.assertBalanced(bad)).isInstanceOf(IllegalStateException.class);
    }
}
