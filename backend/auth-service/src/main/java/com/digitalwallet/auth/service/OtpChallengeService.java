package com.digitalwallet.auth.service;

import com.digitalwallet.auth.common.ApiException;
import com.digitalwallet.auth.domain.Account;
import com.digitalwallet.auth.domain.AccountRepository;
import com.digitalwallet.auth.domain.IdempotencyRecord;
import com.digitalwallet.auth.domain.IdempotencyRecordRepository;
import com.digitalwallet.auth.domain.OtpChallenge;
import com.digitalwallet.auth.domain.OtpChallenge.Purpose;
import com.digitalwallet.auth.domain.OtpChallenge.ReferenceType;
import com.digitalwallet.auth.domain.OtpChallengeRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates (UC12) and verifies (UC13) OTP challenges for any business object.
 * <ul>
 *   <li>One challenge per business object and email version; a resend replaces the code and keeps the
 *       attempt counter (review A1).</li>
 *   <li>Issue and verify lock the account row and compare {@code email_version}, so an email change can never
 *       be raced or bypassed with a code sent to the old address (A2 / A4).</li>
 *   <li>Issue is idempotent per (caller, key): a retry gets the stored answer without a second email (A3).</li>
 *   <li>The email is sent after the rows are flushed and before commit; if it cannot be sent everything rolls
 *       back and the caller gets 503, so no "sent" answer is ever returned for an undelivered code.</li>
 * </ul>
 * Redis only holds the per-account hourly send limit.
 */
@Service
public class OtpChallengeService {
    public record Issued(UUID otpId, String sentTo, Instant expiresAt, int resendAfterSeconds) {}

    /** Current state of a challenge, for the UI (countdown after a reload). */
    public record Status(boolean exists, String sentTo, Instant expiresAt, int resendAfterSeconds,
                         int remainingAttempts, Instant lockedUntil) {}

    public enum Result { OK, INVALID, EXPIRED, ATTEMPTS_EXCEEDED, ALREADY_USED, NOT_FOUND, OLD_EMAIL_CODE }

    public record Verification(Result result, int remainingAttempts) {}

    /** Who asked for the OTP and with which idempotency key (both optional together). */
    public record Caller(String service, String idempotencyKey) {
        public static final Caller NONE = new Caller(null, null);
        boolean idempotent() { return service != null && idempotencyKey != null && !idempotencyKey.isBlank(); }
    }

    private static final SecureRandom RANDOM = new SecureRandom();

    private final OtpChallengeRepository challenges;
    private final AccountRepository accounts;
    private final IdempotencyRecordRepository idempotency;
    private final StringRedisTemplate redis;
    private final MailService mail;
    private final ObjectMapper json;
    private final String pepper;
    private final int ttlSeconds;
    private final int emailTtlSeconds;
    private final int maxAttempts;
    private final int cooldownSeconds;
    private final int maxResends;
    private final int maxSendsPerAccountPerHour;
    private final Duration emailLock;
    private final Duration idempotencyTtl;

    public OtpChallengeService(OtpChallengeRepository challenges, AccountRepository accounts,
                               IdempotencyRecordRepository idempotency, StringRedisTemplate redis, MailService mail,
                               ObjectMapper json, @Value("${app.otp-pepper}") String pepper,
                               @Value("${app.otp.ttl-seconds}") int ttlSeconds,
                               @Value("${app.otp.email-ttl-seconds}") int emailTtlSeconds,
                               @Value("${app.otp.max-attempts}") int maxAttempts,
                               @Value("${app.otp.resend-cooldown-seconds}") int cooldownSeconds,
                               @Value("${app.otp.max-resends}") int maxResends,
                               @Value("${app.otp.max-sends-per-account-per-hour}") int maxSendsPerAccountPerHour,
                               @Value("${app.otp.email-lock-minutes}") long emailLockMinutes,
                               @Value("${app.otp.idempotency-ttl-hours}") long idempotencyTtlHours) {
        this.challenges = challenges;
        this.accounts = accounts;
        this.idempotency = idempotency;
        this.redis = redis;
        this.mail = mail;
        this.json = json;
        this.pepper = com.digitalwallet.auth.common.Secrets.require("OTP_PEPPER", pepper);
        this.ttlSeconds = ttlSeconds;
        this.emailTtlSeconds = emailTtlSeconds;
        this.maxAttempts = maxAttempts;
        this.cooldownSeconds = cooldownSeconds;
        this.maxResends = maxResends;
        this.maxSendsPerAccountPerHour = maxSendsPerAccountPerHour;
        this.emailLock = Duration.ofMinutes(emailLockMinutes);
        this.idempotencyTtl = Duration.ofHours(idempotencyTtlHours);
    }

