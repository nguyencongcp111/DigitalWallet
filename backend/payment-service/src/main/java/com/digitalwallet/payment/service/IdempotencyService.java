package com.digitalwallet.payment.service;

import com.digitalwallet.payment.common.ApiException;
import com.digitalwallet.payment.domain.IdempotencyRecord;
import com.digitalwallet.payment.domain.IdempotencyRecordRepository;
import com.digitalwallet.payment.domain.Transaction;
import com.digitalwallet.payment.domain.TransactionRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Client -> Payment idempotency (review A3).
 * <ol>
 *   <li>{@link #claim}: insert an IN_PROGRESS record for (account, key) in its own short DB transaction.
 *       A replay gets the transaction already created; the same key with a different request gets 409.</li>
 *   <li>{@link #complete}: insert the transaction and mark the record COMPLETED atomically.</li>
 *   <li>{@link #release}: on a validation error the record is removed, so the client may retry with the same key.</li>
 * </ol>
 * An IN_PROGRESS record older than {@link #STALE_AFTER} (the process died mid-request) can be taken over.
 * The key is not an authorization: every lookup is scoped to the authenticated account.
 */
@Service
public class IdempotencyService {
    /** Either a request to process now (recordId + claimedAt), or the transaction already created for it. */
    public record Claim(UUID recordId, Instant claimedAt, UUID existingTransactionId) {
        public boolean isReplay() { return existingTransactionId != null; }
    }

    static final Duration STALE_AFTER = Duration.ofSeconds(60);
    static final Duration RETENTION = Duration.ofHours(24);

    private final IdempotencyRecordRepository records;
    private final TransactionRepository txs;
    private final TransactionTemplate tt;

    public IdempotencyService(IdempotencyRecordRepository records, TransactionRepository txs, PlatformTransactionManager tm) {
        this.records = records;
        this.txs = txs;
        this.tt = new TransactionTemplate(tm);
    }

    public Claim claim(UUID accountId, String key, String requestHash) {
        for (int attempt = 0; ; attempt++) {
            try {
                return tt.execute(s -> claimOnce(accountId, key, requestHash));
            } catch (DataIntegrityViolationException e) {
                // A concurrent request inserted the same (account, key) first: look at its record.
                if (attempt >= 1) throw inProgress();
            }
        }
    }

    private Claim claimOnce(UUID accountId, String key, String requestHash) {
        Instant now = Instant.now();
        IdempotencyRecord r = records.lockByAccountAndKey(accountId, key).orElse(null);
        if (r != null && r.isExpired(now)) {
            records.delete(r);
            records.flush();
            r = null;
        }
        if (r != null) {
            if (!r.getRequestHash().equals(requestHash)) {
                throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_REUSED",
                        "Idempotency-Key đã được dùng cho một yêu cầu khác");
            }
            if (r.getStatus() == IdempotencyRecord.Status.COMPLETED) return new Claim(r.getId(), null, r.getResourceId());
            if (r.getCreatedAt().isAfter(now.minus(STALE_AFTER))) throw inProgress();
            return new Claim(r.getId(), r.reclaim(now), null);
        }
        IdempotencyRecord created = records.saveAndFlush(
                new IdempotencyRecord(accountId, key, requestHash, now, now.plus(RETENTION)));
        return new Claim(created.getId(), created.getCreatedAt(), null);
    }

    /** Inserts the transaction and completes the record in one DB transaction. */
    public Transaction complete(Claim claim, Transaction tx) {
        return complete(claim, tx, () -> { });
    }

    /**
     * Same as {@link #complete(Claim, Transaction)}, running {@code guard} first inside the same DB transaction
     * (e.g. a locked business-limit check that must be atomic with the insert). A guard exception rolls back.
     */
    public Transaction complete(Claim claim, Transaction tx, Runnable guard) {
        return tt.execute(s -> {
            IdempotencyRecord r = records.lockById(claim.recordId()).orElseThrow(IdempotencyService::inProgress);
            if (r.getStatus() != IdempotencyRecord.Status.IN_PROGRESS || !r.getCreatedAt().equals(claim.claimedAt())) {
                throw inProgress();   // another attempt took the request over
            }
            guard.run();
            Transaction saved = txs.saveAndFlush(tx);
            r.complete(saved.getId());
            return saved;
        });
    }

    public void release(Claim claim) {
        tt.executeWithoutResult(s -> records.lockById(claim.recordId())
                .filter(r -> r.getStatus() == IdempotencyRecord.Status.IN_PROGRESS
                        && r.getCreatedAt().equals(claim.claimedAt()))
                .ifPresent(records::delete));
    }

    @Scheduled(fixedDelay = 3_600_000, initialDelay = 60_000)
    public void purgeExpired() {
        tt.executeWithoutResult(s -> records.deleteExpired(Instant.now()));
    }

    private static ApiException inProgress() {
        return new ApiException(HttpStatus.CONFLICT, "REQUEST_IN_PROGRESS", "Yêu cầu đang được xử lý, vui lòng thử lại sau giây lát");
    }

    /** SHA-256 of the normalized request; amounts are compared by value (2000000 == 2000000.00). */
    public static String requestHash(String... parts) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(String.join("\u001f", parts).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
