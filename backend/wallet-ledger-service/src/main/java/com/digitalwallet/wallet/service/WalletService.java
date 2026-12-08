package com.digitalwallet.wallet.service;

import com.digitalwallet.wallet.common.ApiException;
import com.digitalwallet.wallet.domain.LedgerAccount;
import com.digitalwallet.wallet.domain.Wallet;
import com.digitalwallet.wallet.repository.LedgerAccountRepository;
import com.digitalwallet.wallet.repository.LedgerEntryRepository;
import com.digitalwallet.wallet.repository.WalletRepository;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WalletService {
    private static final SecureRandom RANDOM = new SecureRandom();

    private final WalletRepository wallets;
    private final LedgerAccountRepository ledgerAccounts;
    private final LedgerEntryRepository entries;

    public WalletService(WalletRepository wallets, LedgerAccountRepository ledgerAccounts,
                         LedgerEntryRepository entries) {
        this.wallets = wallets;
        this.ledgerAccounts = ledgerAccounts;
        this.entries = entries;
    }

    /** Idempotent: an account owns exactly one wallet. */
    @Transactional
    public WalletDto createForAccount(UUID accountId) {
        return wallets.findByAccountId(accountId).map(WalletDto::of).orElseGet(() -> {
            String number = newWalletNumber();
            LedgerAccount la = ledgerAccounts.save(new LedgerAccount(UUID.randomUUID(),
                    "WALLET_" + number, "Ví " + number, LedgerAccount.Type.LIABILITY));
            return WalletDto.of(wallets.save(new Wallet(UUID.randomUUID(), accountId, la.getId(), number)));
        });
    }

    @Transactional(readOnly = true)
    public WalletDto byAccount(UUID accountId) {
        return wallets.findByAccountId(accountId).map(WalletDto::of)
                .orElseThrow(() -> ApiException.notFound("WALLET_NOT_FOUND", "Không tìm thấy ví của người dùng"));
    }

    @Transactional(readOnly = true)
    public WalletDto byId(UUID walletId) {
        return wallets.findById(walletId).map(WalletDto::of)
                .orElseThrow(() -> ApiException.notFound("WALLET_NOT_FOUND", "Không tìm thấy ví"));
    }

    @Transactional(readOnly = true)
    public WalletDto byNumber(String number) {
        return wallets.findByWalletNumber(number).map(WalletDto::of)
                .orElseThrow(() -> ApiException.notFound("WALLET_NOT_FOUND", "Số ví không tồn tại"));
    }

    /** Compare the stored balance with the balance derived from the ledger. */
    @Transactional(readOnly = true)
    public Map<String, Object> reconcile(UUID accountId) {
        Wallet w = wallets.findByAccountId(accountId)
                .orElseThrow(() -> ApiException.notFound("WALLET_NOT_FOUND", "Không tìm thấy ví của người dùng"));
        BigDecimal ledger = entries.creditNormalBalance(w.getLedgerAccountId());
        return Map.of("walletNumber", w.getWalletNumber(), "balance", w.getBalance(),
                "ledgerBalance", ledger, "matched", w.getBalance().compareTo(ledger) == 0);
    }

    private String newWalletNumber() {
        for (int i = 0; i < 20; i++) {
            String n = String.valueOf(1 + RANDOM.nextInt(9)) + String.format("%09d", RANDOM.nextInt(1_000_000_000));
            if (!wallets.existsByWalletNumber(n)) return n;
        }
        throw new IllegalStateException("Could not allocate a wallet number");
    }
}
