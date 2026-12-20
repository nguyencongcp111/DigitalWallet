package com.digitalwallet.auth.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

/** Regression for audit finding BH-03: services refuse missing, short or placeholder secrets. */
class SecretsTest {
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "short-secret", "change-me-dev-jwt-secret-at-least-32-bytes-long!!",
            "CHANGE-ME-0123456789-0123456789-0123456789", "<generated: >= 32 random characters>"})
    void rejectsWeakSecrets(String value) {
        assertThatThrownBy(() -> Secrets.require("JWT_SECRET", value)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_SECRET");
    }

    @Test
    void acceptsRandomSecret() {
        String s = "q8V3n0Jx7mZr2Lk9Tb5Wc1Hy6Pd4Fs0Ge8Ua3Ni";
        assertThat(Secrets.require("JWT_SECRET", s)).isEqualTo(s);
    }
}
