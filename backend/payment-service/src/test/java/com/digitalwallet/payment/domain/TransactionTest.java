package com.digitalwallet.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TransactionTest {
    private static final UUID SENDER = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID RECEIVER = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    private Transaction tx(String amount) {
        return Transaction.transfer(UUID.randomUUID(), SENDER, "1111111111", "A", RECEIVER, "2222222222", "B",
                new BigDecimal(amount), BigDecimal.ZERO, "x", "k");
    }

    /** Regression: an amount read back from NUMERIC(19,2) has scale 2; the OTP binding must not change. */
    @Test
    void otpBindingIgnoresAmountScale() {
        String created = tx("2000000").otpBinding();
        String reloaded = tx("2000000.00").otpBinding();
        assertThat(created).contains("|2000000.00|0.00|");
        // ids differ (random), everything after the id must be identical
        assertThat(created.substring(created.indexOf('|'))).isEqualTo(reloaded.substring(reloaded.indexOf('|')));
    }
}
