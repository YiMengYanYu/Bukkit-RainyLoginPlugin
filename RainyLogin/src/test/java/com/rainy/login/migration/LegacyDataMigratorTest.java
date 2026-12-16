package com.rainy.login.migration;

import com.rainy.login.config.DatabaseConfig;
import com.rainy.login.config.DatabaseType;
import com.rainy.login.model.PlayerAccount;
import com.rainy.login.model.PlayerLocation;
import com.rainy.login.security.PasswordHasher;
import com.rainy.login.storage.AccountRepository;
import com.rainy.login.storage.JdbcAccountRepository;
import com.rainy.login.storage.JdbcDatabase;
import com.rainy.login.storage.JdbcWhitelistRepository;
import com.rainy.login.storage.WhitelistRepository;
import com.rainy.login.support.MutableClock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LegacyDataMigratorTest {

    private static final UUID ALICE_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID BOB_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @TempDir
    Path tempDir;

    @Test
    void migratesLegacyAccountsWhitelistAndLocationsAfterBackup() throws Exception {
        Path data = Files.createDirectories(tempDir.resolve("data"));
        Path backups = data.resolve("backups");
        Logger logger = Logger.getLogger("RainyLoginMigrationTest");
        PasswordHasher hasher = new PasswordHasher(1_000);
        MutableClock clock = new MutableClock(Instant.parse("2026-01-02T03:04:05Z"));
        try (JdbcDatabase database = open(data, logger)) {
            database.initializeSchema();
            AccountRepository accounts = new JdbcAccountRepository(database);
            WhitelistRepository whitelist = new JdbcWhitelistRepository(database);

            Files.writeString(data.resolve("player_passwords.yml"), """
                    Alice:
                      password: 'OldPass123'
                      uuid: 11111111-1111-1111-1111-111111111111
                    Bob:
                      password: 'BobPass456'
                      uuid: 22222222-2222-2222-2222-222222222222
                    """, StandardCharsets.UTF_8);
            Files.writeString(data.resolve("whitelist.yml"), """
                    whitelist:
                    - Alice
                    - alice
                    - Bob
                    """, StandardCharsets.UTF_8);
            Files.writeString(data.resolve("offline-locations.yml"), """
                    offlineLocations:
                      Alice: 'world:1.5:64.0:-2.5:90.0:3.0'
                      Unknown: 'world:0:0:0:0:0'
                    """, StandardCharsets.UTF_8);

            LegacyDataMigrator migrator = new LegacyDataMigrator(data, backups, accounts,
                    whitelist, hasher, logger, clock);
            LegacyMigrationResult result = migrator.migrate();

            assertEquals(2, result.accountsInserted());
            assertEquals(2, result.whitelistEntries());
            assertEquals(1, result.locationsUpdated());
            assertNotNull(result.backupDirectory());
            assertTrue(result.warnings().stream().anyMatch(w -> w.toLowerCase(java.util.Locale.ROOT).contains("unknown")));

            for (String name : new String[]{"player_passwords.yml", "whitelist.yml", "offline-locations.yml"}) {
                assertTrue(Files.isRegularFile(result.backupDirectory().resolve(name)), "迁移前必须备份原始文件：" + name);
                assertFalse(Files.exists(data.resolve(name)), "成功迁移后旧数据文件应移走：" + name);
            }

            PlayerAccount alice = accounts.findById(ALICE_ID).orElseThrow();
            assertFalse(alice.passwordHash().contains("OldPass123"));
            assertTrue(alice.passwordHash().startsWith("pbkdf2_sha256$1000$"));
            assertTrue(hasher.verify("OldPass123", alice.passwordHash()));
            assertEquals(new PlayerLocation("world", 1.5, 64.0, -2.5, 90.0f, 3.0f),
                    alice.lastLocation());
            assertTrue(accounts.findById(BOB_ID).isPresent());
            assertEquals(2, whitelist.findAll().size());

            LegacyMigrationResult secondRun = migrator.migrate();
            assertFalse(secondRun.migratedAnyFile());
            assertEquals(2, accounts.count(), "旧文件已移走，重复启动不得重复插入");
        }
    }

    @Test
    void corruptLegacyFileIsPreservedAndNoAccountIsWritten() throws Exception {
        Path data = Files.createDirectories(tempDir.resolve("data"));
        Path backups = data.resolve("backups");
        Logger logger = Logger.getLogger("RainyLoginMigrationTest");
        try (JdbcDatabase database = open(data, logger)) {
            database.initializeSchema();
            AccountRepository accounts = new JdbcAccountRepository(database);
            WhitelistRepository whitelist = new JdbcWhitelistRepository(database);
            Path legacy = data.resolve("player_passwords.yml");
            Files.writeString(legacy, """
                    BrokenPlayer:
                      uuid: 33333333-3333-3333-3333-333333333333
                    """, StandardCharsets.UTF_8);

            LegacyDataMigrator migrator = new LegacyDataMigrator(data, backups, accounts,
                    whitelist, new PasswordHasher(1_000), logger,
                    new MutableClock(Instant.parse("2026-01-02T03:04:05Z")));
            LegacyMigrationException error = assertThrows(LegacyMigrationException.class, migrator::migrate);
            assertTrue(error.getMessage().contains("BrokenPlayer"));
            assertTrue(Files.isRegularFile(legacy), "迁移失败时不得删除原始文件");
            assertEquals(0, accounts.count());
        }
    }

    @Test
    void invalidUuidFailsClearlyWithoutLeakingPassword() throws Exception {
        Path data = Files.createDirectories(tempDir.resolve("fresh"));
        Logger logger = Logger.getLogger("RainyLoginMigrationTest");
        try (JdbcDatabase database = open(data, logger)) {
            database.initializeSchema();
            Files.writeString(data.resolve("player_passwords.yml"), """
                    BadUuid:
                      password: 'VerySecret999'
                      uuid: not-a-uuid
                    """, StandardCharsets.UTF_8);
            LegacyDataMigrator migrator = new LegacyDataMigrator(data, data.resolve("backups"),
                    new JdbcAccountRepository(database), new JdbcWhitelistRepository(database),
                    new PasswordHasher(1_000), logger, new MutableClock(Instant.now()));
            LegacyMigrationException error = assertThrows(LegacyMigrationException.class, migrator::migrate);
            assertTrue(error.getMessage().contains("BadUuid"));
            assertFalse(error.getMessage().contains("VerySecret999"));
            assertTrue(Files.exists(data.resolve("player_passwords.yml")));
        }
    }

    private static JdbcDatabase open(Path dataFolder, Logger logger) throws Exception {
        DatabaseConfig config = new DatabaseConfig(DatabaseType.SQLITE, "playerdata/rainylogin.db",
                "127.0.0.1", 3306, "rainylogin", "", "", false, 1, 5_000, "rainylogin_");
        return JdbcDatabase.open(config, dataFolder, logger);
    }
}
