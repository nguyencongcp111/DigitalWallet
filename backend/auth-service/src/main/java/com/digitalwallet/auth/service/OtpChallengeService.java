package com.digitalwallet.auth.service;

import com.digitalwallet.auth.common.ApiException;
import com.digitalwallet.auth.domain.Account;
import com.digitalwallet.auth.domain.AccountRepository;
import com.digitalwallet.auth.domain.OtpChallenge;
import com.digitalwallet.auth.domain.OtpChallenge.Purpose;
import com.digitalwallet.auth.domain.OtpChallenge.ReferenceType;
import com.digitalwallet.auth.domain.OtpChallengeRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates (UC12) and verifies (UC13) OTP challenges for any business object.
 * The challenge row lives in PostgreSQL (status, attempts, audit; only the code hash is stored);
 * Redis holds the short-lived send limits and cooldowns.
 */
@Service
public class OtpChallengeService {
    public record Issued(UUID otpId, String sentTo, Instant expiresAt, int resendAfterSeconds) {}

    public enum Result { OK, INVALID, EXPIRED, ATTEMPTS_EXCEEDED, ALREADY_USED, NOT_FOUND }

    public record Verification(Result result, int remainingAttempts) {}

    private static final SecureRandom RANDOM = new SecureRandom();

    private final OtpChallengeRepository challenges;
    private final AccountRepository accounts;
    private final StringRedisTemplate redis;
    private final MailService mail;
    private final String pepper;
    private final int ttlSeconds;
    private final int emailTtlSeconds;
    private final int maxAttempts;
    private final int cooldownSeconds;
    private final int maxSendsPerReference;
    private final int maxSendsPerAccountPerHour;

    public OtpChallengeService(OtpChallengeRepository challenges, AccountRepository accounts, StringRedisTemplate redis,
                               MailService mail, @Value("${app.otp-pepper}") String pepper,
                               @Value("${app.otp.ttl-seconds}") int ttlSeconds,
                               @Value("${app.otp.email-ttl-seconds}") int emailTtlSeconds,
                               @Value("${app.otp.max-attempts}") int maxAttempts,
                               @Value("${app.otp.resend-cooldown-seconds}") int cooldownSeconds,
                               @Value("${app.otp.max-sends-per-reference}") int maxSendsPerReference,
                               @Value("${app.otp.max-sends-per-account-per-hour}") int maxSendsPerAccountPerHour) {
        this.challenges = challenges;
        this.accounts = accounts;
        this.redis = redis;
        this.mail = mail;
        this.pepper = pepper;
        this.ttlSeconds = ttlSeconds;
        this.emailTtlSeconds = emailTtlSeconds;
        this.maxAttempts = maxAttempts;
        this.cooldownSeconds = cooldownSeconds;
        this.maxSendsPerReference = maxSendsPerReference;
        this.maxSendsPerAccountPerHour = maxSendsPerAccountPerHour;
    }

    // ------------------------------------------------------------------ UC12: request / send OTP
    @Transactional
    public Issued issue(UUID accountId, Purpose purpose, ReferenceType refType, String refId, String summary) {
        requireValidReference(accountId, purpose, refType, refId);
        Account account = accounts.findById(accountId)
                .orElseThrow(() -> ApiException.notFound("ACCOUNT_NOT_FOUND", "Không tìm thấy tài khoản"));
        if (account.getStatus() != Account.Status.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_INACTIVE", "Tài khoản đang bị khóa hoặc ngừng hoạt động");
        }
        enforceSendLimits(accountId, purpose, refId, account.getEmail());

        // A new code replaces any code still usable for the same business object.
        challenges.lockAvailable(purpose, refType, refId).forEach(OtpChallenge::invalidate);
        challenges.flush();

        UUID id = UUID.randomUUID();
        String code = String.format("%06d", RANDOM.nextInt(1_000_000));
        int ttl = purpose == Purpose.EMAIL_VERIFICATION ? emailTtlSeconds : ttlSeconds;
        Instant expiresAt = Instant.now().plusSeconds(ttl);
        challenges.save(new OtpChallenge(id, accountId, purpose, account.getEmail(), hash(id, code), refType, refId,
                maxAttempts, expiresAt));

        mail.send(account.getEmail(), subject(purpose), body(purpose, code, ttl, refId, summary, account.getFullName()));
        return new Issued(id, maskEmail(account.getEmail()), expiresAt, cooldownSeconds);
    }

