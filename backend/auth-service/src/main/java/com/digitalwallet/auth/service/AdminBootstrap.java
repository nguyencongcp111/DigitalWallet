package com.digitalwallet.auth.service;

import com.digitalwallet.auth.common.Secrets;
import com.digitalwallet.auth.domain.Account;
import com.digitalwallet.auth.domain.AccountRepository;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Creates the administrator of the admin console on the first start. Does nothing once an administrator exists, so a
 * changed password is never reset. An existing user is never promoted: that stops the start with a clear message.
 * The administrator has no wallet.
 */
@Component
public class AdminBootstrap implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);

    private final AccountRepository accounts;
    private final String email;
    private final String password;

    public AdminBootstrap(AccountRepository accounts, @Value("${app.admin.email}") String email,
                          @Value("${app.admin.password}") String password) {
        this.accounts = accounts;
        this.email = email.trim().toLowerCase(Locale.ROOT);
        this.password = Secrets.require("ADMIN_PASSWORD", password);
    }

    @Override
    public void run(ApplicationArguments args) {
        if (accounts.existsByRole(Account.Role.ADMIN)) return;
        if (accounts.existsByEmail(email)) {
            throw new IllegalStateException("ADMIN_EMAIL already belongs to an ordinary user, who is not promoted. "
                    + "Set ADMIN_EMAIL to an unused address.");
        }
        accounts.saveAndFlush(Account.admin(email, new BCryptPasswordEncoder().encode(password)));
        log.info("Administrator account created");
    }
}
