package com.digitalwallet.auth.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/**
 * A request to prove possession of the account's email for one business object (Update 9/12/2026).
 * One challenge per business object and email version: a resend replaces the code but keeps the attempt counter.
 */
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
    @Column(name = "email_version", nullable = false)
    private int emailVersion;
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
    @Column(name = "resend_count", nullable = false)
    private int resendCount;
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
    @Column(name = "last_sent_at", nullable = false)
    private Instant lastSentAt = createdAt;
    @Column(name = "used_at")
    private Instant usedAt;
    @Column(name = "locked_until")
    private Instant lockedUntil;

    protected OtpChallenge() {}

    public OtpChallenge(UUID id, UUID accountId, Purpose purpose, String recipient, int emailVersion, String codeHash,
                        ReferenceType referenceType, String referenceId, int maxAttempts, int carriedAttempts,
                        Instant expiresAt) {
        this.id = id;
        this.accountId = accountId;
        this.purpose = purpose;
        this.recipient = recipient;
        this.emailVersion = emailVersion;
        this.codeHash = codeHash;
        this.referenceType = referenceType;
        this.referenceId = referenceId;
        this.maxAttempts = maxAttempts;
        this.attemptCount = carriedAttempts;
        this.expiresAt = expiresAt;
    }

    public boolean isExpired(Instant now) { return !expiresAt.isAfter(now); }
    public int remainingAttempts() { return Math.max(0, maxAttempts - attemptCount); }
    public boolean attemptsExhausted() { return attemptCount >= maxAttempts; }
    public boolean isTransactionPurpose() { return purpose != Purpose.EMAIL_VERIFICATION; }

    /** Records a wrong code; returns true when the challenge is now exhausted. */
    public boolean registerFailedAttempt() {
        attemptCount++;
        if (attemptsExhausted()) {
            status = Status.INVALIDATED;
            return true;
        }
        return false;
    }

    /** A1: a resend replaces the code and expiry; the attempt counter is kept. Only AVAILABLE/EXPIRED qualify. */
    public void resend(String newCodeHash, Instant newExpiresAt, Instant now) {
        if (status != Status.AVAILABLE && status != Status.EXPIRED) {
            throw new IllegalStateException("Cannot resend a " + status + " challenge");
        }
        codeHash = newCodeHash;
        expiresAt = newExpiresAt;
        lastSentAt = now;
        resendCount++;
        status = Status.AVAILABLE;
    }

    public void markUsed() { status = Status.USED; usedAt = Instant.now(); }
    public void markExpired() { status = Status.EXPIRED; }
    public void invalidate() { if (status == Status.AVAILABLE || status == Status.EXPIRED) status = Status.INVALIDATED; }
    public void lockUntil(Instant until) { lockedUntil = until; }

    public UUID getId() { return id; }
    public UUID getAccountId() { return accountId; }
    public Purpose getPurpose() { return purpose; }
    public String getRecipient() { return recipient; }
    public int getEmailVersion() { return emailVersion; }
    public String getCodeHash() { return codeHash; }
    public ReferenceType getReferenceType() { return referenceType; }
    public String getReferenceId() { return referenceId; }
    public Status getStatus() { return status; }
    public int getAttemptCount() { return attemptCount; }
    public int getMaxAttempts() { return maxAttempts; }
    public int getResendCount() { return resendCount; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getLastSentAt() { return lastSentAt; }
    public Instant getUsedAt() { return usedAt; }
    public Instant getLockedUntil() { return lockedUntil; }
}
