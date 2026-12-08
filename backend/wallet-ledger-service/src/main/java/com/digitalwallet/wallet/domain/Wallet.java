package com.digitalwallet.wallet.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "wallets")
public class Wallet {
    public enum Status { ACTIVE, LOCKED, CLOSED }

    @Id
    @Column(name = "wallet_id")
    private UUID id;
    @Column(name = "account_id", nullable = false, unique = true)
    private UUID accountId;
    @Column(name = "ledger_account_id", nullable = false, unique = true)
    private UUID ledgerAccountId;
    @Column(name = "wallet_number", nullable = false, unique = true)
    private String walletNumber;
    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal balance = BigDecimal.ZERO.setScale(2);
    @Enumerated(EnumType.STRING)
    @Column(name = "wallet_status", nullable = false)
    private Status status = Status.ACTIVE;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected Wallet() {}

    public Wallet(UUID id, UUID accountId, UUID ledgerAccountId, String walletNumber) {
        this.id = id;
        this.accountId = accountId;
        this.ledgerAccountId = ledgerAccountId;
        this.walletNumber = walletNumber;
    }

    public void debit(BigDecimal amount) {
        this.balance = this.balance.subtract(amount);
        this.updatedAt = Instant.now();
    }

    public void credit(BigDecimal amount) {
        this.balance = this.balance.add(amount);
        this.updatedAt = Instant.now();
    }

    public boolean isActive() { return status == Status.ACTIVE; }
    public UUID getId() { return id; }
    public UUID getAccountId() { return accountId; }
    public UUID getLedgerAccountId() { return ledgerAccountId; }
    public String getWalletNumber() { return walletNumber; }
    public BigDecimal getBalance() { return balance; }
    public Status getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
