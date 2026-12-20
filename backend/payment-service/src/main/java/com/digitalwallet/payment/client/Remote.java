package com.digitalwallet.payment.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.function.Supplier;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

final class Remote {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private Remote() {}

    static RestClient client(String baseUrl, int connectMs, int readMs, String internalToken) {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(connectMs);
        f.setReadTimeout(readMs);
        RestClient.Builder b = RestClient.builder().baseUrl(baseUrl).requestFactory(f);
        if (internalToken != null) {
            b.defaultHeader("X-Internal-Token",
                    com.digitalwallet.payment.common.Secrets.require("INTERNAL_TOKEN", internalToken));
        }
        return b.build();
    }

    /** Maps 4xx to RemoteBusinessException and everything else to RemoteUnavailableException. */
    static <T> T call(String service, Supplier<T> call) {
        try {
            return call.get();
        } catch (HttpClientErrorException e) {
            String code = "REMOTE_ERROR";
            String message = e.getStatusText();
            try {
                JsonNode n = MAPPER.readTree(e.getResponseBodyAsString());
                if (n.hasNonNull("code")) code = n.get("code").asText();
                if (n.hasNonNull("message")) message = n.get("message").asText();
                else if (n.hasNonNull("detail")) message = n.get("detail").asText();
            } catch (Exception ignored) {
                // non-JSON body
            }
            throw new RemoteBusinessException(e.getStatusCode().value(), code, message);
        } catch (RestClientException e) {
            throw new RemoteUnavailableException(service, e);
        }
    }
}
