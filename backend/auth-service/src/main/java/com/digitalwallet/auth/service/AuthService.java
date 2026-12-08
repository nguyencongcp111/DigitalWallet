package com.digitalwallet.auth.service;

import com.digitalwallet.auth.common.ApiException;
import com.digitalwallet.auth.domain.Account;
import com.digitalwallet.auth.domain.AccountRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {
    public record TokenResponse(String accessToken, String tokenType, long expiresIn, AccountDto account) {}

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Duration VERIFY_TTL = Duration.ofMinutes(15);
    private static final Duration RESEND_COOLDOWN = Duration.ofSeconds(60);
    private static final int VERIFY_MAX_ATTEMPTS = 5;

    private final AccountRepository accounts;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final JwtService jwt;
    private final WalletClient walletClient;
    private final MailService mail;
    private final StringRedisTemplate redis;
    private final String pepper;
    private final int maxLoginFailures;
    private final Duration lockDuration;

    public AuthService(AccountRepository accounts, JwtService jwt, WalletClient walletClient, MailService mail,
                       StringRedisTemplate redis, @Value("${app.otp-pepper}") String pepper,
                       @Value("${app.login.max-failures}") int maxLoginFailures,
                       @Value("${app.login.lock-minutes}") long lockMinutes) {
        this.accounts = accounts;
        this.jwt = jwt;
        this.walletClient = walletClient;
        this.mail = mail;
        this.redis = redis;
        this.pepper = pepper;
        this.maxLoginFailures = maxLoginFailures;
        this.lockDuration = Duration.ofMinutes(lockMinutes);
    }

    /** Creates the account and its wallet (one account owns exactly one wallet). */
    @Transactional
    public TokenResponse register(String fullName, LocalDate dob, String email, String phone, String password) {
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        if (accounts.existsByEmail(normalized)) {
            throw new ApiException(HttpStatus.CONFLICT, "EMAIL_EXISTS", "Email đã được sử dụng");
        }
        Account a = accounts.saveAndFlush(new Account(fullName.trim(), dob, normalized, phone, encoder.encode(password)));
        try {
            // Wallet creation is idempotent, so if the account insert later rolls back a retry is harmless.
            walletClient.createWallet(a.getId());
        } catch (Exception e) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "WALLET_UNAVAILABLE",
                    "Không thể khởi tạo ví, vui lòng thử lại sau");
        }
        sendVerificationCode(a);
        return token(a);
    }

    @Transactional(readOnly = true)
    public TokenResponse login(String email, String password) {
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        String failKey = "auth:login-fail:" + normalized;
        String fails = redis.opsForValue().get(failKey);
        if (fails != null && Integer.parseInt(fails) >= maxLoginFailures) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "LOGIN_TEMPORARILY_LOCKED",
                    "Đăng nhập sai quá nhiều lần, vui lòng thử lại sau " + lockDuration.toMinutes() + " phút");
        }
        Account a = accounts.findByEmail(normalized).orElse(null);
        if (a == null || !encoder.matches(password, a.getPasswordHash())) {
            Long n = redis.opsForValue().increment(failKey);
            if (n != null && n == 1) redis.expire(failKey, lockDuration);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Email hoặc mật khẩu không đúng");
        }
        if (a.getStatus() != Account.Status.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_INACTIVE", "Tài khoản đang bị khóa hoặc ngừng hoạt động");
        }
        redis.delete(failKey);
        return token(a);
    }

    @Transactional(readOnly = true)
    public AccountDto get(UUID accountId) {
        return AccountDto.of(find(accountId));
    }

    @Transactional
    public AccountDto updateProfile(UUID accountId, String fullName, LocalDate dob, String phone) {
        Account a = find(accountId);
        a.updateProfile(fullName.trim(), dob, phone);
        return AccountDto.of(a);
    }

    @Transactional
    public void changePassword(UUID accountId, String current, String next) {
        Account a = find(accountId);
        if (!encoder.matches(current, a.getPasswordHash())) {
            throw ApiException.business("INVALID_CREDENTIALS", "Mật khẩu hiện tại không đúng");
        }
        a.changePasswordHash(encoder.encode(next));
    }

    @Transactional(readOnly = true)
    public void resendVerification(UUID accountId) {
        Account a = find(accountId);
        if (a.isEmailVerified()) throw ApiException.business("ALREADY_VERIFIED", "Email đã được xác minh");
        String cooldown = "auth:verify-cooldown:" + accountId;
        if (Boolean.FALSE.equals(redis.opsForValue().setIfAbsent(cooldown, "1", RESEND_COOLDOWN))) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RESEND_TOO_SOON", "Vui lòng đợi 60 giây trước khi gửi lại mã");
        }
        sendVerificationCode(a);
    }

    @Transactional
    public AccountDto verifyEmail(UUID accountId, String code) {
        Account a = find(accountId);
        if (a.isEmailVerified()) return AccountDto.of(a);
        String key = "auth:verify:" + accountId;
        String attemptsKey = key + ":attempts";
        String expected = redis.opsForValue().get(key);
        if (expected == null) throw ApiException.business("CODE_EXPIRED", "Mã xác minh đã hết hạn, vui lòng gửi lại mã");
        Long attempts = redis.opsForValue().increment(attemptsKey);
        redis.expire(attemptsKey, VERIFY_TTL);
        if (attempts != null && attempts > VERIFY_MAX_ATTEMPTS) {
            redis.delete(key);
            throw ApiException.business("TOO_MANY_ATTEMPTS", "Nhập sai quá số lần cho phép, vui lòng gửi lại mã");
        }
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                hash(accountId, code.trim()).getBytes(StandardCharsets.UTF_8))) {
            throw ApiException.business("INVALID_CODE", "Mã xác minh không đúng");
        }
        redis.delete(key);
        redis.delete(attemptsKey);
        a.markEmailVerified();
        return AccountDto.of(a);
    }

    private void sendVerificationCode(Account a) {
        String code = String.format("%06d", RANDOM.nextInt(1_000_000));
        redis.opsForValue().set("auth:verify:" + a.getId(), hash(a.getId(), code), VERIFY_TTL);
        redis.delete("auth:verify:" + a.getId() + ":attempts");
        mail.send(a.getEmail(), "[Ví điện tử] Mã xác minh email",
                "Xin chào " + a.getFullName() + ",\n\nMã xác minh email của bạn là: " + code
                        + "\nMã có hiệu lực trong 15 phút.\n\nĐây là hệ thống ví điện tử mô phỏng.");
    }

    private String hash(UUID accountId, String code) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256")
                    .digest((pepper + ":" + accountId + ":" + code).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private Account find(UUID id) {
        return accounts.findById(id).orElseThrow(() -> ApiException.notFound("ACCOUNT_NOT_FOUND", "Không tìm thấy tài khoản"));
    }

    private TokenResponse token(Account a) {
        return new TokenResponse(jwt.issue(a), "Bearer", jwt.ttlSeconds(), AccountDto.of(a));
    }
}
