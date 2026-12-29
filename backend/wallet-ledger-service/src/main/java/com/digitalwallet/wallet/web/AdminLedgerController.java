package com.digitalwallet.wallet.web;

import com.digitalwallet.wallet.service.LedgerService;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Admin console: read-only. Balances only change through ledger postings, never from here. */
@RestController
public class AdminLedgerController {
    private final LedgerService ledger;

    public AdminLedgerController(LedgerService ledger) { this.ledger = ledger; }

    @GetMapping("/api/admin/ledger/integrity")
    public Map<String, Object> integrity() {
        Map<String, Object> result = new HashMap<>(ledger.integrity());
        result.put("checkedAt", Instant.now());
        return result;
    }
}
