package com.digitalwallet.wallet.repository;

import com.digitalwallet.wallet.domain.LedgerEntry;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, UUID> {
    List<LedgerEntry> findByTransactionId(UUID transactionId);

    /** Credit-normal balance (LIABILITY: what the system owes the wallet owner). */
    @Query("""
        select coalesce(sum(case when e.entryType = com.digitalwallet.wallet.domain.LedgerEntry.Type.CREDIT
                                 then e.amount else -e.amount end), 0)
        from LedgerEntry e where e.ledgerAccountId = :ledgerAccountId""")
    BigDecimal creditNormalBalance(@Param("ledgerAccountId") UUID ledgerAccountId);

    @Query("select coalesce(sum(e.amount), 0) from LedgerEntry e where e.entryType = :type")
    BigDecimal totalByType(@Param("type") LedgerEntry.Type type);

    @Query(value = """
        select count(*) from wallets w
        where w.balance <> (select coalesce(sum(case when e.entry_type = 'CREDIT' then e.amount else -e.amount end), 0)
                            from ledger_entries e where e.ledger_account_id = w.ledger_account_id)""",
           nativeQuery = true)
    long countWalletsOutOfBalance();

    @Query(value = """
        select count(*) from (
          select transaction_id from ledger_entries group by transaction_id
          having sum(case when entry_type = 'DEBIT' then amount else 0 end)
              <> sum(case when entry_type = 'CREDIT' then amount else 0 end)) t""",
           nativeQuery = true)
    long countUnbalancedTransactions();
}
