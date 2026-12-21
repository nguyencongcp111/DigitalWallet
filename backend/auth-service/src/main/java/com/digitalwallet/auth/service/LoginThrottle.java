package com.digitalwallet.auth.service;

import com.digitalwallet.auth.common.ApiException;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Login brute-force protection (audit BH-06). Replaces the hard 15-minute lock keyed by email only, which let anyone
 * lock any account out.
 * <ul>
 *   <li>Failures are counted per (email, client IP): from the 3rd failure that source must wait 1s, 2s, 4s… (capped);
 *       the owner logging in from another IP is not affected.</li>
 *   <li>Per IP: at most {@code maxFailuresPerIp} failures per 15 minutes (password spraying over many emails).</li>
 *   <li>Per email, across all IPs: at most {@code maxFailuresPerEmail} failures per hour — a high ceiling that bounds
 *       distributed guessing without letting a handful of requests lock the owner out.</li>
 * </ul>
 * The client IP comes from the gateway ({@code X-Client-IP}), which strips any client-supplied value.
 */
@Component
public class LoginThrottle {
    static final int FREE_FAILURES = 2;

    private final StringRedisTemplate redis;
    private final long maxBackoffSeconds;
    private final int maxFailuresPerIp;
    private final int maxFailuresPerEmail;

    public LoginThrottle(StringRedisTemplate redis,
                         @Value("${app.login.max-backoff-seconds}") long maxBackoffSeconds,
                         @Value("${app.login.max-failures-per-ip}") int maxFailuresPerIp,
                         @Value("${app.login.max-failures-per-email}") int maxFailuresPerEmail) {
        this.redis = redis;
        this.maxBackoffSeconds = maxBackoffSeconds;
        this.maxFailuresPerIp = maxFailuresPerIp;
        this.maxFailuresPerEmail = maxFailuresPerEmail;
    }

    /** Wait imposed after the n-th consecutive failure from one (email, IP): 0, 0, 1, 2, 4, 8 … seconds, capped. */
    static long backoffSeconds(long failures, long cap) {
        if (failures <= FREE_FAILURES) return 0;
        long exp = failures - FREE_FAILURES - 1;
        return exp >= 30 ? cap : Math.min(1L << exp, cap);
    }

    public void checkAllowed(String email, String ip) {
        Long wait = redis.getExpire(blockKey(email, ip));
        if (wait != null && wait > 0) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "LOGIN_TOO_MANY_ATTEMPTS",
                    "Đăng nhập sai nhiều lần, vui lòng thử lại sau " + wait + " giây");
        }
        if (count(ipKey(ip)) >= maxFailuresPerIp || count(emailKey(email)) >= maxFailuresPerEmail) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "LOGIN_TEMPORARILY_LOCKED",
                    "Có quá nhiều lần đăng nhập sai, vui lòng thử lại sau");
        }
    }

    public void recordFailure(String email, String ip) {
        long n = incr(pairKey(email, ip), Duration.ofMinutes(15));
        incr(ipKey(ip), Duration.ofMinutes(15));
        incr(emailKey(email), Duration.ofHours(1));
        long wait = backoffSeconds(n, maxBackoffSeconds);
        if (wait > 0) redis.opsForValue().set(blockKey(email, ip), "1", Duration.ofSeconds(wait));
    }

    public void recordSuccess(String email, String ip) {
        redis.delete(pairKey(email, ip));
        redis.delete(blockKey(email, ip));
    }

    private long incr(String key, Duration ttl) {
        Long n = redis.opsForValue().increment(key);
        if (n != null && n == 1) redis.expire(key, ttl);
        return n == null ? 1 : n;
    }

    private long count(String key) {
        String v = redis.opsForValue().get(key);
        return v == null ? 0 : Long.parseLong(v);
    }

    private static String pairKey(String email, String ip) { return "auth:login:fail:" + email + "|" + ip; }
    private static String blockKey(String email, String ip) { return "auth:login:block:" + email + "|" + ip; }
    private static String ipKey(String ip) { return "auth:login:fail-ip:" + ip; }
    private static String emailKey(String email) { return "auth:login:fail-email:" + email; }
}
