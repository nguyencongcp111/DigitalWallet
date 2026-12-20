package com.digitalwallet.wallet.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

/**
 * Only other services holding the shared internal token may call /internal/**.
 *
 * <p>The decision is made on the path Spring MVC actually matches handlers on (URL-decoded, ";params" removed),
 * further normalised (duplicate slashes, "." / "..", case) — never on the raw request URI. A raw-URI prefix check
 * was bypassable with "/internal;x=1/..." or "/%69nternal/..." (audit finding BH-02).
 */
@Component
public class InternalTokenFilter extends OncePerRequestFilter {
    private static final UrlPathHelper PATHS = new UrlPathHelper();   // urlDecode=true, removeSemicolonContent=true

    private final byte[] token;

    public InternalTokenFilter(@Value("${app.internal-token}") String token) {
        this.token = Secrets.require("INTERNAL_TOKEN", token).getBytes(StandardCharsets.UTF_8);
    }

    /** True when the request could reach an /internal handler, whatever the URI encoding. */
    static boolean targetsInternal(HttpServletRequest request) {
        return normalise(PATHS.getPathWithinApplication(request)).startsWith("/internal")
                || normalise(request.getRequestURI()).startsWith("/internal");
    }

    private static String normalise(String path) {
        if (path == null) return "";
        String p = path.replace('\\', '/').replaceAll("/{2,}", "/");
        p = StringUtils.cleanPath(p);
        return p.toLowerCase(Locale.ROOT);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !targetsInternal(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String given = req.getHeader("X-Internal-Token");
        if (given == null || !MessageDigest.isEqual(token, given.getBytes(StandardCharsets.UTF_8))) {
            res.setStatus(403);
            res.setContentType("application/json");
            res.getWriter().write("{\"code\":\"FORBIDDEN\",\"message\":\"Internal endpoint\"}");
            return;
        }
        chain.doFilter(req, res);
    }
}
