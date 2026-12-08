package com.digitalwallet.payment.service;

import com.digitalwallet.payment.client.WalletClient;
import com.digitalwallet.payment.domain.Transaction;
import com.digitalwallet.payment.domain.TransactionRepository;
import com.digitalwallet.payment.domain.TransactionStatus;
import com.digitalwallet.payment.domain.TransactionType;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/** UC04 (history) and UC05 (detail). */
@Service
public class HistoryService {
    public record PageView(List<TransactionView> items, int page, int size, long totalItems, int totalPages) {}

    private final TransactionRepository txs;
    private final WalletClient wallets;
    private final TransactionViews views;

    public HistoryService(TransactionRepository txs, WalletClient wallets, TransactionViews views) {
        this.txs = txs;
        this.wallets = wallets;
        this.views = views;
    }

    public PageView history(UUID accountId, TransactionType type, int page, int size) {
        UUID walletId = PaymentFlowService.remote(() -> wallets.byAccount(accountId)).walletId();
        Page<Transaction> p = txs.history(accountId, walletId, type,
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100)));
        return new PageView(p.getContent().stream().map(t -> views.of(t, accountId)).toList(),
                p.getNumber(), p.getSize(), p.getTotalElements(), p.getTotalPages());
    }

    public TransactionView detail(UUID accountId, UUID txId) {
        Transaction t = txs.findById(txId).orElseThrow(TxStore::notFound);
        if (t.getInitiatorAccountId().equals(accountId)) return views.of(t, accountId);
        UUID walletId = PaymentFlowService.remote(() -> wallets.byAccount(accountId)).walletId();
        if (t.getReceiverWalletId().equals(walletId) && t.getStatus() == TransactionStatus.COMPLETED) {
            return views.of(t, accountId);
        }
        throw TxStore.notFound();
    }
}
