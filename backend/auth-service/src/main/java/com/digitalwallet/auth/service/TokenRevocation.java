package com.digitalwallet.auth.service;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * JWT revocation shared with the API Gateway through Redis (audit BH-11).
 * <ul>
 *   <li>{@code auth:token-version:{accountId}} — bumped on password change, email change and "log out everywhere";
 *       tokens carry the version they were issued with ({@code tv}) and older ones are rejected by the gateway.</li>
 *   <li>{@code auth:revoked-jti:{jti}} — a single token revoked by logout, kept until the token would expire.</li>
 * </ul>
 */
@Component
public class TokenRevocation {
    public static final String VERSION_KEY = "auth:token-version:";
    public static final String REVOKED_KEY = "auth:revoked-jti:";

    private final StringRedisTemplate redis;

    public TokenRevocation(StringRedisTemplate redis) { this.redis = redis; }

    public long currentVersion(UUID accountId) {
        String v = redis.opsForValue().get(VERSION_KEY + accountId);
        return v == null ? 0 : Long.parseLong(v);
    }

    /** Invalidates every token issued so far for the account. Returns the new version. */
    public long revokeAll(UUID accountId) {
        Long v = redis.opsForValue().increment(VERSION_KEY + accountId);
        return v == null ? 0 : v;
    }

    /** Revokes one token (logout of this session) until its expiry. */
    public void revoke(String jti, Instant expiresAt) {
        if (jti == null || jti.isBlank()) return;
        Duration ttl = Duration.between(Instant.now(), expiresAt == null ? Instant.now() : expiresAt);
        if (ttl.isNegative() || ttl.isZero()) return;
        redis.opsForValue().set(REVOKED_KEY + jti, "1", ttl.plusSeconds(5));
    }
}
