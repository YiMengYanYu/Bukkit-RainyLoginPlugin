package com.rainy.login;

import com.rainy.login.auth.AuthService;
import com.rainy.login.auth.AuthStateService;
import com.rainy.login.captcha.CaptchaListener;
import com.rainy.login.captcha.CaptchaService;
import com.rainy.login.command.AdminCommandExecutor;
import com.rainy.login.command.PlayerCommandExecutor;
import com.rainy.login.config.ConfigException;
import com.rainy.login.config.ConfigManager;
import com.rainy.login.listener.LoginGateListener;
import com.rainy.login.listener.PlayerConnectionListener;
import com.rainy.login.listener.PlayerProtectionListener;
import com.rainy.login.migration.LegacyDataMigrator;
import com.rainy.login.migration.LegacyMigrationException;
import com.rainy.login.migration.LegacyMigrationResult;
import com.rainy.login.protection.CommandAllowlist;
import com.rainy.login.privacy.InventoryPrivacyListener;
import com.rainy.login.privacy.InventoryPrivacyService;
import com.rainy.login.privacy.NmsClientInventorySender;
import com.rainy.login.security.LoginFailureGuard;
import com.rainy.login.security.PasswordHasher;
import com.rainy.login.service.AuditLogger;
import com.rainy.login.service.BackupService;
import com.rainy.login.service.WhitelistService;
import com.rainy.login.session.SessionService;
import com.rainy.login.storage.AccountCache;
import com.rainy.login.storage.AccountRepository;
import com.rainy.login.storage.JdbcAccountRepository;
import com.rainy.login.storage.JdbcDatabase;
import com.rainy.login.storage.JdbcSessionRepository;
import com.rainy.login.storage.JdbcWhitelistRepository;
import com.rainy.login.storage.SessionRepository;
import com.rainy.login.storage.StorageException;
import com.rainy.login.storage.WhitelistRepository;
import com.rainy.login.util.AsyncExecutor;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabExecutor;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * RainyLogin 插件入口：只负责组装依赖、注册监听器/命令与生命周期管理。
 * 数据库初始化与旧数据迁移在异步线程完成，就绪前通过登录门禁拒绝玩家进入。
 */
public class RainyLoginPlugin extends JavaPlugin {

    private final AtomicBoolean initializing = new AtomicBoolean(false);
    private volatile boolean ready;
    private volatile String initializationError;
    private volatile ScheduledFuture<?> cleanupFuture;

    private ConfigManager configManager;
    private AsyncExecutor asyncExecutor;
    private JdbcDatabase database;
    private AccountRepository accountRepository;
    private SessionRepository sessionRepository;
    private WhitelistRepository whitelistRepository;
    private PasswordHasher passwordHasher;
    private LoginFailureGuard failureGuard;
    private AuthStateService authStateService;
    private AccountCache accountCache;
    private SessionService sessionService;
    private CaptchaService captchaService;
    private InventoryPrivacyService inventoryPrivacyService;
    private WhitelistService whitelistService;
    private BackupService backupService;
    private AuditLogger auditLogger;
    private AuthService authService;
    private CommandAllowlist commandAllowlist;

    @Override
    public void onEnable() {
        Logger log = getLogger();
        configManager = new ConfigManager(this, log);
        try {
            configManager.loadAll();
        } catch (ConfigException e) {
            log.log(Level.SEVERE, "配置加载失败，RainyLogin 未启动：" + e.getMessage());
            initializationError = e.getMessage();
            return;
        }

        try {
            ensureDirectories();
            Path dataFolder = getDataFolder().toPath();
            asyncExecutor = new AsyncExecutor(configManager.config().performance().asyncThreads(),
                    "RainyLogin", log);
            database = JdbcDatabase.open(configManager.databaseConfig(), dataFolder, log);

            accountRepository = new JdbcAccountRepository(database);
            sessionRepository = new JdbcSessionRepository(database);
            whitelistRepository = new JdbcWhitelistRepository(database);
            passwordHasher = new PasswordHasher(configManager.config().security().hashIterations());
            failureGuard = new LoginFailureGuard(Clock.systemUTC());
            authStateService = new AuthStateService();
            accountCache = new AccountCache();

            Clock clock = Clock.systemUTC();
            sessionService = new SessionService(sessionRepository, asyncExecutor,
                    () -> configManager.config().session(), log, clock);
            captchaService = new CaptchaService(this, configManager, clock);
            inventoryPrivacyService = new InventoryPrivacyService(this, configManager,
                    new NmsClientInventorySender(log));
            whitelistService = new WhitelistService(whitelistRepository, clock);
            backupService = new BackupService(database, asyncExecutor, configManager, log, clock);
            auditLogger = new AuditLogger(log, asyncExecutor, configManager, dataFolder);
            authService = new AuthService(this, configManager, accountRepository, accountCache,
                    passwordHasher, failureGuard, authStateService, sessionService,
                    captchaService, inventoryPrivacyService,
                    asyncExecutor, auditLogger, log);
            commandAllowlist = new CommandAllowlist();

            registerListeners();
            registerCommands();
            refreshAllowlist();

            log.info("RainyLogin " + getDescription().getVersion() + " 正在初始化，存储后端："
                    + configManager.databaseConfig().type());
            startInitialization();
        } catch (SQLException e) {
            failStartup("数据库连接配置无效：" + e.getMessage(), e);
        } catch (RuntimeException e) {
            failStartup("插件启动失败：" + e.getMessage(), e);
        }
    }

