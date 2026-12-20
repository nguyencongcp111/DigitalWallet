package com.digitalwallet.wallet.common;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.FilterChain;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** Regression for audit finding BH-02: every spelling of /internal must require the internal token. */
class InternalTokenFilterTest {
    private final InternalTokenFilter filter = new InternalTokenFilter("test-internal-token-0123456789abcdef");

    private MockHttpServletResponse run(String uri, String token, AtomicBoolean passed) throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", uri);
        if (token != null) req.addHeader("X-Internal-Token", token);
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = (rq, rs) -> passed.set(true);
        filter.doFilter(req, res, chain);
        return res;
    }

    @ParameterizedTest
    @ValueSource(strings = {"/internal/accounts/1", "/internal;x=1/accounts/1", "/%69nternal/accounts/1",
            "/%69%6e%74ernal/ledger/integrity", "//internal/ledger/integrity", "/INTERNAL/ledger/integrity",
            "/internal", "/api/../internal/ledger/integrity", "/internal/./ledger/deposits"})
    void internalSpellingsWithoutTokenAreRejected(String uri) throws Exception {
        AtomicBoolean passed = new AtomicBoolean();
        assertThat(run(uri, null, passed).getStatus()).isEqualTo(403);
        assertThat(passed).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/internal/accounts/1", "/internal;x=1/accounts/1", "/%69nternal/accounts/1"})
    void validTokenPasses(String uri) throws Exception {
        AtomicBoolean passed = new AtomicBoolean();
        run(uri, "test-internal-token-0123456789abcdef", passed);
        assertThat(passed).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/auth/me", "/api/wallets/me", "/actuator/health"})
    void publicPathsAreNotFiltered(String uri) throws Exception {
        AtomicBoolean passed = new AtomicBoolean();
        assertThat(run(uri, null, passed).getStatus()).isEqualTo(200);
        assertThat(passed).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"wrong", ""})
    void wrongTokenIsRejected(String token) throws Exception {
        AtomicBoolean passed = new AtomicBoolean();
        assertThat(run("/internal/accounts/1", token, passed).getStatus()).isEqualTo(403);
        assertThat(passed).isFalse();
    }
}
