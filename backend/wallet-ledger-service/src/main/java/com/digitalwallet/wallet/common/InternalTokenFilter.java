package com.digitalwallet.wallet.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Only other services holding the shared internal token may call /internal/**. */
@Component
public class InternalTokenFilter extends OncePerRequestFilter {
    private final byte[] token;

    public InternalTokenFilter(@Value("${app.internal-token}") String token) {
        this.token = token.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/internal/");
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
