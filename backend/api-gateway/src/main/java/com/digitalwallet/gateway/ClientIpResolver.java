package com.digitalwallet.gateway;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;

/**
 * Resolves the real client IP for rate limiting (audit BH-06).
 *
 * <p>Only the web container (nginx, a trusted reverse proxy) may tell us the client address, through
 * {@code X-Real-IP}; for every other caller the TCP peer address is used, so a client cannot spoof its IP
 * with a header to dodge per-IP limits.
 */
@Component
public class ClientIpResolver {
    private static final Pattern IP = Pattern.compile("^[0-9a-fA-F:.]{2,45}$");
    private static final long REFRESH_MS = 60_000;

    private final List<String> trustedProxyHosts;
    private final AtomicReference<Set<String>> trustedIps = new AtomicReference<>(Set.of());
    private volatile long resolvedAt;

    public ClientIpResolver(@Value("${app.client-ip.trusted-proxy-hosts:web}") List<String> trustedProxyHosts) {
        this.trustedProxyHosts = trustedProxyHosts;
    }

    public String resolve(ServerHttpRequest request) {
        InetSocketAddress remote = request.getRemoteAddress();
        String peer = remote == null || remote.getAddress() == null ? "unknown" : remote.getAddress().getHostAddress();
        if (trusted().contains(peer)) {
            String real = request.getHeaders().getFirst("X-Real-IP");
            if (real != null && IP.matcher(real.trim()).matches()) return real.trim();
        }
        return peer;
    }

    private Set<String> trusted() {
        long now = System.currentTimeMillis();
        if (now - resolvedAt > REFRESH_MS) {
            java.util.HashSet<String> ips = new java.util.HashSet<>();
            for (String host : trustedProxyHosts) {
                try {
                    for (InetAddress a : InetAddress.getAllByName(host.trim())) ips.add(a.getHostAddress());
                } catch (UnknownHostException ignored) {
                    // proxy not running (e.g. gateway started alone): trust nobody
                }
            }
            trustedIps.set(Set.copyOf(ips));
            resolvedAt = now;
        }
        return trustedIps.get();
    }
}
