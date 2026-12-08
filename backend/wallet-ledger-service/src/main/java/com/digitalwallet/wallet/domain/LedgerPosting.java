package com.digitalwallet.wallet.domain;

import jakarta.persistence.*;
import org.springframework.data.domain.Persistable;
import java.time.Instant;
import java.util.UUID;

/** Marks a Payment transaction as applied to the ledger (idempotency guard). */
@Entity
@Table(name = "ledger_postings")
public class LedgerPosting implements Persistable<UUID> {
    public enum Type { TRANSFER, DEPOSIT }

    @Id
    @Column(name = "transaction_id")
    private UUID transactionId;
    @Enumerated(EnumType.STRING)
    @Column(name = "posting_type", nullable = false)
    private Type postingType;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected LedgerPosting() {}

    public LedgerPosting(UUID transactionId, Type type) {
        this.transactionId = transactionId;
        this.postingType = type;
    }

    /** Always INSERT (never merge): a duplicate transaction id must fail on the primary key. */
    @Override
    public UUID getId() { return transactionId; }

    @Override
    public boolean isNew() { return true; }

    public UUID getTransactionId() { return transactionId; }
    public Type getPostingType() { return postingType; }
    public Instant getCreatedAt() { return createdAt; }
}
