package com.digitalwallet.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Audit BH-13: bounded automatic retries with exponential backoff, then NEEDS_REVIEW. */
class TransactionRetryTest {
    private Transaction processing() {
        Transaction t = Transaction.transfer(UUID.randomUUID(), UUID.randomUUID(), "1111111111", "A", UUID.randomUUID(),
                "2222222222", "B", new BigDecimal("1000"), BigDecimal.ZERO, null, "key-12345678");
        t.moveTo(TransactionStatus.PROCESSING);
        return t;
    }

    @Test
    void backoffDoublesAndIsCapped() {
        Transaction t = processing();
        Instant now = Instant.parse("2026-12-21T00:00:00Z");
        Duration base = Duration.ofSeconds(15), cap = Duration.ofMinutes(30);
        long[] expected = {15, 30, 60, 120, 240, 480, 960, 1800, 1800};
        for (long secs : expected) {
            assertThat(t.registerRetry(10, base, cap, now)).isTrue();
            assertThat(Duration.between(now, t.getNextAttemptAt()).toSeconds()).isEqualTo(secs);
            assertThat(t.isDueForRetry(now)).isFalse();
            assertThat(t.isDueForRetry(now.plusSeconds(secs))).isTrue();
        }
        assertThat(t.getStatus()).isEqualTo(TransactionStatus.PROCESSING);
    }

    @Test
    void movesToNeedsReviewWhenAttemptsAreExhausted() {
        Transaction t = processing();
        Instant now = Instant.now();
        for (int i = 1; i < 3; i++) assertThat(t.registerRetry(3, Duration.ofSeconds(1), Duration.ofSeconds(5), now)).isTrue();
        assertThat(t.registerRetry(3, Duration.ofSeconds(1), Duration.ofSeconds(5), now)).isFalse();
        assertThat(t.getStatus()).isEqualTo(TransactionStatus.NEEDS_REVIEW);
        assertThat(t.getStatus().isFinal()).isFalse();
        assertThat(t.getFailureCode()).isEqualTo("RETRIES_EXHAUSTED");
        assertThat(t.getProcessingAttempts()).isEqualTo(3);
    }

    /** Admin console: one more attempt, then the reconciler hands it back. */
    @Test
    void retryOnceGivesOneAttempt() {
        Transaction t = processing();
        Instant now = Instant.now();
        Duration d = Duration.ofSeconds(1);
        for (int i = 0; i < 3; i++) t.registerRetry(3, d, d, now);
        assertThat(t.getStatus()).isEqualTo(TransactionStatus.NEEDS_REVIEW);
        assertThat(t.retryOnce(3)).isTrue();
        assertThat(t.getStatus()).isEqualTo(TransactionStatus.PROCESSING);
        assertThat(t.getProcessingAttempts()).isEqualTo(2);
        assertThat(t.getFailureCode()).isNull();
        assertThat(t.getFailureReason()).isNull();
        assertThat(t.registerRetry(3, d, d, now)).isFalse();
        assertThat(t.getStatus()).isEqualTo(TransactionStatus.NEEDS_REVIEW);
    }

    @Test
    void retryOnceOnlyFromNeedsReview() {
        for (TransactionStatus s : TransactionStatus.values()) {
            if (s == TransactionStatus.NEEDS_REVIEW) continue;
            Transaction t = processing();
            t.moveTo(s);
            assertThat(t.retryOnce(3)).isFalse();
            assertThat(t.getStatus()).isEqualTo(s);
        }
    }
}
