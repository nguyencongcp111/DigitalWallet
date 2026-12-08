package com.digitalwallet.auth.web;

import com.digitalwallet.auth.service.AccountDto;
import com.digitalwallet.auth.service.AuthService;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

/** Used by Payment Service to read the OTP email address and display names. */
@RestController
@RequestMapping("/internal/accounts")
public class InternalAccountController {
    private final AuthService auth;

    public InternalAccountController(AuthService auth) { this.auth = auth; }

    @GetMapping("/{accountId}")
    public AccountDto get(@PathVariable UUID accountId) { return auth.get(accountId); }
}
