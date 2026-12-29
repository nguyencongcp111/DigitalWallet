package com.digitalwallet.payment.admin;

import com.digitalwallet.payment.admin.AdminViews.Outcome;
import com.digitalwallet.payment.admin.AdminViews.StuckItem;
import com.digitalwallet.payment.admin.AdminViews.Summary;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Stuck transactions and the numbers next to the menu. */
@RestController
@RequestMapping("/api/admin")
public class AdminStuckController {
    private final StuckService stuck;
    private final CaseService cases;

    public AdminStuckController(StuckService stuck, CaseService cases) {
        this.stuck = stuck;
        this.cases = cases;
    }

    @GetMapping("/summary")
    public Summary summary() { return new Summary(cases.countOpen(), cases.countLabelled(), stuck.count()); }

    @GetMapping("/stuck")
    public List<StuckItem> list() { return stuck.list(); }

    @GetMapping("/stuck/{transactionId}")
    public Outcome outcome(@PathVariable UUID transactionId) { return stuck.outcome(transactionId); }

    @PostMapping("/stuck/{transactionId}/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Outcome retry(@RequestHeader("X-Account-Id") UUID admin, @PathVariable UUID transactionId) {
        stuck.retry(transactionId, admin);
        return new Outcome("PROCESSING", null);
    }
}