    // ------------------------------------------------------------------ UC12: request / send OTP
    @Transactional
    public Issued issue(UUID accountId, Purpose purpose, ReferenceType refType, String refId, String summary,
                        Caller caller) {
        requireValidReference(accountId, purpose, refType, refId);
        Account account = accounts.lockById(accountId)
                .orElseThrow(() -> ApiException.notFound("ACCOUNT_NOT_FOUND", "Không tìm thấy tài khoản"));
        Instant now = Instant.now();

        // A3: replay the stored answer for a retried request.
        String requestHash = sha256(accountId + "|" + purpose + "|" + refType + "|" + refId);
        IdempotencyRecord record = null;
        if (caller.idempotent()) {
            IdempotencyRecord existing = idempotency
                    .findByCallerServiceAndIdempotencyKey(caller.service(), caller.idempotencyKey()).orElse(null);
            if (existing != null && existing.isExpired(now)) {
                idempotency.delete(existing);
                idempotency.flush();
                existing = null;
            }
            if (existing != null) {
                if (!existing.getRequestHash().equals(requestHash)) {
                    throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_REUSED",
                            "Idempotency-Key đã được dùng cho một yêu cầu khác");
                }
                if (existing.getStatus() == IdempotencyRecord.Status.COMPLETED) return read(existing.getResponseBody());
                throw new ApiException(HttpStatus.CONFLICT, "REQUEST_IN_PROGRESS", "Yêu cầu đang được xử lý, vui lòng thử lại");
            }
            record = idempotency.save(new IdempotencyRecord(caller.service(), accountId, caller.idempotencyKey(),
                    requestHash, now.plus(idempotencyTtl)));
        }

        if (account.getStatus() != Account.Status.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_INACTIVE", "Tài khoản đang bị khóa hoặc ngừng hoạt động");
        }
        if (purpose != Purpose.EMAIL_VERIFICATION && !account.isEmailVerified()) {   // audit BH-19
            throw ApiException.business("EMAIL_NOT_VERIFIED",
                    "Vui lòng xác thực email trước khi nhận OTP giao dịch");
        }

        String code = String.format("%06d", RANDOM.nextInt(1_000_000));
        int ttl = purpose == Purpose.EMAIL_VERIFICATION ? emailTtlSeconds : ttlSeconds;
        OtpChallenge c = challenges.lockLatest(accountId, purpose, refType, refId).orElse(null);
        int carriedAttempts = 0;

