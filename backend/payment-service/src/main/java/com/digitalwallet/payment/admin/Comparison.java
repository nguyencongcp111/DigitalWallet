package com.digitalwallet.payment.admin;

import com.digitalwallet.payment.admin.AdminViews.Cell;
import com.digitalwallet.payment.admin.AdminViews.ComparisonView;
import com.digitalwallet.payment.admin.AdminViews.Label;
import com.digitalwallet.payment.admin.AdminViews.SideCounts;
import com.digitalwallet.payment.admin.AdminViews.Verdict;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

/**
 * Rules against model on blind labels. There is no recall here: transfers without an alert are only sampled, so the
 * share of fraud that was caught cannot be computed from the labels.
 */
final class Comparison {
    static final int MIN_ALERTS = 30;
    private static final List<String> LEVELS = List.of("LOW", "MEDIUM", "HIGH");

    /** One labelled case: its blind label, and the levels of the evaluation that label belongs to. */
    record Row(Label first, String rulesLevel, String modelLevel, String rulesName, String modelName) {}

    private Comparison() {}

    static boolean counts(Label first) { return first == Label.FRAUD || first == Label.NORMAL; }

    static Verdict verdict(String level, Label label) {
        if (!counts(label)) return null;
        boolean alert = "HIGH".equals(level);
        if (label == Label.FRAUD) return alert ? Verdict.HIT : Verdict.MISS;
        return alert ? Verdict.FALSE_ALARM : Verdict.CLEAR;
    }

    static ComparisonView of(List<Row> labelled, String requestedModel) {
        List<String> models = labelled.stream().map(Row::modelName).distinct()
                .sorted(Comparator.comparing(Comparison::version, Arrays::compare).reversed()
                        .thenComparing(Comparator.naturalOrder())).toList();
        String model = requestedModel != null ? requestedModel : models.isEmpty() ? null : models.getFirst();
        List<Row> rows = labelled.stream().filter(r -> counts(r.first()) && r.modelName().equals(model)).toList();
        List<Cell> matrix = new ArrayList<>();
        for (String rules : LEVELS) {
            for (String ml : LEVELS) {
                matrix.add(new Cell(rules, ml, (int) rows.stream()
                        .filter(r -> rules.equals(r.rulesLevel()) && ml.equals(r.modelLevel())).count()));
            }
        }
        return new ComparisonView(models, model, rows.size(),
                side(rows.isEmpty() ? null : rows.getFirst().rulesName(), rows, Row::rulesLevel),
                side(model, rows, Row::modelLevel), matrix);
    }

    private static SideCounts side(String name, List<Row> rows, Function<Row, String> level) {
        int[] n = new int[Verdict.values().length];
        for (Row r : rows) n[verdict(level.apply(r), r.first()).ordinal()]++;
        int hits = n[Verdict.HIT.ordinal()], alerts = hits + n[Verdict.FALSE_ALARM.ordinal()];
        return new SideCounts(name, hits, alerts - hits, n[Verdict.MISS.ordinal()], alerts,
                alerts < MIN_ALERTS ? null : (double) hits / alerts);
    }

    /** "wallet-rf:1.10.0" -> {1, 10, 0}, so that 1.10 is newer than 1.9. */
    private static int[] version(String model) {
        return Arrays.stream(model.substring(model.lastIndexOf(':') + 1).split("\\D+")).filter(s -> !s.isEmpty())
                .mapToInt(s -> s.length() > 9 ? Integer.MAX_VALUE : Integer.parseInt(s)).toArray();
    }
}
