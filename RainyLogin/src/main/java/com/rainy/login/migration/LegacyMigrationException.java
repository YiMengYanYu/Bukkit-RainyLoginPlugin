package com.rainy.login.migration;

public final class LegacyMigrationException extends Exception {

    public LegacyMigrationException(String message) {
        super(message);
    }

    public LegacyMigrationException(String message, Throwable cause) {
        super(message, cause);
    }
}
