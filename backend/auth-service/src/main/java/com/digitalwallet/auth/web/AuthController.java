package com.digitalwallet.auth.web;

import com.digitalwallet.auth.common.BirthYearAfter;
import com.digitalwallet.auth.common.ApiException;
import com.digitalwallet.auth.service.AccountDto;
import com.digitalwallet.auth.service.AuthService;
import com.digitalwallet.auth.service.OtpChallengeService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    public record RegisterRequest(
            @NotBlank @Size(max = 150) String fullName,
            @Past(message = "Ngày sinh phải ở trong quá khứ") @BirthYearAfter(minYear = 1930, message = "Năm sinh không được trước 1930") LocalDate dob,
            @NotBlank @Email @Size(max = 255) String email,
            @Pattern(regexp = "^[0-9+]{9,15}$", message = "Số điện thoại không hợp lệ") String phoneNumber,
            @NotBlank @Size(min = 8, max = 72, message = "Mật khẩu phải từ 8 đến 72 ký tự") String password) {}
    public record LoginRequest(@NotBlank String email, @NotBlank String password) {}
    public record UpdateProfileRequest(
            @NotBlank(message = "Họ và tên không được để trống") @Size(max = 150) String fullName,
            @Past(message = "Ngày sinh phải ở trong quá khứ") @BirthYearAfter(minYear = 1930, message = "Năm sinh không được trước 1930") LocalDate dob,
            @Pattern(regexp = "^[0-9+]{9,15}$", message = "Số điện thoại không hợp lệ") String phoneNumber,
            @Email(message = "Email không hợp lệ") @Size(max = 255) String email) {}
    public record ChangePasswordRequest(@NotBlank String currentPassword,
            @NotBlank @Size(min = 8, max = 72, message = "Mật khẩu phải từ 8 đến 72 ký tự") String newPassword) {}
    public record VerifyEmailRequest(@NotBlank @Pattern(regexp = "^[0-9]{6}$", message = "OTP gồm 6 chữ số") String code) {}

    private final AuthService auth;

    public AuthController(AuthService auth) { this.auth = auth; }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthService.TokenResponse register(@Valid @RequestBody RegisterRequest r,
                                              @RequestHeader(value = "X-Client-IP", required = false) String clientIp) {
        return auth.register(r.fullName(), r.dob(), r.email(), r.phoneNumber(), r.password(), clientIp);
    }

    /**
     * Audit BH-11. Revokes the presented token; {@code everywhere=true} revokes every token of the account.
     * X-Token-Id / X-Token-Exp are set by the gateway from the verified JWT (client values are stripped).
     */
    @PostMapping("/logout")
    public Map<String, String> logout(@RequestHeader("X-Account-Id") UUID accountId,
                                      @RequestHeader(value = "X-Token-Id", required = false) String jti,
                                      @RequestHeader(value = "X-Token-Exp", required = false) Long exp,
                                      @RequestParam(defaultValue = "false") boolean everywhere) {
        auth.logout(accountId, jti, exp, everywhere);
        return Map.of("message", everywhere ? "Đã đăng xuất khỏi mọi thiết bị" : "Đã đăng xuất");
    }

    @PostMapping("/login")
    public AuthService.TokenResponse login(@Valid @RequestBody LoginRequest r,
                                           @RequestHeader(value = "X-Client-IP", required = false) String clientIp) {
        return auth.login(r.email(), r.password(), clientIp);   // X-Client-IP is set by the gateway only
    }

    // UC06
    @GetMapping("/me")
    public AccountDto me(@RequestHeader("X-Account-Id") UUID accountId) {
        return auth.get(accountId);
    }

    // UC10
    @PutMapping("/me")
    public AuthService.ProfileUpdate update(@RequestHeader("X-Account-Id") UUID accountId,
                                            @Valid @RequestBody UpdateProfileRequest r) {
        return auth.updateProfile(accountId, r.fullName(), r.dob(), r.phoneNumber(), r.email());
    }

    @PostMapping("/me/password")
    public Map<String, String> changePassword(@RequestHeader("X-Account-Id") UUID accountId,
                                              @Valid @RequestBody ChangePasswordRequest r) {
        // Every older token is revoked; the response carries a fresh one (audit BH-11).
        AuthService.TokenResponse t = auth.changePassword(accountId, r.currentPassword(), r.newPassword());
        return Map.of("message", "Đổi mật khẩu thành công", "accessToken", t.accessToken());
    }

    // UC11 = UC12 (request OTP) + UC13 (verify OTP) with purpose EMAIL_VERIFICATION
    @PostMapping("/verify-email/otp")
    public OtpChallengeService.Issued requestEmailOtp(@RequestHeader("X-Account-Id") UUID accountId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        if (key != null && !key.matches("^[A-Za-z0-9-]{8,100}$")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_IDEMPOTENCY_KEY", "Idempotency-Key không hợp lệ");
        }
        return auth.requestEmailOtp(accountId, key);
    }

    @GetMapping("/verify-email/otp")
    public OtpChallengeService.Status emailOtpStatus(@RequestHeader("X-Account-Id") UUID accountId) {
        return auth.emailOtpStatus(accountId);
    }

    @PostMapping("/verify-email")
    public AccountDto verifyEmail(@RequestHeader("X-Account-Id") UUID accountId, @Valid @RequestBody VerifyEmailRequest r) {
        return auth.verifyEmail(accountId, r.code());
    }
}