    private void ensureDirectories() {
        Path dataFolder = getDataFolder().toPath();
        for (String child : List.of("playerdata", "backups", "logs")) {
            try {
                Files.createDirectories(dataFolder.resolve(child));
            } catch (IOException e) {
                getLogger().warning("创建目录 " + child + " 失败：" + e.getMessage());
            }
        }
    }

    private void registerListeners() {
        Bukkit.getPluginManager().registerEvents(
                new LoginGateListener(this, configManager, whitelistService), this);
        Bukkit.getPluginManager().registerEvents(
                new PlayerConnectionListener(this, configManager, authService), this);
        Bukkit.getPluginManager().registerEvents(
                new PlayerProtectionListener(this, authService, configManager, commandAllowlist), this);
        Bukkit.getPluginManager().registerEvents(
                new CaptchaListener(captchaService, configManager), this);
        Bukkit.getPluginManager().registerEvents(
                new InventoryPrivacyListener(this, inventoryPrivacyService, configManager), this);
    }

    private void registerCommands() {
        PlayerCommandExecutor playerExecutor = new PlayerCommandExecutor(this, configManager, authService);
        registerCommand("login", playerExecutor);
        registerCommand("register", playerExecutor);
        registerCommand("logout", playerExecutor);
        registerCommand("changepassword", playerExecutor);
        AdminCommandExecutor adminExecutor = new AdminCommandExecutor(this, configManager,
                authService, whitelistService, backupService, asyncExecutor, auditLogger, getLogger());
        registerCommand("rainylogin", adminExecutor);
    }

    private void registerCommand(String name, TabExecutor executor) {
        PluginCommand command = getCommand(name);
        if (command == null) {
            getLogger().severe("plugin.yml 中缺少命令声明：" + name);
            return;
        }
        command.setExecutor(executor);
        command.setTabCompleter(executor);
    }

    private void startInitialization() {
        if (!initializing.compareAndSet(false, true)) {
            return;
        }
        asyncExecutor.executeGlobal(() -> {
            try {
                database.initializeSchema();
                Path dataFolder = getDataFolder().toPath();
                LegacyDataMigrator migrator = new LegacyDataMigrator(
                        dataFolder, dataFolder.resolve("backups"),
                        accountRepository, whitelistRepository, passwordHasher,
                        getLogger(), Clock.systemUTC());
                LegacyMigrationResult migration = migrator.migrate();
                if (migration.migratedAnyFile()) {
                    getLogger().info("旧版数据迁移完成：新增账号 " + migration.accountsInserted()
                            + "，白名单 " + migration.whitelistEntries() + "，位置 "
                            + migration.locationsUpdated() + "；原始文件备份于 "
                            + migration.backupDirectory().getFileName());
                }
                for (String warning : migration.warnings()) {
                    getLogger().warning(warning);
                }
                for (String warning : configManager.lastWarnings()) {
                    getLogger().warning(warning);
                }
                whitelistService.loadInitial();
                sessionService.cleanupExpired();
                failureGuard.cleanupExpired(configManager.config().failure());
                runSync(() -> {
                    if (!isEnabled()) {
                        return;
                    }
                    ready = true;
                    initializationError = null;
                    initializing.set(false);
                    rescheduleCleanup();
                    backupService.reschedule();
                    getLogger().info("RainyLogin 初始化完成，登录系统已就绪。");
                });
            } catch (LegacyMigrationException e) {
                getLogger().severe("旧数据迁移失败，原始文件已保留：" + e.getMessage());
                failInitialization("旧数据迁移失败：" + e.getMessage());
            } catch (RuntimeException e) {
                getLogger().log(Level.SEVERE, "登录系统初始化失败：" + e.getMessage(),
                        configManager.config().logging().debug() ? e : null);
                failInitialization("登录系统初始化失败：" + e.getMessage());
            }
        });
    }

