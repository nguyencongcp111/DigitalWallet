package com.digitalwallet.payment.client;

import com.digitalwallet.payment.config.PaymentProperties;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class WalletClient {
    public record WalletInfo(UUID walletId, UUID accountId, String walletNumber, BigDecimal balance, String status) {
        public boolean active() { return "ACTIVE".equals(status); }
    }

    private final RestClient client;

    public WalletClient(PaymentProperties props) {
        this.client = Remote.client(props.services().walletUrl(), 2000, 10000, props.internalToken());
    }

    public WalletInfo byAccount(UUID accountId) {
        return Remote.call("wallet-ledger-service", () ->
                client.get().uri("/internal/wallets/by-account/{id}", accountId).retrieve().body(WalletInfo.class));
    }

    public WalletInfo byId(UUID walletId) {
        return Remote.call("wallet-ledger-service", () ->
                client.get().uri("/internal/wallets/{id}", walletId).retrieve().body(WalletInfo.class));
    }

    public WalletInfo byNumber(String walletNumber) {
        return Remote.call("wallet-ledger-service", () ->
                client.get().uri("/internal/wallets/by-number/{n}", walletNumber).retrieve().body(WalletInfo.class));
    }

    /** Idempotent on transactionId. */
    public void transfer(UUID txId, UUID sender, UUID receiver, BigDecimal amount, BigDecimal fee) {
        Remote.call("wallet-ledger-service", () -> client.post().uri("/internal/ledger/transfers")
                .body(Map.of("transactionId", txId, "senderWalletId", sender, "receiverWalletId", receiver,
                        "amount", amount, "fee", fee))
                .retrieve().toBodilessEntity());
    }

    /** Idempotent on transactionId. */
    public void deposit(UUID txId, UUID walletId, BigDecimal amount) {
        Remote.call("wallet-ledger-service", () -> client.post().uri("/internal/ledger/deposits")
                .body(Map.of("transactionId", txId, "walletId", walletId, "amount", amount))
                .retrieve().toBodilessEntity());
    }
}
