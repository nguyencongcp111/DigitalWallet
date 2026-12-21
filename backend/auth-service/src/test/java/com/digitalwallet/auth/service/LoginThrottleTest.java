package com.digitalwallet.auth.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Audit BH-06: per-source backoff grows exponentially and is capped (no hard lock by email). */
class LoginThrottleTest {
    @ParameterizedTest
    @CsvSource({"1,0", "2,0", "3,1", "4,2", "5,4", "6,8", "12,512", "13,900", "40,900", "1000,900"})
    void backoff(long failures, long expected) {
        assertThat(LoginThrottle.backoffSeconds(failures, 900)).isEqualTo(expected);
    }
}
