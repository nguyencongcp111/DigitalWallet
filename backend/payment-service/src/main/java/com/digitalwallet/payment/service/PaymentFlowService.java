package com.digitalwallet.payment.service;

import com.digitalwallet.payment.client.AuthClient;
import com.digitalwallet.payment.client.RemoteBusinessException;
import com.digitalwallet.payment.client.RemoteUnavailableException;
import com.digitalwallet.payment.client.WalletClient;
import com.digitalwallet.payment.common.ApiException;
import com.digitalwallet.payment.config.PaymentProperties;
import com.digitalwallet.payment.domain.LinkedBankAccount;
import com.digitalwallet.payment.domain.LinkedBankAccountRepository;
import com.digitalwallet.payment.domain.Transaction;
import com.digitalwallet.payment.domain.TransactionRepository;
import com.digitalwallet.payment.domain.TransactionStatus;
import com.digitalwallet.payment.domain.TransactionType;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Orchestrates transfer (UC01) and deposit (UC07) flows, OTP (UC02) and step-up authentication.
 * Payment never changes balances itself: it asks Wallet & Ledger Service (and BPS for deposits).
 */
@Service
public class PaymentFlowService {
    private static final Logger log = LoggerFactory.getLogger(PaymentFlowService.class);

    public record RecipientInfo(String walletNumber, String fullName, boolean self) {}

    private final TransactionRepository txs;
    private final LinkedBankAccountRepository banks;
    private final TxStore store;
    private final WalletClient wallets;
    private final AuthClient auth;
    private final RiskService risk;
    private final TransactionExecutor executor;
    private final TransactionViews views;
    private final PaymentProperties props;
    private final IdempotencyService idempotency;
    public static final String STEP_UP_METHOD = "PASSWORD";
    private final AccountLocks locks;
    private final java.util.concurrent.Executor processing;

    /** Transfers that use (or reserve) the daily limit: everything not cancelled / expired / failed (audit BH-01). */
    static final List<TransactionStatus> DAILY_LIMIT_STATUSES = List.of(TransactionStatus.PENDING_OTP,
            TransactionStatus.OTP_VERIFIED, TransactionStatus.PENDING_STEP_UP, TransactionStatus.PROCESSING,
            TransactionStatus.COMPLETED, TransactionStatus.NEEDS_REVIEW);   // money may have moved: keep it counted

    public PaymentFlowService(TransactionRepository txs, LinkedBankAccountRepository banks, TxStore store,
                              WalletClient wallets, AuthClient auth, RiskService risk,
                              TransactionExecutor executor, TransactionViews views, PaymentProperties props,
                              IdempotencyService idempotency, AccountLocks locks,
                              @org.springframework.beans.factory.annotation.Qualifier("txProcessingExecutor")
                              java.util.concurrent.Executor processing) {
        this.txs = txs;
        this.banks = banks;
        this.store = store;
        this.wallets = wallets;
        this.auth = auth;
        this.risk = risk;
        this.executor = executor;
        this.views = views;
        this.props = props;
        this.idempotency = idempotency;
        this.locks = locks;
        this.processing = processing;
    }

    // ---------------------------------------------------------------- UC01: recipient lookup
    public RecipientInfo lookupRecipient(UUID accountId, String walletNumber) {
        WalletClient.WalletInfo w = recipientWallet(walletNumber);
        String name = remote(() -> auth.account(w.accountId())).fullName();
        return new RecipientInfo(w.walletNumber(), name.toUpperCase(Locale.ROOT), w.accountId().equals(accountId));
    }