    private void failInitialization(String reason) {
        initializationError = reason;
        runSync(() -> {
            initializing.set(false);
            ready = false;
            getLogger().severe(reason + "；在修复配置并重启服务器前不会接受玩家登录。");
        });
    }

    private void failStartup(String message, Throwable error) {
        initializationError = message;
        ready = false;
        getLogger().log(Level.SEVERE, message, error);
        if (asyncExecutor != null) {
            asyncExecutor.shutdownAndAwait(3000);
        }
        if (database != null) {
            database.close();
        }
    }

    private void rescheduleCleanup() {
        ScheduledFuture<?> previous = cleanupFuture;
        if (previous != null) {
            previous.cancel(false);
            cleanupFuture = null;
        }
        int intervalMinutes = configManager.config().session().cleanupIntervalMinutes();
        long periodMillis = intervalMinutes * 60_000L;
        cleanupFuture = asyncExecutor.scheduleMaintenance(() -> {
            sessionService.cleanupExpired();
            failureGuard.cleanupExpired(configManager.config().failure());
        }, periodMillis, periodMillis);
    }

    private void refreshAllowlist() {
        if (commandAllowlist == null) {
            return;
        }
        commandAllowlist.rebuild(configManager.config().protection().commandWhitelist(), token -> {
            try {
                PluginCommand command = getServer().getPluginCommand(token);
                if (command == null) {
                    return List.of();
                }
                List<String> names = new ArrayList<>();
                names.add(command.getName());
                names.addAll(command.getAliases());
                return names;
            } catch (RuntimeException e) {
                return List.of();
            }
        });
    }

    /**
     * 热重载：全部文件解析成功后才整体替换配置；数据库连接与表结构不热切换。
     */
    public List<String> reloadRuntimeConfig() throws ConfigException {
        if (!ready) {
            throw new ConfigException(ConfigManager.CONFIG_FILE,
                    "登录系统尚未就绪" + (initializationError == null ? "" : "（" + initializationError + "）"));
        }
        List<String> warnings = configManager.reloadHot();
        passwordHasher.setIterations(configManager.config().security().hashIterations());
        refreshAllowlist();
        rescheduleCleanup();
        backupService.reschedule();
        if (!configManager.config().captcha().enabled()) {
            captchaService.releaseAll();
        }
        if (!configManager.config().privacy().hideInventoryUntilLogin()) {
            inventoryPrivacyService.revealAll();
        } else {
            authService.refreshInventoryPrivacy();
        }
        return warnings;
    }

    public void runSync(Runnable task) {
        if (task == null || !isEnabled()) {
            return;
        }
        Runnable guarded = () -> {
            if (!isEnabled()) {
                return;
            }
            try {
                task.run();
            } catch (RuntimeException e) {
                getLogger().log(Level.SEVERE, "同步任务执行失败：" + e.getMessage(), e);
            }
        };
        if (Bukkit.isPrimaryThread()) {
            guarded.run();
        } else {
            try {
                Bukkit.getScheduler().runTask(this, guarded);
            } catch (RuntimeException ignored) {
                // 插件正在关闭
            }
        }
    }

    @Override
    public void onDisable() {
        ready = false;
        if (authService != null) {
            try {
                authService.prepareShutdown();
            } catch (RuntimeException e) {
                getLogger().log(Level.WARNING, "关闭时清理登录状态失败：" + e.getMessage());
            }
        }
        ScheduledFuture<?> cleanup = cleanupFuture;
        if (cleanup != null) {
            cleanup.cancel(false);
            cleanupFuture = null;
        }
        if (asyncExecutor != null) {
            asyncExecutor.shutdownAndAwait(10_000);
        }
        if (backupService != null && configManager != null
                && configManager.config().backup().backupOnShutdown()) {
            try {
                backupService.backupNowBlocking("shutdown");
            } catch (RuntimeException e) {
                getLogger().log(Level.WARNING, "关闭前备份失败：" + e.getMessage());
            }
        }
        if (database != null) {
            database.close();
        }
        if (configManager != null) {
            getLogger().info("RainyLogin 已关闭，资源已释放。");
        }
    }

    public boolean isReady() {
        return ready;
    }

    public String initializationError() {
        return initializationError;
    }

    public SessionService sessionService() {
        return sessionService;
    }

    public CaptchaService captchaService() {
        return captchaService;
    }

    public InventoryPrivacyService inventoryPrivacyService() {
        return inventoryPrivacyService;
    }

    public AuthService authService() {
        return authService;
    }

    public AccountRepository accountRepository() {
        return accountRepository;
    }

    public WhitelistService whitelistService() {
        return whitelistService;
    }

    public ConfigManager configManager() {
        return configManager;
    }
}
