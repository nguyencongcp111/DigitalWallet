package com.digitalwallet.payment.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class AdminRoleFilterTest {
    private int status(String uri, String role) throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", uri);
        if (role != null) req.addHeader("X-Account-Role", role);
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        new AdminRoleFilter().doFilter(req, res, chain);
        assertThat(chain.getRequest() != null).isEqualTo(res.getStatus() == 200);
        return res.getStatus();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/admin/x", "/api/admin", "/api/%61dmin/x", "//api/admin/x", "/api//admin/x",
            "/api/admin;a=1/x", "/api/x/../admin/x", "/API/Admin/x"})
    void needsTheAdminRole(String uri) throws Exception {
        assertThat(status(uri, null)).isEqualTo(403);
        assertThat(status(uri, "USER")).isEqualTo(403);
        assertThat(status(uri, "admin")).isEqualTo(403);
        assertThat(status(uri, "ADMIN")).isEqualTo(200);
    }

    @Test
    void otherPathsAreNotFiltered() throws Exception {
        assertThat(status("/api/transfers", null)).isEqualTo(200);
        assertThat(status("/api/administrators", null)).isEqualTo(200);
    }
}
