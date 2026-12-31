package com.digitalwallet.payment.service;

import com.digitalwallet.payment.client.WalletClient;
import com.digitalwallet.payment.common.ApiException;
import com.digitalwallet.payment.domain.Transaction;
import com.digitalwallet.payment.domain.TransactionRepository;
import com.digitalwallet.payment.domain.TransactionStatus;
import com.digitalwallet.payment.domain.TransactionType;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** UC04 (history) and UC05 (detail). */
@Service
public class HistoryService {
    public record PageView(List<TransactionView> items, int page, int size, long totalItems, int totalPages) {}
    public record MonthTotal(String month, BigDecimal in, BigDecimal out) {}

    private static final int MAX_MONTHS = 24;

    private final TransactionRepository txs;
    private final WalletClient wallets;
    private final TransactionViews views;
    private final ZoneId zone;

    public HistoryService(TransactionRepository txs, WalletClient wallets, TransactionViews views,
                          @Value("${app.zone}") String zone) {
        this.txs = txs;
        this.wallets = wallets;
        this.views = views;
        this.zone = ZoneId.of(zone);
    }

    public PageView history(UUID accountId, TransactionType type, int page, int size) {
        UUID walletId = PaymentFlowService.remote(() -> wallets.byAccount(accountId)).walletId();
        Page<Transaction> p = txs.history(accountId, walletId, type,
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100)));
        return new PageView(p.getContent().stream().map(t -> views.of(t, accountId)).toList(),
                p.getNumber(), p.getSize(), p.getTotalElements(), p.getTotalPages());
    }

    /** Money in and out per calendar month of {@code app.zone}, newest first; out includes the fee. */
    public List<MonthTotal> summary(UUID accountId, int months) {
        return summary(accountId, months, YearMonth.now(zone));
    }

    List<MonthTotal> summary(UUID accountId, int months, YearMonth current) {
        if (months < 1 || months > MAX_MONTHS) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "months: Số tháng từ 1 đến " + MAX_MONTHS);
        }
        UUID walletId = PaymentFlowService.remote(() -> wallets.byAccount(accountId)).walletId();
        BigDecimal[] in = new BigDecimal[months], out = new BigDecimal[months];
        Arrays.fill(in, BigDecimal.ZERO);
        Arrays.fill(out, BigDecimal.ZERO);
        YearMonth first = current.minusMonths(months - 1);
        for (Transaction t : txs.completedSince(accountId, walletId, first.atDay(1).atStartOfDay(zone).toInstant())) {
            int i = (int) YearMonth.from(t.getCreatedAt().atZone(zone)).until(current, ChronoUnit.MONTHS);
            if (i < 0) continue;   // the month turned while this request was running
            if (t.getType() == TransactionType.TRANSFER && t.getInitiatorAccountId().equals(accountId)) {
                out[i] = out[i].add(t.getAmount()).add(t.getFee());
            } else {
                in[i] = in[i].add(t.getAmount());
            }
        }
        return IntStream.range(0, months)
                .mapToObj(i -> new MonthTotal(current.minusMonths(i).toString(), in[i], out[i])).toList();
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
