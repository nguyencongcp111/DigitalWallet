package com.digitalwallet.payment.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "linked_bank_accounts")
public class LinkedBankAccount {
    public enum Status { ACTIVE, UNLINKED }

    @Id
    @Column(name = "linked_bank_account_id")
    private UUID id;
    @Column(name = "account_id", nullable = false)
    private UUID accountId;
    @Column(name = "bank_code", nullable = false)
    private String bankCode;
    @Column(name = "bank_name", nullable = false)
    private String bankName;
    @Column(name = "account_number", nullable = false)
    private String accountNumber;
    @Column(name = "account_holder_name", nullable = false)
    private String accountHolderName;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.ACTIVE;
    @Column(name = "is_default", nullable = false)
    private boolean isDefault;
    @Column(name = "link_reference")
    private String linkReference;
    @Column(name = "linked_at", nullable = false)
    private Instant linkedAt = Instant.now();
    @Column(name = "unlinked_at")
    private Instant unlinkedAt;

    protected LinkedBankAccount() {}

    public LinkedBankAccount(UUID accountId, String bankCode, String bankName, String accountNumber,
                             String holderName, boolean isDefault, String linkReference) {
        this.id = UUID.randomUUID();
        this.accountId = accountId;
        this.bankCode = bankCode;
        this.bankName = bankName;
        this.accountNumber = accountNumber;
        this.accountHolderName = holderName;
        this.isDefault = isDefault;
        this.linkReference = linkReference;
    }

    public void unlink() {
        this.status = Status.UNLINKED;
        this.isDefault = false;
        this.unlinkedAt = Instant.now();
    }

    public void setDefault(boolean value) { this.isDefault = value; }

    public String maskedNumber() {
        String n = accountNumber;
        return n.length() <= 4 ? n : "*".repeat(n.length() - 4) + n.substring(n.length() - 4);
    }

    public boolean isActive() { return status == Status.ACTIVE; }
    public UUID getId() { return id; }
    public UUID getAccountId() { return accountId; }
    public String getBankCode() { return bankCode; }
    public String getBankName() { return bankName; }
    public String getAccountNumber() { return accountNumber; }
    public String getAccountHolderName() { return accountHolderName; }
    public Status getStatus() { return status; }
    public boolean isDefault() { return isDefault; }
    public Instant getLinkedAt() { return linkedAt; }
}
