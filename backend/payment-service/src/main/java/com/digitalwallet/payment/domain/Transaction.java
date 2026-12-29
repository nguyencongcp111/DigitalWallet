package com.digitalwallet.payment.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "transactions")
public class Transaction {
    @Id
    @Column(name = "transaction_id")
    private UUID id;
    @Enumerated(EnumType.STRING)
    @Column(name = "transaction_type", nullable = false)
    private TransactionType type;
    @Column(name = "initiator_account_id", nullable = false)
    private UUID initiatorAccountId;
    @Column(name = "sender_wallet_id")
    private UUID senderWalletId;
    @Column(name = "receiver_wallet_id", nullable = false)
    private UUID receiverWalletId;
    @Column(name = "linked_bank_account_id")
    private UUID linkedBankAccountId;
    @Column(name = "sender_name")
    private String senderName;
    @Column(name = "sender_wallet_number")
    private String senderWalletNumber;
    @Column(name = "receiver_name")
    private String receiverName;
    @Column(name = "receiver_wallet_number", nullable = false)
    private String receiverWalletNumber;
    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;
    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal fee = BigDecimal.ZERO;
    private String description;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TransactionStatus status = TransactionStatus.PENDING_OTP;
    @Column(name = "failure_code")
    private String failureCode;
    @Column(name = "failure_reason")
    private String failureReason;
    @Column(name = "idempotency_key", nullable = false)
    private String idempotencyKey;
    /** Idempotency-Key used for Payment -> Auth when issuing the first OTP (review A3). */
    @Column(name = "otp_request_key", nullable = false)
    private UUID otpRequestKey = UUID.randomUUID();
    @Column(name = "otp_sent_at")
    private Instant otpSentAt;
    /** Automatic re-executions by the reconciler (audit BH-13). */
    @Column(name = "processing_attempts", nullable = false)
    private int processingAttempts;
    /** First time this transaction was handed to an administrator. */
    @Column(name = "review_since")
    private Instant reviewSince;

    @Column(name = "next_attempt_at")
    private Instant nextAttemptAt;
    @Column(name = "evaluation_status")
    private String evaluationStatus;
    @Column(name = "risk_score", precision = 5, scale = 4)
    private BigDecimal riskScore;
    @Column(name = "risk_level")
    private String riskLevel;
    @Column(name = "risk_reasons")
    private String riskReasons;
    @Column(name = "risk_model")
    private String riskModel;
    @Column(name = "step_up_required", nullable = false)
    private boolean stepUpRequired;
    @Column(name = "step_up_method")
    private String stepUpMethod;
    @Column(name = "step_up_completed_at")
    private Instant stepUpCompletedAt;
    @Column(name = "bank_reference")
    private String bankReference;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();
    @Column(name = "completed_at")
    private Instant completedAt;

    protected Transaction() {}

    public static Transaction transfer(UUID initiator, UUID senderWallet, String senderWalletNumber, String senderName,
                                       UUID receiverWallet, String receiverWalletNumber, String receiverName,
                                       BigDecimal amount, BigDecimal fee, String description, String idempotencyKey) {
        Transaction t = new Transaction();
        t.id = UUID.randomUUID();
        t.type = TransactionType.TRANSFER;
        t.initiatorAccountId = initiator;
        t.senderWalletId = senderWallet;
        t.senderWalletNumber = senderWalletNumber;
        t.senderName = senderName;
        t.receiverWalletId = receiverWallet;
        t.receiverWalletNumber = receiverWalletNumber;
        t.receiverName = receiverName;
        t.amount = amount;
        t.fee = fee;
        t.description = description;
        t.idempotencyKey = idempotencyKey;
        return t;
    }

    public static Transaction deposit(UUID initiator, LinkedBankAccount bank, UUID wallet, String walletNumber,
                                      String ownerName, BigDecimal amount, String description, String idempotencyKey) {
        Transaction t = new Transaction();
        t.id = UUID.randomUUID();
        t.type = TransactionType.DEPOSIT;
        t.initiatorAccountId = initiator;
        t.linkedBankAccountId = bank.getId();
        t.senderName = bank.getAccountHolderName();
        t.receiverWalletId = wallet;
        t.receiverWalletNumber = walletNumber;
        t.receiverName = ownerName;
        t.amount = amount;
        t.description = description;
        t.idempotencyKey = idempotencyKey;
        return t;
    }

    // ---- state transitions -------------------------------------------------------------
    public void moveTo(TransactionStatus next) {
        this.status = next;
        touch();
    }

    public void complete() {
        this.status = TransactionStatus.COMPLETED;
        this.completedAt = Instant.now();
        touch();
    }

