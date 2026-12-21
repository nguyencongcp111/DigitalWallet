package com.digitalwallet.auth.service;

import com.digitalwallet.auth.common.ApiException;
import com.digitalwallet.auth.domain.Account;
import com.digitalwallet.auth.domain.AccountRepository;
import com.digitalwallet.auth.domain.OtpChallenge.Purpose;
import com.digitalwallet.auth.domain.OtpChallenge.ReferenceType;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Locale;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class AuthService {
    public record TokenResponse(String accessToken, String tokenType, long expiresIn, AccountDto account) {}

    /** UC10 result: the updated account, plus where a verification OTP was sent (if any). */
    /** {@code accessToken} is a fresh token when the email changed (older tokens are revoked — audit BH-11). */
    public record ProfileUpdate(AccountDto account, boolean emailChanged, OtpChallengeService.Issued emailOtp,
                                String accessToken) {}

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final AccountRepository accounts;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final JwtService jwt;
    private final WalletClient walletClient;
    private final OtpChallengeService otp;
    private final NotificationService notifications;
    private final StringRedisTemplate redis;
    private final TransactionTemplate tx;
    private final LoginThrottle loginThrottle;
    private final TokenRevocation revocation;
    private final int maxRegistrationsPerIpPerHour;

    public AuthService(AccountRepository accounts, JwtService jwt, WalletClient walletClient, OtpChallengeService otp,
                       NotificationService notifications, StringRedisTemplate redis, PlatformTransactionManager tm,
                       LoginThrottle loginThrottle, TokenRevocation revocation,
                       @Value("${app.register.max-per-ip-per-hour}") int maxRegistrationsPerIpPerHour) {
        this.accounts = accounts;
        this.jwt = jwt;
        this.walletClient = walletClient;
        this.otp = otp;
        this.notifications = notifications;
        this.redis = redis;
        this.tx = new TransactionTemplate(tm);
        this.loginThrottle = loginThrottle;
        this.revocation = revocation;
        this.maxRegistrationsPerIpPerHour = maxRegistrationsPerIpPerHour;
    }

    /** Creates the account and its wallet (one account owns exactly one wallet), then sends the email OTP. */
    public TokenResponse register(String fullName, LocalDate dob, String email, String phone, String password,
                                  String clientIp) {
        limitRegistrations(clientIp);
        String normalized = normalizeEmail(email);
        Account a;
        try {
          a = tx.execute(s -> {
            if (accounts.existsByEmail(normalized)) {
                throw new ApiException(HttpStatus.CONFLICT, "EMAIL_EXISTS", "Email đã được sử dụng");
            }
            Account created = accounts.saveAndFlush(new Account(fullName.trim(), dob, normalized, phone, encoder.encode(password)));
            try {
                // Wallet creation is idempotent, so if the account insert later rolls back a retry is harmless.
                walletClient.createWallet(created.getId());
            } catch (Exception e) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "WALLET_UNAVAILABLE",
                        "Không thể khởi tạo ví, vui lòng thử lại sau");
            }
            notifications.notify(created.getId(), "EMAIL_VERIFICATION_REQUIRED", "Xác thực email",
                    "Vui lòng xác thực email " + normalized + " để hoàn tất đăng ký tài khoản.",
                    NotificationService.ACTION_VERIFY_EMAIL);
            return created;
          });
        } catch (DataIntegrityViolationException e) {
            throw new ApiException(HttpStatus.CONFLICT, "EMAIL_EXISTS", "Email đã được sử dụng");
        }
        sendEmailOtpQuietly(a.getId());   // UC11 precondition: the first OTP is sent by default
        return token(a);
    }

    /** Audit BH-06: throttled per (email, client IP) with backoff, per IP and per email — see {@link LoginThrottle}. */
    @Transactional(readOnly = true)
    public TokenResponse login(String email, String password, String clientIp) {
        String normalized = normalizeEmail(email);
        String ip = clientIp == null || clientIp.isBlank() ? "unknown" : clientIp.trim();
        loginThrottle.checkAllowed(normalized, ip);
        Account a = accounts.findByEmail(normalized).orElse(null);
        if (a == null || !encoder.matches(password, a.getPasswordHash())) {
            loginThrottle.recordFailure(normalized, ip);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Email hoặc mật khẩu không đúng");
        }
        if (a.getStatus() != Account.Status.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_INACTIVE", "Tài khoản đang bị khóa hoặc ngừng hoạt động");
        }
        loginThrottle.recordSuccess(normalized, ip);
        return token(a);
    }

    @Transactional(readOnly = true)
    public AccountDto get(UUID accountId) {
        return AccountDto.of(find(accountId));
    }

    // ------------------------------------------------------------------ UC10: edit account information
    public ProfileUpdate updateProfile(UUID accountId, String fullName, LocalDate dob, String phone, String email) {
        boolean[] changed = {false};
        AccountDto updated;
        try {
            updated = tx.execute(s -> {
                Account a = accounts.lockById(accountId)   // serialized with OTP issue / verify (A2)
                        .orElseThrow(() -> ApiException.notFound("ACCOUNT_NOT_FOUND", "Không tìm thấy tài khoản"));
                if (email != null && !email.isBlank()) {
                    String normalized = normalizeEmail(email);
                    if (!normalized.equals(a.getEmail()) && accounts.existsByEmail(normalized)) {
                        throw new ApiException(HttpStatus.CONFLICT, "EMAIL_EXISTS", "Email đã được sử dụng");
                    }
                    changed[0] = a.changeEmail(normalized);   // "chưa xác thực" + email_version++
                }
                a.updateProfile(fullName.trim(), dob, phone);
                accounts.flush();
                if (changed[0]) otp.invalidateAll(accountId);  // A2/A4: codes sent to the old email stop working
                notifications.notify(accountId, "PROFILE_UPDATED", "Thay đổi thông tin thành công",
                        changed[0] ? "Thông tin tài khoản đã được cập nhật. Email mới cần được xác thực. "
                                + "Các giao dịch đang chờ OTP cần bấm \"Gửi lại mã\" để nhận OTP qua email mới."
                                : "Thông tin tài khoản của bạn đã được cập nhật.", null);
                if (changed[0]) {
                    notifications.notify(accountId, "EMAIL_VERIFICATION_REQUIRED", "Xác thực email mới",
                            "Vui lòng xác thực email " + a.getEmail() + ". Mã OTP đã được gửi tới email này.",
                            NotificationService.ACTION_VERIFY_EMAIL);
                }
                return AccountDto.of(a);
            });
        } catch (DataIntegrityViolationException e) {
            throw new ApiException(HttpStatus.CONFLICT, "EMAIL_EXISTS", "Email đã được sử dụng");
        }
        OtpChallengeService.Issued sent = changed[0] ? sendEmailOtpQuietly(accountId) : null;
        String fresh = null;
        if (changed[0]) {   // tokens carrying the old email are revoked; the caller gets a new one (BH-11)
            revocation.revokeAll(accountId);
            fresh = token(tx.execute(s -> find(accountId))).accessToken();
        }
        return new ProfileUpdate(updated, changed[0], sent, fresh);
    }

    /** Changes the password, revokes every existing token and returns a fresh one (audit BH-11). */
    public TokenResponse changePassword(UUID accountId, String current, String next) {
        Account a = tx.execute(s -> {
            Account acc = find(accountId);
            if (!encoder.matches(current, acc.getPasswordHash())) {
                throw ApiException.business("INVALID_CREDENTIALS", "Mật khẩu hiện tại không đúng");
            }
            acc.changePasswordHash(encoder.encode(next));
            return acc;
        });
        revocation.revokeAll(accountId);
        return token(a);
    }

    /** Logout: revokes the presented token ({@code everywhere}: every token of the account). Audit BH-11. */
    public void logout(UUID accountId, String jti, Long expiresAtEpochSeconds, boolean everywhere) {
        if (everywhere) {
            revocation.revokeAll(accountId);
        } else {
            revocation.revoke(jti, expiresAtEpochSeconds == null ? null : java.time.Instant.ofEpochSecond(expiresAtEpochSeconds));
        }
    }

    /**
     * Step-up by re-entering the password (audit BH-07, option B). Throttled like the login (per account + client IP,
     * backoff), so a stolen session cannot be used to guess the password.
     */
    public boolean verifyPassword(UUID accountId, String password, String clientIp) {
        Account a = tx.execute(s -> find(accountId));
        String source = "step-up|" + (clientIp == null || clientIp.isBlank() ? "unknown" : clientIp.trim());
        loginThrottle.checkAllowed(a.getEmail(), source);
        if (password != null && encoder.matches(password, a.getPasswordHash())) {
            loginThrottle.recordSuccess(a.getEmail(), source);
            return true;
        }
        loginThrottle.recordFailure(a.getEmail(), source);
        return false;
    }

    /** Audit BH-18: the "email already used" answer stays, but bulk probing from one IP is limited. */
    private void limitRegistrations(String clientIp) {
        String ip = clientIp == null || clientIp.isBlank() ? "unknown" : clientIp.trim();
        String key = "auth:register:ip:" + ip;
        Long n = redis.opsForValue().increment(key);
        if (n != null && n == 1) redis.expire(key, Duration.ofHours(1));
        if (n != null && n > maxRegistrationsPerIpPerHour) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "REGISTER_RATE_LIMITED",
                    "Có quá nhiều yêu cầu đăng ký từ địa chỉ này, vui lòng thử lại sau");
        }
    }

    // ------------------------------------------------------------------ UC11 (+UC12/UC13): verify email
    /** UC12 for the email. {@code idempotencyKey} (optional) makes a retried click safe. */
    public OtpChallengeService.Issued requestEmailOtp(UUID accountId, String idempotencyKey) {
        Account a = tx.execute(s -> find(accountId));
        if (a.isEmailVerified()) throw ApiException.business("ALREADY_VERIFIED", "Email đã được xác thực");
        return otp.issue(accountId, Purpose.EMAIL_VERIFICATION, ReferenceType.ACCOUNT, accountId.toString(), null,
                idempotencyKey == null ? OtpChallengeService.Caller.NONE
                        : new OtpChallengeService.Caller("web-app", accountId + ":" + idempotencyKey));
    }

    /** State of the email OTP so the page can show the right countdown after a reload. */
    @Transactional(readOnly = true)
    public OtpChallengeService.Status emailOtpStatus(UUID accountId) {
        Account a = find(accountId);
        return otp.status(accountId, Purpose.EMAIL_VERIFICATION, ReferenceType.ACCOUNT, accountId.toString(),
                a.getEmailVersion());
    }

    private record EmailVerification(OtpChallengeService.Verification result, AccountDto account) {}

    /**
     * One transaction under the account lock (A2): check the code, its email version and mark the email
     * verified together. A wrong code is returned (not thrown) so its attempt counter commits.
     */
    public AccountDto verifyEmail(UUID accountId, String code) {
        EmailVerification r = tx.execute(s -> {
            Account a = accounts.lockById(accountId)
                    .orElseThrow(() -> ApiException.notFound("ACCOUNT_NOT_FOUND", "Không tìm thấy tài khoản"));
            if (a.isEmailVerified()) {
                return new EmailVerification(new OtpChallengeService.Verification(OtpChallengeService.Result.OK, 0),
                        AccountDto.of(a));
            }
            OtpChallengeService.Verification v = otp.verify(accountId, Purpose.EMAIL_VERIFICATION,
                    ReferenceType.ACCOUNT, accountId.toString(), code);
            if (v.result() == OtpChallengeService.Result.OK) {
                a.markEmailVerified();
                notifications.resolveAction(accountId, NotificationService.ACTION_VERIFY_EMAIL);
                notifications.notify(accountId, "EMAIL_VERIFIED", "Xác thực email thành công",
                        "Email " + a.getEmail() + " đã được xác thực.", null);
            }
            return new EmailVerification(v, AccountDto.of(a));
        });
        throwIfNotOk(r.result());
        return r.account();
    }

    /** Maps a UC13 result to the API error the user sees. */
    public static void throwIfNotOk(OtpChallengeService.Verification v) {
        switch (v.result()) {
            case OK -> { }
            case INVALID -> throw ApiException.business("OTP_INVALID",
                    "Mã OTP không đúng. Bạn còn " + v.remainingAttempts() + " lần thử");
            case EXPIRED -> throw ApiException.business("OTP_EXPIRED", "Mã OTP đã hết hạn, vui lòng gửi lại mã");
            case ATTEMPTS_EXCEEDED -> throw ApiException.business("OTP_ATTEMPTS_EXCEEDED",
                    "Nhập sai OTP quá số lần cho phép, vui lòng thử lại sau ít phút");
            case ALREADY_USED -> throw ApiException.business("OTP_ALREADY_USED", "Mã OTP đã được sử dụng");
            case NOT_FOUND -> throw ApiException.business("OTP_NOT_FOUND", "Chưa có mã OTP hợp lệ, vui lòng yêu cầu gửi OTP");
            case OLD_EMAIL_CODE -> throw ApiException.business("OTP_FROM_OLD_EMAIL",
                    "Mã này được gửi tới email cũ. Vui lòng dùng mã gửi tới email hiện tại");
        }
    }

    private OtpChallengeService.Issued sendEmailOtpQuietly(UUID accountId) {
        try {
            return otp.issue(accountId, Purpose.EMAIL_VERIFICATION, ReferenceType.ACCOUNT, accountId.toString(), null,
                    OtpChallengeService.Caller.NONE);
        } catch (ApiException e) {
            // e.g. rate limit / mail down: the user can request a new code from the notification.
            log.info("Email OTP not sent for {}: {}", accountId, e.getCode());
            return null;
        } catch (RuntimeException e) {
            // The account / profile change is already committed: never turn it into a 500 (review nit).
            log.warn("Email OTP not sent for {}", accountId, e);
            return null;
        }
    }

    private static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private Account find(UUID id) {
        return accounts.findById(id).orElseThrow(() -> ApiException.notFound("ACCOUNT_NOT_FOUND", "Không tìm thấy tài khoản"));
    }

    private TokenResponse token(Account a) {
        return new TokenResponse(jwt.issue(a, revocation.currentVersion(a.getId())), "Bearer", jwt.ttlSeconds(),
                AccountDto.of(a));
    }
}
