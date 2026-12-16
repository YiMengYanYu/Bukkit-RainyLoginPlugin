package com.rainy.login.config;

public enum DatabaseType {
    SQLITE,
    MYSQL;

    public static DatabaseType parse(String value) {
        if (value == null) {
            return SQLITE;
        }
        return switch (value.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "mysql", "mariadb" -> MYSQL;
            default -> SQLITE;
        };
    }
}
