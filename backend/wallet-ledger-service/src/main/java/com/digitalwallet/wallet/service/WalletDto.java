package com.digitalwallet.wallet.service;

import com.digitalwallet.wallet.domain.Wallet;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record WalletDto(UUID walletId, UUID accountId, String walletNumber, BigDecimal balance,
                        String status, Instant createdAt, Instant updatedAt) {
    public static WalletDto of(Wallet w) {
        return new WalletDto(w.getId(), w.getAccountId(), w.getWalletNumber(), w.getBalance(),
                w.getStatus().name(), w.getCreatedAt(), w.getUpdatedAt());
    }
}
