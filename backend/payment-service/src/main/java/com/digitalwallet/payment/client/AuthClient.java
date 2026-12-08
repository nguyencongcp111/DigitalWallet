package com.digitalwallet.payment.client;

import com.digitalwallet.payment.config.PaymentProperties;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class AuthClient {
    public record AccountInfo(UUID accountId, String fullName, String email, String accountStatus,
                              boolean emailVerified, Instant createdAt) {}

    private final RestClient client;

    public AuthClient(PaymentProperties props) {
        this.client = Remote.client(props.services().authUrl(), 2000, 5000, props.internalToken());
    }

    public AccountInfo account(UUID accountId) {
        return Remote.call("auth-service", () ->
                client.get().uri("/internal/accounts/{id}", accountId).retrieve().body(AccountInfo.class));
    }
}
