package com.digitalwallet.wallet.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "ledger_accounts")
public class LedgerAccount {
    public enum Type { ASSET, LIABILITY, REVENUE, EXPENSE, EQUITY }

    public static final UUID BANK_SETTLEMENT_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    public static final UUID FEE_REVENUE_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");

    @Id
    @Column(name = "ledger_account_id")
    private UUID id;
    @Column(name = "account_code", nullable = false, unique = true)
    private String accountCode;
    @Column(name = "account_name", nullable = false)
    private String accountName;
    @Enumerated(EnumType.STRING)
    @Column(name = "account_type", nullable = false)
    private Type accountType;
    @Column(nullable = false)
    private String status = "ACTIVE";
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected LedgerAccount() {}

    public LedgerAccount(UUID id, String code, String name, Type type) {
        this.id = id;
        this.accountCode = code;
        this.accountName = name;
        this.accountType = type;
    }

    public UUID getId() { return id; }
    public String getAccountCode() { return accountCode; }
    public String getAccountName() { return accountName; }
    public Type getAccountType() { return accountType; }
    public String getStatus() { return status; }
}
