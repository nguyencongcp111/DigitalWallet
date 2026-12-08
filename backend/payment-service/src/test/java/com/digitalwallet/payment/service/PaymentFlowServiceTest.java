package com.digitalwallet.payment.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class PaymentFlowServiceTest {
    @Test
    void masksEmail() {
        assertThat(PaymentFlowService.maskEmail("nguyenvana@example.com")).isEqualTo("n********a@example.com");
        assertThat(PaymentFlowService.maskEmail("ab@x.io")).isEqualTo("a*b@x.io");
    }

    @Test
    void formatsVnd() {
        assertThat(PaymentFlowService.vnd(new BigDecimal("1500000"))).isEqualTo("1.500.000 VND");
    }
}
