package com.digitalwallet.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Audit BH-10: traversal / path-parameter tricks are rejected at the gateway. */
class PathGuardTest {
    @ParameterizedTest
    @ValueSource(strings = {"/api/auth/..;/../internal/accounts/1", "/api/wallets/%2e%2e/%2e%2e/internal/ledger",
            "/api/wallets/..%2f..%2finternal", "/api/wallets/me;x=1", "/api/auth/%252e%252e/x", "/api/a/..\\\\b",
            "/api/wallets/%5c..", "/api/x/%3b"})
    void rejected(String path) {
        assertThat(JwtAuthenticationFilter.suspiciousPath(path)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/wallets/me", "/api/transactions/6f9619ff-8b86-d011-b42d-00cf4fc964ff/otp/verify",
            "/api/transfers/recipient", "/api/notifications"})
    void allowed(String path) {
        assertThat(JwtAuthenticationFilter.suspiciousPath(path)).isFalse();
    }
}
