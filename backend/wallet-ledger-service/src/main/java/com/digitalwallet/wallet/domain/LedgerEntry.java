package com.digitalwallet.wallet.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "ledger_entries")
public class LedgerEntry {
    public enum Type { DEBIT, CREDIT }

    @Id
    @Column(name = "entry_id")
    private UUID id;
    @Column(name = "transaction_id", nullable = false)
    private UUID transactionId;
    @Column(name = "ledger_account_id", nullable = false)
    private UUID ledgerAccountId;
    @Enumerated(EnumType.STRING)
    @Column(name = "entry_type", nullable = false)
    private Type entryType;
    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected LedgerEntry() {}

    public LedgerEntry(UUID transactionId, UUID ledgerAccountId, Type entryType, BigDecimal amount) {
        this.id = UUID.randomUUID();
        this.transactionId = transactionId;
        this.ledgerAccountId = ledgerAccountId;
        this.entryType = entryType;
        this.amount = amount;
    }

    public UUID getId() { return id; }
    public UUID getTransactionId() { return transactionId; }
    public UUID getLedgerAccountId() { return ledgerAccountId; }
    public Type getEntryType() { return entryType; }
    public BigDecimal getAmount() { return amount; }
    public Instant getCreatedAt() { return createdAt; }
}
