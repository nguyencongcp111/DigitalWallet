package com.digitalwallet.payment.service;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Component;

/**
 * Per-account serialisation for checks that span several rows (e.g. the daily transfer limit, audit BH-01).
 * Uses a PostgreSQL transaction-scoped advisory lock: must be called inside a database transaction and is
 * released automatically at commit / rollback.
 */
@Component
public class AccountLocks {
    private static final RowCallbackHandler IGNORE = rs -> { };

    private final JdbcTemplate jdbc;

    public AccountLocks(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public void lock(UUID accountId) {
        jdbc.query("SELECT pg_advisory_xact_lock(?)", IGNORE, key(accountId));
    }

    static long key(UUID id) {
        return id.getMostSignificantBits() ^ id.getLeastSignificantBits();
    }
}
