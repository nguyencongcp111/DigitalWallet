package com.digitalwallet.payment.admin;

import static com.digitalwallet.payment.admin.AdminViews.Label.*;
import static com.digitalwallet.payment.admin.AdminViews.Verdict.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.digitalwallet.payment.admin.AdminViews.Cell;
import com.digitalwallet.payment.admin.AdminViews.ComparisonView;
import com.digitalwallet.payment.admin.AdminViews.Label;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ComparisonTest {
    private static Comparison.Row row(Label first, String rules, String ml) {
        return new Comparison.Row(first, rules, ml, "rules:1", "rf:1.0.0");
    }

    @Test
    void verdicts() {
        assertThat(Comparison.verdict("HIGH", FRAUD)).isEqualTo(HIT);
        assertThat(Comparison.verdict("HIGH", NORMAL)).isEqualTo(FALSE_ALARM);
        assertThat(Comparison.verdict("MEDIUM", FRAUD)).isEqualTo(MISS);
        assertThat(Comparison.verdict("LOW", NORMAL)).isEqualTo(CLEAR);
        assertThat(Comparison.verdict("HIGH", UNSURE)).isNull();
    }

    @Test
    void countsBothSidesAndTheMatrix() {
        ComparisonView v = Comparison.of(List.of(row(FRAUD, "HIGH", "HIGH"), row(NORMAL, "HIGH", "LOW"),
                row(FRAUD, "MEDIUM", "HIGH"), row(NORMAL, "HIGH", "LOW"), row(UNSURE, "HIGH", "HIGH")), null);
        assertThat(v.labelled()).isEqualTo(4);
        assertThat(v.rules().hits()).isEqualTo(1);
        assertThat(v.rules().falseAlarms()).isEqualTo(2);
        assertThat(v.rules().missesSeen()).isEqualTo(1);
        assertThat(v.rules().alerts()).isEqualTo(3);
        assertThat(v.ml().hits()).isEqualTo(2);
        assertThat(v.ml().missesSeen()).isZero();
        assertThat(v.matrix()).hasSize(9).contains(new Cell("HIGH", "LOW", 2), new Cell("HIGH", "HIGH", 1),
                new Cell("MEDIUM", "HIGH", 1), new Cell("LOW", "LOW", 0));
    }

    @Test
    void precisionNeedsThirtyLabelledAlerts() {
        List<Comparison.Row> rows = new ArrayList<>();
        for (int i = 0; i < 27; i++) rows.add(row(FRAUD, "HIGH", "LOW"));
        rows.add(row(NORMAL, "HIGH", "LOW"));
        rows.add(row(NORMAL, "HIGH", "LOW"));
        assertThat(Comparison.of(rows, null).rules().precision()).isNull();
        rows.add(row(NORMAL, "HIGH", "LOW"));
        assertThat(Comparison.of(rows, null).rules().precision()).isEqualTo(0.9);
        assertThat(Comparison.of(rows, null).ml().precision()).isNull();
    }

    @Test
    void defaultModelIsTheHighestVersion() {
        List<Comparison.Row> rows = List.of(new Comparison.Row(FRAUD, "HIGH", "HIGH", "rules:1", "rf:1.9.0"),
                new Comparison.Row(FRAUD, "HIGH", "HIGH", "rules:1", "rf:1.10.0"));
        ComparisonView v = Comparison.of(rows, null);
        assertThat(v.models()).containsExactly("rf:1.10.0", "rf:1.9.0");
        assertThat(v.model()).isEqualTo("rf:1.10.0");
        assertThat(v.labelled()).isEqualTo(1);
        assertThat(Comparison.of(rows, "rf:1.9.0").model()).isEqualTo("rf:1.9.0");
    }

    @Test
    void nothingLabelledYet() {
        ComparisonView v = Comparison.of(List.of(), null);
        assertThat(v.models()).isEmpty();
        assertThat(v.model()).isNull();
        assertThat(v.labelled()).isZero();
        assertThat(v.rules().precision()).isNull();
    }
}
