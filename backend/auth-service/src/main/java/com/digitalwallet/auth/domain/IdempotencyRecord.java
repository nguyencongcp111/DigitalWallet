package com.digitalwallet.auth.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/** Remembers the answer to an OTP issue request so a retry with the same key never sends a second email (A3). */
@Entity
@Table(name = "idempotency_records")
public class IdempotencyRecord {
    public enum Status { IN_PROGRESS, COMPLETED }

    @Id
    private UUID id;
    @Column(name = "caller_service", nullable = false)
    private String callerService;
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
    @Column(name = "response_body")
    private String responseBody;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    protected IdempotencyRecord() {}

    public IdempotencyRecord(String callerService, UUID accountId, String idempotencyKey, String requestHash,
                             Instant expiresAt) {
        this.id = UUID.randomUUID();
        this.callerService = callerService;
        this.accountId = accountId;
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
        this.expiresAt = expiresAt;
    }

    public void complete(UUID resourceId, String responseBody) {
        this.resourceId = resourceId;
        this.responseBody = responseBody;
        this.status = Status.COMPLETED;
    }

    public boolean isExpired(Instant now) { return !expiresAt.isAfter(now); }
    public UUID getId() { return id; }
    public String getRequestHash() { return requestHash; }
    public UUID getResourceId() { return resourceId; }
    public Status getStatus() { return status; }
    public String getResponseBody() { return responseBody; }
}
