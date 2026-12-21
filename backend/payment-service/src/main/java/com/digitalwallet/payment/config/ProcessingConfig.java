package com.digitalwallet.payment.config;

import java.util.concurrent.Executor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Background processing after OTP / step-up (audit BH-08): risk evaluation and ledger posting no longer run inside
 * the HTTP request, so a slow Wallet / FDS cannot make the gateway time out on a transaction that then succeeds.
 * If the pool is saturated the task is rejected and the reconciler picks the transaction up (OTP_VERIFIED /
 * PROCESSING are both recovered).
 */
@Configuration
public class ProcessingConfig {
    @Bean(name = "txProcessingExecutor")
    public Executor txProcessingExecutor() {
        ThreadPoolTaskExecutor e = new ThreadPoolTaskExecutor();
        e.setCorePoolSize(4);
        e.setMaxPoolSize(8);
        e.setQueueCapacity(200);
        e.setThreadNamePrefix("tx-proc-");
        e.setWaitForTasksToCompleteOnShutdown(true);
        e.setAwaitTerminationSeconds(20);
        e.initialize();
        return e;
    }
}
