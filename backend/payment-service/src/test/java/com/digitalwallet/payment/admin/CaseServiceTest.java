package com.digitalwallet.payment.admin;

import static com.digitalwallet.payment.admin.AdminViews.Group.*;
import static com.digitalwallet.payment.admin.AdminViews.Label.*;
import static com.digitalwallet.payment.admin.AdminViews.Verdict.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.digitalwallet.payment.admin.AdminViews.CaseDetail;
import com.digitalwallet.payment.admin.AdminViews.CaseItem;
import com.digitalwallet.payment.admin.AdminViews.Label;
import com.digitalwallet.payment.admin.AdminViews.PageOf;
import com.digitalwallet.payment.admin.AdminViews.PastTransfer;
import com.digitalwallet.payment.admin.AdminViews.Reveal;
import com.digitalwallet.payment.common.ApiException;
import com.digitalwallet.payment.domain.TransactionStatus;
import com.digitalwallet.payment.service.TxStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Import({CaseService.class, CaseStore.class, TxStore.class})
class CaseServiceTest extends AdminDbTest {
    @Autowired CaseService cases;
    @Autowired PlatformTransactionManager tm;
    private final ObjectMapper json = Jackson2ObjectMapperBuilder.json().build();   // nulls are NOT dropped globally here

    private Reveal label(UUID tx, Label l) { return cases.label(tx, ADMIN, l, null, false); }
    private Reveal correct(UUID tx, Label l) { return cases.label(tx, ADMIN, l, null, true); }
    private List<UUID> open() { return cases.open(0).items().stream().map(CaseItem::transactionId).toList(); }

