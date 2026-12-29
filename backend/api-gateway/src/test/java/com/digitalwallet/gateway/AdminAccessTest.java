package com.digitalwallet.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/** /api/admin/** needs the ADMIN role from the signed token, never from a client header. */
class AdminAccessTest {
    private static final String SECRET = "unit-test-secret-".repeat(4);
    private static final String ISSUER = "digital-wallet-auth";

    private final RevocationStore revocation = mock(RevocationStore.class);
    private final JwtAuthenticationFilter filter =
            new JwtAuthenticationFilter(SECRET, ISSUER, new ClientIpResolver(List.of()), revocation);
    private final AtomicReference<ServerWebExchange> forwarded = new AtomicReference<>();

    @BeforeEach
    void notRevoked() {
        when(revocation.isRevoked(any(), any(), anyLong())).thenReturn(Mono.just(false));
    }

    private static String token(String role) {
        var b = Jwts.builder().issuer(ISSUER).subject(UUID.randomUUID().toString()).id("j")
                .expiration(new Date(System.currentTimeMillis() + 60_000));
        if (role != null) b.claim("role", role);
        return b.signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8))).compact();
    }

    /** HTTP status of the rejection, or 0 when the request was forwarded. */
    private int status(String rawPath, String token, String... roleHeaders) {
        var req = MockServerHttpRequest.method(HttpMethod.GET, URI.create("http://gateway" + rawPath));
        if (token != null) req.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        for (String h : roleHeaders) req.header("X-Account-Role", h);
        MockServerWebExchange ex = MockServerWebExchange.from(req);
        forwarded.set(null);
        filter.filter(ex, e -> { forwarded.set(e); return Mono.empty(); }).block();
        return forwarded.get() != null ? 0 : ex.getResponse().getStatusCode().value();
    }

    private List<String> forwardedRole() {
        return forwarded.get().getRequest().getHeaders().get("X-Account-Role");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/admin/cases", "/api/admin", "/api/%61dmin/cases", "/api/ADMIN/cases", "/api//admin/cases"})
    void ordinaryTokensAreRefused(String path) {
        assertThat(status(path, token("USER"))).isEqualTo(403);
        assertThat(status(path, token(null))).isEqualTo(403);
        assertThat(status(path, token("admin"))).isEqualTo(403);
        assertThat(status(path, token("USER"), "ADMIN")).isEqualTo(403);
    }

    @Test
    void missingTokenIsUnauthenticated() {
        assertThat(status("/api/admin/cases", null, "ADMIN")).isEqualTo(401);
    }

    @Test
    void administratorIsForwardedWithTheRoleFromTheToken() {
        assertThat(status("/api/admin/cases", token("ADMIN"), "x", "USER")).isZero();
        assertThat(forwardedRole()).containsExactly("ADMIN");
    }

    @Test
    void clientRoleHeaderIsReplaced() {
        assertThat(status("/api/wallets/me", token("USER"), "ADMIN")).isZero();
        assertThat(forwardedRole()).containsExactly("USER");
        assertThat(status("/api/administrators", token("USER"))).isZero();
    }
}
