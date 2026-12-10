package com.digitalwallet.payment.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/** Review A3: the request hash must not depend on how the amount was written. */
class IdempotencyHashTest {
    private static String transfer(String amount, String wallet, String desc) {
        return IdempotencyService.requestHash("TRANSFER", PaymentFlowService.canonical(new BigDecimal(amount)), wallet, desc);
    }

    @Test
    void sameRequestSameHashWhateverTheAmountScale() {
        assertThat(transfer("2000000", "0123456789", "")).isEqualTo(transfer("2000000.00", "0123456789", ""));
    }

    @Test
    void differentPayloadDifferentHash() {
        String base = transfer("2000000", "0123456789", "");
        assertThat(transfer("2000001", "0123456789", "")).isNotEqualTo(base);
        assertThat(transfer("2000000", "0123456780", "")).isNotEqualTo(base);
        assertThat(transfer("2000000", "0123456789", "tiền nhà")).isNotEqualTo(base);
        // field boundaries are kept: ("ab","c") != ("a","bc")
        assertThat(IdempotencyService.requestHash("ab", "c")).isNotEqualTo(IdempotencyService.requestHash("a", "bc"));
    }
}
