package com.digitalwallet.auth.service;

import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class WalletClient {
    private final RestClient client;

    public WalletClient(@Value("${app.wallet-service-url}") String baseUrl,
                        @Value("${app.internal-token}") String internalToken) {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(2000);
        f.setReadTimeout(5000);
        this.client = RestClient.builder().baseUrl(baseUrl).requestFactory(f)
                .defaultHeader("X-Internal-Token", internalToken).build();
    }

    /** Idempotent on accountId. */
    public void createWallet(UUID accountId) {
        client.post().uri("/internal/wallets").body(Map.of("accountId", accountId)).retrieve().toBodilessEntity();
    }
}
