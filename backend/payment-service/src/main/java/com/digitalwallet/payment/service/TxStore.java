package com.digitalwallet.payment.service;

import com.digitalwallet.payment.common.ApiException;
import com.digitalwallet.payment.domain.Transaction;
import com.digitalwallet.payment.domain.TransactionRepository;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Short database transactions around a row lock. No DB transaction is ever held open
 * while waiting for the user (OTP) or for a remote service.
 */
@Component
public class TxStore {
    private final TransactionRepository repo;
    private final TransactionTemplate tt;

    public TxStore(TransactionRepository repo, PlatformTransactionManager tm) {
        this.repo = repo;
        this.tt = new TransactionTemplate(tm);
    }

    public Transaction get(UUID id) {
        return repo.findById(id).orElseThrow(TxStore::notFound);
    }

    public <R> R withLock(UUID id, Function<Transaction, R> fn) {
        return tt.execute(s -> fn.apply(repo.lockById(id).orElseThrow(TxStore::notFound)));
    }

    public static ApiException notFound() {
        return ApiException.notFound("TRANSACTION_NOT_FOUND", "Không tìm thấy giao dịch");
    }
}
