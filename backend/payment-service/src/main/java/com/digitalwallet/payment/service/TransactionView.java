package com.digitalwallet.payment.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** What a wallet user sees. The risk level, score and reasons stay inside: whoever reads them can probe for a way around. */
public record TransactionView(
        UUID transactionId,
        String type,
        String direction,
        String status,
        BigDecimal amount,
        BigDecimal fee,
        BigDecimal totalAmount,
        String description,
        Party sender,
        Party receiver,
        BankInfo bankAccount,
        Boolean stepUpRequired,
        String stepUpMethod,
        String failureCode,
        String failureReason,
        String bankReference,
        Instant createdAt,
        Instant completedAt,
        Otp otp) {

    public record Party(String name, String walletNumber) {}
    public record BankInfo(UUID linkedBankAccountId, String bankCode, String bankName, String maskedAccountNumber,
                           String accountHolderName) {}
    public record Otp(String sentTo, Instant expiresAt, int resendAfterSeconds) {}

    public TransactionView withOtp(Otp otp) {
        return new TransactionView(transactionId, type, direction, status, amount, fee, totalAmount, description,
                sender, receiver, bankAccount, stepUpRequired, stepUpMethod, failureCode, failureReason,
                bankReference, createdAt, completedAt, otp);
    }
}
