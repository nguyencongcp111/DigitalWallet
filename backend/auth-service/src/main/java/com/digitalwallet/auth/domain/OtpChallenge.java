package com.digitalwallet.auth.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/** A request to prove possession of the account's email for one business object (Update 9/12/2026). */
@Entity
@Table(name = "otp_challenges")
public class OtpChallenge {
    public enum Purpose { TRANSFER_CONFIRMATION, DEPOSIT_CONFIRMATION, EMAIL_VERIFICATION }
    public enum ReferenceType { TRANSACTION, ACCOUNT }
    public enum Status { AVAILABLE, USED, EXPIRED, INVALIDATED }

    @Id
    @Column(name = "otp_id")
    private UUID id;
    @Column(name = "account_id", nullable = false)
    private UUID accountId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Purpose purpose;
    @Column(nullable = false)
    private String recipient;
    @Column(name = "code_hash", nullable = false)
    private String codeHash;
    @Enumerated(EnumType.STRING)
    @Column(name = "reference_type", nullable = false)
    private ReferenceType referenceType;
    @Column(name = "reference_id", nullable = false)
    private String referenceId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.AVAILABLE;
    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;
    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts;
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
    @Column(name = "used_at")
    private Instant usedAt;

    protected OtpChallenge() {}

    public OtpChallenge(UUID id, UUID accountId, Purpose purpose, String recipient, String codeHash,
                        ReferenceType referenceType, String referenceId, int maxAttempts, Instant expiresAt) {
        this.id = id;
        this.accountId = accountId;
        this.purpose = purpose;
        this.recipient = recipient;
        this.codeHash = codeHash;
        this.referenceType = referenceType;
        this.referenceId = referenceId;
        this.maxAttempts = maxAttempts;
        this.expiresAt = expiresAt;
    }

    public boolean isExpired(Instant now) { return !expiresAt.isAfter(now); }
    public int remainingAttempts() { return Math.max(0, maxAttempts - attemptCount); }

    /** Records a wrong code; returns true when the challenge is now exhausted. */
    public boolean registerFailedAttempt() {
        attemptCount++;
        if (attemptCount >= maxAttempts) {
            status = Status.INVALIDATED;
            return true;
        }
        return false;
    }

    public void markUsed() { status = Status.USED; usedAt = Instant.now(); }
    public void markExpired() { status = Status.EXPIRED; }
    public void invalidate() { status = Status.INVALIDATED; }

    public UUID getId() { return id; }
    public UUID getAccountId() { return accountId; }
    public Purpose getPurpose() { return purpose; }
    public String getRecipient() { return recipient; }
    public String getCodeHash() { return codeHash; }
    public ReferenceType getReferenceType() { return referenceType; }
    public String getReferenceId() { return referenceId; }
    public Status getStatus() { return status; }
    public int getAttemptCount() { return attemptCount; }
    public int getMaxAttempts() { return maxAttempts; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUsedAt() { return usedAt; }
}
