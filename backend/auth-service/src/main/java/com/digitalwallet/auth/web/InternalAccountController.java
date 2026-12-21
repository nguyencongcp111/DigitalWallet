package com.digitalwallet.auth.web;

import com.digitalwallet.auth.service.AccountDto;
import com.digitalwallet.auth.service.AuthService;
import java.util.UUID;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.*;

/** Used by Payment Service to read the OTP email address and display names. */
@RestController
@RequestMapping("/internal/accounts")
public class InternalAccountController {
    private final AuthService auth;

    public InternalAccountController(AuthService auth) { this.auth = auth; }

    @GetMapping("/{accountId}")
    public AccountDto get(@PathVariable UUID accountId) { return auth.get(accountId); }

    public record VerifyPasswordRequest(@jakarta.validation.constraints.NotBlank String password, String clientIp) {}

    /** Step-up by password for Payment Service (audit BH-07); throttled per account + client IP. */
    @PostMapping("/{accountId}/verify-password")
    public java.util.Map<String, Boolean> verifyPassword(@PathVariable UUID accountId,
                                                        @jakarta.validation.Valid @RequestBody VerifyPasswordRequest r) {
        return java.util.Map.of("valid", auth.verifyPassword(accountId, r.password(), r.clientIp()));
    }
}
