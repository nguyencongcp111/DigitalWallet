package com.digitalwallet.payment.service;

import com.digitalwallet.payment.config.PaymentProperties;
import com.digitalwallet.payment.domain.Transaction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Transaction-bound OTP stored in Redis. Only a peppered SHA-256 of (transaction binding + code)
 * is stored, never the code itself, so the OTP is only valid for exactly the transaction data
 * the user confirmed.
 */
@Service
public class OtpService {
    public enum Result { OK, INVALID, EXPIRED, ATTEMPTS_EXCEEDED }
    public record Verification(Result result, int remainingAttempts) {}
    public record Issued(Instant expiresAt) {}

    private static final SecureRandom RANDOM = new SecureRandom();

    private final StringRedisTemplate redis;
    private final PaymentProperties.Otp cfg;
    private final String pepper;
    private final Duration attemptsTtl;

    public OtpService(StringRedisTemplate redis, PaymentProperties props) {
        this.redis = redis;
        this.cfg = props.otp();
        this.pepper = props.otpPepper();
        this.attemptsTtl = Duration.ofMinutes(props.transactionExpiryMinutes() + 5L);
    }

    /** Generates a new code (replacing any previous one) and returns it for delivery. */
    public String generate(Transaction tx) {
        String code = String.format("%06d", RANDOM.nextInt(1_000_000));
        redis.opsForValue().set(key(tx), hash(tx, code), Duration.ofSeconds(cfg.ttlSeconds()));
        return code;
    }

    public Instant expiresAt() {
        return Instant.now().plusSeconds(cfg.ttlSeconds());
    }

    /** Returns true if a resend is allowed now (count + cooldown), consuming one resend. */
    public ResendCheck tryResend(Transaction tx) {
        String cooldown = key(tx) + ":cooldown";
        if (Boolean.FALSE.equals(redis.opsForValue().setIfAbsent(cooldown, "1",
                Duration.ofSeconds(cfg.resendCooldownSeconds())))) {
            return ResendCheck.TOO_SOON;
        }
        Long n = redis.opsForValue().increment(key(tx) + ":resends");
        redis.expire(key(tx) + ":resends", attemptsTtl);
        if (n != null && n > cfg.maxResends()) return ResendCheck.LIMIT_REACHED;
        return ResendCheck.ALLOWED;
    }

    public enum ResendCheck { ALLOWED, TOO_SOON, LIMIT_REACHED }

    /** Starts the resend cooldown right after the first OTP is sent. */
    public void startCooldown(Transaction tx) {
        redis.opsForValue().set(key(tx) + ":cooldown", "1", Duration.ofSeconds(cfg.resendCooldownSeconds()));
    }

    public Verification verify(Transaction tx, String code) {
        String attemptsKey = key(tx) + ":attempts";
        Long attempts = redis.opsForValue().increment(attemptsKey);
        redis.expire(attemptsKey, attemptsTtl);
        int used = attempts == null ? 1 : attempts.intValue();
        if (used > cfg.maxAttempts()) {
            redis.delete(key(tx));
            return new Verification(Result.ATTEMPTS_EXCEEDED, 0);
        }
        String expected = redis.opsForValue().get(key(tx));
        if (expected == null) {
            return new Verification(Result.EXPIRED, cfg.maxAttempts() - used);
        }
        boolean match = MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                hash(tx, code == null ? "" : code.trim()).getBytes(StandardCharsets.UTF_8));
        if (!match) {
            if (used >= cfg.maxAttempts()) {
                redis.delete(key(tx));
                return new Verification(Result.ATTEMPTS_EXCEEDED, 0);
            }
            return new Verification(Result.INVALID, cfg.maxAttempts() - used);
        }
        redis.delete(key(tx)); // single use
        return new Verification(Result.OK, cfg.maxAttempts() - used);
    }

    private String key(Transaction tx) {
        return "pay:otp:" + tx.getId();
    }

    String hash(Transaction tx, String code) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256")
                    .digest((pepper + "|" + tx.otpBinding() + "|" + code).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