    // ------------------------------------------------------------------ UC13: verify OTP
    /**
     * Never throws for a wrong code, so the attempt counter is always committed.
     * {@code expectedRecipient} (optional) rejects a code that was sent to a different email address.
     */
    @Transactional
    public Verification verify(UUID accountId, Purpose purpose, ReferenceType refType, String refId, String code,
                               String expectedRecipient) {
        OtpChallenge c = challenges.lockLatest(accountId, purpose, refType, refId).orElse(null);
        if (c == null || (expectedRecipient != null && !expectedRecipient.equals(c.getRecipient()))) {
            return new Verification(Result.NOT_FOUND, 0);
        }
        switch (c.getStatus()) {
            case USED -> { return new Verification(Result.ALREADY_USED, 0); }
            case EXPIRED -> { return new Verification(Result.EXPIRED, 0); }
            case INVALIDATED -> {
                return new Verification(c.getAttemptCount() >= c.getMaxAttempts()
                        ? Result.ATTEMPTS_EXCEEDED : Result.NOT_FOUND, 0);
            }
            case AVAILABLE -> { }
        }
        if (c.isExpired(Instant.now())) {
            c.markExpired();
            return new Verification(Result.EXPIRED, 0);
        }
        String given = code == null ? "" : code.trim();
        if (!MessageDigest.isEqual(c.getCodeHash().getBytes(StandardCharsets.UTF_8),
                hash(c.getId(), given).getBytes(StandardCharsets.UTF_8))) {
            boolean exhausted = c.registerFailedAttempt();
            return new Verification(exhausted ? Result.ATTEMPTS_EXCEEDED : Result.INVALID, c.remainingAttempts());
        }
        c.markUsed();   // single use
        return new Verification(Result.OK, c.remainingAttempts());
    }

    /** Cooldown / per-object limits are per recipient, so changing the email (UC10) can send to the new address at once. */
    private void enforceSendLimits(UUID accountId, Purpose purpose, String refId, String recipient) {
        String ref = "auth:otp:" + purpose + ":" + refId + ":" + recipient;
        if (Boolean.FALSE.equals(redis.opsForValue().setIfAbsent(ref + ":cooldown", "1",
                Duration.ofSeconds(cooldownSeconds)))) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RESEND_TOO_SOON",
                    "Vui lòng đợi " + cooldownSeconds + " giây trước khi gửi lại OTP");
        }
        Long sends = redis.opsForValue().increment(ref + ":sends");
        if (sends != null && sends == 1) redis.expire(ref + ":sends", Duration.ofHours(1));
        if (sends != null && sends > maxSendsPerReference) {
            throw ApiException.business("RESEND_LIMIT_REACHED",
                    purpose == Purpose.EMAIL_VERIFICATION
                            ? "Đã vượt số lần gửi OTP, vui lòng thử lại sau 1 giờ"
                            : "Đã vượt số lần gửi lại OTP, vui lòng tạo giao dịch mới");
        }
        String acc = "auth:otp:account:" + accountId + ":sends";
        Long perAccount = redis.opsForValue().increment(acc);
        if (perAccount != null && perAccount == 1) redis.expire(acc, Duration.ofHours(1));
        if (perAccount != null && perAccount > maxSendsPerAccountPerHour) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "OTP_RATE_LIMITED",
                    "Bạn đã yêu cầu quá nhiều OTP, vui lòng thử lại sau");
        }
    }

    private static void requireValidReference(UUID accountId, Purpose purpose, ReferenceType refType, String refId) {
        boolean ok = switch (purpose) {
            case TRANSFER_CONFIRMATION, DEPOSIT_CONFIRMATION -> refType == ReferenceType.TRANSACTION;
            case EMAIL_VERIFICATION -> refType == ReferenceType.ACCOUNT && accountId.toString().equals(refId);
        };
        if (!ok || refId == null || refId.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_OTP_REFERENCE", "Mục đích và đối tượng xác thực không hợp lệ");
        }
    }

    private static String subject(Purpose p) {
        return p == Purpose.EMAIL_VERIFICATION ? "[Ví điện tử] Mã OTP xác thực email"
                : "[Ví điện tử] Mã OTP xác thực giao dịch";
    }

    private static String body(Purpose p, String code, int ttl, String refId, String summary, String name) {
        String what = switch (p) {
            case EMAIL_VERIFICATION -> "xác thực địa chỉ email cho tài khoản của " + name;
            case TRANSFER_CONFIRMATION, DEPOSIT_CONFIRMATION -> "xác thực giao dịch "
                    + (summary == null || summary.isBlank() ? "" : summary);
        };
        String ref = p == Purpose.EMAIL_VERIFICATION ? "" : "Mã giao dịch: " + refId + "\n\n";
        return "Mã OTP để " + what.strip() + " là:\n\n    " + code + "\n\n"
                + "Mã có hiệu lực trong " + (ttl / 60) + " phút và chỉ dùng được một lần.\n" + ref
                + "KHÔNG chia sẻ mã OTP cho bất kỳ ai.\n(Hệ thống ví điện tử mô phỏng — không xử lý tiền thật.)";
    }

    String hash(UUID otpId, String code) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256")
                    .digest((pepper + "|" + otpId + "|" + code).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at <= 1) return email;
        return email.charAt(0) + "*".repeat(Math.max(1, at - 2)) + email.charAt(at - 1) + email.substring(at);
    }
}
