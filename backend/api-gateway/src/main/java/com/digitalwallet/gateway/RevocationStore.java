package com.digitalwallet.gateway;

import java.time.Duration;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Token revocation state written by Auth Service (audit BH-11):
 * {@code auth:token-version:{accountId}} and {@code auth:revoked-jti:{jti}}. Fails closed: if Redis cannot be read
 * the request is refused (503) rather than accepting a token that may have been revoked.
 */
@Component
public class RevocationStore {
    public static final class Unavailable extends RuntimeException {
        Unavailable(Throwable cause) { super(cause); }
    }

    private final ReactiveStringRedisTemplate redis;

    public RevocationStore(ReactiveStringRedisTemplate redis) { this.redis = redis; }

    public Mono<Boolean> isRevoked(String accountId, String jti, long tokenVersion) {
        Mono<Boolean> jtiRevoked = jti == null ? Mono.just(false) : redis.hasKey("auth:revoked-jti:" + jti);
        Mono<Long> current = redis.opsForValue().get("auth:token-version:" + accountId)
                .map(Long::parseLong).defaultIfEmpty(0L);
        return Mono.zip(jtiRevoked, current)
                .map(t -> t.getT1() || tokenVersion < t.getT2())
                .timeout(Duration.ofSeconds(2))
                .onErrorMap(e -> !(e instanceof Unavailable), Unavailable::new);
    }
}
