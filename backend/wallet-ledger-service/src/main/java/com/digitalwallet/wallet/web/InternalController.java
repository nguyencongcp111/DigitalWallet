package com.digitalwallet.wallet.web;

import com.digitalwallet.wallet.service.LedgerService;
import com.digitalwallet.wallet.service.WalletDto;
import com.digitalwallet.wallet.service.WalletService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

/** Service-to-service API, protected by X-Internal-Token and not routed by the gateway. */
@RestController
@RequestMapping("/internal")
public class InternalController {
    public record CreateWalletRequest(@NotNull UUID accountId) {}
    public record TransferRequest(@NotNull UUID transactionId, @NotNull UUID senderWalletId,
                                  @NotNull UUID receiverWalletId, @NotNull @Positive BigDecimal amount,
                                  @PositiveOrZero BigDecimal fee) {}
    public record DepositRequest(@NotNull UUID transactionId, @NotNull UUID walletId,
                                 @NotNull @Positive BigDecimal amount) {}

    private final WalletService walletService;
    private final LedgerService ledgerService;

    public InternalController(WalletService walletService, LedgerService ledgerService) {
        this.walletService = walletService;
        this.ledgerService = ledgerService;
    }

    @PostMapping("/wallets")
    public WalletDto create(@Valid @RequestBody CreateWalletRequest req) {
        return walletService.createForAccount(req.accountId());
    }

    @GetMapping("/wallets/{walletId}")
    public WalletDto byId(@PathVariable UUID walletId) { return walletService.byId(walletId); }

    @GetMapping("/wallets/by-account/{accountId}")
    public WalletDto byAccount(@PathVariable UUID accountId) { return walletService.byAccount(accountId); }

    @GetMapping("/wallets/by-number/{walletNumber}")
    public WalletDto byNumber(@PathVariable String walletNumber) { return walletService.byNumber(walletNumber); }

    @PostMapping("/ledger/transfers")
    public LedgerService.PostingResult transfer(@Valid @RequestBody TransferRequest r) {
        return ledgerService.transfer(r.transactionId(), r.senderWalletId(), r.receiverWalletId(),
                r.amount(), r.fee() == null ? BigDecimal.ZERO : r.fee());
    }

    @PostMapping("/ledger/deposits")
    public LedgerService.PostingResult deposit(@Valid @RequestBody DepositRequest r) {
        return ledgerService.deposit(r.transactionId(), r.walletId(), r.amount());
    }

    @GetMapping("/ledger/postings/{transactionId}")
    public Map<String, Object> posting(@PathVariable UUID transactionId) {
        return ledgerService.posting(transactionId);
    }

    @GetMapping("/ledger/integrity")
    public Map<String, Object> integrity() { return ledgerService.integrity(); }
}
