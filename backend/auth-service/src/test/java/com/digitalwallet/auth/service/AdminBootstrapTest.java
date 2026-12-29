package com.digitalwallet.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.digitalwallet.auth.domain.Account;
import com.digitalwallet.auth.domain.AccountRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

class AdminBootstrapTest {
    private static final String EMAIL = "admin@digital-wallet.local";
    private static final String PASSWORD = "unit-test-password-".repeat(2);

    private final AccountRepository accounts = mock(AccountRepository.class);

    private void run(String email, String password) {
        new AdminBootstrap(accounts, email, password).run(null);
    }

    @Test
    void createsOneAdmin() {
        run("  Admin@Digital-Wallet.local ", PASSWORD);
        ArgumentCaptor<Account> saved = ArgumentCaptor.forClass(Account.class);
        verify(accounts).saveAndFlush(saved.capture());
        Account a = saved.getValue();
        assertThat(a.getRole()).isEqualTo(Account.Role.ADMIN);
        assertThat(a.getEmail()).isEqualTo(EMAIL);
        assertThat(a.getFullName()).isEqualTo("Quản trị viên");
        assertThat(a.isEmailVerified()).isTrue();
        assertThat(new BCryptPasswordEncoder().matches(PASSWORD, a.getPasswordHash())).isTrue();
    }

    @Test
    void doesNothingWhenAnAdminExists() {
        when(accounts.existsByRole(Account.Role.ADMIN)).thenReturn(true);
        run(EMAIL, PASSWORD);
        verify(accounts, never()).saveAndFlush(any());
    }

    @Test
    void refusesToPromoteAnExistingUser() {
        when(accounts.existsByEmail(EMAIL)).thenReturn(true);
        assertThatThrownBy(() -> run(EMAIL, PASSWORD)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ADMIN_EMAIL").hasMessageNotContaining(PASSWORD);
        verify(accounts, never()).saveAndFlush(any());
    }

    @Test
    void refusesAMissingOrWeakPassword() {
        assertThatThrownBy(() -> run(EMAIL, "")).isInstanceOf(IllegalStateException.class).hasMessageContaining("ADMIN_PASSWORD");
        assertThatThrownBy(() -> run(EMAIL, "short")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void ordinaryAccountsAreUsers() {
        assertThat(new Account("A", null, "a@example.com", null, "h").getRole()).isEqualTo(Account.Role.USER);
    }
}
