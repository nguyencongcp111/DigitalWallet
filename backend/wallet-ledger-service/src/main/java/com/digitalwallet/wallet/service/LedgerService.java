package com.digitalwallet.wallet.service;

import com.digitalwallet.wallet.common.ApiException;
import com.digitalwallet.wallet.domain.LedgerEntry;
import com.digitalwallet.wallet.domain.LedgerPosting;
import com.digitalwallet.wallet.domain.Wallet;
import com.digitalwallet.wallet.repository.LedgerEntryRepository;
import com.digitalwallet.wallet.repository.LedgerPostingRepository;
import com.digitalwallet.wallet.repository.WalletRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The only place balances change. Each operation updates balances and writes the ledger
 * entries inside one database transaction (commit or rollback together), re-checks the
 * balance at execution time, and is idempotent on the Payment transaction id.
 */
@Service
public class LedgerService {
    public record PostingResult(UUID transactionId, String result, Map<UUID, BigDecimal> balances) {}

    private final WalletRepository wallets;
    private final LedgerPostingRepository postings;
    private final LedgerEntryRepository entries;

    public LedgerService(WalletRepository wallets, LedgerPostingRepository postings, LedgerEntryRepository entries) {
        this.wallets = wallets;
        this.postings = postings;
        this.entries = entries;
    }

    @Transactional
    public PostingResult transfer(UUID txId, UUID senderWalletId, UUID receiverWalletId,
                                  BigDecimal amount, BigDecimal fee) {
        requirePositive(amount);
        if (fee == null) fee = BigDecimal.ZERO;
        if (fee.signum() < 0) throw ApiException.business("INVALID_FEE", "Phí không hợp lệ");
        if (senderWalletId.equals(receiverWalletId)) {
            throw ApiException.business("SAME_WALLET", "Không thể chuyển tiền cho chính ví của mình");
        }

        // Lock in a fixed order (by id) so two opposite transfers cannot deadlock.
        boolean senderFirst = senderWalletId.compareTo(receiverWalletId) < 0;
        Wallet first = lock(senderFirst ? senderWalletId : receiverWalletId);
        Wallet second = lock(senderFirst ? receiverWalletId : senderWalletId);
        Wallet sender = senderFirst ? first : second;
        Wallet receiver = senderFirst ? second : first;

        if (postings.existsById(txId)) {   // checked under the wallet locks
            return new PostingResult(txId, "ALREADY_APPLIED", balances(sender, receiver));
        }
        if (!sender.isActive()) throw ApiException.business("SENDER_WALLET_INACTIVE", "Ví nguồn đang bị khóa");
        if (!receiver.isActive()) throw ApiException.business("RECEIVER_WALLET_INACTIVE", "Ví nhận không hoạt động");

        BigDecimal total = amount.add(fee);
        if (sender.getBalance().compareTo(total) < 0) {
            throw ApiException.business("INSUFFICIENT_BALANCE", "Số dư không đủ để thực hiện giao dịch");
        }

        List<LedgerEntry> lines = LedgerPostingRules.transfer(txId, sender.getLedgerAccountId(),
                receiver.getLedgerAccountId(), amount, fee);
        postings.saveAndFlush(new LedgerPosting(txId, LedgerPosting.Type.TRANSFER));
        entries.saveAll(lines);
        sender.debit(total);
        receiver.credit(amount);
        return new PostingResult(txId, "APPLIED", balances(sender, receiver));
    }

    @Transactional
    public PostingResult deposit(UUID txId, UUID walletId, BigDecimal amount) {
        requirePositive(amount);
        Wallet wallet = lock(walletId);
        if (postings.existsById(txId)) {
            return new PostingResult(txId, "ALREADY_APPLIED", balances(wallet));
        }
        if (!wallet.isActive()) throw ApiException.business("RECEIVER_WALLET_INACTIVE", "Ví nhận không hoạt động");

        List<LedgerEntry> lines = LedgerPostingRules.deposit(txId, wallet.getLedgerAccountId(), amount);
        postings.saveAndFlush(new LedgerPosting(txId, LedgerPosting.Type.DEPOSIT));
        entries.saveAll(lines);
        wallet.credit(amount);
        return new PostingResult(txId, "APPLIED", balances(wallet));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> posting(UUID txId) {
        LedgerPosting p = postings.findById(txId)
                .orElseThrow(() -> ApiException.notFound("POSTING_NOT_FOUND", "Giao dịch chưa được ghi sổ"));
        List<Map<String, Object>> lines = entries.findByTransactionId(txId).stream()
                .map(e -> Map.<String, Object>of("ledgerAccountId", e.getLedgerAccountId(),
                        "entryType", e.getEntryType().name(), "amount", e.getAmount()))
                .toList();
        return Map.of("transactionId", txId, "postingType", p.getPostingType().name(),
                "createdAt", p.getCreatedAt(), "entries", lines);
    }

    /** System-wide integrity check: debits == credits and every wallet matches its ledger. */
    @Transactional(readOnly = true)
    public Map<String, Object> integrity() {
        BigDecimal debit = entries.totalByType(LedgerEntry.Type.DEBIT);
        BigDecimal credit = entries.totalByType(LedgerEntry.Type.CREDIT);
        long walletMismatch = entries.countWalletsOutOfBalance();
        long unbalancedTx = entries.countUnbalancedTransactions();
        return Map.of("totalDebit", debit, "totalCredit", credit,
                "walletsOutOfBalance", walletMismatch, "unbalancedTransactions", unbalancedTx,
                "ok", debit.compareTo(credit) == 0 && walletMismatch == 0 && unbalancedTx == 0);
    }

    private Wallet lock(UUID id) {
        return wallets.lockById(id).orElseThrow(() -> ApiException.notFound("WALLET_NOT_FOUND", "Không tìm thấy ví"));
    }

    private static void requirePositive(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            throw ApiException.business("INVALID_AMOUNT", "Số tiền phải lớn hơn 0");
        }
    }

    private static Map<UUID, BigDecimal> balances(Wallet... ws) {
        java.util.LinkedHashMap<UUID, BigDecimal> m = new java.util.LinkedHashMap<>();
        for (Wallet w : ws) m.put(w.getId(), w.getBalance());
        return m;
    }
}
