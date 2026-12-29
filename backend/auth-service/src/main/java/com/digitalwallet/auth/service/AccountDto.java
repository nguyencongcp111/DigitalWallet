package com.digitalwallet.auth.service;

import com.digitalwallet.auth.domain.Account;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Account view without the password hash. */
public record AccountDto(UUID accountId, String username, String fullName, LocalDate dob, String email,
                         String phoneNumber, String accountStatus, boolean emailVerified, Instant createdAt,
                         String role) {
    public static AccountDto of(Account a) {
        return new AccountDto(a.getId(), a.getEmail(), a.getFullName(), a.getDob(), a.getEmail(),
                a.getPhoneNumber(), a.getStatus().name(), a.isEmailVerified(), a.getCreatedAt(),
                a.getRole().name());
    }
}