    // ---------------------------------------------------------------- UC01: create transfer
    public TransactionView createTransfer(UUID accountId, String receiverWalletNumber, BigDecimal amount,
                                          String description, String idempotencyKey) {
        String desc = normalizeDescription(description);
        IdempotencyService.Claim claim = idempotency.claim(accountId, idempotencyKey, IdempotencyService.requestHash(
                "TRANSFER", canonical(amount), String.valueOf(receiverWalletNumber), desc == null ? "" : desc));
        if (claim.isReplay()) return resume(accountId, claim.existingTransactionId());
        Transaction tx;
        try {
            tx = idempotency.complete(claim, buildTransfer(accountId, receiverWalletNumber, amount, desc, idempotencyKey),
                    () -> reserveDailyLimit(accountId, amount));
        } catch (RuntimeException e) {
            idempotency.release(claim);   // validation / remote errors: the same key may be retried
            throw e;
        }
        return deliverFirstOtp(tx, accountId);
    }

    private Transaction buildTransfer(UUID accountId, String receiverWalletNumber, BigDecimal amount, String desc,
                                      String idempotencyKey) {
        AuthClient.AccountInfo me = remote(() -> auth.account(accountId));
        requireVerifiedEmail(me);   // first: an unverified email cannot receive the transaction OTP (BH-19)
        PaymentProperties.Limits l = props.limits();
        requireWholeVnd(amount);
        if (amount.compareTo(l.transferMin()) < 0 || amount.compareTo(l.transferMax()) > 0) {
            throw ApiException.business("AMOUNT_OUT_OF_RANGE", "Số tiền chuyển phải từ " + vnd(l.transferMin())
                    + " đến " + vnd(l.transferMax()));
        }
        WalletClient.WalletInfo sender = remote(() -> wallets.byAccount(accountId));
        WalletClient.WalletInfo receiver = recipientWallet(receiverWalletNumber);
        if (sender.walletId().equals(receiver.walletId())) {
            throw ApiException.business("SAME_WALLET", "Không thể chuyển tiền cho chính ví của mình");
        }
        if (!sender.active()) throw ApiException.business("SENDER_WALLET_INACTIVE", "Ví của bạn đang bị khóa");
        if (!receiver.active()) throw ApiException.business("RECEIVER_WALLET_INACTIVE", "Ví nhận không hoạt động");

        BigDecimal fee = l.transferFee();
        // Preliminary check only: the balance is re-checked atomically at execution time.
        if (sender.balance().compareTo(amount.add(fee)) < 0) {
            throw ApiException.business("INSUFFICIENT_BALANCE", "Số dư không đủ để thực hiện giao dịch");
        }
        checkDailyLimit(accountId, amount);   // early answer; the binding check runs again under the lock

        String receiverName = remote(() -> auth.account(receiver.accountId())).fullName().toUpperCase(Locale.ROOT);
        return Transaction.transfer(accountId, sender.walletId(), sender.walletNumber(),
                me.fullName().toUpperCase(Locale.ROOT), receiver.walletId(), receiver.walletNumber(), receiverName,
                amount, fee, desc, idempotencyKey);
    }

    /**
     * Daily transfer limit (audit BH-01). Pending transfers reserve their amount, so creating many PENDING_OTP
     * transfers and confirming them later cannot exceed the limit. Cancelled / expired / failed transfers free it.
     */
    private void checkDailyLimit(UUID accountId, BigDecimal amount) {
        BigDecimal max = props.limits().transferDailyMax();
        Instant startOfDay = LocalDate.now(props.zone()).atStartOfDay(props.zone()).toInstant();
        BigDecimal usedToday = txs.sumTransfers(accountId, DAILY_LIMIT_STATUSES, startOfDay);
        if (usedToday.add(amount).compareTo(max) > 0) {
            throw ApiException.business("DAILY_LIMIT_EXCEEDED", "Vượt hạn mức chuyển tiền trong ngày ("
                    + vnd(max) + "), đã dùng hoặc đang chờ xác nhận " + vnd(usedToday));
        }
    }

    /** Runs inside the insert's DB transaction: serialises concurrent creations for the same account. */
    private void reserveDailyLimit(UUID accountId, BigDecimal amount) {
        locks.lock(accountId);
        checkDailyLimit(accountId, amount);
    }

