package com.digitalwallet.payment.common;

import java.util.Locale;

/**
 * Fail-fast validation of secrets at startup (audit finding BH-03): a service must not run with a missing,
 * short or placeholder secret such as the old committed "change-me-..." development defaults.
 */
public final class Secrets {
    static final int MIN_LENGTH = 32;

    private Secrets() {}

    public static String require(String name, String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " is not set. Create infrastructure/.env with "
                    + "'python scripts/development/init_env.py' or export " + name + ".");
        }
        String lower = value.toLowerCase(Locale.ROOT);
        if (value.length() < MIN_LENGTH || lower.contains("change-me") || lower.contains("changeme")
                || lower.contains("<generated")) {
            throw new IllegalStateException(name + " is too short or a placeholder: use at least " + MIN_LENGTH
                    + " random characters (python scripts/development/init_env.py).");
        }
        return value;
    }
}
