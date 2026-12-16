package com.rainy.login.storage;

import com.rainy.login.config.DatabaseConfig;
import com.rainy.login.config.DatabaseType;
import com.rainy.login.model.PlayerAccount;
import com.rainy.login.model.PlayerLocation;
import com.rainy.login.model.StoredSession;
import com.rainy.login.model.WhitelistEntry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcRepositoryTest {

    @TempDir
    Path tempDir;

    private DatabaseConfig config() {
        return new DatabaseConfig(DatabaseType.SQLITE, "data/test.db", "127.0.0.1", 3306,
                "rainylogin", "", "", false, 8, 5_000, "rt_");
    }

    @Test
    void accountCrudAndSchemaAreIdempotent() throws Exception {
        Logger logger = Logger.getLogger("RainyLoginTest");
        try (JdbcDatabase database = JdbcDatabase.open(config(), tempDir, logger)) {
            database.initializeSchema();
            database.initializeSchema();
            AccountRepository repo = new JdbcAccountRepository(database);
            UUID aliceId = UUID.randomUUID();
            UUID bobId = UUID.randomUUID();
            Instant registered = Instant.ofEpochMilli(1_700_000_000_000L);
            PlayerAccount alice = new PlayerAccount(aliceId, "Alice", "hash-a", registered,
                    null, null, 0, false, null);
            repo.insert(alice);
            assertThrows(DuplicateAccountException.class, () -> repo.insert(alice));
            assertEquals(1, repo.count());

            PlayerAccount loaded = repo.findById(aliceId).orElseThrow();
            assertEquals("Alice", loaded.name());
            assertEquals("hash-a", loaded.passwordHash());
            assertTrue(repo.findByName("aLiCe").isPresent());
            assertTrue(repo.findByName("nobody").isEmpty());

            Instant loginAt = registered.plusSeconds(60);
            repo.updateLogin(aliceId, "Alice", loginAt, "10.0.0.1");
            PlayerAccount afterLogin = repo.findById(aliceId).orElseThrow();
            assertEquals(1, afterLogin.loginCount());
            assertEquals(loginAt, afterLogin.lastLoginAt());
            assertEquals("10.0.0.1", afterLogin.lastIp());

            repo.updatePassword(aliceId, "hash-b", true);
            PlayerAccount afterPassword = repo.findById(aliceId).orElseThrow();
            assertEquals("hash-b", afterPassword.passwordHash());
            assertTrue(afterPassword.mustChangePassword());

            PlayerLocation location = new PlayerLocation("world", 1.5, 64.0, -2.5, 90.0f, 5.0f);
            assertTrue(repo.updateLocation(aliceId, location));
            assertEquals(location, repo.findById(aliceId).orElseThrow().lastLocation());

            PlayerAccount bob = new PlayerAccount(bobId, "Bob", "hash-c", registered,
                    null, null, 0, false, null);
            repo.insert(bob);
            assertFalse(repo.existsOtherAccountWithIp("10.0.0.1", aliceId));
            repo.updateLogin(bobId, "Bob", loginAt, "10.0.0.1");
            assertTrue(repo.existsOtherAccountWithIp("10.0.0.1", aliceId));
            assertFalse(repo.existsOtherAccountWithIp("10.0.0.2", aliceId));

            int imported = repo.importIfAbsent(List.of(alice,
                    new PlayerAccount(UUID.randomUUID(), "Carol", "hash-d", registered,
                            null, null, 0, false, null)));
            assertEquals(1, imported, "已存在 UUID 应跳过，仅新增 Carol");
            assertEquals(3, repo.count());

            repo.delete(bobId);
            assertEquals(2, repo.count());
            assertTrue(repo.findById(bobId).isEmpty());
        }

        // 重新打开数据库验证持久化
        try (JdbcDatabase database = JdbcDatabase.open(config(), tempDir, logger)) {
            AccountRepository repo = new JdbcAccountRepository(database);
            assertEquals(2, repo.count());
            assertTrue(repo.findByName("Alice").isPresent());
        }
    }

    @Test
    void sessionAndWhitelistRepositoriesUseParameterizedCrud() throws Exception {
        Logger logger = Logger.getLogger("RainyLoginTest");
        try (JdbcDatabase database = JdbcDatabase.open(config(), tempDir, logger)) {
            database.initializeSchema();
            SessionRepository sessions = new JdbcSessionRepository(database);
            UUID uuid = UUID.randomUUID();
            Instant now = Instant.ofEpochMilli(1_000_000L);
            StoredSession first = new StoredSession("s1", uuid, "tokenhash1", "127.0.0.1",
                    now, now.plusSeconds(300));
            StoredSession second = new StoredSession("s2", uuid, "tokenhash2", "127.0.0.1",
                    now.plusSeconds(1), now.plusSeconds(600));
            sessions.replaceForUuid(uuid, List.of(first));
            assertEquals(1, sessions.findByUuid(uuid).size());
            assertTrue(sessions.findById("s1").isPresent());
            sessions.replaceForUuid(uuid, List.of(first, second));
            assertEquals(2, sessions.findByUuid(uuid).size());
            assertEquals(1, sessions.deleteExpired(now.plusSeconds(301)));
            assertEquals(1, sessions.findByUuid(uuid).size());
            assertEquals(1, sessions.deleteExpired(now.plusSeconds(601)));
            assertEquals(0, sessions.findByUuid(uuid).size());

            WhitelistRepository whitelist = new JdbcWhitelistRepository(database);
            Instant addedAt = Instant.ofEpochMilli(5_000L);
            WhitelistEntry entry = new WhitelistEntry("alice", "Alice", "Tester", addedAt);
            whitelist.upsert(entry);
            whitelist.upsert(new WhitelistEntry("alice", "Alice", "Tester2", addedAt.plusSeconds(1)));
            List<WhitelistEntry> all = whitelist.findAll();
            assertEquals(1, all.size());
            assertEquals("Tester2", all.get(0).addedBy());

            int imported = whitelist.importAll(List.of(
                    new WhitelistEntry("alice", "Alice", "Legacy", addedAt),
                    new WhitelistEntry("bob", "Bob", "Legacy", addedAt)));
            assertEquals(2, imported);
            assertEquals(2, whitelist.findAll().size());
            assertTrue(whitelist.delete("bob"));
            assertFalse(whitelist.delete("missing"));
            assertEquals(1, whitelist.findAll().size());
        }
    }
}
