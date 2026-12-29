package com.digitalwallet.payment.admin;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.digitalwallet.payment.domain.LinkedBankAccount;
import com.digitalwallet.payment.domain.Transaction;
import com.digitalwallet.payment.domain.TransactionStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.util.ReflectionTestUtils;

/** H2 with the admin tables, and short helpers to put transfers and evaluations in it. */
@DataJpaTest(properties = {"spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=create-drop",
        "INTERNAL_TOKEN=test-token-0123456789-0123456789-0123456789", "FDS_TOKEN=test-token-0123456789-0123456789-0123456789",
        "BPS_TOKEN=test-token-0123456789-0123456789-0123456789"})
@Sql(scripts = "/admin_schema.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
abstract class AdminDbTest {
    static final UUID ADMIN = UUID.randomUUID(), SENDER = UUID.randomUUID(), WALLET = UUID.randomUUID();
    static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MILLIS);
    static final String FEATURES = """
            {"transactionId":"x","transactionType":"TRANSFER","accountId":"SECRET-ACCOUNT","amount":4000000.00,"fee":0,
             "senderBalance":5000000.00,"newRecipient":true,"txCountLastHour":3,"amountLast24h":15700000.00,"hourOfDay":2,
             "accountAgeDays":12,"amountToAvg30d":5.4,"distinctRecipients24h":4,"distinctSendersToReceiver24h":1,
             "minutesSinceLastDeposit":38.5}""";

    @Autowired TestEntityManager em;
    @Autowired JdbcTemplate jdbc;

    static UUID id() { return UUID.randomUUID(); }

    static UUID idStartingWith(String prefix) { return UUID.fromString(prefix + UUID.randomUUID().toString().substring(2)); }

    static Transaction transfer(UUID id, UUID receiver, String amount, Instant at, TransactionStatus status) {
        Transaction t = Transaction.transfer(SENDER, WALLET, "1111111111", "Nguyen Van A", receiver, "2222222222", "Tran Thi B",
                new BigDecimal(amount), BigDecimal.ZERO, "tien nha", "k" + id);
        return set(t, id, at, status);
    }

    static Transaction deposit(UUID id, Instant at, TransactionStatus status) {
        LinkedBankAccount bank = mock(LinkedBankAccount.class);
        when(bank.getId()).thenReturn(UUID.randomUUID());
        return set(Transaction.deposit(SENDER, bank, WALLET, "1111111111", "A", new BigDecimal("500000"), null, "k" + id), id, at, status);
    }

    private static Transaction set(Transaction t, UUID id, Instant at, TransactionStatus status) {
        ReflectionTestUtils.setField(t, "id", id);
        ReflectionTestUtils.setField(t, "createdAt", at);
        ReflectionTestUtils.setField(t, "status", status);
        return t;
    }

    UUID save(Transaction t) { return em.persistAndFlush(t).getId(); }

    UUID evaluate(UUID tx, String rules, String ml, Instant at) {
        return evaluate(tx, "EVALUATED", rules, ml, ml == null ? null : "wallet-rf:1.1.0", FEATURES, at);
    }

    UUID evaluate(UUID tx, String status, String rules, String ml, String mlModel, String features, Instant at) {
        return evaluate(idStartingWith("ff"), tx, status, rules, ml, mlModel, features, at);   // outside the control sample
    }

    UUID evaluate(UUID id, UUID tx, String status, String rules, String ml, String mlModel, String features, Instant at) {
        jdbc.update("""
                INSERT INTO risk_evaluations (evaluation_id, transaction_id, features, evaluation_status, risk_score, risk_level,
                    model, reasons, step_up_required, shadow_score, shadow_level, shadow_model, shadow_reasons, created_at)
                VALUES (?, ?, ?, ?, ?, ?, 'FDS:rules-1.0', 'NEW_RECIPIENT,LARGE_AMOUNT', ?, ?, ?, ?, ?, ?)""",
                id, tx, features, status, rules == null ? null : new BigDecimal("0.8"), rules, "HIGH".equals(rules),
                ml == null ? null : new BigDecimal("0.3"), ml, mlModel, ml == null ? null : "AMOUNT_VS_AVERAGE",
                at.atOffset(ZoneOffset.UTC));
        return id;
    }

    /** A pending transfer with one evaluation. */
    UUID scored(UUID id, String rules, String ml) {
        save(transfer(id, UUID.randomUUID(), "4000000", NOW, TransactionStatus.PENDING_STEP_UP));
        evaluate(id, rules, ml, NOW);
        return id;
    }

    UUID scored(String rules, String ml) { return scored(id(), rules, ml); }
}