    // ---------------------------------------------------------------- UC07: create deposit
    public TransactionView createDeposit(UUID accountId, UUID linkedBankAccountId, BigDecimal amount,
                                         String description, String idempotencyKey) {
        String desc = normalizeDescription(description);
        IdempotencyService.Claim claim = idempotency.claim(accountId, idempotencyKey, IdempotencyService.requestHash(
                "DEPOSIT", canonical(amount), String.valueOf(linkedBankAccountId), desc == null ? "" : desc));
        if (claim.isReplay()) return resume(accountId, claim.existingTransactionId());
        Transaction tx;
        try {
            tx = idempotency.complete(claim, buildDeposit(accountId, linkedBankAccountId, amount, desc, idempotencyKey));
        } catch (RuntimeException e) {
            idempotency.release(claim);
            throw e;
        }
        return deliverFirstOtp(tx, accountId);
    }

    private Transaction buildDeposit(UUID accountId, UUID linkedBankAccountId, BigDecimal amount, String desc,
                                     String idempotencyKey) {
        AuthClient.AccountInfo me = remote(() -> auth.account(accountId));
        requireVerifiedEmail(me);   // first: an unverified email cannot receive the transaction OTP (BH-19)
        PaymentProperties.Limits l = props.limits();
        requireWholeVnd(amount);
        if (amount.compareTo(l.depositMin()) < 0 || amount.compareTo(l.depositMax()) > 0) {
            throw ApiException.business("AMOUNT_OUT_OF_RANGE", "Số tiền nạp phải từ " + vnd(l.depositMin())
                    + " đến " + vnd(l.depositMax()));
        }
        LinkedBankAccount bank = banks.findById(linkedBankAccountId)
                .filter(b -> b.getAccountId().equals(accountId) && b.isActive())
                .orElseThrow(() -> ApiException.business("BANK_ACCOUNT_NOT_FOUND",
                        "Tài khoản ngân hàng liên kết không hợp lệ"));
        WalletClient.WalletInfo wallet = remote(() -> wallets.byAccount(accountId));
        if (!wallet.active()) throw ApiException.business("RECEIVER_WALLET_INACTIVE", "Ví của bạn đang bị khóa");

        return Transaction.deposit(accountId, bank, wallet.walletId(), wallet.walletNumber(),
                me.fullName().toUpperCase(Locale.ROOT), amount, desc == null ? "Nạp tiền vào ví" : desc, idempotencyKey);
    }

    // ---------------------------------------------------------------- UC02: OTP
    /** UC12 for a transaction: Auth Service enforces cooldown / resend limits and invalidates the old code. */
    /** A user-initiated resend is a new request with its own key; a retried click reuses that key (A3). */
    public TransactionView resendOtp(UUID accountId, UUID txId, String clientKey) {
        Transaction tx = owned(accountId, txId);
        if (tx.getStatus() != TransactionStatus.PENDING_OTP) {
            throw ApiException.business("INVALID_STATE", "Giao dịch không ở trạng thái chờ OTP");
        }
        expireIfNeeded(tx);
        String key = "resend:" + txId + ":" + (clientKey == null ? UUID.randomUUID() : clientKey);
        TransactionView.Otp otp = remote(() -> issueOtp(tx, key));
        return views.of(store.get(txId), accountId).withOtp(otp);
    }

