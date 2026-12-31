package com.digitalwallet.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.digitalwallet.payment.domain.LinkedBankAccountRepository;
import com.digitalwallet.payment.domain.Transaction;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.test.util.ReflectionTestUtils;

class TransactionViewsTest {
    /** Whoever reads the score can probe for the amount that avoids it. */
    @Test
    void theOwnerNeverReceivesRiskDetails() throws Exception {
        UUID me = UUID.randomUUID();
        Transaction t = Transaction.transfer(me, UUID.randomUUID(), "1111111111", "A", UUID.randomUUID(), "2222222222", "B",
                new BigDecimal("4000000"), BigDecimal.ZERO, null, "key");
        ReflectionTestUtils.setField(t, "evaluationStatus", "EVALUATED");
        ReflectionTestUtils.setField(t, "riskLevel", "HIGH");
        ReflectionTestUtils.setField(t, "riskScore", new BigDecimal("0.8"));
        ReflectionTestUtils.setField(t, "riskReasons", "NEW_RECIPIENT");
        ReflectionTestUtils.setField(t, "riskModel", "FDS:rules-1.0");
        ReflectionTestUtils.setField(t, "stepUpRequired", true);

        String json = Jackson2ObjectMapperBuilder.json().build()
                .writeValueAsString(new TransactionViews(mock(LinkedBankAccountRepository.class)).of(t, me));

        assertThat(json).contains("\"stepUpRequired\":true")
                .doesNotContain("\"risk\"").doesNotContain("HIGH").doesNotContain("0.8")
                .doesNotContain("NEW_RECIPIENT").doesNotContain("rules-1.0");
    }
}
