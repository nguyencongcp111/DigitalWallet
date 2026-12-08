package com.digitalwallet.wallet.web;

import com.digitalwallet.wallet.service.WalletDto;
import com.digitalwallet.wallet.service.WalletService;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

/** Public API (via gateway). X-Account-Id is set by the API Gateway from the verified JWT. */
@RestController
@RequestMapping("/api/wallets")
public class WalletController {
    private final WalletService walletService;

    public WalletController(WalletService walletService) { this.walletService = walletService; }

    @GetMapping("/me")
    public WalletDto myWallet(@RequestHeader("X-Account-Id") UUID accountId) {
        return walletService.byAccount(accountId);
    }

    @GetMapping("/me/reconciliation")
    public Map<String, Object> reconcile(@RequestHeader("X-Account-Id") UUID accountId) {
        return walletService.reconcile(accountId);
    }
}
