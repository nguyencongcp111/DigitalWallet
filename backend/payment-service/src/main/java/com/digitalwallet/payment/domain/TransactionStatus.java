package com.digitalwallet.payment.domain;

/**
 * PENDING_OTP -> OTP_VERIFIED -> (PENDING_STEP_UP ->) PROCESSING -> COMPLETED | FAILED.
 * PENDING_OTP / PENDING_STEP_UP may also end as CANCELLED or EXPIRED; too many wrong OTPs -> FAILED.
 */
public enum TransactionStatus {
    PENDING_OTP, OTP_VERIFIED, PENDING_STEP_UP, PROCESSING, COMPLETED, FAILED, CANCELLED, EXPIRED;

    public boolean isFinal() {
        return this == COMPLETED || this == FAILED || this == CANCELLED || this == EXPIRED;
    }
}
