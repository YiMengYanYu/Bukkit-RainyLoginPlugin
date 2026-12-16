package com.rainy.login.storage;

import com.rainy.login.config.DatabaseConfig;
import com.rainy.login.config.DatabaseType;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Properties;
import java.util.logging.Logger;

/**
 * JDBC 基础设施：持有连接池、表名前缀，并提供连接/事务模板方法。
 */
public final class JdbcDatabase implements AutoCloseable {

    @FunctionalInterface
    public interface SqlFunction<T> {
        T apply(Connection connection) throws SQLException;
    }

    @FunctionalInterface
    public interface SqlConsumer {
        void accept(Connection connection) throws SQLException;
    }

    private final DatabaseType type;
    private final ConnectionPool pool;
    private final String tablePrefix;
    private final Path dataFolder;

    private JdbcDatabase(DatabaseType type, ConnectionPool pool, String tablePrefix, Path dataFolder) {
        this.type = type;
        this.pool = pool;
        this.tablePrefix = tablePrefix;
        this.dataFolder = dataFolder;
    }

    public static JdbcDatabase open(DatabaseConfig config, Path dataFolder, Logger logger) throws SQLException {
        String driverClass;
        Properties properties = new Properties();
        ConnectionPool.ConnectionInitializer initializer;

        if (config.type() == DatabaseType.SQLITE) {
            driverClass = "org.sqlite.JDBC";
            Path dbPath = config.sqlitePath(dataFolder);
            Path parent = dbPath.getParent();
            if (parent != null) {
                try {
                    Files.createDirectories(parent);
                } catch (IOException e) {
                    throw new SQLException("无法创建 SQLite 数据目录：" + parent, e);
                }
            }
            initializer = connection -> {
                try (java.sql.Statement statement = connection.createStatement()) {
                    statement.execute("PRAGMA busy_timeout=5000");
                    statement.execute("PRAGMA foreign_keys=ON");
                    statement.execute("PRAGMA journal_mode=WAL");
                    statement.execute("PRAGMA synchronous=NORMAL");
                }
            };
        } else {
            driverClass = "com.mysql.cj.jdbc.Driver";
            properties.setProperty("user", config.username());
            properties.setProperty("password", config.password());
            properties.setProperty("connectTimeout", String.valueOf(config.connectionTimeoutMillis()));
            properties.setProperty("socketTimeout", String.valueOf(config.connectionTimeoutMillis()));
            initializer = connection -> {
                try (java.sql.Statement statement = connection.createStatement()) {
                    statement.execute("SET NAMES utf8mb4");
                }
            };
        }

        try {
            Class.forName(driverClass);
        } catch (ClassNotFoundException e) {
            throw new SQLException("未找到 JDBC 驱动：" + driverClass, e);
        }

        ConnectionPool pool = new ConnectionPool(config.jdbcUrl(dataFolder), properties,
                config.maximumPoolSize(), config.connectionTimeoutMillis(), initializer, logger);
        return new JdbcDatabase(config.type(), pool, config.tablePrefix(), dataFolder);
    }

    public DatabaseType type() {
        return type;
    }

    public boolean isSqlite() {
        return type == DatabaseType.SQLITE;
    }

    public String table(String baseName) {
        return tablePrefix + baseName;
    }

    public Path dataFolder() {
        return dataFolder;
    }

    public <T> T withConnection(SqlFunction<T> function) {
        try (ConnectionPool.ConnectionHandle handle = pool.borrow()) {
            return function.apply(handle.connection());
        } catch (SQLException e) {
            throw new StorageException("数据库操作失败：" + e.getMessage(), e);
        }
    }

    public void withConnection(SqlConsumer consumer) {
        withConnection(connection -> {
            consumer.accept(connection);
            return null;
        });
    }

    public <T> T inTransaction(SqlFunction<T> function) {
        try (ConnectionPool.ConnectionHandle handle = pool.borrow()) {
            Connection connection = handle.connection();
            connection.setAutoCommit(false);
            try {
                T result = function.apply(connection);
                connection.commit();
                return result;
            } catch (SQLException | RuntimeException e) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackError) {
                    e.addSuppressed(rollbackError);
                }
                throw e;
            } finally {
                try {
                    connection.setAutoCommit(true);
                } catch (SQLException ignored) {
                    // 连接已损坏时由连接池丢弃
                }
            }
        } catch (SQLException e) {
            throw new StorageException("数据库事务失败：" + e.getMessage(), e);
        }
    }

    public void initializeSchema() {
        new SchemaManager(this).create();
    }

    @Override
    public void close() {
        pool.close();
    }
}