    public void fail(String code, String reason) {
        this.status = TransactionStatus.FAILED;
        this.failureCode = code;
        this.failureReason = reason;
        this.completedAt = Instant.now();
        touch();
    }

    public void end(TransactionStatus finalStatus, String code, String reason) {
        this.status = finalStatus;
        this.failureCode = code;
        this.failureReason = reason;
        touch();
    }

    public void recordRisk(String evaluationStatus, BigDecimal score, String level, String reasons, String model,
                           boolean stepUp) {
        this.evaluationStatus = evaluationStatus;
        this.riskScore = score;
        this.riskLevel = level;
        this.riskReasons = truncate(reasons, 1000);   // column limits (audit BH-15)
        this.riskModel = truncate(model, 100);
        this.stepUpRequired = stepUp;
        touch();
    }

    public void completeStepUp(String method) {
        this.stepUpMethod = method;
        this.stepUpCompletedAt = Instant.now();
        touch();
    }

    public void recordBankReference(String ref) { this.bankReference = ref; touch(); }

    public void touch() { this.updatedAt = Instant.now(); }

    /**
     * Records one reconciler retry. Returns false (and moves to NEEDS_REVIEW) when {@code maxAttempts} is reached;
     * otherwise schedules the next attempt with exponential backoff.
     */
    public boolean registerRetry(int maxAttempts, java.time.Duration base, java.time.Duration cap, Instant now) {
        processingAttempts++;
        if (processingAttempts >= maxAttempts) {
            status = TransactionStatus.NEEDS_REVIEW;
            failureCode = "RETRIES_EXHAUSTED";
            failureReason = "Đã thử xử lý tự động " + processingAttempts + " lần, cần kiểm tra thủ công";
            nextAttemptAt = null;
            touch();
            if (reviewSince == null) reviewSince = updatedAt;
            return false;
        }
        long factor = 1L << Math.min(processingAttempts - 1, 20);
        java.time.Duration delay = base.multipliedBy(factor);
        nextAttemptAt = now.plus(delay.compareTo(cap) > 0 ? cap : delay);
        touch();
        return true;
    }

    /**
     * Administrator's retry: back to PROCESSING with exactly one attempt left, so an unknown outcome returns to
     * NEEDS_REVIEW at the reconciler's next look. False when the transaction is not waiting for a review.
     */
    public boolean retryOnce(int maxAttempts) {
        if (status != TransactionStatus.NEEDS_REVIEW) return false;
        if (reviewSince == null) reviewSince = updatedAt;
        status = TransactionStatus.PROCESSING;
        processingAttempts = maxAttempts - 1;
        failureCode = null;
        failureReason = null;
        nextAttemptAt = null;
        touch();
        return true;
    }

    public boolean isDueForRetry(Instant now) { return nextAttemptAt == null || !nextAttemptAt.isAfter(now); }
    public int getProcessingAttempts() { return processingAttempts; }
    public Instant getNextAttemptAt() { return nextAttemptAt; }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    public boolean isExpired(int expiryMinutes) {
        return createdAt.plusSeconds(expiryMinutes * 60L).isBefore(Instant.now());
    }


    public UUID getId() { return id; }
    public TransactionType getType() { return type; }
    public UUID getInitiatorAccountId() { return initiatorAccountId; }
    public UUID getSenderWalletId() { return senderWalletId; }
    public UUID getReceiverWalletId() { return receiverWalletId; }
    public UUID getLinkedBankAccountId() { return linkedBankAccountId; }
    public String getSenderName() { return senderName; }
    public String getSenderWalletNumber() { return senderWalletNumber; }
    public String getReceiverName() { return receiverName; }
    public String getReceiverWalletNumber() { return receiverWalletNumber; }
    public BigDecimal getAmount() { return amount; }
    public BigDecimal getFee() { return fee; }
    public String getDescription() { return description; }
    public TransactionStatus getStatus() { return status; }
    public String getFailureCode() { return failureCode; }
    public String getFailureReason() { return failureReason; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public UUID getOtpRequestKey() { return otpRequestKey; }
    public Instant getOtpSentAt() { return otpSentAt; }
    public void markOtpSent() { if (otpSentAt == null) otpSentAt = Instant.now(); }
    public String getEvaluationStatus() { return evaluationStatus; }
    public BigDecimal getRiskScore() { return riskScore; }
    public String getRiskLevel() { return riskLevel; }
    public String getRiskReasons() { return riskReasons; }
    public String getRiskModel() { return riskModel; }
    public boolean isStepUpRequired() { return stepUpRequired; }
    public String getStepUpMethod() { return stepUpMethod; }
    public Instant getStepUpCompletedAt() { return stepUpCompletedAt; }
    public String getBankReference() { return bankReference; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getCompletedAt() { return completedAt; }
}
