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
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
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
    private final OtpService otp;
    private final RiskService risk;
    private final TransactionExecutor executor;
    private final TransactionViews views;
    private final MailService mail;
    private final PaymentProperties props;

    public PaymentFlowService(TransactionRepository txs, LinkedBankAccountRepository banks, TxStore store,
                              WalletClient wallets, AuthClient auth, OtpService otp, RiskService risk,
                              TransactionExecutor executor, TransactionViews views, MailService mail,
                              PaymentProperties props) {
        this.txs = txs;
        this.banks = banks;
        this.store = store;
        this.wallets = wallets;
        this.auth = auth;
        this.otp = otp;
        this.risk = risk;
        this.executor = executor;
        this.views = views;
        this.mail = mail;
        this.props = props;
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
        Transaction existing = idempotent(accountId, idempotencyKey, TransactionType.TRANSFER, amount, receiverWalletNumber);
        if (existing != null) return views.of(existing, accountId);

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
        Instant startOfDay = LocalDate.now(props.zone()).atStartOfDay(props.zone()).toInstant();
        BigDecimal usedToday = txs.sumTransfers(accountId, List.of(TransactionStatus.COMPLETED,
                TransactionStatus.PROCESSING, TransactionStatus.OTP_VERIFIED, TransactionStatus.PENDING_STEP_UP), startOfDay);
        if (usedToday.add(amount).compareTo(l.transferDailyMax()) > 0) {
            throw ApiException.business("DAILY_LIMIT_EXCEEDED", "Vượt hạn mức chuyển tiền trong ngày ("
                    + vnd(l.transferDailyMax()) + "), đã dùng " + vnd(usedToday));
        }

        AuthClient.AccountInfo me = remote(() -> auth.account(accountId));
        String receiverName = remote(() -> auth.account(receiver.accountId())).fullName().toUpperCase(Locale.ROOT);
        Transaction tx = Transaction.transfer(accountId, sender.walletId(), sender.walletNumber(),
                me.fullName().toUpperCase(Locale.ROOT), receiver.walletId(), receiver.walletNumber(), receiverName,
                amount, fee, desc, idempotencyKey);
        Transaction saved = saveNew(tx, accountId, idempotencyKey);
        if (!saved.getId().equals(tx.getId())) return views.of(saved, accountId);
        return views.of(tx, accountId).withOtp(sendOtp(tx, me.email()));
    }

    // ---------------------------------------------------------------- UC07: create deposit
    public TransactionView createDeposit(UUID accountId, UUID linkedBankAccountId, BigDecimal amount,
                                         String description, String idempotencyKey) {
        String desc = normalizeDescription(description);
        Transaction existing = idempotent(accountId, idempotencyKey, TransactionType.DEPOSIT, amount, null);
        if (existing != null) return views.of(existing, accountId);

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

        AuthClient.AccountInfo me = remote(() -> auth.account(accountId));
        Transaction tx = Transaction.deposit(accountId, bank, wallet.walletId(), wallet.walletNumber(),
                me.fullName().toUpperCase(Locale.ROOT), amount, desc == null ? "Nạp tiền vào ví" : desc, idempotencyKey);
        Transaction saved = saveNew(tx, accountId, idempotencyKey);
        if (!saved.getId().equals(tx.getId())) return views.of(saved, accountId);
        return views.of(tx, accountId).withOtp(sendOtp(tx, me.email()));
    }

    // ---------------------------------------------------------------- UC02: OTP
    public TransactionView resendOtp(UUID accountId, UUID txId) {
        Transaction tx = owned(accountId, txId);
        if (tx.getStatus() != TransactionStatus.PENDING_OTP) {
            throw ApiException.business("INVALID_STATE", "Giao dịch không ở trạng thái chờ OTP");
        }
        expireIfNeeded(tx);
        switch (otp.tryResend(tx)) {
            case TOO_SOON -> throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RESEND_TOO_SOON",
                    "Vui lòng đợi " + props.otp().resendCooldownSeconds() + " giây trước khi gửi lại OTP");
            case LIMIT_REACHED -> throw ApiException.business("RESEND_LIMIT_REACHED",
                    "Đã vượt số lần gửi lại OTP, vui lòng tạo giao dịch mới");
            case ALLOWED -> { }
        }
        String email = remote(() -> auth.account(accountId)).email();
        return views.of(tx, accountId).withOtp(deliverOtp(tx, email));
    }

    public TransactionView verifyOtp(UUID accountId, UUID txId, String code) {
        Transaction tx = owned(accountId, txId);
        record Outcome(OtpService.Verification v, ApiException error) {}
        Outcome outcome = store.withLock(txId, t -> {
            if (t.getStatus() != TransactionStatus.PENDING_OTP) {
                return new Outcome(null, ApiException.business("INVALID_STATE", "Giao dịch không ở trạng thái chờ OTP"));
            }
            if (t.isExpired(props.transactionExpiryMinutes())) {
                t.end(TransactionStatus.EXPIRED, "TRANSACTION_EXPIRED", "Giao dịch đã hết hạn");
                return new Outcome(null, ApiException.business("TRANSACTION_EXPIRED", "Giao dịch đã hết hạn, vui lòng tạo lại"));
            }
            OtpService.Verification v = otp.verify(t, code);
            switch (v.result()) {
                case OK -> t.moveTo(TransactionStatus.OTP_VERIFIED);
                case ATTEMPTS_EXCEEDED -> t.fail("OTP_ATTEMPTS_EXCEEDED", "Nhập sai OTP quá số lần cho phép");
                default -> { }
            }
            return new Outcome(v, null);
        });
        if (outcome.error() != null) throw outcome.error();
        switch (outcome.v().result()) {
            case INVALID -> throw ApiException.business("OTP_INVALID",
                    "Mã OTP không đúng. Bạn còn " + outcome.v().remainingAttempts() + " lần thử");
            case EXPIRED -> throw ApiException.business("OTP_EXPIRED", "Mã OTP đã hết hạn, vui lòng gửi lại mã");
            case ATTEMPTS_EXCEEDED -> throw ApiException.business("OTP_ATTEMPTS_EXCEEDED",
                    "Nhập sai OTP quá số lần cho phép, giao dịch đã bị hủy");
            case OK -> { }
        }
        continueAfterOtp(txId);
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
    public TransactionView stepUp(UUID accountId, UUID txId, String method, boolean confirmed) {
        owned(accountId, txId);
        ApiException error = store.withLock(txId, t -> {
            if (t.getStatus() != TransactionStatus.PENDING_STEP_UP) {
                return ApiException.business("INVALID_STATE", "Giao dịch không yêu cầu xác thực bổ sung");
            }
            if (t.isExpired(props.transactionExpiryMinutes())) {
                t.end(TransactionStatus.EXPIRED, "TRANSACTION_EXPIRED", "Giao dịch đã hết hạn");
                return ApiException.business("TRANSACTION_EXPIRED", "Giao dịch đã hết hạn, vui lòng tạo lại");
            }
            if (!confirmed) {
                t.end(TransactionStatus.CANCELLED, "STEP_UP_FAILED", "Xác thực bổ sung không thành công");
                return null;
            }
            t.completeStepUp(method);
            t.moveTo(TransactionStatus.PROCESSING);
            return null;
        });
        if (error != null) throw error;
        executor.execute(txId);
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

    private Transaction idempotent(UUID accountId, String key, TransactionType type, BigDecimal amount,
                                   String receiverWalletNumber) {
        return txs.findByIdempotencyKey(key).map(t -> {
            boolean same = t.getInitiatorAccountId().equals(accountId) && t.getType() == type
                    && t.getAmount().compareTo(amount) == 0
                    && (receiverWalletNumber == null || Objects.equals(t.getReceiverWalletNumber(), receiverWalletNumber));
            if (!same) {
                throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_REUSED",
                        "Idempotency-Key đã được dùng cho một yêu cầu khác");
            }
            return t;
        }).orElse(null);
    }

    private Transaction saveNew(Transaction tx, UUID accountId, String key) {
        try {
            return txs.saveAndFlush(tx);
        } catch (DataIntegrityViolationException e) {
            // Concurrent duplicate request with the same idempotency key.
            Transaction other = txs.findByIdempotencyKey(key).orElseThrow(() -> e);
            if (!other.getInitiatorAccountId().equals(accountId)) {
                throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_REUSED",
                        "Idempotency-Key đã được dùng cho một yêu cầu khác");
            }
            return other;
        }
    }

    private TransactionView.Otp sendOtp(Transaction tx, String email) {
        TransactionView.Otp o = deliverOtp(tx, email);
        otp.startCooldown(tx);
        return o;
    }

    private TransactionView.Otp deliverOtp(Transaction tx, String email) {
        String code = otp.generate(tx);
        String what = tx.getType() == TransactionType.TRANSFER
                ? "chuyển " + vnd(tx.getAmount()) + " tới " + tx.getReceiverName() + " (ví " + tx.getReceiverWalletNumber() + ")"
                : "nạp " + vnd(tx.getAmount()) + " vào ví " + tx.getReceiverWalletNumber();
        boolean sent = mail.send(email, "[Ví điện tử] Mã OTP xác thực giao dịch",
                "Mã OTP để xác thực giao dịch " + what + " là:\n\n    " + code + "\n\n"
                        + "Mã có hiệu lực trong " + (props.otp().ttlSeconds() / 60) + " phút và chỉ dùng cho giao dịch này.\n"
                        + "Mã giao dịch: " + tx.getId() + "\n\n"
                        + "KHÔNG chia sẻ mã OTP cho bất kỳ ai.\n(Hệ thống ví điện tử mô phỏng — không xử lý tiền thật.)");
        if (!sent) log.warn("OTP email for tx {} could not be delivered", tx.getId());
        return new TransactionView.Otp(maskEmail(email), otp.expiresAt(), props.otp().resendCooldownSeconds());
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
