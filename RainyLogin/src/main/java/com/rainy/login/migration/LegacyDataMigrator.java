package com.rainy.login.migration;

import com.rainy.login.model.PlayerAccount;
import com.rainy.login.model.PlayerLocation;
import com.rainy.login.model.WhitelistEntry;
import com.rainy.login.security.PasswordHasher;
import com.rainy.login.storage.AccountRepository;
import com.rainy.login.storage.StorageException;
import com.rainy.login.storage.WhitelistRepository;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * 旧版数据迁移器：
 * 1) 先完整解析并校验 YAML，再备份原始文件；
 * 2) 明文密码逐个转为 PBKDF2 哈希，不打印密码；
 * 3) 迁移后核对账号/白名单/位置完整性；
 * 4) 仅在所有校验成功后删除原文件，失败时原始文件保持不动。
 */
public final class LegacyDataMigrator {

    private static final List<String> LEGACY_FILES = List.of(
            "player_passwords.yml", "whitelist.yml", "offline-locations.yml");
    private static final DateTimeFormatter BACKUP_TIME = DateTimeFormatter
            .ofPattern("yyyyMMdd-HHmmss").withZone(ZoneId.systemDefault());

    private final Path dataFolder;
    private final Path backupsFolder;
    private final AccountRepository accountRepository;
    private final WhitelistRepository whitelistRepository;
    private final PasswordHasher passwordHasher;
    private final Logger logger;
    private final Clock clock;

    public LegacyDataMigrator(Path dataFolder, Path backupsFolder,
                              AccountRepository accountRepository,
                              WhitelistRepository whitelistRepository,
                              PasswordHasher passwordHasher, Logger logger, Clock clock) {
        this.dataFolder = dataFolder;
        this.backupsFolder = backupsFolder;
        this.accountRepository = accountRepository;
        this.whitelistRepository = whitelistRepository;
        this.passwordHasher = passwordHasher;
        this.logger = logger;
        this.clock = clock;
    }