    private static void rejects(Runnable r, int status, String code) {
        assertThatThrownBy(r::run).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.getStatus().value()).isEqualTo(status);
            assertThat(e.getCode()).isEqualTo(code);
        });
    }

    private UUID quiet(String transactionPrefix, String evaluationPrefix) {
        UUID tx = save(transfer(idStartingWith(transactionPrefix), UUID.randomUUID(), "1", NOW, TransactionStatus.COMPLETED));
        evaluate(idStartingWith(evaluationPrefix), tx, "EVALUATED", "LOW", "MEDIUM", "wallet-rf:1.1.0", FEATURES, NOW);
        return tx;
    }

    // ---- queue
    @Test
    void groupsOfTheQueue() {
        UUID rulesOnly = scored("HIGH", "LOW"), modelOnly = scored("LOW", "HIGH"), both = scored("HIGH", "HIGH");
        // The sample follows the evaluation id. The transaction id is on the page before the label, so it must say nothing.
        UUID control = quiet("ff", "19"), notSampled = quiet("00", "1a");
        assertThat(open()).containsExactlyInAnyOrder(rulesOnly, modelOnly, both, control).doesNotContain(notSampled);
        assertThat(cases.open(0).total()).isEqualTo(4);
        assertThat(label(rulesOnly, FRAUD).group()).isEqualTo(DISAGREE);
        assertThat(label(modelOnly, FRAUD).group()).isEqualTo(DISAGREE);
        assertThat(label(both, FRAUD).group()).isEqualTo(BOTH_HIGH);
        assertThat(label(control, NORMAL).group()).isEqualTo(CONTROL);
        assertThat(open()).isEmpty();
    }

    @Test
    void onlyComparableTransfersAreQueued() {
        scored("HIGH", null);
        UUID notEvaluated = save(transfer(id(), UUID.randomUUID(), "1", NOW, TransactionStatus.PENDING_STEP_UP));
        evaluate(notEvaluated, "NOT_EVALUATED", "HIGH", "HIGH", "wallet-rf:1.1.0", FEATURES, NOW);
        evaluate(save(deposit(id(), NOW, TransactionStatus.COMPLETED)), "HIGH", "HIGH", NOW);
        assertThat(open()).isEmpty();
    }

    @Test
    void theLatestEvaluationDecides() {
        UUID calmedDown = scored("HIGH", "LOW"), raised = scored("LOW", "LOW");
        evaluate(calmedDown, "LOW", "LOW", NOW.plusSeconds(60));
        evaluate(raised, "HIGH", "LOW", NOW.plusSeconds(60));
        assertThat(open()).containsExactly(raised);
    }

    @Test
    void newestFirstThirtyPerPage() {
        for (int i = 0; i < 31; i++) {
            UUID id = save(transfer(id(), UUID.randomUUID(), "1", NOW.minusSeconds(i), TransactionStatus.COMPLETED));
            evaluate(id, "HIGH", "LOW", NOW);
        }
        PageOf<CaseItem> first = cases.open(0);
        assertThat(first.total()).isEqualTo(31);
        assertThat(first.items()).hasSize(30).isSortedAccordingTo((a, b) -> b.createdAt().compareTo(a.createdAt()));
        assertThat(cases.open(1).items()).hasSize(1);
        assertThat(cases.open(-1).items()).hasSize(30);
    }

    // ---- blindness
    @Test
    void nothingAboutTheMachineBeforeALabel() throws Exception {
        UUID tx = scored("HIGH", "LOW");
        for (Object view : List.of(cases.open(0), cases.get(tx))) {
            assertThat(json.writeValueAsString(view)).contains(tx.toString()).doesNotContain("score", "level", "reasons",
                    "group", "status", "stepUp", "HIGH", "PENDING", "wallet-rf", "FDS", "reveal", "SECRET-ACCOUNT", "Nguyen",
                    "Tran", "1111111111", "2222222222", "tien nha", SENDER.toString(), WALLET.toString());
        }
    }

    @Test
    void outsideTheQueueIsNotFound() {
        UUID calm = scored("LOW", "LOW");
        rejects(() -> cases.get(calm), 404, "CASE_NOT_FOUND");
        rejects(() -> cases.get(UUID.randomUUID()), 404, "CASE_NOT_FOUND");
        rejects(() -> label(calm, FRAUD), 404, "CASE_NOT_FOUND");
        rejects(() -> label(UUID.randomUUID(), FRAUD), 404, "CASE_NOT_FOUND");
    }

    // ---- evidence
    @Test
    void evidence() {
        var e = cases.get(scored("HIGH", "LOW")).evidence();
        assertThat(e.balanceLeftPercent()).isEqualTo(20.0);
        assertThat(e.newRecipient()).isTrue();
        assertThat(e.timesAverage30d()).isEqualTo(5.4);
        assertThat(e.txLastHour()).isEqualTo(3);
        assertThat(e.amountLast24h()).isEqualByComparingTo("15700000");
        assertThat(e.recipients24h()).isEqualTo(4);
        assertThat(e.sendersToReceiver24h()).isEqualTo(1);
        assertThat(e.accountAgeDays()).isEqualTo(12);
        assertThat(e.minutesSinceDeposit()).isEqualTo(38.5);
    }

    @Test
    void anAccountAgeNobodyKnewIsNotShownAsZero() {
        UUID tx = save(transfer(id(), UUID.randomUUID(), "1", NOW, TransactionStatus.COMPLETED));
        evaluate(tx, "EVALUATED", "HIGH", "LOW", "wallet-rf:1.1.0",
                "{\"amount\":7,\"accountAgeDays\":0,\"accountAgeKnown\":false}", NOW);
        assertThat(cases.get(tx).evidence().accountAgeDays()).isNull();
        label(tx, FRAUD);
        assertThat(cases.csv().split("\n")[1]).startsWith(tx + "," + NOW + ",7,,,,,,,,,,,,");

        UUID today = save(transfer(id(), UUID.randomUUID(), "1", NOW, TransactionStatus.COMPLETED));
        evaluate(today, "EVALUATED", "HIGH", "LOW", "wallet-rf:1.1.0", "{\"accountAgeDays\":0}", NOW);
        assertThat(cases.get(today).evidence().accountAgeDays()).isZero();
    }

    @Test
    void unknownStaysUnknown() {
        for (String features : List.of("{\"amount\":1,\"fee\":0,\"senderBalance\":null,\"amountToAvg30d\":null}", "{}",
                "{\"amount\":1,\"fee\":0,\"senderBalance\":0}")) {
            UUID tx = save(transfer(id(), UUID.randomUUID(), "1", NOW, TransactionStatus.COMPLETED));
            evaluate(tx, "EVALUATED", "HIGH", "LOW", "wallet-rf:1.1.0", features, NOW);
            var e = cases.get(tx).evidence();
            assertThat(e.balanceLeftPercent()).isNull();
            assertThat(e.timesAverage30d()).isNull();
            assertThat(e.recipients24h()).isNull();
            assertThat(e.sendersToReceiver24h()).isNull();
            assertThat(e.minutesSinceDeposit()).isNull();
        }
    }

    @Test
    void historyOfTheSender() {
        UUID known = UUID.randomUUID(), other = UUID.randomUUID();
        UUID tx = save(transfer(id(), known, "4000000", NOW, TransactionStatus.PENDING_STEP_UP));
        evaluate(tx, "HIGH", "LOW", NOW);
        save(transfer(id(), other, "100", NOW.minus(Duration.ofDays(1)), TransactionStatus.COMPLETED));
        save(transfer(id(), known, "200", NOW.minus(Duration.ofDays(2)), TransactionStatus.COMPLETED));
        save(transfer(id(), other, "300", NOW.minus(Duration.ofDays(3)), TransactionStatus.COMPLETED));
        save(transfer(id(), other, "999", NOW.minus(Duration.ofDays(3)), TransactionStatus.FAILED));
        save(transfer(id(), other, "999", NOW.minus(Duration.ofDays(31)), TransactionStatus.COMPLETED));
        save(transfer(id(), other, "999", NOW.plusSeconds(5), TransactionStatus.COMPLETED));
        List<PastTransfer> h = cases.get(tx).history();
        assertThat(h).extracting(PastTransfer::recipient).containsExactly("Người nhận A", "Người nhận B", "Người nhận A");
        assertThat(h).extracting(PastTransfer::sameRecipient).containsExactly(false, true, false);
        assertThat(h.get(1).amount()).isEqualByComparingTo("200");
        for (int i = 0; i < 25; i++) save(transfer(id(), other, "1", NOW.minusSeconds(60 + i), TransactionStatus.COMPLETED));
        assertThat(cases.get(tx).history()).hasSize(20);
    }

    // ---- labels
    @Test
    void theFirstLabelIsBlindAndRevealsTheMachine() {
        UUID tx = scored("HIGH", "LOW");
        Reveal r = cases.label(tx, ADMIN, FRAUD, "  dồn dập  ", false);
        assertThat(r.rules().level()).isEqualTo("HIGH");
        assertThat(r.rules().name()).isEqualTo("FDS:rules-1.0");
        assertThat(r.rules().reasons()).containsExactly("NEW_RECIPIENT", "LARGE_AMOUNT");
        assertThat(r.rules().verdict()).isEqualTo(HIT);
        assertThat(r.model().score()).isEqualByComparingTo("0.3");
        assertThat(r.model().verdict()).isEqualTo(MISS);
        assertThat(r.status()).isEqualTo("PENDING_STEP_UP");
        assertThat(r.stepUp()).isTrue();
        assertThat(r.labels()).singleElement().satisfies(l -> {
            assertThat(l.blind()).isTrue();
            assertThat(l.note()).isEqualTo("dồn dập");
        });
        CaseDetail d = cases.get(tx);
        assertThat(d.reveal()).isEqualTo(r);
    }

    @Test
    void correctionsAreKeptButNotBlind() {
        UUID tx = scored("HIGH", "LOW");
        rejects(() -> correct(tx, NORMAL), 409, "NOT_LABELLED");
        label(tx, FRAUD);
        rejects(() -> label(tx, NORMAL), 409, "ALREADY_LABELLED");
        Reveal r = correct(tx, NORMAL);
        assertThat(r.labels()).extracting(l -> l.label() + ":" + l.blind()).containsExactly("FRAUD:true", "NORMAL:false");
        assertThat(r.rules().verdict()).isEqualTo(FALSE_ALARM);
        assertThat(cases.compare(null).rules().hits()).isEqualTo(1);   // the blind label counts
        assertThat(cases.labelled(0, NORMAL, null, null, null, null).items()).extracting(CaseItem::label).containsExactly(NORMAL);
        assertThat(cases.labelled(0, FRAUD, null, null, null, null).total()).isZero();
    }

    @Test
    void unsureNeverEntersTheComparison() {
        UUID tx = scored("HIGH", "LOW");
        assertThat(label(tx, UNSURE).rules().verdict()).isNull();
        correct(tx, FRAUD);
        assertThat(cases.compare(null).labelled()).isZero();
        assertThat(cases.labelled(0, null, null, null, null, null).total()).isEqualTo(1);
        assertThat(cases.countLabelled()).isEqualTo(1);
        assertThat(cases.labelled(0, null, null, "HIGH", "LOW", null).total()).isZero();   // a matrix cell lists what it counts
    }

    @Test
    void labelledFilters() {
        label(scored("HIGH", "LOW"), FRAUD);
        label(scored("HIGH", "HIGH"), FRAUD);
        assertThat(cases.labelled(0, FRAUD, DISAGREE, null, null, null).total()).isEqualTo(1);
        assertThat(cases.labelled(0, null, null, "HIGH", "HIGH", "wallet-rf:1.1.0").total()).isEqualTo(1);
        assertThat(cases.labelled(0, null, null, "HIGH", "HIGH", "wallet-rf:1.0.0").total()).isZero();
    }

    @Test
    void invalidLabels() {
        UUID tx = scored("HIGH", "LOW");
        rejects(() -> cases.label(tx, ADMIN, FRAUD, "x".repeat(501), false), 400, "VALIDATION_ERROR");
        rejects(() -> cases.label(tx, ADMIN, null, null, false), 400, "VALIDATION_ERROR");
        assertThat(cases.label(tx, ADMIN, FRAUD, "x".repeat(500), false).labels()).hasSize(1);
    }

    @Test
    void aLaterEvaluationChangesNothing() {
        UUID tx = scored("HIGH", "LOW");
        Reveal before = label(tx, FRAUD);
        evaluate(tx, "LOW", "HIGH", NOW.plusSeconds(600));
        assertThat(cases.get(tx).reveal()).isEqualTo(before);
        assertThat(cases.compare(null).rules().hits()).isEqualTo(1);
        assertThat(cases.compare(null).ml().missesSeen()).isEqualTo(1);
        assertThat(correct(tx, FRAUD).rules().level()).isEqualTo("HIGH");
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void twoLabellersAtOnceStoreOneLabel() throws Exception {
        UUID tx = id();
        TransactionTemplate tt = new TransactionTemplate(tm);
        tt.executeWithoutResult(s -> scored(tx, "HIGH", "LOW"));
        var pool = Executors.newFixedThreadPool(2);
        try {
            CyclicBarrier start = new CyclicBarrier(2);
            Callable<String> attempt = () -> {
                start.await();
                try { label(tx, FRAUD); return "OK"; } catch (ApiException e) { return e.getCode(); }
            };
            var a = pool.submit(attempt);
            var b = pool.submit(attempt);
            assertThat(List.of(a.get(), b.get())).containsExactlyInAnyOrder("OK", "ALREADY_LABELLED");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM risk_labels WHERE transaction_id = ?", Long.class, tx)).isEqualTo(1);
        } finally {
            pool.shutdownNow();
            for (String t : List.of("risk_labels", "risk_evaluations", "transactions")) {
                jdbc.update("DELETE FROM " + t + " WHERE transaction_id = ?", tx);
            }
        }
    }

    // ---- export
    @Test
    void csv() {
        UUID tx = scored("HIGH", "LOW");
        cases.label(tx, ADMIN, FRAUD, "ghi chú riêng", false);
        correct(tx, NORMAL);
        scored("HIGH", "HIGH");   // not labelled: not exported
        String[] lines = cases.csv().split("\n");
        assertThat(lines[0]).isEqualTo("transaction_id,evaluated_at,amount,fee,senderBalance,newRecipient,txCountLastHour,"
                + "amountLast24h,hourOfDay,accountAgeDays,amountToAvg30d,distinctRecipients24h,distinctSendersToReceiver24h,"
                + "minutesSinceLastDeposit,rules_model,rules_score,rules_level,ml_model,ml_score,ml_level,first_label,current_label");
        assertThat(lines).hasSize(2);
        assertThat(lines[1]).startsWith(tx + "," + NOW + ",4000000,0,5000000,true,3,15700000,2,12,5.4,4,1,38.5,FDS:rules-1.0,")
                .endsWith(",wallet-rf:1.1.0,0.3,LOW,FRAUD,NORMAL");
        assertThat(cases.csv()).doesNotContain("ghi chú", "SECRET-ACCOUNT", ADMIN.toString());
    }
}
