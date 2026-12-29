package com.digitalwallet.payment.admin;

import com.digitalwallet.payment.admin.AdminViews.CaseDetail;
import com.digitalwallet.payment.admin.AdminViews.CaseItem;
import com.digitalwallet.payment.admin.AdminViews.ComparisonView;
import com.digitalwallet.payment.admin.AdminViews.Evidence;
import com.digitalwallet.payment.admin.AdminViews.Group;
import com.digitalwallet.payment.admin.AdminViews.Label;
import com.digitalwallet.payment.admin.AdminViews.LabelEntry;
import com.digitalwallet.payment.admin.AdminViews.PageOf;
import com.digitalwallet.payment.admin.AdminViews.PastTransfer;
import com.digitalwallet.payment.admin.AdminViews.Reveal;
import com.digitalwallet.payment.admin.AdminViews.Side;
import com.digitalwallet.payment.admin.CaseStore.CaseRow;
import com.digitalwallet.payment.admin.CaseStore.Completed;
import com.digitalwallet.payment.admin.CaseStore.Filter;
import com.digitalwallet.payment.admin.CaseStore.Scored;
import com.digitalwallet.payment.common.ApiException;
import com.digitalwallet.payment.service.TxStore;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Blind labelling: a person judges a transfer from its evidence, and only then sees what the rules and the model said.
 * The machine's answer is never sent before a label exists, not merely hidden by the page.
 */
@Service
public class CaseService {
    static final int PAGE_SIZE = 30;
    static final int MAX_NOTE = 500;
    private static final int HISTORY_SIZE = 20;
    private static final Duration HISTORY = Duration.ofDays(30);
    private static final List<String> EXPORTED = List.of("amount", "fee", "senderBalance", "newRecipient", "txCountLastHour",
            "amountLast24h", "hourOfDay", "accountAgeDays", "amountToAvg30d", "distinctRecipients24h",
            "distinctSendersToReceiver24h", "minutesSinceLastDeposit");

    private final CaseStore cases;
    private final TxStore transactions;
    private final ObjectMapper json = new ObjectMapper().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    CaseService(CaseStore cases, TxStore transactions) {
        this.cases = cases;
        this.transactions = transactions;
    }

    public PageOf<CaseItem> open(int page) {
        int p = Math.max(page, 0);
        List<CaseItem> items = cases.open(PAGE_SIZE, (long) p * PAGE_SIZE).stream().map(c -> item(c, false)).toList();
        return new PageOf<>(items, p, cases.countOpen());
    }

    public long countOpen() { return cases.countOpen(); }

    public long countLabelled() { return cases.countLabelled(new Filter(null, null, null, null, null)); }

    public PageOf<CaseItem> labelled(int page, Label label, Group group, String rulesLevel, String modelLevel, String version) {
        int p = Math.max(page, 0);
        Filter f = new Filter(label, group, rulesLevel, modelLevel, version);
        List<CaseItem> items = cases.labelled(f, PAGE_SIZE, (long) p * PAGE_SIZE).stream().map(c -> item(c, true)).toList();
        return new PageOf<>(items, p, cases.countLabelled(f));
    }

    public CaseDetail get(UUID transactionId) {
        CaseRow c = find(transactionId);
        return new CaseDetail(c.transactionId(), c.amount(), c.fee(), c.createdAt(), evidence(features(c)), history(c),
                c.firstLabel() == null ? null : reveal(c));
    }

    public Reveal label(UUID transactionId, UUID admin, Label label, String note, boolean correction) {
        if (label == null) throw invalid("Vui lòng chọn một nhãn");
        String text = note == null || note.isBlank() ? null : note.trim();
        if (text != null && text.length() > MAX_NOTE) throw invalid("Ghi chú dài tối đa " + MAX_NOTE + " ký tự");
        find(transactionId);   // the same 404 for "unknown" and "not a case"
        return transactions.withLock(transactionId, t -> {   // two labellers are serialised on the transaction row
            CaseRow c = find(transactionId);
            boolean first = c.firstLabel() == null;
            if (first && correction) throw conflict("NOT_LABELLED", "Hồ sơ này chưa có nhãn để sửa");
            if (!first && !correction) throw conflict("ALREADY_LABELLED", "Hồ sơ này vừa được người khác gán nhãn");
            cases.insertLabel(transactionId, c.evaluationId(), label, first, text, admin, Instant.now());
            return reveal(find(transactionId));
        });
    }

    public ComparisonView compare(String model) {
        return Comparison.of(cases.allLabelled().stream().map(c -> new Comparison.Row(c.firstLabel(), c.rules().level(),
                c.model().level(), c.rules().name(), c.model().name())).toList(), model);
    }