    public LegacyMigrationResult migrate() throws LegacyMigrationException {
        List<Path> existing = new ArrayList<>();
        for (String name : LEGACY_FILES) {
            Path path = dataFolder.resolve(name);
            if (Files.isRegularFile(path)) {
                existing.add(path);
            }
        }
        if (existing.isEmpty()) {
            return LegacyMigrationResult.empty();
        }

        Instant now = clock.instant();
        List<String> warnings = new ArrayList<>();
        List<PlayerAccount> accounts = parseAccounts(dataFolder.resolve("player_passwords.yml"), now);
        List<WhitelistEntry> whitelist = parseWhitelist(dataFolder.resolve("whitelist.yml"), now);
        Map<String, PlayerLocation> locations = parseLocations(
                dataFolder.resolve("offline-locations.yml"), warnings);

        Path backupDirectory = createBackupDirectory();
        backupFiles(existing, backupDirectory);

        int inserted;
        int locationsUpdated = 0;
        try {
            long before = accountRepository.count();
            inserted = accountRepository.importIfAbsent(accounts);
            long after = accountRepository.count();
            if (after != before + inserted) {
                throw new LegacyMigrationException("账号数量校验失败：迁移前 " + before + "，新增 " + inserted
                        + "，迁移后 " + after);
            }
            for (PlayerAccount account : accounts) {
                Optional<PlayerAccount> stored = accountRepository.findById(account.uuid());
                if (stored.isEmpty()) {
                    throw new LegacyMigrationException("账号完整性校验失败：缺少 " + account.name());
                }
                if (!passwordHasher.isEncoded(stored.get().passwordHash())) {
                    throw new LegacyMigrationException("账号 " + account.name() + " 的密码未被安全哈希");
                }
            }

            if (!whitelist.isEmpty()) {
                whitelistRepository.importAll(whitelist);
                Set<String> storedKeys = new HashSet<>();
                for (WhitelistEntry entry : whitelistRepository.findAll()) {
                    storedKeys.add(entry.nameKey());
                }
                for (WhitelistEntry entry : whitelist) {
                    if (!storedKeys.contains(entry.nameKey())) {
                        throw new LegacyMigrationException("白名单完整性校验失败：缺少 " + entry.playerName());
                    }
                }
            }

            for (Map.Entry<String, PlayerLocation> entry : locations.entrySet()) {
                Optional<PlayerAccount> account = accountRepository.findByName(entry.getKey());
                if (account.isEmpty()) {
                    warnings.add("offline-locations.yml: 未找到账号 " + entry.getKey() + "，已跳过该位置");
                    continue;
                }
                if (!accountRepository.updateLocation(account.get().uuid(), entry.getValue())) {
                    throw new LegacyMigrationException("位置迁移失败：" + entry.getKey());
                }
                Optional<PlayerAccount> verify = accountRepository.findById(account.get().uuid());
                if (verify.isEmpty() || !entry.getValue().equals(verify.get().lastLocation())) {
                    throw new LegacyMigrationException("位置完整性校验失败：" + entry.getKey());
                }
                locationsUpdated++;
            }
        } catch (StorageException e) {
            throw new LegacyMigrationException("写入数据库失败（原始文件已保留）：" + e.getMessage(), e);
        }

        for (Path file : existing) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException e) {
                String message = "已迁移但无法删除旧文件 " + file.getFileName() + "：" + e.getMessage()
                        + "（下次启动会安全地跳过已导入数据）";
                warnings.add(message);
                logger.warning(message);
            }
        }
        return new LegacyMigrationResult(inserted, whitelist.size(), locationsUpdated,
                backupDirectory, List.copyOf(warnings));
    }

    private List<PlayerAccount> parseAccounts(Path file, Instant now) throws LegacyMigrationException {
        if (!Files.isRegularFile(file)) {
            return List.of();
        }
        Object root = loadYaml(file);
        if (root == null) {
            return List.of();
        }
        if (!(root instanceof Map<?, ?> map)) {
            throw new LegacyMigrationException("player_passwords.yml 根节点必须是玩家名称到账号数据的映射");
        }
        List<PlayerAccount> result = new ArrayList<>();
        Map<UUID, String> seenUuids = new HashMap<>();
        Map<String, UUID> seenNames = new HashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String name = entry.getKey() == null ? "" : String.valueOf(entry.getKey()).trim();
            if (name.isEmpty()) {
                throw new LegacyMigrationException("player_passwords.yml 存在空玩家名称");
            }
            if (!(entry.getValue() instanceof Map<?, ?> data)) {
                throw new LegacyMigrationException("player_passwords.yml 玩家 " + name + " 的数据不是映射结构");
            }
            Object rawPassword = data.get("password");
            Object rawUuid = data.get("uuid");
            if (!(rawPassword instanceof String legacyPassword) || legacyPassword.isEmpty()) {
                throw new LegacyMigrationException("player_passwords.yml 玩家 " + name + " 缺少有效密码字段");
            }
            if (!(rawUuid instanceof String uuidText) || uuidText.isBlank()) {
                throw new LegacyMigrationException("player_passwords.yml 玩家 " + name + " 缺少 UUID");
            }
            UUID uuid;
            try {
                uuid = UUID.fromString(uuidText.trim());
            } catch (IllegalArgumentException e) {
                throw new LegacyMigrationException("player_passwords.yml 玩家 " + name + " 的 UUID 无法识别");
            }
            if (seenUuids.containsKey(uuid)) {
                throw new LegacyMigrationException("player_passwords.yml 存在重复 UUID："
                        + name + " 与 " + seenUuids.get(uuid));
            }
            String nameKey = WhitelistEntry.keyOf(name);
            if (seenNames.containsKey(nameKey)) {
                throw new LegacyMigrationException("player_passwords.yml 存在仅大小写不同的重复玩家名称：" + name);
            }
            seenUuids.put(uuid, name);
            seenNames.put(nameKey, uuid);

            String hash;
            if (legacyPassword.startsWith(PasswordHasher.PREFIX + "$")
                    && passwordHasher.isEncoded(legacyPassword)) {
                hash = legacyPassword;
            } else {
                hash = passwordHasher.hash(legacyPassword);
            }
            result.add(new PlayerAccount(uuid, name, hash, now, null, null, 0, false, null));
        }
        return result;
    }

    private List<WhitelistEntry> parseWhitelist(Path file, Instant now) throws LegacyMigrationException {
        if (!Files.isRegularFile(file)) {
            return List.of();
        }
        Object root = loadYaml(file);
        if (root == null) {
            return List.of();
        }
        if (!(root instanceof Map<?, ?> map)) {
            throw new LegacyMigrationException("whitelist.yml 根节点必须是映射结构");
        }
        Object rawList = map.get("whitelist");
        if (rawList == null) {
            return List.of();
        }
        if (!(rawList instanceof List<?> list)) {
            throw new LegacyMigrationException("whitelist.yml 的 whitelist 字段必须是列表");
        }
        Map<String, WhitelistEntry> unique = new LinkedHashMap<>();
        for (Object item : list) {
            if (!(item instanceof String text) || text.trim().isEmpty()) {
                throw new LegacyMigrationException("whitelist.yml 包含空或非字符串的玩家名称");
            }
            String name = text.trim();
            if (name.length() > 64) {
                throw new LegacyMigrationException("whitelist.yml 玩家名称过长：" + name);
            }
            String key = WhitelistEntry.keyOf(name);
            unique.putIfAbsent(key, new WhitelistEntry(key, name, "legacy-import", now));
        }
        return List.copyOf(unique.values());
    }

    private Map<String, PlayerLocation> parseLocations(Path file, List<String> warnings)
            throws LegacyMigrationException {
        if (!Files.isRegularFile(file)) {
            return Map.of();
        }
        Object root = loadYaml(file);
        if (root == null) {
            return Map.of();
        }
        if (!(root instanceof Map<?, ?> map)) {
            throw new LegacyMigrationException("offline-locations.yml 根节点必须是映射结构");
        }
        Object rawLocations = map.get("offlineLocations");
        if (rawLocations == null) {
            return Map.of();
        }
        if (!(rawLocations instanceof Map<?, ?> entries)) {
            throw new LegacyMigrationException("offline-locations.yml 的 offlineLocations 字段必须是映射结构");
        }
        Map<String, PlayerLocation> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : entries.entrySet()) {
            String name = entry.getKey() == null ? "" : String.valueOf(entry.getKey()).trim();
            if (name.isEmpty() || !(entry.getValue() instanceof String text)) {
                warnings.add("offline-locations.yml 存在无法识别的位置记录，已跳过");
                continue;
            }
            try {
                String[] parts = text.split(":", -1);
                if (parts.length != 6 || parts[0].isBlank()) {
                    throw new IllegalArgumentException("字段数量不正确");
                }
                double x = Double.parseDouble(parts[1]);
                double y = Double.parseDouble(parts[2]);
                double z = Double.parseDouble(parts[3]);
                float yaw = Float.parseFloat(parts[4]);
                float pitch = Float.parseFloat(parts[5]);
                if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                        || !Float.isFinite(yaw) || !Float.isFinite(pitch)) {
                    throw new IllegalArgumentException("坐标不是有限数字");
                }
                result.put(WhitelistEntry.keyOf(name), new PlayerLocation(parts[0], x, y, z, yaw, pitch));
            } catch (RuntimeException e) {
                warnings.add("offline-locations.yml 玩家 " + name + " 的位置格式无效，已跳过");
            }
        }
        return result;
    }

    private Object loadYaml(Path file) throws LegacyMigrationException {
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            return new Yaml().load(reader);
        } catch (IOException | RuntimeException e) {
            throw new LegacyMigrationException("解析旧数据文件 " + file.getFileName() + " 失败：" + e.getMessage(), e);
        }
    }

    private Path createBackupDirectory() throws LegacyMigrationException {
        String base = "legacy-" + BACKUP_TIME.format(clock.instant());
        Path directory = backupsFolder.resolve(base);
        int suffix = 1;
        try {
            Files.createDirectories(backupsFolder);
            while (Files.exists(directory)) {
                directory = backupsFolder.resolve(base + "-" + suffix++);
            }
            Files.createDirectories(directory);
            return directory;
        } catch (IOException e) {
            throw new LegacyMigrationException("无法创建旧数据备份目录：" + e.getMessage(), e);
        }
    }

    private static void backupFiles(List<Path> sources, Path backupDirectory)
            throws LegacyMigrationException {
        for (Path source : sources) {
            Path target = backupDirectory.resolve(source.getFileName().toString());
            try {
                Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                throw new LegacyMigrationException("备份旧文件 " + source.getFileName() + " 失败，已中止迁移："
                        + e.getMessage(), e);
            }
        }
    }
}