        if (c != null && c.getEmailVersion() == account.getEmailVersion() && reusable(c, now)) {
            // A1: resend on the same challenge (same attempt counter).
            long wait = Duration.between(now, c.getLastSentAt().plusSeconds(cooldownSeconds)).toSeconds();
            if (wait > 0) {
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RESEND_TOO_SOON",
                        "Vui lòng đợi " + wait + " giây trước khi gửi lại OTP");
            }
            if (c.getResendCount() >= maxResends) {
                if (c.isTransactionPurpose() || now.isBefore(c.getLastSentAt().plus(emailLock))) {
                    throw ApiException.business("RESEND_LIMIT_REACHED", c.isTransactionPurpose()
                            ? "Đã vượt số lần gửi lại OTP, vui lòng tạo giao dịch mới"
                            : "Đã vượt số lần gửi OTP, vui lòng thử lại sau " + emailLock.toMinutes() + " phút");
                }
                c.invalidate();            // email verification: a fresh challenge after the waiting period
                c = null;
            } else {
                limitPerAccount(accountId);
                c.resend(hash(c.getId(), code), now.plusSeconds(ttl), now);
            }
        } else if (c != null) {
            refuseIfFinal(c, account, now);
            if (c.isTransactionPurpose()) carriedAttempts = c.getAttemptCount();   // email change must not reset attempts
            c.invalidate();
            c = null;
        }

        if (carriedAttempts >= maxAttempts) {
            throw ApiException.business("OTP_ATTEMPTS_EXCEEDED", "Nhập sai OTP quá số lần cho phép");
        }
        if (c == null) {
            limitPerAccount(accountId);
            challenges.lockAvailable(purpose, refType, refId).forEach(OtpChallenge::invalidate);
            challenges.flush();
            UUID id = UUID.randomUUID();
            c = challenges.save(new OtpChallenge(id, accountId, purpose, account.getEmail(), account.getEmailVersion(),
                    hash(id, code), refType, refId, maxAttempts, carriedAttempts, now.plusSeconds(ttl)));
        }
        challenges.flush();

        Issued issued = new Issued(c.getId(), maskEmail(account.getEmail()), c.getExpiresAt(), cooldownSeconds);
        if (record != null) {
            record.complete(c.getId(), write(issued));
            idempotency.flush();
        }
        if (!mail.send(account.getEmail(), subject(purpose), body(purpose, code, ttl, refId, summary, account.getFullName()))) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "OTP_DELIVERY_FAILED",
                    "Không gửi được email OTP, vui lòng thử lại sau");   // rolls back challenge + idempotency record
        }
        return issued;
    }

    /** AVAILABLE or EXPIRED challenges get a new code; USED / INVALIDATED ones never come back. */
    private static boolean reusable(OtpChallenge c, Instant now) {
        return c.getStatus() == OtpChallenge.Status.AVAILABLE || c.getStatus() == OtpChallenge.Status.EXPIRED;
    }

    /** Same email version, but the challenge is finished: decide whether a new one may be created. */
    private void refuseIfFinal(OtpChallenge c, Account account, Instant now) {
        if (c.getEmailVersion() != account.getEmailVersion()) return;    // email changed: always a new challenge
        if (c.getStatus() == OtpChallenge.Status.USED) {
            throw ApiException.business("OTP_ALREADY_USED", "Mã OTP của yêu cầu này đã được sử dụng");
        }
        if (c.attemptsExhausted()) {
            if (c.isTransactionPurpose()) {
                throw ApiException.business("OTP_ATTEMPTS_EXCEEDED", "Nhập sai OTP quá số lần cho phép");
            }
            if (c.getLockedUntil() != null && now.isBefore(c.getLockedUntil())) {
                long min = Math.max(1, Duration.between(now, c.getLockedUntil()).toMinutes());
                throw ApiException.business("OTP_LOCKED", "Nhập sai OTP quá số lần, vui lòng thử lại sau " + min + " phút");
            }
        }
    }

    // ------------------------------------------------------------------ UC13: verify OTP
    /**
     * Never throws for a wrong code, so the attempt counter is always committed.
     * Runs under the account row lock: an email change cannot interleave (A2), and a code issued for an older
     * email version is rejected (A4).
     */
    @Transactional
    public Verification verify(UUID accountId, Purpose purpose, ReferenceType refType, String refId, String code) {
        Account account = accounts.lockById(accountId).orElse(null);
        if (account == null) return new Verification(Result.NOT_FOUND, 0);
        OtpChallenge c = challenges.lockLatest(accountId, purpose, refType, refId).orElse(null);
        if (c == null) return new Verification(Result.NOT_FOUND, 0);
        if (c.getEmailVersion() != account.getEmailVersion()) {
            c.invalidate();
            return new Verification(Result.NOT_FOUND, 0);
        }
        switch (c.getStatus()) {
            case USED -> { return new Verification(Result.ALREADY_USED, 0); }
            case EXPIRED -> { return new Verification(Result.EXPIRED, c.remainingAttempts()); }
            case INVALIDATED -> {
                return new Verification(c.attemptsExhausted() ? Result.ATTEMPTS_EXCEEDED : Result.NOT_FOUND, 0);
            }
            case AVAILABLE -> { }
        }
        Instant now = Instant.now();
        if (c.isExpired(now)) {
            c.markExpired();
            return new Verification(Result.EXPIRED, c.remainingAttempts());
        }
        String given = code == null ? "" : code.trim();
        if (!MessageDigest.isEqual(c.getCodeHash().getBytes(StandardCharsets.UTF_8),
                hash(c.getId(), given).getBytes(StandardCharsets.UTF_8))) {
            if (matchesOlderEmail(c, given)) {   // audit BH-12: a code sent to a previous email is not a guess
                return new Verification(Result.OLD_EMAIL_CODE, c.remainingAttempts());
            }
            boolean exhausted = c.registerFailedAttempt();
            if (exhausted && !c.isTransactionPurpose()) c.lockUntil(now.plus(emailLock));
            return new Verification(exhausted ? Result.ATTEMPTS_EXCEEDED : Result.INVALID, c.remainingAttempts());
        }
        c.markUsed();   // single use
        return new Verification(Result.OK, c.remainingAttempts());
    }

    private boolean matchesOlderEmail(OtpChallenge current, String code) {
        for (OtpChallenge old : challenges.findOlderVersions(current.getAccountId(), current.getPurpose(),
                current.getReferenceType(), current.getReferenceId(), current.getEmailVersion(),
                org.springframework.data.domain.PageRequest.of(0, 3))) {
            if (MessageDigest.isEqual(old.getCodeHash().getBytes(StandardCharsets.UTF_8),
                    hash(old.getId(), code).getBytes(StandardCharsets.UTF_8))) {
                return true;
            }
        }
        return false;
    }

    /** A2/A4: called in the same transaction as an email change. */
    @Transactional
    public void invalidateAll(UUID accountId) {
        challenges.invalidateAllUsable(accountId);
    }

    @Transactional(readOnly = true)
    public Status status(UUID accountId, Purpose purpose, ReferenceType refType, String refId, int emailVersion) {
        OtpChallenge c = challenges.findLatest(accountId, purpose, refType, refId)
                .filter(x -> x.getEmailVersion() == emailVersion).orElse(null);
        if (c == null) return new Status(false, null, null, 0, maxAttempts, null);
        Instant now = Instant.now();
        int wait = (int) Math.max(0, Duration.between(now, c.getLastSentAt().plusSeconds(cooldownSeconds)).toSeconds());
        Instant locked = c.getLockedUntil() != null && c.getLockedUntil().isAfter(now) ? c.getLockedUntil() : null;
        return new Status(c.getStatus() == OtpChallenge.Status.AVAILABLE && !c.isExpired(now),
                maskEmail(c.getRecipient()), c.getExpiresAt(), wait, c.remainingAttempts(), locked);
    }

    @Scheduled(fixedDelay = 3_600_000, initialDelay = 60_000)
    @Transactional
    public void purgeExpiredIdempotencyRecords() {
        idempotency.deleteExpired(Instant.now());
    }

    private void limitPerAccount(UUID accountId) {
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

    private String write(Issued i) {
        try { return json.writeValueAsString(i); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }

    private Issued read(String body) {
        try { return json.readValue(body, Issued.class); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }

    String hash(UUID otpId, String code) {
        return sha256(pepper + "|" + otpId + "|" + code);
    }

    private static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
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
