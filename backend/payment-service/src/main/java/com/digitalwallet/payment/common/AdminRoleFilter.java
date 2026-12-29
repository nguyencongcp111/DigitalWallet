package com.digitalwallet.payment.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

/**
 * Second barrier behind the gateway: /api/admin/** needs {@code X-Account-Role: ADMIN}, which only the gateway sets.
 * Decided on the normalised path, like the InternalTokenFilter of the other services.
 */
@Component
public class AdminRoleFilter extends OncePerRequestFilter {
    private static final UrlPathHelper PATHS = new UrlPathHelper();   // urlDecode=true, removeSemicolonContent=true

    private static boolean isAdmin(String path) {
        if (path == null) return false;
        String p = StringUtils.cleanPath(path.replace('\\', '/').replaceAll("/{2,}", "/")).toLowerCase(Locale.ROOT);
        return p.equals("/api/admin") || p.startsWith("/api/admin/") || p.startsWith("/api/admin;");
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !isAdmin(PATHS.getPathWithinApplication(request)) && !isAdmin(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        if (!"ADMIN".equals(req.getHeader("X-Account-Role"))) {
            res.setStatus(403);
            res.setContentType("application/json");
            res.setCharacterEncoding(StandardCharsets.UTF_8.name());
            res.getWriter().write("{\"code\":\"FORBIDDEN\",\"message\":\"Bạn không có quyền truy cập\"}");
            return;
        }
        chain.doFilter(req, res);
    }
}
