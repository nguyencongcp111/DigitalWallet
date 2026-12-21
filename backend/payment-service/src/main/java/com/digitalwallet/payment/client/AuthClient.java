package com.digitalwallet.payment.client;

import com.digitalwallet.payment.config.PaymentProperties;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Auth Service: account data and OTPChallenge (Auth owns OTP creation / verification). */
@Component
public class AuthClient {
    public static final String CALLER = "payment-service";

    public record AccountInfo(UUID accountId, String fullName, String email, String accountStatus,
                              boolean emailVerified, Instant createdAt) {}

    /** UC12 answer. */
    public record OtpIssued(UUID otpId, String sentTo, Instant expiresAt, int resendAfterSeconds) {}

    /** UC13 answer: OK, INVALID, EXPIRED, ATTEMPTS_EXCEEDED, ALREADY_USED or NOT_FOUND. */
    public record OtpVerification(String result, int remainingAttempts) {}

    private final RestClient client;

    public AuthClient(PaymentProperties props) {
        this.client = Remote.client(props.services().authUrl(), 2000, 8000, props.internalToken());
    }

    public AccountInfo account(UUID accountId) {
        return Remote.call("auth-service", () ->
                client.get().uri("/internal/accounts/{id}", accountId).retrieve().body(AccountInfo.class));
    }

    /** A retry with the same {@code idempotencyKey} gets the stored answer and no second email (review A3). */
    public OtpIssued issueOtp(UUID accountId, String purpose, UUID transactionId, String summary, String idempotencyKey) {
        return Remote.call("auth-service", () -> client.post().uri("/internal/otp-challenges")
                .header("X-Caller-Service", CALLER)
                .header("Idempotency-Key", idempotencyKey)
                .body(Map.of("accountId", accountId, "purpose", purpose, "referenceType", "TRANSACTION",
                        "referenceId", transactionId.toString(), "summary", summary))
                .retrieve().body(OtpIssued.class));
    }

    public record PasswordCheck(boolean valid) {}

    /** Step-up by password (audit BH-07); Auth throttles per account + client IP. */
    public PasswordCheck verifyPassword(UUID accountId, String password, String clientIp) {
        java.util.Map<String, Object> body = new java.util.HashMap<>();
        body.put("password", password);
        body.put("clientIp", clientIp);
        return Remote.call("auth-service", () -> client.post().uri("/internal/accounts/{id}/verify-password", accountId)
                .body(body).retrieve().body(PasswordCheck.class));
    }

    public OtpVerification verifyOtp(UUID accountId, String purpose, UUID transactionId, String code) {
        return Remote.call("auth-service", () -> client.post().uri("/internal/otp-challenges/verify")
                .body(Map.of("accountId", accountId, "purpose", purpose, "referenceType", "TRANSACTION",
                        "referenceId", transactionId.toString(), "code", code))
                .retrieve().body(OtpVerification.class));
    }
}
