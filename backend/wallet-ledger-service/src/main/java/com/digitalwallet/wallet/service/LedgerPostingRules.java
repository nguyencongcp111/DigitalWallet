package com.digitalwallet.wallet.service;

import com.digitalwallet.wallet.domain.LedgerAccount;
import com.digitalwallet.wallet.domain.LedgerEntry;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Pure double-entry rules. Wallet ledger accounts are LIABILITY accounts (credit-normal):
 * a CREDIT increases what the system owes the wallet owner, a DEBIT decreases it.
 */
public final class LedgerPostingRules {
    private LedgerPostingRules() {}

    /** Sender pays amount + fee; receiver gets amount; fee (if any) goes to fee revenue. */
    public static List<LedgerEntry> transfer(UUID txId, UUID senderLedger, UUID receiverLedger,
                                             BigDecimal amount, BigDecimal fee) {
        List<LedgerEntry> entries = new ArrayList<>();
        entries.add(new LedgerEntry(txId, senderLedger, LedgerEntry.Type.DEBIT, amount.add(fee)));
        entries.add(new LedgerEntry(txId, receiverLedger, LedgerEntry.Type.CREDIT, amount));
        if (fee.signum() > 0) {
            entries.add(new LedgerEntry(txId, LedgerAccount.FEE_REVENUE_ID, LedgerEntry.Type.CREDIT, fee));
        }
        assertBalanced(entries);
        return entries;
    }

    /** Money arrives from the simulated bank: bank settlement (asset) up, wallet liability up. */
    public static List<LedgerEntry> deposit(UUID txId, UUID walletLedger, BigDecimal amount) {
        List<LedgerEntry> entries = List.of(
                new LedgerEntry(txId, LedgerAccount.BANK_SETTLEMENT_ID, LedgerEntry.Type.DEBIT, amount),
                new LedgerEntry(txId, walletLedger, LedgerEntry.Type.CREDIT, amount));
        assertBalanced(entries);
        return entries;
    }

    public static void assertBalanced(List<LedgerEntry> entries) {
        BigDecimal debit = BigDecimal.ZERO;
        BigDecimal credit = BigDecimal.ZERO;
        for (LedgerEntry e : entries) {
            if (e.getAmount().signum() <= 0) {
                throw new IllegalStateException("Ledger entry amount must be positive");
            }
            if (e.getEntryType() == LedgerEntry.Type.DEBIT) debit = debit.add(e.getAmount());
            else credit = credit.add(e.getAmount());
        }
        if (debit.compareTo(credit) != 0) {
            throw new IllegalStateException("Unbalanced ledger posting: debit=" + debit + " credit=" + credit);
        }
    }
}
