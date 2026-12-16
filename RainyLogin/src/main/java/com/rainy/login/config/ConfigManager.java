package com.rainy.login.config;

import com.rainy.login.security.PasswordPolicy;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * 统一管理四个配置文件：启动时严格加载，热重载时保持“全部成功才替换”的语义。
 */
public final class ConfigManager {

    public static final String CONFIG_FILE = "config.yml";
    public static final String MESSAGES_FILE = "messages.yml";
    public static final String DATABASE_FILE = "database.yml";
    public static final String PASSWORD_POLICY_FILE = "password-policy.yml";

    private static final Pattern TABLE_PREFIX = Pattern.compile("^[A-Za-z0-9_]{0,12}$");

    private final JavaPlugin plugin;
    private final Logger logger;
    private final Path dataFolder;

    private volatile AppConfig config = AppConfig.defaults();
    private volatile Messages messages;
    private volatile PasswordPolicy passwordPolicy = PasswordPolicy.defaults();
    private volatile DatabaseConfig databaseConfig = DatabaseConfig.defaults();
    private volatile List<String> lastWarnings = List.of();
    private volatile String loadedDatabaseFingerprint = "";

    public ConfigManager(JavaPlugin plugin, Logger logger) {
        this.plugin = plugin;
        this.logger = logger;
        this.dataFolder = plugin.getDataFolder().toPath();
    }

    public AppConfig config() {
        return config;
    }

    public Messages messages() {
        return messages;
    }

    public PasswordPolicy passwordPolicy() {
        return passwordPolicy;
    }

    public DatabaseConfig databaseConfig() {
        return databaseConfig;
    }

    public List<String> lastWarnings() {
        return lastWarnings;
    }

    /**
     * 首次完整加载。失败时抛出异常，不替换任何现有配置。
     */
    public void loadAll() throws ConfigException {
        List<String> warnings = new ArrayList<>();
        ensureDefaultFiles();

        YamlConfiguration configYaml = readYaml(CONFIG_FILE);
        AppConfig loadedConfig = parseAppConfig(configYaml, warnings);
        Messages loadedMessages = new Messages(readYaml(MESSAGES_FILE));
        PasswordPolicy loadedPolicy = PasswordPolicy.load(readYaml(PASSWORD_POLICY_FILE), warnings);
        DatabaseConfig loadedDatabase = parseDatabaseConfig(readYaml(DATABASE_FILE), warnings);
        String fingerprint = fingerprint(DATABASE_FILE);

        this.config = loadedConfig;
        this.messages = loadedMessages;
        this.passwordPolicy = loadedPolicy;
        this.databaseConfig = loadedDatabase;
        this.loadedDatabaseFingerprint = fingerprint;
        this.lastWarnings = List.copyOf(warnings);
        for (String warning : warnings) {
            logger.warning(warning);
        }
    }

    /**
     * 热重载 config.yml / messages.yml / password-policy.yml。
     * database.yml 变更无法安全热切换，会给出警告但不做部分替换。
     */
    public List<String> reloadHot() throws ConfigException {
        List<String> warnings = new ArrayList<>();
        ensureDefaultFiles();

        AppConfig loadedConfig = parseAppConfig(readYaml(CONFIG_FILE), warnings);
        Messages loadedMessages = new Messages(readYaml(MESSAGES_FILE));
        PasswordPolicy loadedPolicy = PasswordPolicy.load(readYaml(PASSWORD_POLICY_FILE), warnings);

        String currentFingerprint = fingerprint(DATABASE_FILE);
        if (!currentFingerprint.equals(loadedDatabaseFingerprint)) {
            warnings.add("database.yml 已发生变化，数据库配置需要重启服务器后才会生效。");
        }

        this.config = loadedConfig;
        this.messages = loadedMessages;
        this.passwordPolicy = loadedPolicy;
        this.lastWarnings = List.copyOf(warnings);
        for (String warning : warnings) {
            logger.warning(warning);
        }
        return List.copyOf(warnings);
    }

