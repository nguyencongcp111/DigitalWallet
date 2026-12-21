package com.digitalwallet.gateway;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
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
import reactor.core.publisher.Mono;

/**
 * Verifies the JWT on every non-public /api request and forwards the caller identity to
 * downstream services as X-Account-Id. Any identity/internal headers sent by the client
 * are stripped first so they cannot be spoofed.
 */
@Component
public class JwtAuthenticationFilter implements GlobalFilter, Ordered {
    private static final Set<String> PUBLIC_POST = Set.of("/api/auth/register", "/api/auth/login");
    private static final Set<String> STRIPPED = Set.of("X-Account-Id", "X-Account-Email", "X-Internal-Token", "X-Client-IP");

    private final JwtParser parser;
    private final ClientIpResolver clientIp;

    public JwtAuthenticationFilter(@Value("${app.jwt.secret}") String secret,
                                   @Value("${app.jwt.issuer}") String issuer, ClientIpResolver clientIp) {
        this.clientIp = clientIp;
        this.parser = Jwts.parser()
                .verifyWith(Keys.hmacShaKeyFor(Secrets.require("JWT_SECRET", secret).getBytes(StandardCharsets.UTF_8)))
                .requireIssuer(issuer)
                .build();
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest req = exchange.getRequest();
        String path = req.getPath().value();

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
            return reject(exchange.getResponse(), "UNAUTHENTICATED", "Vui lòng đăng nhập");
        }
        try {
            Claims claims = parser.parseSignedClaims(auth.substring(7)).getPayload();
            String accountId = UUID.fromString(claims.getSubject()).toString();
            String email = claims.get("email", String.class);
            builder.headers(h -> {
                h.set("X-Account-Id", accountId);
                if (email != null) h.set("X-Account-Email", email);
            });
            return chain.filter(exchange.mutate().request(builder.build()).build());
        } catch (JwtException | IllegalArgumentException e) {
            return reject(exchange.getResponse(), "INVALID_TOKEN", "Phiên đăng nhập không hợp lệ hoặc đã hết hạn");
        }
    }

    private Mono<Void> reject(ServerHttpResponse res, String code, String message) {
        res.setStatusCode(HttpStatus.UNAUTHORIZED);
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