    /** UC13 for a transaction: Auth Service checks the challenge (purpose, account, expiry, attempts) and marks it USED. */
    public TransactionView verifyOtp(UUID accountId, UUID txId, String code) {
        Transaction tx = owned(accountId, txId);
        if (tx.getStatus() != TransactionStatus.PENDING_OTP) {
            throw ApiException.business("INVALID_STATE", "Giao dịch không ở trạng thái chờ OTP");
        }
        expireIfNeeded(tx);

        AuthClient.OtpVerification v = remote(() -> auth.verifyOtp(accountId, otpPurpose(tx), txId, code));
        switch (v.result()) {
            case "OK" -> {
                ApiException error = store.withLock(txId, t -> {
                    if (t.getStatus() != TransactionStatus.PENDING_OTP) {
                        return ApiException.business("INVALID_STATE", "Giao dịch không ở trạng thái chờ OTP");
                    }
                    t.moveTo(TransactionStatus.OTP_VERIFIED);
                    return null;
                });
                if (error != null) throw error;
            }
            case "INVALID" -> throw ApiException.business("OTP_INVALID",
                    "Mã OTP không đúng. Bạn còn " + v.remainingAttempts() + " lần thử");
            case "EXPIRED" -> throw ApiException.business("OTP_EXPIRED", "Mã OTP đã hết hạn, vui lòng gửi lại mã");
            case "ALREADY_USED" -> throw ApiException.business("OTP_ALREADY_USED", "Mã OTP đã được sử dụng");
            case "ATTEMPTS_EXCEEDED" -> {
                store.withLock(txId, t -> {
                    if (t.getStatus() == TransactionStatus.PENDING_OTP) {
                        t.fail("OTP_ATTEMPTS_EXCEEDED", "Nhập sai OTP quá số lần cho phép");
                    }
                    return null;
                });
                throw ApiException.business("OTP_ATTEMPTS_EXCEEDED",
                        "Nhập sai OTP quá số lần cho phép, giao dịch đã bị hủy");
            }
            case "OLD_EMAIL_CODE" -> throw ApiException.business("OTP_FROM_OLD_EMAIL",
                    "Mã này được gửi tới email cũ. Vui lòng bấm \"Gửi lại mã\" để nhận mã ở email hiện tại");
            default -> throw ApiException.business("OTP_NOT_FOUND", "Chưa có mã OTP hợp lệ, vui lòng gửi lại mã");
        }
        inBackground(txId, () -> continueAfterOtp(txId));   // audit BH-08: answer now, client polls the status
        return views.of(store.get(txId), accountId);
    }

    /** Risk evaluation after a valid OTP, then either step-up or execution. Also used by the reconciler. */
    public void continueAfterOtp(UUID txId) {
        Transaction tx = store.get(txId);
        if (tx.getStatus() != TransactionStatus.OTP_VERIFIED) return;
        RiskAssessment r = risk.assess(tx);
        TransactionStatus next = store.withLock(txId, t -> {
            if (t.getStatus() != TransactionStatus.OTP_VERIFIED) return null;
            t.recordRisk(r.evaluationStatus(), r.riskScore(), r.riskLevel(), String.join(",", r.reasons()),
                    r.model(), r.stepUpRequired());
            t.moveTo(r.stepUpRequired() ? TransactionStatus.PENDING_STEP_UP : TransactionStatus.PROCESSING);
            return t.getStatus();
        });
        if (next == TransactionStatus.PROCESSING) executor.execute(txId);
    }

    // ---------------------------------------------------------------- Step-up (option A: simulated face check)
    /**
     * Step-up for HIGH-risk transactions by re-entering the account password (audit BH-07, option B — replaces the
     * client-asserted simulated face check). The password is verified by Auth Service (BCrypt, throttled per account +
     * client IP); a wrong password leaves the transaction in PENDING_STEP_UP. {@code confirmed=false} cancels.
     */
    public TransactionView stepUp(UUID accountId, UUID txId, String password, boolean confirmed, String clientIp) {
        Transaction current = owned(accountId, txId);
        if (current.getStatus() != TransactionStatus.PENDING_STEP_UP) {
            throw ApiException.business("INVALID_STATE", "Giao dịch không yêu cầu xác thực bổ sung");
        }
        if (confirmed) {
            boolean valid = remote(() -> auth.verifyPassword(accountId, password, clientIp)).valid();
            if (!valid) throw ApiException.business("STEP_UP_FAILED", "Mật khẩu không đúng");
        }
        ApiException error = store.withLock(txId, t -> {
            if (t.getStatus() != TransactionStatus.PENDING_STEP_UP) {
                return ApiException.business("INVALID_STATE", "Giao dịch không yêu cầu xác thực bổ sung");
            }
            if (t.isExpired(props.transactionExpiryMinutes())) {
                t.end(TransactionStatus.EXPIRED, "TRANSACTION_EXPIRED", "Giao dịch đã hết hạn");
                return ApiException.business("TRANSACTION_EXPIRED", "Giao dịch đã hết hạn, vui lòng tạo lại");
            }
            if (!confirmed) {
                t.end(TransactionStatus.CANCELLED, "STEP_UP_CANCELLED", "Người dùng không xác thực bổ sung");
                return null;
            }
            t.completeStepUp(STEP_UP_METHOD);
            t.moveTo(TransactionStatus.PROCESSING);
            return null;
        });
        if (error != null) throw error;
        if (confirmed) inBackground(txId, () -> executor.execute(txId));
        return views.of(store.get(txId), accountId);
    }

