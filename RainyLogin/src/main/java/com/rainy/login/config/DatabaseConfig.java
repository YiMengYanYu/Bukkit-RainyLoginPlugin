package com.rainy.login.config;

import java.nio.file.Path;

/**
 * 数据库连接配置。password 只保存在内存中，任何日志输出都不得包含该字段。
 */
public record DatabaseConfig(
        DatabaseType type,
        String sqliteFile,
        String host,
        int port,
        String database,
        String username,
        String password,
        boolean useSsl,
        int maximumPoolSize,
        int connectionTimeoutMillis,
        String tablePrefix
) {

    public static DatabaseConfig defaults() {
        return new DatabaseConfig(DatabaseType.SQLITE, "playerdata/rainylogin.db", "127.0.0.1", 3306,
                "rainylogin", "rainylogin", "", false, 8, 5000, "rainylogin_");
    }

    public Path sqlitePath(Path dataFolder) {
        return dataFolder.resolve(sqliteFile).toAbsolutePath().normalize();
    }

    public String jdbcUrl(Path dataFolder) {
        if (type == DatabaseType.SQLITE) {
            return "jdbc:sqlite:" + sqlitePath(dataFolder);
        }
        return "jdbc:mysql://" + host + ":" + port + "/" + database
                + "?useSSL=" + useSsl
                + "&allowPublicKeyRetrieval=" + !useSsl
                + "&characterEncoding=UTF-8"
                + "&useUnicode=true"
                + "&serverTimezone=UTC"
                + "&connectTimeout=" + connectionTimeoutMillis
                + "&socketTimeout=" + connectionTimeoutMillis;
    }

    @Override
    public String toString() {
        if (type == DatabaseType.SQLITE) {
            return "SQLite(" + sqliteFile + ")";
        }
        // 刻意忽略 password，避免被意外拼进日志
        return "MySQL(" + host + ":" + port + "/" + database + ", user=" + username + ")";
    }
}
