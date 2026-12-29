package com.digitalwallet.auth.service;

import com.digitalwallet.auth.domain.Account;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class JwtService {
    private final SecretKey key;
    private final Duration ttl;
    private final String issuer;

    public JwtService(@Value("${app.jwt.secret}") String secret,
                      @Value("${app.jwt.ttl-minutes}") long ttlMinutes,
                      @Value("${app.jwt.issuer}") String issuer) {
        this.key = Keys.hmacShaKeyFor(com.digitalwallet.auth.common.Secrets.require("JWT_SECRET", secret).getBytes(StandardCharsets.UTF_8));
        this.ttl = Duration.ofMinutes(ttlMinutes);
        this.issuer = issuer;
    }

    /** {@code tokenVersion} lets the gateway reject tokens issued before a revocation (audit BH-11). */
    public String issue(Account a, long tokenVersion) {
        Instant now = Instant.now();
        return Jwts.builder()
                .issuer(issuer)
                .id(java.util.UUID.randomUUID().toString())
                .subject(a.getId().toString())
                .claim("tv", tokenVersion)
                .claim("email", a.getEmail())
                .claim("role", a.getRole().name())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(ttl)))
                .signWith(key)
                .compact();
    }

    public long ttlSeconds() { return ttl.toSeconds(); }
}
