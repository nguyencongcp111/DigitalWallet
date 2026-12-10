package com.digitalwallet.auth.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OtpChallengeTest {
    private OtpChallenge challenge(int maxAttempts, int carried, Instant expiresAt) {
        return new OtpChallenge(UUID.randomUUID(), UUID.randomUUID(), OtpChallenge.Purpose.TRANSFER_CONFIRMATION,
                "a@b.c", 0, "hash", OtpChallenge.ReferenceType.TRANSACTION, UUID.randomUUID().toString(),
                maxAttempts, carried, expiresAt);
    }

    @Test
    void exhaustedAfterMaxAttempts() {
        OtpChallenge c = challenge(3, 0, Instant.now().plusSeconds(60));
        assertThat(c.registerFailedAttempt()).isFalse();
        assertThat(c.registerFailedAttempt()).isFalse();
        assertThat(c.registerFailedAttempt()).isTrue();
        assertThat(c.getStatus()).isEqualTo(OtpChallenge.Status.INVALIDATED);
        assertThat(c.remainingAttempts()).isZero();
    }

    /** Review A1: a resend replaces the code but must not give the user fresh attempts. */
    @Test
    void resendKeepsAttemptCounter() {
        OtpChallenge c = challenge(5, 0, Instant.now().plusSeconds(60));
        c.registerFailedAttempt();
        c.registerFailedAttempt();
        Instant now = Instant.now();
        c.resend("new-hash", now.plusSeconds(300), now);
        assertThat(c.getCodeHash()).isEqualTo("new-hash");
        assertThat(c.getAttemptCount()).isEqualTo(2);
        assertThat(c.getResendCount()).isEqualTo(1);
        assertThat(c.getLastSentAt()).isEqualTo(now);
    }

    @Test
    void expiredChallengeCanBeResentButFinishedOnesCannot() {
        OtpChallenge expired = challenge(5, 0, Instant.now().minusSeconds(1));
        expired.markExpired();
        expired.resend("h", Instant.now().plusSeconds(60), Instant.now());
        assertThat(expired.getStatus()).isEqualTo(OtpChallenge.Status.AVAILABLE);

        OtpChallenge used = challenge(5, 0, Instant.now().plusSeconds(60));
        used.markUsed();
        assertThatThrownBy(() -> used.resend("h", Instant.now(), Instant.now())).isInstanceOf(IllegalStateException.class);
        used.invalidate();
        assertThat(used.getStatus()).isEqualTo(OtpChallenge.Status.USED);
    }

    @Test
    void carriedAttemptsCount() {
        OtpChallenge c = challenge(5, 4, Instant.now().plusSeconds(60));
        assertThat(c.remainingAttempts()).isEqualTo(1);
        assertThat(c.registerFailedAttempt()).isTrue();
    }

    @Test
    void expiry() {
        assertThat(challenge(5, 0, Instant.now().minusSeconds(1)).isExpired(Instant.now())).isTrue();
        assertThat(challenge(5, 0, Instant.now().plusSeconds(60)).isExpired(Instant.now())).isFalse();
    }
}
