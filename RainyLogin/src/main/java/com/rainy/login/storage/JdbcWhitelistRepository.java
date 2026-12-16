package com.rainy.login.storage;

import com.rainy.login.model.WhitelistEntry;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 独立账号白名单表。白名单与认证逻辑解耦，仅由登录门禁读取缓存。
 */
public final class JdbcWhitelistRepository implements WhitelistRepository {

    private final JdbcDatabase database;
    private final String table;

    public JdbcWhitelistRepository(JdbcDatabase database) {
        this.database = database;
        this.table = database.table("whitelist");
    }

    @Override
    public List<WhitelistEntry> findAll() {
        return database.withConnection(connection -> {
            String sql = "SELECT name_key, player_name, added_by, added_at FROM " + table
                    + " ORDER BY name_key";
            List<WhitelistEntry> result = new ArrayList<>();
            try (PreparedStatement statement = connection.prepareStatement(sql);
                 ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    result.add(new WhitelistEntry(
                            rs.getString("name_key"),
                            rs.getString("player_name"),
                            rs.getString("added_by"),
                            Instant.ofEpochMilli(rs.getLong("added_at"))
                    ));
                }
            }
            return result;
        });
    }

    @Override
    public void upsert(WhitelistEntry entry) {
        database.withConnection(connection -> {
            upsert(connection, entry);
            return null;
        });
    }

    @Override
    public int importAll(List<WhitelistEntry> entries) {
        if (entries == null || entries.isEmpty()) {
            return 0;
        }
        return database.inTransaction(connection -> {
            for (WhitelistEntry entry : entries) {
                upsert(connection, entry);
            }
            return entries.size();
        });
    }

    @Override
    public boolean delete(String nameKey) {
        return database.withConnection(connection -> {
            String sql = "DELETE FROM " + table + " WHERE name_key = ?";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, nameKey);
                return statement.executeUpdate() > 0;
            }
        });
    }

    private void upsert(Connection connection, WhitelistEntry entry) throws SQLException {
        String sql;
        if (database.isSqlite()) {
            sql = "INSERT INTO " + table + " (name_key, player_name, added_by, added_at) "
                    + "VALUES (?, ?, ?, ?) ON CONFLICT(name_key) DO UPDATE SET "
                    + "player_name = excluded.player_name, added_by = excluded.added_by, added_at = excluded.added_at";
        } else {
            sql = "INSERT INTO " + table + " (name_key, player_name, added_by, added_at) "
                    + "VALUES (?, ?, ?, ?) ON DUPLICATE KEY UPDATE "
                    + "player_name = VALUES(player_name), added_by = VALUES(added_by), added_at = VALUES(added_at)";
        }
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, entry.nameKey());
            statement.setString(2, entry.playerName());
            if (entry.addedBy() == null) {
                statement.setNull(3, Types.VARCHAR);
            } else {
                statement.setString(3, entry.addedBy());
            }
            statement.setLong(4, entry.addedAt().toEpochMilli());
            statement.executeUpdate();
        }
    }
}