    /** One line per labelled case, for retraining. No note, no account. */
    public String csv() {
        StringBuilder out = new StringBuilder("transaction_id,evaluated_at,").append(String.join(",", EXPORTED))
                .append(",rules_model,rules_score,rules_level,ml_model,ml_score,ml_level,first_label,current_label\n");
        for (CaseRow c : cases.allLabelled()) {
            List<String> cells = new ArrayList<>(List.of(c.transactionId().toString(), c.evaluatedAt().toString()));
            JsonNode f = features(c);
            for (String name : EXPORTED) cells.add(cell(f.path(name)));
            for (Scored s : List.of(c.rules(), c.model())) {
                cells.add(s.name());
                cells.add(plain(s.score()));
                cells.add(s.level());
            }
            cells.add(c.firstLabel().name());
            cells.add(c.currentLabel().name());
            out.append(String.join(",", cells)).append('\n');
        }
        return out.toString();
    }

    private CaseRow find(UUID transactionId) {
        return cases.find(transactionId)
                .orElseThrow(() -> ApiException.notFound("CASE_NOT_FOUND", "Không tìm thấy hồ sơ trong hàng chờ"));
    }

    private CaseItem item(CaseRow c, boolean revealed) {
        return new CaseItem(c.transactionId(), c.amount(), c.createdAt(), bool(features(c).path("newRecipient")),
                revealed ? c.currentLabel() : null, revealed ? c.group() : null);
    }

    private Reveal reveal(CaseRow c) {
        List<LabelEntry> labels = cases.labels(c.transactionId());
        return new Reveal(c.group(), side(c.rules(), c.currentLabel()), side(c.model(), c.currentLabel()), c.status(),
                c.stepUp(), labels);
    }

    private static Side side(Scored s, Label label) {
        return new Side(s.name(), s.score(), s.level(), s.reasons(), Comparison.verdict(s.level(), label));
    }

    /** Recipients are lettered in the order they appear; the same letter elsewhere is somebody else. */
    private List<PastTransfer> history(CaseRow c) {
        Map<UUID, String> letters = new LinkedHashMap<>();
        List<PastTransfer> result = new ArrayList<>();
        for (Completed p : cases.history(c.initiator(), c.createdAt().minus(HISTORY), c.createdAt(), HISTORY_SIZE)) {
            String recipient = letters.computeIfAbsent(p.receiverWallet(), w -> "Người nhận " + (char) ('A' + letters.size()));
            result.add(new PastTransfer(p.at(), p.amount(), recipient, p.receiverWallet().equals(c.receiverWallet())));
        }
        return result;
    }

    private static Evidence evidence(JsonNode f) {
        return new Evidence(bool(f.path("newRecipient")), balanceLeftPercent(f), real(f.path("amountToAvg30d")),
                whole(f.path("txCountLastHour")), money(f.path("amountLast24h")), whole(f.path("distinctRecipients24h")),
                whole(f.path("distinctSendersToReceiver24h")), whole(f.path("accountAgeDays")),
                real(f.path("minutesSinceLastDeposit")));
    }

    private static Double balanceLeftPercent(JsonNode f) {
        BigDecimal balance = money(f.path("senderBalance")), amount = money(f.path("amount")), fee = money(f.path("fee"));
        if (balance == null || balance.signum() <= 0 || amount == null) return null;
        return balance.subtract(amount).subtract(fee == null ? BigDecimal.ZERO : fee).multiply(BigDecimal.valueOf(100))
                .divide(balance, 1, RoundingMode.HALF_UP).doubleValue();
    }

    private JsonNode features(CaseRow c) {
        try {
            JsonNode f = json.readTree(c.features());
            // FDS was given 0 because Auth did not answer (RiskEvaluationRecorder); that is not a brand-new account.
            if (f instanceof ObjectNode o && "false".equals(o.path("accountAgeKnown").asText())) o.putNull("accountAgeDays");
            return f;
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("features of evaluation " + c.evaluationId() + " are not JSON", e);
        }
    }

    // A missing or null feature means "unknown" and must not turn into 0.
    private static Boolean bool(JsonNode n) { return n.isBoolean() ? n.booleanValue() : null; }
    private static Integer whole(JsonNode n) { return n.isNumber() ? n.intValue() : null; }
    private static Double real(JsonNode n) { return n.isNumber() ? n.doubleValue() : null; }
    private static BigDecimal money(JsonNode n) { return n.isNumber() ? n.decimalValue() : null; }

    private static String cell(JsonNode n) { return n.isNumber() ? plain(n.decimalValue()) : n.isBoolean() ? n.asText() : ""; }

    private static String plain(BigDecimal d) { return d == null ? "" : d.stripTrailingZeros().toPlainString(); }

    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", message);
    }

    private static ApiException conflict(String code, String message) {
        return new ApiException(HttpStatus.CONFLICT, code, message);
    }
}
