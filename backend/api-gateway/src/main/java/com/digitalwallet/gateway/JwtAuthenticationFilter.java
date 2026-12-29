package com.digitalwallet.gateway;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.util.UriUtils;
import reactor.core.publisher.Mono;

/**
 * Verifies the JWT on every non-public /api request and forwards the caller identity to
 * downstream services as X-Account-Id. Any identity/internal headers sent by the client
 * are stripped first so they cannot be spoofed. /api/admin needs the ADMIN role of the signed token,
 * which is forwarded as X-Account-Role.
 */
@Component
public class JwtAuthenticationFilter implements GlobalFilter, Ordered {
    private static final Set<String> PUBLIC_POST = Set.of("/api/auth/register", "/api/auth/login");
    private static final Set<String> STRIPPED = Set.of("X-Account-Id", "X-Account-Email", "X-Internal-Token", "X-Client-IP",
            "X-Token-Id", "X-Token-Exp", "X-Account-Role");

    private final JwtParser parser;
    private final ClientIpResolver clientIp;
    private final RevocationStore revocation;

    public JwtAuthenticationFilter(@Value("${app.jwt.secret}") String secret,
                                   @Value("${app.jwt.issuer}") String issuer, ClientIpResolver clientIp,
                                   RevocationStore revocation) {
        this.clientIp = clientIp;
        this.revocation = revocation;
        this.parser = Jwts.parser()
                .verifyWith(Keys.hmacShaKeyFor(Secrets.require("JWT_SECRET", secret).getBytes(StandardCharsets.UTF_8)))
                .requireIssuer(issuer)
                .build();
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest req = exchange.getRequest();
        String path = req.getPath().value();

        // Audit BH-10: never forward traversal / path-parameter tricks to the services.
        if (suspiciousPath(req.getURI().getRawPath())) {
            return reject(exchange.getResponse(), HttpStatus.BAD_REQUEST, "INVALID_PATH", "Đường dẫn không hợp lệ");
        }

        String ip = clientIp.resolve(req);   // audit BH-06: trusted client IP for login rate limiting
        ServerHttpRequest.Builder builder = req.mutate().headers(h -> {
            STRIPPED.forEach(h::remove);
            h.set("X-Client-IP", ip);
        });

        boolean isPublic = req.getMethod() == HttpMethod.OPTIONS
                || (req.getMethod() == HttpMethod.POST && PUBLIC_POST.contains(path));
        if (isPublic) {
            return chain.filter(exchange.mutate().request(builder.build()).build());
        }

        String auth = req.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (auth == null || !auth.startsWith("Bearer ")) {
            return reject(exchange.getResponse(), HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Vui lòng đăng nhập");
        }
        Claims claims;
        String accountId;
        try {
            claims = parser.parseSignedClaims(auth.substring(7)).getPayload();
            accountId = UUID.fromString(claims.getSubject()).toString();
        } catch (JwtException | IllegalArgumentException e) {
            return reject(exchange.getResponse(), HttpStatus.UNAUTHORIZED, "INVALID_TOKEN",
                    "Phiên đăng nhập không hợp lệ hoặc đã hết hạn");
        }
        String jti = claims.getId();
        Number tvClaim = claims.get("tv", Number.class);
        long tokenVersion = tvClaim == null ? 0 : tvClaim.longValue();
        String role = "ADMIN".equals(claims.get("role")) ? "ADMIN" : "USER";   // missing claim: ordinary user
        long exp = claims.getExpiration() == null ? 0 : claims.getExpiration().getTime() / 1000;

        // Audit BH-11: reject tokens revoked by logout, password change or email change (state kept by Auth in Redis).
        return revocation.isRevoked(accountId, jti, tokenVersion)
                .flatMap(revoked -> {
                    if (revoked) {
                        return reject(exchange.getResponse(), HttpStatus.UNAUTHORIZED, "TOKEN_REVOKED",
                                "Phiên đăng nhập đã kết thúc, vui lòng đăng nhập lại");
                    }
                    if (!"ADMIN".equals(role) && targetsAdmin(req.getURI().getRawPath())) {
                        return reject(exchange.getResponse(), HttpStatus.FORBIDDEN, "FORBIDDEN",
                                "Bạn không có quyền truy cập");
                    }
                    builder.headers(h -> {
                        h.set("X-Account-Id", accountId);
                        h.set("X-Account-Role", role);
                        if (jti != null) h.set("X-Token-Id", jti);
                        h.set("X-Token-Exp", Long.toString(exp));
                    });
                    return chain.filter(exchange.mutate().request(builder.build()).build());
                })
                .onErrorResume(RevocationStore.Unavailable.class, e -> reject(exchange.getResponse(),
                        HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE", "Hệ thống đang bận, vui lòng thử lại sau"));
    }

    /** Raw (still encoded) path containing "..", ";", backslashes or encoded dots / slashes. */
    static boolean suspiciousPath(String rawPath) {
        if (rawPath == null) return false;
        String p = rawPath.toLowerCase(Locale.ROOT);
        return p.contains("..") || p.contains(";") || p.contains("\\") || p.contains("%2e") || p.contains("%2f")
                || p.contains("%5c") || p.contains("%3b") || p.contains("%25");
    }

    /** Decided on the decoded path, because routes and handlers match on it ("/api/%61dmin"). */
    static boolean targetsAdmin(String rawPath) {
        String p = UriUtils.decode(rawPath, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT).replaceAll("/{2,}", "/");
        return p.equals("/api/admin") || p.startsWith("/api/admin/");
    }

    private Mono<Void> reject(ServerHttpResponse res, HttpStatus status, String code, String message) {
        res.setStatusCode(status);
        res.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        byte[] body = ("{\"code\":\"" + code + "\",\"message\":\"" + message + "\"}").getBytes(StandardCharsets.UTF_8);
        DataBuffer buf = res.bufferFactory().wrap(body);
        return res.writeWith(Mono.just(buf));
    }

    @Override
    public int getOrder() {
        return -100;
    }
}
