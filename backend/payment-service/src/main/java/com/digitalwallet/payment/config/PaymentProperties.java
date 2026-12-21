package com.digitalwallet.payment.config;

import java.math.BigDecimal;
import java.time.ZoneId;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app")
public record PaymentProperties(
        String internalToken,
        ZoneId zone,
        Services services,
        Limits limits,
        int transactionExpiryMinutes,
        Fds fds) {

    public record Services(String authUrl, String walletUrl, String fdsUrl, String bpsUrl, String fdsToken,
                           String bpsToken) {}

    public record Limits(BigDecimal transferMin, BigDecimal transferMax, BigDecimal transferDailyMax,
                         BigDecimal transferFee, BigDecimal depositMin, BigDecimal depositMax,
                         int maxLinkedBankAccounts) {}

    public record Fds(int timeoutMs, BigDecimal fallbackStepUpAmount, BigDecimal fallbackNewRecipientAmount,
                      int fallbackMaxTxPerHour, BigDecimal thresholdMedium, BigDecimal thresholdHigh,
                      BigDecimal missingBalanceStepUpAmount) {}
}