    private void ensureDefaultFiles() throws ConfigException {
        try {
            Files.createDirectories(dataFolder);
        } catch (IOException e) {
            throw new ConfigException(CONFIG_FILE, "无法创建插件数据目录：" + e.getMessage(), e);
        }
        for (String name : List.of(CONFIG_FILE, MESSAGES_FILE, DATABASE_FILE, PASSWORD_POLICY_FILE)) {
            Path path = dataFolder.resolve(name);
            if (!Files.exists(path)) {
                try {
                    plugin.saveResource(name, false);
                } catch (IllegalArgumentException e) {
                    throw new ConfigException(name, "插件内置默认资源缺失", e);
                }
            }
        }
    }

    private YamlConfiguration readYaml(String name) throws ConfigException {
        Path file = dataFolder.resolve(name);
        YamlConfiguration yaml = new YamlConfiguration();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            yaml.load(reader);
        } catch (IOException | InvalidConfigurationException | RuntimeException e) {
            if (DATABASE_FILE.equals(name)) {
                throw new ConfigException(name,
                        "YAML 解析失败；为避免数据库密码进入日志，此处不输出原始解析片段，请检查缩进、冒号与引号。", e);
            }
            throw new ConfigException(name, "YAML 解析失败，请检查缩进、冒号与引号：" + e.getMessage(), e);
        }
        try (InputStream in = plugin.getResource(name)) {
            if (in == null) {
                throw new ConfigException(name, "插件内置默认资源缺失");
            }
            YamlConfiguration defaults = new YamlConfiguration();
            defaults.load(new InputStreamReader(in, StandardCharsets.UTF_8));
            yaml.setDefaults(defaults);
        } catch (IOException | InvalidConfigurationException e) {
            throw new ConfigException(name, "插件内置默认资源无法读取：" + e.getMessage(), e);
        }
        return yaml;
    }

    private AppConfig parseAppConfig(YamlConfiguration y, List<String> w) {
        AppConfig.Auth auth = new AppConfig.Auth(
                bool(y, "auth.allow-registration", true, w),
                bool(y, "auth.allow-logout", true, w),
                range(y, "auth.login-timeout-seconds", 60, 10, 3600, w),
                bool(y, "auth.hide-join-message", false, w)
        );

        String bypassPermission = string(y, "protection.command-bypass-permission",
                "rainylogin.protection.command-bypass", w).trim();
        List<String> whitelist = list(y, "protection.command-whitelist",
                List.of("login", "l", "register", "reg"), w);
        AppConfig.Protection protection = new AppConfig.Protection(
                bool(y, "protection.prevent-movement", true, w),
                bool(y, "protection.prevent-jump", true, w),
                bool(y, "protection.prevent-block-break", true, w),
                bool(y, "protection.prevent-block-place", true, w),
                bool(y, "protection.prevent-container-open", true, w),
                bool(y, "protection.prevent-inventory-click", true, w),
                bool(y, "protection.prevent-crafting", true, w),
                bool(y, "protection.prevent-item-use", true, w),
                bool(y, "protection.prevent-item-drop", true, w),
                bool(y, "protection.prevent-item-pickup", true, w),
                bool(y, "protection.prevent-attack", true, w),
                bool(y, "protection.prevent-damage", true, w),
                bool(y, "protection.prevent-entity-interaction", true, w),
                bool(y, "protection.prevent-chat", true, w),
                bool(y, "protection.enforce-command-whitelist", true, w),
                bypassPermission,
                whitelist,
                bool(y, "protection.teleport-to-spawn", true, w),
                bool(y, "protection.restore-last-location", true, w),
                bool(y, "protection.invulnerable", true, w),
                bool(y, "protection.reminder.enabled", true, w),
                range(y, "protection.reminder.interval-seconds", 15, 5, 300, w)
        );

        AppConfig.Session session = new AppConfig.Session(
                bool(y, "session.enabled", false, w),
                range(y, "session.lifetime-minutes", 30, 1, 10080, w),
                bool(y, "session.bind-ip", true, w),
                bool(y, "session.allow-concurrent-login", false, w),
                bool(y, "session.logout-clears-session", true, w),
                range(y, "session.cleanup-interval-minutes", 10, 1, 1440, w)
        );

        AppConfig.Captcha captcha = new AppConfig.Captcha(
                bool(y, "captcha.enabled", true, w),
                range(y, "captcha.length", 5, 4, 7, w),
                range(y, "captcha.expire-seconds", 60, 10, 600, w),
                range(y, "captcha.max-attempts", 3, 1, 10, w),
                range(y, "captcha.cooldown-millis", 600, 0, 5000, w)
        );

        AppConfig.Privacy privacy = new AppConfig.Privacy(
                bool(y, "privacy.hide-inventory-until-login", true, w)
        );

        AppConfig.IpLogin ipLogin = new AppConfig.IpLogin(
                bool(y, "ip-login.enabled", false, w),
                bool(y, "ip-login.allow-multiple-accounts", true, w),
                bool(y, "ip-login.require-reverify-on-ip-change", true, w),
                bool(y, "ip-login.record-last-ip", true, w)
        );
        if (ipLogin.enabled() && !ipLogin.recordLastIp()) {
            w.add("config.yml: ip-login.enabled=true 但 record-last-ip=false，没有最近 IP 时无法自动登录。");
        }

        AppConfig.Whitelist whitelistConfig = new AppConfig.Whitelist(
                bool(y, "whitelist.enabled", false, w));

        AppConfig.Failure failure = new AppConfig.Failure(
                range(y, "failure.max-failures", 5, 1, 100, w),
                range(y, "failure.attempt-cooldown-millis", 800, 0, 60000, w),
                range(y, "failure.failure-cooldown-seconds", 3, 0, 3600, w),
                range(y, "failure.lockout-seconds", 300, 5, 86400, w),
                range(y, "failure.failure-expiry-seconds", 600, 60, 604800, w)
        );

        Pattern compiledNamePattern = Pattern.compile("^[A-Za-z0-9_]{2,16}$");
        String namePattern = string(y, "security.player-name-pattern", compiledNamePattern.pattern(), w);
        try {
            compiledNamePattern = Pattern.compile(namePattern);
        } catch (RuntimeException e) {
            w.add("config.yml: security.player-name-pattern 不是合法正则，已回退为默认规则");
            compiledNamePattern = Pattern.compile("^[A-Za-z0-9_]{2,16}$");
        }
        AppConfig.Security security = new AppConfig.Security(
                range(y, "security.hash-iterations", 600_000, 10_000, 5_000_000, w),
                bool(y, "security.validate-player-names", true, w),
                compiledNamePattern.pattern()
        );

        AppConfig.Logging logging = new AppConfig.Logging(
                bool(y, "logging.debug", false, w),
                bool(y, "logging.audit-file", true, w));

        AppConfig.Backup backup = new AppConfig.Backup(
                bool(y, "backup.enabled", true, w),
                range(y, "backup.interval-minutes", 360, 1, 525600, w),
                range(y, "backup.max-backups", 10, 1, 1000, w),
                bool(y, "backup.backup-on-shutdown", true, w),
                string(y, "backup.folder", "backups", w).trim()
        );

        AppConfig.Performance performance = new AppConfig.Performance(
                range(y, "performance.async-threads", 2, 1, 16, w));

        return new AppConfig(auth, protection, captcha, privacy, session, ipLogin, whitelistConfig, failure,
                security, logging, backup, performance);
    }

    private DatabaseConfig parseDatabaseConfig(YamlConfiguration y, List<String> w) throws ConfigException {
        String typeText = string(y, "type", "sqlite", w);
        DatabaseType type;
        if (typeText.equalsIgnoreCase("sqlite")) {
            type = DatabaseType.SQLITE;
        } else if (typeText.equalsIgnoreCase("mysql") || typeText.equalsIgnoreCase("mariadb")) {
            type = DatabaseType.MYSQL;
        } else {
            w.add("database.yml: 未知数据库类型 '" + typeText + "'，已回退为 SQLite");
            type = DatabaseType.SQLITE;
        }

        String sqliteFile = string(y, "sqlite.file", "playerdata/rainylogin.db", w).trim();
        if (sqliteFile.isEmpty()) {
            throw new ConfigException(DATABASE_FILE, "sqlite.file 不能为空");
        }

        String host = string(y, "mysql.host", "127.0.0.1", w).trim();
        int port = intValue(y, "mysql.port", 3306, w);
        String database = string(y, "mysql.database", "rainylogin", w).trim();
        String username = string(y, "mysql.username", "rainylogin", w).trim();
        String password = resolveEnvironment(string(y, "mysql.password", "", w), w);
        boolean useSsl = bool(y, "mysql.use-ssl", false, w);
        int poolSize = range(y, "mysql.maximum-pool-size", 8, 1, 32, w);
        int timeout = range(y, "connection-timeout-millis", 5000, 500, 60000, w);
        String prefix = string(y, "table-prefix", "rainylogin_", w).trim();

        if (type == DatabaseType.MYSQL) {
            if (host.isEmpty() || database.isEmpty() || username.isEmpty()) {
                throw new ConfigException(DATABASE_FILE, "MySQL 模式下 host、database、username 不能为空");
            }
            if (port < 1 || port > 65535) {
                throw new ConfigException(DATABASE_FILE, "mysql.port 必须在 1-65535 之间");
            }
        } else {
            poolSize = 1;
        }
        if (!TABLE_PREFIX.matcher(prefix).matches()) {
            throw new ConfigException(DATABASE_FILE, "table-prefix 只能包含字母、数字、下划线且不超过 12 个字符");
        }

        return new DatabaseConfig(type, sqliteFile, host, port, database, username, password,
                useSsl, poolSize, timeout, prefix);
    }

    private static String resolveEnvironment(String value, List<String> warnings) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        if (trimmed.startsWith("${") && trimmed.endsWith("}")) {
            String expression = trimmed.substring(2, trimmed.length() - 1);
            String name = expression;
            String fallback = "";
            int separator = expression.indexOf(":-");
            if (separator >= 0) {
                name = expression.substring(0, separator);
                fallback = expression.substring(separator + 2);
            }
            String env = System.getenv(name);
            if (env == null) {
                warnings.add("database.yml: 环境变量 " + name + " 未设置，MySQL 密码使用回退值");
                return fallback;
            }
            return env;
        }
        return value;
    }

    private static boolean bool(YamlConfiguration y, String path, boolean def, List<String> w) {
        if (!y.contains(path)) {
            return def;
        }
        if (!y.isBoolean(path)) {
            w.add("config.yml: " + path + " 应为 true/false，已使用默认值 " + def);
            return def;
        }
        return y.getBoolean(path, def);
    }

    private static int intValue(YamlConfiguration y, String path, int def, List<String> w) {
        if (!y.contains(path)) {
            return def;
        }
        if (!y.isInt(path)) {
            w.add("config.yml: " + path + " 应为整数，已使用默认值 " + def);
            return def;
        }
        return y.getInt(path, def);
    }

    private static int range(YamlConfiguration y, String path, int def, int min, int max, List<String> w) {
        int value = intValue(y, path, def, w);
        if (value < min || value > max) {
            w.add("config.yml: " + path + " 超出范围 " + min + "-" + max + "，已使用默认值 " + def);
            return def;
        }
        return value;
    }

    private static String string(YamlConfiguration y, String path, String def, List<String> w) {
        if (!y.contains(path)) {
            return def;
        }
        if (!y.isString(path)) {
            w.add("config.yml: " + path + " 应为字符串，已使用默认值");
            return def;
        }
        return y.getString(path, def);
    }

    private static List<String> list(YamlConfiguration y, String path, List<String> def, List<String> w) {
        if (!y.contains(path)) {
            return List.copyOf(def);
        }
        if (!y.isList(path)) {
            w.add("config.yml: " + path + " 应为字符串列表，已使用默认值");
            return List.copyOf(def);
        }
        List<String> result = new ArrayList<>();
        for (Object item : y.getList(path, List.of())) {
            if (item instanceof String text) {
                result.add(text);
            } else {
                w.add("config.yml: " + path + " 中存在非字符串项，已忽略该项");
            }
        }
        return result;
    }

    private String fingerprint(String name) throws ConfigException {
        Path file = dataFolder.resolve(name);
        try {
            byte[] bytes = Files.readAllBytes(file);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(bytes));
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new ConfigException(name, "无法读取配置文件内容：" + e.getMessage(), e);
        }
    }

    public Logger logger() {
        return logger;
    }

    public static String normalizeLocale(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }
}
