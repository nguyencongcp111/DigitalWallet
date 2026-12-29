package com.digitalwallet.auth.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.digitalwallet.auth.domain.Account;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class JwtServiceTest {
    private static final String SECRET = "unit-test-secret-".repeat(4);
    private final JwtService jwt = new JwtService(SECRET, 5, "digital-wallet-auth");

    private Object role(Account a) {
        return Jwts.parser().verifyWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8))).build()
                .parseSignedClaims(jwt.issue(a, 0)).getPayload().get("role");
    }

    @Test
    void tokenCarriesTheRole() {
        assertThat(role(Account.admin("admin@example.com", "h"))).isEqualTo("ADMIN");
        assertThat(role(new Account("A", null, "a@example.com", null, "h"))).isEqualTo("USER");
    }
}
