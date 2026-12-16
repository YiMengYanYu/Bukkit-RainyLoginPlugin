package com.rainy.login.storage;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * 建表与索引。所有建表语句均为幂等操作，可安全重复执行。
 */
public final class SchemaManager {

    private final JdbcDatabase database;

    public SchemaManager(JdbcDatabase database) {
        this.database = database;
    }

    public void create() {
        database.withConnection(connection -> {
            try (Statement statement = connection.createStatement()) {
                String accounts = database.table("accounts");
                String sessions = database.table("sessions");
                String whitelist = database.table("whitelist");

                statement.executeUpdate("CREATE TABLE IF NOT EXISTS " + accounts + " ("
                        + "uuid VARCHAR(36) NOT NULL PRIMARY KEY,"
                        + "name VARCHAR(64) NOT NULL,"
                        + "name_key VARCHAR(64) NOT NULL,"
                        + "password_hash VARCHAR(255) NOT NULL,"
                        + "registered_at BIGINT NOT NULL,"
                        + "last_login_at BIGINT NULL,"
                        + "last_ip VARCHAR(64) NULL,"
                        + "login_count INT NOT NULL DEFAULT 0,"
                        + "must_change_password INT NOT NULL DEFAULT 0,"
                        + "last_world VARCHAR(128) NULL,"
                        + "last_x DOUBLE NULL,"
                        + "last_y DOUBLE NULL,"
                        + "last_z DOUBLE NULL,"
                        + "last_yaw REAL NULL,"
                        + "last_pitch REAL NULL"
                        + ")");

                statement.executeUpdate("CREATE TABLE IF NOT EXISTS " + sessions + " ("
                        + "session_id VARCHAR(64) NOT NULL PRIMARY KEY,"
                        + "uuid VARCHAR(36) NOT NULL,"
                        + "token_hash VARCHAR(64) NOT NULL,"
                        + "ip VARCHAR(64) NOT NULL,"
                        + "created_at BIGINT NOT NULL,"
                        + "expires_at BIGINT NOT NULL"
                        + ")");

                statement.executeUpdate("CREATE TABLE IF NOT EXISTS " + whitelist + " ("
                        + "name_key VARCHAR(64) NOT NULL PRIMARY KEY,"
                        + "player_name VARCHAR(64) NOT NULL,"
                        + "added_by VARCHAR(64) NULL,"
                        + "added_at BIGINT NOT NULL"
                        + ")");
            }
            ensureIndex(connection, database.table("accounts"),
                    database.table("idx_accounts_name"), "name_key");
            ensureIndex(connection, database.table("sessions"),
                    database.table("idx_sessions_uuid"), "uuid");
        });
    }

    private static void ensureIndex(Connection connection, String table, String index, String column)
            throws SQLException {
        if (indexExists(connection, table, index)) {
            return;
        }
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("CREATE INDEX " + index + " ON " + table + " (" + column + ")");
        } catch (SQLException e) {
            // 某些驱动（尤其 MySQL）的元数据查询对大小写敏感；若索引其实已存在则视为成功
            if (!indexExists(connection, table, index)) {
                throw e;
            }
        }
    }

    private static boolean indexExists(Connection connection, String table, String index) {
        try {
            DatabaseMetaData metaData = connection.getMetaData();
            String catalog = null;
            try {
                catalog = connection.getCatalog();
            } catch (SQLException ignored) {
                // SQLite 可能不支持 catalog
            }
            try (ResultSet rs = metaData.getIndexInfo(catalog, null, table, false, false)) {
                while (rs.next()) {
                    String name = rs.getString("INDEX_NAME");
                    if (name != null && name.equalsIgnoreCase(index)) {
                        return true;
                    }
                }
            }
            // 某些驱动对表名大小写敏感，第二遍使用大写再查一次
            try (ResultSet rs = metaData.getIndexInfo(catalog, null, table.toUpperCase(java.util.Locale.ROOT), false, false)) {
                while (rs.next()) {
                    String name = rs.getString("INDEX_NAME");
                    if (name != null && name.equalsIgnoreCase(index)) {
                        return true;
                    }
                }
            }
        } catch (SQLException ignored) {
            return false;
        }
        return false;
    }
}
