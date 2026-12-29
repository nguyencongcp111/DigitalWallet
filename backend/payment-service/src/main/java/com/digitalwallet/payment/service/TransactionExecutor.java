package com.digitalwallet.payment.service;

import com.digitalwallet.payment.client.BpsClient;
import com.digitalwallet.payment.client.RemoteBusinessException;
import com.digitalwallet.payment.client.RemoteUnavailableException;
import com.digitalwallet.payment.client.WalletClient;
import com.digitalwallet.payment.domain.LinkedBankAccount;
import com.digitalwallet.payment.domain.LinkedBankAccountRepository;
import com.digitalwallet.payment.domain.Transaction;
import com.digitalwallet.payment.domain.TransactionStatus;
import com.digitalwallet.payment.domain.TransactionType;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Executes a PROCESSING transaction. Every downstream call is idempotent on the transaction id,
 * so this method can safely be re-run (by the reconciler) when an earlier attempt ended with an
 * unknown outcome (timeout, crash). On unknown outcome the transaction simply stays PROCESSING.
 */
@Service
public class TransactionExecutor {
    private static final Logger log = LoggerFactory.getLogger(TransactionExecutor.class);

    private final TxStore store;
    private final WalletClient wallets;
    private final BpsClient bps;
    private final LinkedBankAccountRepository banks;

    public TransactionExecutor(TxStore store, WalletClient wallets, BpsClient bps, LinkedBankAccountRepository banks) {
        this.store = store;
        this.wallets = wallets;
        this.bps = bps;
        this.banks = banks;
    }

    public void execute(UUID txId) {
        Transaction tx = store.get(txId);
        if (tx.getStatus() != TransactionStatus.PROCESSING) return;
        if (tx.getType() == TransactionType.TRANSFER) executeTransfer(tx);
        else executeDeposit(tx);
    }

    private void executeTransfer(Transaction tx) {
        try {
            // Wallet & Ledger re-checks the balance and applies balance + ledger atomically.
            wallets.transfer(tx.getId(), tx.getSenderWalletId(), tx.getReceiverWalletId(), tx.getAmount(), tx.getFee());
            complete(tx.getId());
        } catch (RemoteBusinessException e) {
            fail(tx.getId(), e.getCode(), e.getMessage());
        } catch (RemoteUnavailableException e) {
            log.warn("Transfer {} outcome unknown, will reconcile: {}", tx.getId(), e.getMessage());
        }
    }

    private void executeDeposit(Transaction tx) {
        LinkedBankAccount bank = banks.findById(tx.getLinkedBankAccountId()).orElse(null);
        if (bank == null) {
            fail(tx.getId(), "BANK_ACCOUNT_NOT_FOUND", "Không tìm thấy tài khoản ngân hàng liên kết");
            return;
        }
        // 1) Money must actually leave the (simulated) bank before the wallet is credited.
        if (tx.getBankReference() == null) {
            BpsClient.PaymentResponse p;
            try {
                // Unlinked (audit BH-14): never charge, but an earlier attempt may have done so and lost the reply. Ask.
                p = bank.isActive()
                        ? bps.charge(tx.getId(), bank.getBankCode(), bank.getAccountNumber(), tx.getAmount(), tx.getDescription())
                        : bps.payment(tx.getId());
            } catch (RemoteBusinessException e) {
                if (!bank.isActive()) {
                    if ("PAYMENT_NOT_FOUND".equals(e.getCode())) {
                        fail(tx.getId(), "BANK_ACCOUNT_UNLINKED", "Tài khoản ngân hàng đã bị huỷ liên kết");
                    } else {
                        log.warn("Deposit {} bank did not say whether it was charged: {}", tx.getId(), e.getMessage());
                    }
                    return;
                }
                fail(tx.getId(), "BANK_REJECTED", e.getMessage());
                return;
            } catch (RemoteUnavailableException e) {
                log.warn("Deposit {} bank charge outcome unknown, will reconcile: {}", tx.getId(), e.getMessage());
                return;
            }
            if ("REFUNDED".equals(p.status())) {
                fail(tx.getId(), "DEPOSIT_REVERSED", "Giao dịch đã được hoàn tiền về ngân hàng");
                return;
            }
            if (!"SUCCEEDED".equals(p.status())) {
                fail(tx.getId(), p.failureCode() == null ? "BANK_PAYMENT_FAILED" : p.failureCode(),
                        p.reason() == null ? "Ngân hàng từ chối thanh toán" : p.reason());
                return;
            }
            store.withLock(tx.getId(), t -> {
                if (t.getBankReference() == null) t.recordBankReference(p.reference());
                return null;
            });
        }
        // 2) Credit the wallet (idempotent).
        try {
            wallets.deposit(tx.getId(), tx.getReceiverWalletId(), tx.getAmount());
            complete(tx.getId());
        } catch (RemoteBusinessException e) {
            // The bank was charged but the wallet refused the credit: give the money back.
            try {
                bps.refund(tx.getId());
                fail(tx.getId(), "DEPOSIT_REVERSED",
                        "Không thể ghi có vào ví (" + e.getMessage() + "), tiền đã được hoàn về ngân hàng");
            } catch (Exception refundError) {
                log.error("Deposit {} refund pending, will retry: {}", tx.getId(), refundError.getMessage());
            }
        } catch (RemoteUnavailableException e) {
            log.warn("Deposit {} wallet credit outcome unknown, will reconcile: {}", tx.getId(), e.getMessage());
        }
    }

    private void complete(UUID id) {
        store.withLock(id, t -> {
            if (t.getStatus() == TransactionStatus.PROCESSING) t.complete();
            return null;
        });
    }

    private void fail(UUID id, String code, String reason) {
        store.withLock(id, t -> {
            if (t.getStatus() == TransactionStatus.PROCESSING) t.fail(code, reason);
            return null;
        });
    }
}
