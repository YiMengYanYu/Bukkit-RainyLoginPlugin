package com.rainy.login.storage;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Properties;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 小型有界 JDBC 连接池：固定上限、获取超时、借出校验、归还重置、关闭释放。
 * 插件只做低并发登录业务，无需为一个连接池引入额外依赖。
 */
public final class ConnectionPool implements AutoCloseable {

    @FunctionalInterface
    public interface ConnectionInitializer {
        void initialize(Connection connection) throws SQLException;
    }

    private final String jdbcUrl;
    private final Properties properties;
    private final long timeoutMillis;
    private final ConnectionInitializer initializer;
    private final Logger logger;
    private final Semaphore permits;
    private final BlockingQueue<Connection> idle;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public ConnectionPool(String jdbcUrl, Properties properties, int maxSize, long timeoutMillis,
                          ConnectionInitializer initializer, Logger logger) {
        this.jdbcUrl = jdbcUrl;
        this.properties = new Properties();
        if (properties != null) {
            this.properties.putAll(properties);
        }
        int size = Math.max(1, maxSize);
        this.timeoutMillis = Math.max(100, timeoutMillis);
        this.initializer = initializer;
        this.logger = logger;
        this.permits = new Semaphore(size, true);
        this.idle = new ArrayBlockingQueue<>(size);
    }

    public ConnectionHandle borrow() throws SQLException {
        if (closed.get()) {
            throw new SQLException("数据库连接池已关闭");
        }
        boolean acquired;
        try {
            acquired = permits.tryAcquire(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SQLException("获取数据库连接被中断", e);
        }
        if (!acquired) {
            throw new SQLException("获取数据库连接超时（" + timeoutMillis + " 毫秒）");
        }

        Connection connection = null;
        try {
            connection = pollUsable();
            if (connection != null) {
                return new ConnectionHandle(this, connection);
            }
            connection = DriverManager.getConnection(jdbcUrl, properties);
            if (initializer != null) {
                initializer.initialize(connection);
            }
            return new ConnectionHandle(this, connection);
        } catch (SQLException | RuntimeException e) {
            closeQuietly(connection);
            permits.release();
            throw e;
        }
    }

    private Connection pollUsable() {
        Connection candidate;
        while ((candidate = idle.poll()) != null) {
            try {
                if (!candidate.isClosed() && candidate.isValid(2)) {
                    if (!candidate.getAutoCommit()) {
                        candidate.rollback();
                        candidate.setAutoCommit(true);
                    }
                    return candidate;
                }
            } catch (SQLException ignored) {
                // 损坏的连接直接丢弃
            }
            closeQuietly(candidate);
        }
        return null;
    }

    private void release(Connection connection) {
        if (connection == null) {
            return;
        }
        try {
            if (closed.get()) {
                closeQuietly(connection);
                return;
            }
            boolean usable = true;
            try {
                if (!connection.getAutoCommit()) {
                    connection.rollback();
                    connection.setAutoCommit(true);
                }
                if (connection.isClosed()) {
                    usable = false;
                }
            } catch (SQLException e) {
                usable = false;
                logger.log(Level.FINE, "归还数据库连接时重置失败，已丢弃该连接", e);
            }
            if (!usable || !idle.offer(connection)) {
                closeQuietly(connection);
            }
        } finally {
            permits.release();
        }
    }

    public boolean isClosed() {
        return closed.get();
    }

    public int idleCount() {
        return idle.size();
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        Connection connection;
        while ((connection = idle.poll()) != null) {
            closeQuietly(connection);
        }
    }

    private void closeQuietly(Connection connection) {
        if (connection == null) {
            return;
        }
        try {
            connection.close();
        } catch (SQLException e) {
            logger.log(Level.FINE, "关闭数据库连接时发生异常", e);
        }
    }

    /**
     * 借出的连接句柄，关闭时归还连接池。
     */
    public static final class ConnectionHandle implements AutoCloseable {
        private final ConnectionPool pool;
        private final Connection connection;
        private boolean returned;

        private ConnectionHandle(ConnectionPool pool, Connection connection) {
            this.pool = pool;
            this.connection = connection;
        }

        public Connection connection() {
            return connection;
        }

        @Override
        public void close() {
            if (!returned) {
                returned = true;
                pool.release(connection);
            }
        }
    }
}
