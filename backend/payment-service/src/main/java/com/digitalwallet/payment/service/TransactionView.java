package com.digitalwallet.payment.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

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
        Risk risk,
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
    public record Risk(String evaluationStatus, String riskLevel, BigDecimal riskScore, List<String> reasons,
                       String model) {}
    public record Otp(String sentTo, Instant expiresAt, int resendAfterSeconds) {}

    public TransactionView withOtp(Otp otp) {
        return new TransactionView(transactionId, type, direction, status, amount, fee, totalAmount, description,
                sender, receiver, bankAccount, risk, stepUpRequired, stepUpMethod, failureCode, failureReason,
                bankReference, createdAt, completedAt, otp);
    }
}
