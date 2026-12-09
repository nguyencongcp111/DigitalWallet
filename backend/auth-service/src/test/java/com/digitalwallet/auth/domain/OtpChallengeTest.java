package com.digitalwallet.auth.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OtpChallengeTest {
    private OtpChallenge challenge(int maxAttempts, Instant expiresAt) {
        return new OtpChallenge(UUID.randomUUID(), UUID.randomUUID(), OtpChallenge.Purpose.TRANSFER_CONFIRMATION,
                "a@b.c", "hash", OtpChallenge.ReferenceType.TRANSACTION, UUID.randomUUID().toString(), maxAttempts, expiresAt);
    }

    @Test
    void exhaustedAfterMaxAttempts() {
        OtpChallenge c = challenge(3, Instant.now().plusSeconds(60));
        assertThat(c.registerFailedAttempt()).isFalse();
        assertThat(c.registerFailedAttempt()).isFalse();
        assertThat(c.registerFailedAttempt()).isTrue();
        assertThat(c.getStatus()).isEqualTo(OtpChallenge.Status.INVALIDATED);
        assertThat(c.remainingAttempts()).isZero();
    }

    @Test
    void usedIsFinal() {
        OtpChallenge c = challenge(5, Instant.now().plusSeconds(60));
        c.markUsed();
        assertThat(c.getStatus()).isEqualTo(OtpChallenge.Status.USED);
        assertThat(c.getUsedAt()).isNotNull();
    }

    @Test
    void expiry() {
        assertThat(challenge(5, Instant.now().minusSeconds(1)).isExpired(Instant.now())).isTrue();
        assertThat(challenge(5, Instant.now().plusSeconds(60)).isExpired(Instant.now())).isFalse();
    }
}
