package com.digitalwallet.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.digitalwallet.payment.client.AuthClient;
import com.digitalwallet.payment.client.FdsClient;
import com.digitalwallet.payment.client.WalletClient;
import com.digitalwallet.payment.config.PaymentProperties;
import com.digitalwallet.payment.domain.LinkedBankAccount;
import com.digitalwallet.payment.domain.Transaction;
import com.digitalwallet.payment.domain.TransactionRepository;
import com.digitalwallet.payment.domain.TransactionStatus;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * The offline features the FDS models are trained on must equal the ones Payment sends (training / serving skew).
 * parity_cases.json is shared with fraud-detection-service/experiments (an identical copy, checked there).
 */
@DataJpaTest(properties = {"spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=create-drop",
        "INTERNAL_TOKEN=test-token-0123456789-0123456789-0123456789", "FDS_TOKEN=test-token-0123456789-0123456789-0123456789",
        "BPS_TOKEN=test-token-0123456789-0123456789-0123456789"})
class FeatureParityTest {
    @Autowired TransactionRepository txs;
    @Autowired TestEntityManager em;

    static Stream<Arguments> cases() throws Exception {
        JsonNode all = new ObjectMapper().readTree(FeatureParityTest.class.getResource("/parity_cases.json"));
        return StreamSupport.stream(all.spliterator(), false).filter(c -> !c.path("python_only").asBoolean())
                .map(c -> Arguments.of(c.get("name").asText(), c));
    }

    private static UUID account(long id) { return new UUID(1, id); }
    private static UUID wallet(long id) { return new UUID(2, id); }

    private Transaction persist(JsonNode t) {
        long sender = t.get("sender").asLong(), receiver = t.get("receiver").asLong();
        BigDecimal amount = t.get("amount").decimalValue();
        Transaction tx;
        if ("DEPOSIT".equals(t.get("type").asText())) {
            LinkedBankAccount bank = mock(LinkedBankAccount.class);
            when(bank.getId()).thenReturn(UUID.randomUUID());
            tx = Transaction.deposit(account(sender), bank, wallet(receiver), "1111111111", "A", amount, null, "k" + t.get("id"));
        } else {
            tx = Transaction.transfer(account(sender), wallet(sender), "1111111111", "A", wallet(receiver), "2222222222", "B",
                    amount, BigDecimal.ZERO, null, "k" + t.get("id"));
        }
        ReflectionTestUtils.setField(tx, "createdAt", Instant.parse(t.get("created_at").asText()));
        ReflectionTestUtils.setField(tx, "status", TransactionStatus.valueOf(t.get("status").asText()));
        return em.persist(tx);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void matchesTheOfflineFeatures(String name, JsonNode c) {
        Transaction target = null;
        JsonNode row = null;
        for (JsonNode t : c.get("transactions")) {
            Transaction tx = persist(t);
            if (t.get("id").asLong() == c.get("target").asLong()) {
                ReflectionTestUtils.setField(tx, "status", TransactionStatus.OTP_VERIFIED);   // its status when scored
                target = tx;
                row = t;
            }
        }
        em.flush();
        long sender = row.get("sender").asLong();
        Instant opened = StreamSupport.stream(c.get("users").spliterator(), false)
                .filter(u -> u.get("id").asLong() == sender).map(u -> Instant.parse(u.get("created_at").asText())).findFirst().orElseThrow();
        AuthClient auth = mock(AuthClient.class);
        when(auth.account(account(sender))).thenReturn(new AuthClient.AccountInfo(account(sender), "A", "a@example.test", "ACTIVE", true, opened));
        WalletClient.WalletInfo info = mock(WalletClient.WalletInfo.class);
        when(info.balance()).thenReturn(row.get("balance_before").decimalValue());
        WalletClient wallets = mock(WalletClient.class);
        when(wallets.byId(wallet(sender))).thenReturn(info);
        PaymentProperties props = mock(PaymentProperties.class);
        when(props.zone()).thenReturn(ZoneId.of("Asia/Ho_Chi_Minh"));

        FdsClient.EvaluationRequest f = new RiskService(mock(FdsClient.class), txs, auth, wallets, props,
                mock(RiskEvaluationRecorder.class))
                .features(target, Instant.parse(row.get("created_at").asText()));

        JsonNode e = c.get("expected");
        assertThat(f.amount()).isEqualByComparingTo(e.get("amount").decimalValue());
        assertThat(f.fee()).isEqualByComparingTo(e.get("fee").decimalValue());
        assertThat(f.senderBalance()).isEqualByComparingTo(e.get("senderBalance").decimalValue());
        assertThat(f.newRecipient()).isEqualTo(e.get("newRecipient").asInt() == 1);
        assertThat(f.txCountLastHour()).isEqualTo(e.get("txCountLastHour").asInt());
        assertThat(f.amountLast24h()).isEqualByComparingTo(e.get("amountLast24h").decimalValue());
        assertThat(f.hourOfDay()).isEqualTo(e.get("hourOfDay").asInt());
        assertThat(f.accountAgeDays()).isEqualTo(e.get("accountAgeDays").asInt());
        assertNumber(f.amountToAvg30d(), e.get("amountToAvg30d"));
        assertThat(f.distinctRecipients24h()).isEqualTo(e.get("distinctRecipients24h").asInt());
        assertThat(f.distinctSendersToReceiver24h()).isEqualTo(e.get("distinctSendersToReceiver24h").asInt());
        assertNumber(f.minutesSinceLastDeposit(), e.get("minutesSinceLastDeposit"));
    }

    private static void assertNumber(Double actual, JsonNode expected) {
        if (expected.isNull()) assertThat(actual).isNull();
        else assertThat(actual).isCloseTo(expected.asDouble(), org.assertj.core.data.Offset.offset(1e-6));
    }
}
