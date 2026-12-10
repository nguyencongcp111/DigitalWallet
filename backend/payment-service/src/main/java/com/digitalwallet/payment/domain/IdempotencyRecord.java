package com.digitalwallet.payment.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/** One client request identified by (account_id, idempotency_key) and the transaction it created (review A3). */
@Entity
@Table(name = "idempotency_records")
public class IdempotencyRecord {
    public enum Status { IN_PROGRESS, COMPLETED }

    @Id
    private UUID id;
    @Column(name = "account_id", nullable = false)
    private UUID accountId;
    @Column(name = "idempotency_key", nullable = false)
    private String idempotencyKey;
    @Column(name = "request_hash", nullable = false)
    private String requestHash;
    @Column(name = "resource_id")
    private UUID resourceId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.IN_PROGRESS;
    /** Also the claim token of an IN_PROGRESS record (millisecond precision so it survives a DB round trip). */
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    protected IdempotencyRecord() {}

    public IdempotencyRecord(UUID accountId, String idempotencyKey, String requestHash, Instant now, Instant expiresAt) {
        this.id = UUID.randomUUID();
        this.accountId = accountId;
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
        this.createdAt = now.truncatedTo(ChronoUnit.MILLIS);
        this.expiresAt = expiresAt;
    }

    /** Takes over a request whose first attempt died without finishing. */
    public Instant reclaim(Instant now) {
        createdAt = now.truncatedTo(ChronoUnit.MILLIS);
        return createdAt;
    }

    public void complete(UUID resourceId) {
        this.resourceId = resourceId;
        this.status = Status.COMPLETED;
    }

    public boolean isExpired(Instant now) { return !expiresAt.isAfter(now); }
    public UUID getId() { return id; }
    public UUID getAccountId() { return accountId; }
    public String getRequestHash() { return requestHash; }
    public UUID getResourceId() { return resourceId; }
    public Status getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
}