    public TransactionView cancel(UUID accountId, UUID txId) {
        owned(accountId, txId);
        ApiException error = store.withLock(txId, t -> {
            if (t.getStatus() != TransactionStatus.PENDING_OTP && t.getStatus() != TransactionStatus.PENDING_STEP_UP) {
                return ApiException.business("INVALID_STATE", "Không thể hủy giao dịch ở trạng thái hiện tại");
            }
            t.end(TransactionStatus.CANCELLED, "CANCELLED_BY_USER", "Người dùng hủy giao dịch");
            return null;
        });
        if (error != null) throw error;
        return views.of(store.get(txId), accountId);
    }

    // ---------------------------------------------------------------- helpers
    /** Audit BH-19: transaction OTPs only go to an email address the user has proven to own. */
    private static void requireVerifiedEmail(AuthClient.AccountInfo me) {
        if (!me.emailVerified()) {
            throw ApiException.business("EMAIL_NOT_VERIFIED", "Vui lòng xác thực email trước khi thực hiện giao dịch");
        }
    }

    /** Runs risk evaluation / execution off the request thread; the reconciler recovers anything not run. */
    private void inBackground(UUID txId, Runnable work) {
        try {
            processing.execute(() -> {
                try {
                    work.run();
                } catch (Exception e) {
                    log.warn("Background processing of {} failed, reconciler will retry: {}", txId, e.getMessage());
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            log.warn("Processing queue full for {}, left to the reconciler", txId);
        }
    }

    private Transaction owned(UUID accountId, UUID txId) {
        Transaction tx = store.get(txId);
        if (!tx.getInitiatorAccountId().equals(accountId)) throw TxStore.notFound();
        return tx;
    }

    private void expireIfNeeded(Transaction tx) {
        if (tx.isExpired(props.transactionExpiryMinutes())) {
            store.withLock(tx.getId(), t -> {
                if (!t.getStatus().isFinal()) t.end(TransactionStatus.EXPIRED, "TRANSACTION_EXPIRED", "Giao dịch đã hết hạn");
                return null;
            });
            throw ApiException.business("TRANSACTION_EXPIRED", "Giao dịch đã hết hạn, vui lòng tạo lại");
        }
    }


    /** Replay of a create request: return the same transaction and finish sending its first OTP if needed. */
    private TransactionView resume(UUID accountId, UUID txId) {
        Transaction tx = owned(accountId, txId);
        if (tx.getStatus() == TransactionStatus.PENDING_OTP && !tx.isExpired(props.transactionExpiryMinutes())) {
            return deliverFirstOtp(tx, accountId);   // same Auth key: Auth replays, no second email
        }
        return views.of(tx, accountId);
    }

    /**
     * First OTP of a new transaction (review A3). Timeout / Auth down: the transaction stays PENDING_OTP without an
     * OTP; the client retries with the same Idempotency-Key or presses "Gửi lại mã". A definite refusal from Auth
     * (rate limit, inactive account…) fails the transaction so nothing is left hanging.
     */
    private TransactionView deliverFirstOtp(Transaction tx, UUID accountId) {
        try {
            TransactionView.Otp otp = issueOtp(tx, "create:" + tx.getOtpRequestKey());
            return views.of(store.get(tx.getId()), accountId).withOtp(otp);
        } catch (RemoteUnavailableException e) {
            log.warn("First OTP for tx {} not delivered yet: {}", tx.getId(), e.getMessage());
            return views.of(store.get(tx.getId()), accountId);
        } catch (RemoteBusinessException e) {
            if ("REQUEST_IN_PROGRESS".equals(e.getCode())) return views.of(store.get(tx.getId()), accountId);
            store.withLock(tx.getId(), t -> {
                if (t.getStatus() == TransactionStatus.PENDING_OTP) t.fail("OTP_UNAVAILABLE", e.getMessage());
                return null;
            });
            throw new ApiException(HttpStatus.valueOf(e.getStatus()), e.getCode(), e.getMessage());
        }
    }

    /** UC12: ask Auth Service to create (or resend) the OTPChallenge bound to this transaction. */
    private TransactionView.Otp issueOtp(Transaction tx, String idempotencyKey) {
        String summary = tx.getType() == TransactionType.TRANSFER
                ? "chuyển " + vnd(tx.getAmount()) + " tới " + tx.getReceiverName() + " (ví " + tx.getReceiverWalletNumber() + ")"
                : "nạp " + vnd(tx.getAmount()) + " vào ví " + tx.getReceiverWalletNumber();
        AuthClient.OtpIssued o = auth.issueOtp(tx.getInitiatorAccountId(), otpPurpose(tx), tx.getId(), summary, idempotencyKey);
        if (tx.getOtpSentAt() == null) {
            store.withLock(tx.getId(), t -> { t.markOtpSent(); return null; });
        }
        return new TransactionView.Otp(o.sentTo(), o.expiresAt(), o.resendAfterSeconds());
    }

    static String canonical(BigDecimal amount) {
        return amount == null ? "" : amount.stripTrailingZeros().toPlainString();
    }

    private static String otpPurpose(Transaction tx) {
        return tx.getType() == TransactionType.TRANSFER ? "TRANSFER_CONFIRMATION" : "DEPOSIT_CONFIRMATION";
    }

    private WalletClient.WalletInfo recipientWallet(String walletNumber) {
        if (walletNumber == null || !walletNumber.matches("\\d{10}")) {
            throw ApiException.business("RECIPIENT_NOT_FOUND", "Số ví người nhận không hợp lệ (gồm 10 chữ số)");
        }
        try {
            return wallets.byNumber(walletNumber);
        } catch (RemoteBusinessException e) {
            throw ApiException.business("RECIPIENT_NOT_FOUND", "Số ví người nhận không tồn tại");
        } catch (RemoteUnavailableException e) {
            throw unavailable();
        }
    }

    static <T> T remote(Supplier<T> s) {
        try {
            return s.get();
        } catch (RemoteBusinessException e) {
            throw new ApiException(HttpStatus.valueOf(e.getStatus()), e.getCode(), e.getMessage());
        } catch (RemoteUnavailableException e) {
            throw unavailable();
        }
    }

    static ApiException unavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE",
                "Hệ thống đang bận, vui lòng thử lại sau");
    }

    private static void requireWholeVnd(BigDecimal amount) {
        if (amount.stripTrailingZeros().scale() > 0) {
            throw ApiException.business("INVALID_AMOUNT", "Số tiền phải là số nguyên (VND)");
        }
    }

    private static String normalizeDescription(String d) {
        if (d == null) return null;
        String s = d.strip().replaceAll("\\s+", " ");
        return s.isEmpty() ? null : s;
    }

    static String vnd(BigDecimal v) {
        return NumberFormat.getIntegerInstance(Locale.forLanguageTag("vi-VN")).format(v) + " VND";
    }

    static String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at <= 1) return email;
        return email.charAt(0) + "*".repeat(Math.max(1, at - 2)) + email.charAt(at - 1) + email.substring(at);
    }
}
