package com.rainy.login.storage;

import com.rainy.login.model.PlayerAccount;
import com.rainy.login.model.PlayerLocation;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 账号表的参数化 SQL 实现。所有耗时调用均由上层放在异步线程执行。
 */
public final class JdbcAccountRepository implements AccountRepository {

    private static final String COLUMNS = "uuid, name, name_key, password_hash, registered_at, "
            + "last_login_at, last_ip, login_count, must_change_password, last_world, "
            + "last_x, last_y, last_z, last_yaw, last_pitch";

    private final JdbcDatabase database;
    private final String table;

    public JdbcAccountRepository(JdbcDatabase database) {
        this.database = database;
        this.table = database.table("accounts");
    }

    @Override
    public Optional<PlayerAccount> findById(UUID uuid) {
        return database.withConnection(connection -> {
            String sql = "SELECT " + COLUMNS + " FROM " + table + " WHERE uuid = ?";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, uuid.toString());
                try (ResultSet rs = statement.executeQuery()) {
                    return rs.next() ? Optional.of(map(rs)) : Optional.empty();
                }
            }
        });
    }

    @Override
    public Optional<PlayerAccount> findByName(String name) {
        return database.withConnection(connection -> {
            String sql = "SELECT " + COLUMNS + " FROM " + table
                    + " WHERE name_key = ? ORDER BY last_login_at DESC LIMIT 1";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, com.rainy.login.model.WhitelistEntry.keyOf(name));
                try (ResultSet rs = statement.executeQuery()) {
                    return rs.next() ? Optional.of(map(rs)) : Optional.empty();
                }
            }
        });
    }

    @Override
    public long count() {
        return database.withConnection(connection -> {
            String sql = "SELECT COUNT(*) FROM " + table;
            try (PreparedStatement statement = connection.prepareStatement(sql);
                 ResultSet rs = statement.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        });
    }

    @Override
    public void insert(PlayerAccount account) {
        database.withConnection(connection -> {
            try {
                insertAccount(connection, account);
            } catch (SQLException e) {
                if (isConstraintViolation(e)) {
                    throw new DuplicateAccountException("账号已存在", e);
                }
                throw e;
            }
        });
    }

    @Override
    public int importIfAbsent(List<PlayerAccount> accounts) {
        if (accounts == null || accounts.isEmpty()) {
            return 0;
        }
        return database.inTransaction(connection -> {
            int inserted = 0;
            if (database.isSqlite()) {
                String sql = "INSERT OR IGNORE INTO " + table + " (" + COLUMNS + ") VALUES ("
                        + "?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    for (PlayerAccount account : accounts) {
                        bindInsert(statement, account);
                        statement.addBatch();
                    }
                    int[] results = statement.executeBatch();
                    for (int result : results) {
                        if (result > 0 || result == java.sql.Statement.SUCCESS_NO_INFO) {
                            inserted++;
                        }
                    }
                }
                return inserted;
            }
            for (PlayerAccount account : accounts) {
                if (exists(connection, account.uuid())) {
                    continue;
                }
                insertAccount(connection, account);
                inserted++;
            }
            return inserted;
        });
    }

    @Override
    public void updatePassword(UUID uuid, String passwordHash, boolean mustChangePassword) {
        int updated = database.withConnection(connection -> {
            String sql = "UPDATE " + table + " SET password_hash = ?, must_change_password = ? WHERE uuid = ?";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, passwordHash);
                statement.setInt(2, mustChangePassword ? 1 : 0);
                statement.setString(3, uuid.toString());
                return statement.executeUpdate();
            }
        });
        if (updated != 1) {
            throw new StorageException("更新密码失败：账号不存在");
        }
    }

    @Override
    public void updateLogin(UUID uuid, String name, Instant loginAt, String lastIp) {
        int updated = database.withConnection(connection -> {
            String sql = "UPDATE " + table + " SET name = ?, name_key = ?, last_login_at = ?, "
                    + "last_ip = ?, login_count = login_count + 1 WHERE uuid = ?";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, name);
                statement.setString(2, com.rainy.login.model.WhitelistEntry.keyOf(name));
                statement.setLong(3, loginAt.toEpochMilli());
                if (lastIp == null) {
                    statement.setNull(4, Types.VARCHAR);
                } else {
                    statement.setString(4, lastIp);
                }
                statement.setString(5, uuid.toString());
                return statement.executeUpdate();
            }
        });
        if (updated != 1) {
            throw new StorageException("更新登录记录失败：账号不存在");
        }
    }

    @Override
    public boolean updateLocation(UUID uuid, PlayerLocation location) {
        if (location == null) {
            return false;
        }
        return database.withConnection(connection -> {
            String sql = "UPDATE " + table + " SET last_world = ?, last_x = ?, last_y = ?, "
                    + "last_z = ?, last_yaw = ?, last_pitch = ? WHERE uuid = ?";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, location.world());
                statement.setDouble(2, location.x());
                statement.setDouble(3, location.y());
                statement.setDouble(4, location.z());
                statement.setFloat(5, location.yaw());
                statement.setFloat(6, location.pitch());
                statement.setString(7, uuid.toString());
                return statement.executeUpdate() == 1;
            }
        });
    }

    @Override
    public void delete(UUID uuid) {
        database.withConnection(connection -> {
            String sql = "DELETE FROM " + table + " WHERE uuid = ?";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, uuid.toString());
                statement.executeUpdate();
            }
        });
    }

    @Override
    public boolean existsOtherAccountWithIp(String ip, UUID excludedUuid) {
        if (ip == null) {
            return false;
        }
        return database.withConnection(connection -> {
            String sql = "SELECT 1 FROM " + table + " WHERE last_ip = ? AND uuid <> ? LIMIT 1";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, ip);
                statement.setString(2, excludedUuid.toString());
                try (ResultSet rs = statement.executeQuery()) {
                    return rs.next();
                }
            }
        });
    }

    private void insertAccount(Connection connection, PlayerAccount account) throws SQLException {
        String sql = "INSERT INTO " + table + " (" + COLUMNS + ") VALUES ("
                + "?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bindInsert(statement, account);
            statement.executeUpdate();
        }
    }

    private static void bindInsert(PreparedStatement statement, PlayerAccount account) throws SQLException {
        statement.setString(1, account.uuid().toString());
        statement.setString(2, account.name());
        statement.setString(3, com.rainy.login.model.WhitelistEntry.keyOf(account.name()));
        statement.setString(4, account.passwordHash());
        statement.setLong(5, account.registeredAt().toEpochMilli());
        if (account.lastLoginAt() == null) {
            statement.setNull(6, Types.BIGINT);
        } else {
            statement.setLong(6, account.lastLoginAt().toEpochMilli());
        }
        if (account.lastIp() == null) {
            statement.setNull(7, Types.VARCHAR);
        } else {
            statement.setString(7, account.lastIp());
        }
        statement.setInt(8, account.loginCount());
        statement.setInt(9, account.mustChangePassword() ? 1 : 0);
        PlayerLocation location = account.lastLocation();
        if (location == null) {
            statement.setNull(10, Types.VARCHAR);
            statement.setNull(11, Types.DOUBLE);
            statement.setNull(12, Types.DOUBLE);
            statement.setNull(13, Types.DOUBLE);
            statement.setNull(14, Types.REAL);
            statement.setNull(15, Types.REAL);
        } else {
            statement.setString(10, location.world());
            statement.setDouble(11, location.x());
            statement.setDouble(12, location.y());
            statement.setDouble(13, location.z());
            statement.setFloat(14, location.yaw());
            statement.setFloat(15, location.pitch());
        }
    }

    private boolean exists(Connection connection, UUID uuid) throws SQLException {
        String sql = "SELECT 1 FROM " + table + " WHERE uuid = ?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, uuid.toString());
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static boolean isConstraintViolation(SQLException e) {
        String state = e.getSQLState();
        int code = e.getErrorCode();
        return (state != null && state.startsWith("23")) || code == 19 || code == 1062;
    }

    private static PlayerAccount map(ResultSet rs) throws SQLException {
        UUID uuid = UUID.fromString(rs.getString("uuid"));
        Instant registeredAt = Instant.ofEpochMilli(rs.getLong("registered_at"));
        long lastLoginRaw = rs.getLong("last_login_at");
        Instant lastLoginAt = rs.wasNull() ? null : Instant.ofEpochMilli(lastLoginRaw);
        String lastIp = rs.getString("last_ip");
        String world = rs.getString("last_world");
        PlayerLocation location = null;
        if (world != null) {
            double x = rs.getDouble("last_x");
            double y = rs.getDouble("last_y");
            double z = rs.getDouble("last_z");
            float yaw = rs.getFloat("last_yaw");
            float pitch = rs.getFloat("last_pitch");
            location = new PlayerLocation(world, x, y, z, yaw, pitch);
        }
        return new PlayerAccount(uuid, rs.getString("name"), rs.getString("password_hash"),
                registeredAt, lastLoginAt, lastIp, rs.getInt("login_count"),
                rs.getInt("must_change_password") != 0, location);
    }

}
