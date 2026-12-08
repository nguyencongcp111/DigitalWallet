package com.digitalwallet.auth.web;

import com.digitalwallet.auth.service.AccountDto;
import com.digitalwallet.auth.service.AuthService;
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
            @Past LocalDate dob,
            @NotBlank @Email @Size(max = 255) String email,
            @Pattern(regexp = "^[0-9+]{9,15}$", message = "Số điện thoại không hợp lệ") String phoneNumber,
            @NotBlank @Size(min = 8, max = 72, message = "Mật khẩu phải từ 8 đến 72 ký tự") String password) {}
    public record LoginRequest(@NotBlank String email, @NotBlank String password) {}
    public record UpdateProfileRequest(@NotBlank @Size(max = 150) String fullName, @Past LocalDate dob,
            @Pattern(regexp = "^[0-9+]{9,15}$", message = "Số điện thoại không hợp lệ") String phoneNumber) {}
    public record ChangePasswordRequest(@NotBlank String currentPassword,
            @NotBlank @Size(min = 8, max = 72, message = "Mật khẩu phải từ 8 đến 72 ký tự") String newPassword) {}
    public record VerifyEmailRequest(@NotBlank @Pattern(regexp = "^[0-9]{6}$", message = "Mã gồm 6 chữ số") String code) {}

    private final AuthService auth;

    public AuthController(AuthService auth) { this.auth = auth; }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthService.TokenResponse register(@Valid @RequestBody RegisterRequest r) {
        return auth.register(r.fullName(), r.dob(), r.email(), r.phoneNumber(), r.password());
    }

    @PostMapping("/login")
    public AuthService.TokenResponse login(@Valid @RequestBody LoginRequest r) {
        return auth.login(r.email(), r.password());
    }

    @GetMapping("/me")
    public AccountDto me(@RequestHeader("X-Account-Id") UUID accountId) {
        return auth.get(accountId);
    }

    @PutMapping("/me")
    public AccountDto update(@RequestHeader("X-Account-Id") UUID accountId, @Valid @RequestBody UpdateProfileRequest r) {
        return auth.updateProfile(accountId, r.fullName(), r.dob(), r.phoneNumber());
    }

    @PostMapping("/me/password")
    public Map<String, String> changePassword(@RequestHeader("X-Account-Id") UUID accountId,
                                              @Valid @RequestBody ChangePasswordRequest r) {
        auth.changePassword(accountId, r.currentPassword(), r.newPassword());
        return Map.of("message", "Đổi mật khẩu thành công");
    }

    @PostMapping("/verify-email")
    public AccountDto verifyEmail(@RequestHeader("X-Account-Id") UUID accountId, @Valid @RequestBody VerifyEmailRequest r) {
        return auth.verifyEmail(accountId, r.code());
    }

    @PostMapping("/verify-email/resend")
    public Map<String, String> resend(@RequestHeader("X-Account-Id") UUID accountId) {
        auth.resendVerification(accountId);
        return Map.of("message", "Đã gửi lại mã xác minh tới email");
    }
}
