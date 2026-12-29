package com.digitalwallet.payment.admin;

import com.digitalwallet.payment.admin.AdminViews.CaseDetail;
import com.digitalwallet.payment.admin.AdminViews.CaseItem;
import com.digitalwallet.payment.admin.AdminViews.ComparisonView;
import com.digitalwallet.payment.admin.AdminViews.Group;
import com.digitalwallet.payment.admin.AdminViews.Label;
import com.digitalwallet.payment.admin.AdminViews.PageOf;
import com.digitalwallet.payment.admin.AdminViews.Reveal;
import com.digitalwallet.payment.common.ApiException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Labelling and comparison. The ADMIN role is checked by the gateway and by AdminRoleFilter. */
@RestController
@RequestMapping("/api/admin")
public class AdminCaseController {
    public record LabelRequest(Label label, String note, boolean correction) {}

    private final CaseService cases;

    public AdminCaseController(CaseService cases) { this.cases = cases; }

    /** {@code rules} and {@code model} are risk levels, {@code version} is a model name such as "wallet-rf:1.1.0". */
    @GetMapping("/cases")
    public PageOf<CaseItem> list(@RequestParam(defaultValue = "open") String state, @RequestParam(defaultValue = "0") int page,
                                 @RequestParam(required = false) Label label, @RequestParam(required = false) Group group,
                                 @RequestParam(required = false) String rules, @RequestParam(required = false) String model,
                                 @RequestParam(required = false) String version) {
        return switch (state) {
            case "open" -> cases.open(page);
            case "labelled" -> cases.labelled(page, label, group, rules, model, version);
            default -> throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "state phải là open hoặc labelled");
        };
    }

    @GetMapping("/cases/{transactionId}")
    public CaseDetail get(@PathVariable UUID transactionId) { return cases.get(transactionId); }

    @PostMapping("/cases/{transactionId}/labels")
    public Reveal label(@RequestHeader("X-Account-Id") UUID admin, @PathVariable UUID transactionId,
                        @RequestBody LabelRequest body) {
        return cases.label(transactionId, admin, body.label(), body.note(), body.correction());
    }

    @GetMapping("/comparison")
    public ComparisonView comparison(@RequestParam(required = false) String version) { return cases.compare(version); }

    @GetMapping("/labels.csv")
    public ResponseEntity<String> csv() {
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"labels.csv\"").body(cases.csv());
    }
}
