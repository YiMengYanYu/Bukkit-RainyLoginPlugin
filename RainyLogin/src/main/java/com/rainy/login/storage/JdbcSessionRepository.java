package com.rainy.login.storage;

import com.rainy.login.model.StoredSession;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 会话镜像表。token_hash 为随机会话令牌的 SHA-256 十六进制摘要。
 */
public final class JdbcSessionRepository implements SessionRepository {

    private static final String COLUMNS = "session_id, uuid, token_hash, ip, created_at, expires_at";

    private final JdbcDatabase database;
    private final String table;

    public JdbcSessionRepository(JdbcDatabase database) {
        this.database = database;
        this.table = database.table("sessions");
    }

    @Override
    public Optional<StoredSession> findById(String sessionId) {
        return database.withConnection(connection -> {
            String sql = "SELECT " + COLUMNS + " FROM " + table + " WHERE session_id = ?";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, sessionId);
                try (ResultSet rs = statement.executeQuery()) {
                    return rs.next() ? Optional.of(map(rs)) : Optional.empty();
                }
            }
        });
    }

    @Override
    public List<StoredSession> findByUuid(UUID uuid) {
        return database.withConnection(connection -> {
            String sql = "SELECT " + COLUMNS + " FROM " + table
                    + " WHERE uuid = ? ORDER BY created_at DESC";
            List<StoredSession> result = new ArrayList<>();
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, uuid.toString());
                try (ResultSet rs = statement.executeQuery()) {
                    while (rs.next()) {
                        result.add(map(rs));
                    }
                }
            }
            return result;
        });
    }

    @Override
    public void replaceForUuid(UUID uuid, List<StoredSession> sessions) {
        database.inTransaction(connection -> {
            try (PreparedStatement delete = connection.prepareStatement(
                    "DELETE FROM " + table + " WHERE uuid = ?")) {
                delete.setString(1, uuid.toString());
                delete.executeUpdate();
            }
            if (sessions == null || sessions.isEmpty()) {
                return null;
            }
            String insert = "INSERT INTO " + table + " (" + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?)";
            try (PreparedStatement statement = connection.prepareStatement(insert)) {
                for (StoredSession session : sessions) {
                    bind(statement, session);
                    statement.addBatch();
                }
                statement.executeBatch();
            }
            return null;
        });
    }

    @Override
    public int deleteExpired(Instant now) {
        return database.withConnection(connection -> {
            String sql = "DELETE FROM " + table + " WHERE expires_at <= ?";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setLong(1, now.toEpochMilli());
                return statement.executeUpdate();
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

    private static void bind(PreparedStatement statement, StoredSession session) throws SQLException {
        statement.setString(1, session.sessionId());
        statement.setString(2, session.uuid().toString());
        statement.setString(3, session.tokenHash());
        statement.setString(4, session.ip());
        statement.setLong(5, session.createdAt().toEpochMilli());
        statement.setLong(6, session.expiresAt().toEpochMilli());
    }

    private static StoredSession map(ResultSet rs) throws SQLException {
        return new StoredSession(
                rs.getString("session_id"),
                UUID.fromString(rs.getString("uuid")),
                rs.getString("token_hash"),
                rs.getString("ip"),
                Instant.ofEpochMilli(rs.getLong("created_at")),
                Instant.ofEpochMilli(rs.getLong("expires_at"))
        );
    }
}
