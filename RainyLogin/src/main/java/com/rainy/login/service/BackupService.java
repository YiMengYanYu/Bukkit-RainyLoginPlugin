package com.rainy.login.service;

import com.rainy.login.config.AppConfig;
import com.rainy.login.config.ConfigManager;
import com.rainy.login.storage.JdbcDatabase;
import com.rainy.login.util.AsyncExecutor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Stream;

/**
 * SQLite 一致性备份：使用 VACUUM INTO 生成完整快照，异步执行并限制备份数量。
 */
public final class BackupService {

    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter
            .ofPattern("yyyyMMdd-HHmmss-SSS").withZone(ZoneId.systemDefault());

    private final JdbcDatabase database;
    private final AsyncExecutor async;
    private final ConfigManager configManager;
    private final Logger logger;
    private final Clock clock;
    private volatile ScheduledFuture<?> scheduled;

    public BackupService(JdbcDatabase database, AsyncExecutor async,
                         ConfigManager configManager, Logger logger, Clock clock) {
        this.database = database;
        this.async = async;
        this.configManager = configManager;
        this.logger = logger;
        this.clock = clock;
    }

    public boolean supportsFileBackup() {
        return database.isSqlite();
    }

    public void reschedule() {
        ScheduledFuture<?> previous = scheduled;
        if (previous != null) {
            previous.cancel(false);
            scheduled = null;
        }
        AppConfig.Backup config = configManager.config().backup();
        if (!supportsFileBackup() || !config.enabled()) {
            return;
        }
        long periodMillis = config.intervalMinutes() * 60_000L;
        scheduled = async.scheduleMaintenance(() -> backupNowBlocking("auto"), periodMillis, periodMillis);
    }

    /**
     * 同步执行备份，仅可在异步线程或插件关闭流程中调用，禁止在普通玩家事件/命令主线程直接调用。
     */
    public Optional<Path> backupNowBlocking(String reason) {
        if (!supportsFileBackup()) {
            logger.info("当前使用 MySQL/MariaDB，跳过 SQLite 文件备份。");
            return Optional.empty();
        }
        AppConfig.Backup config = configManager.config().backup();
        Path folder = resolveFolder(config.folder());
        try {
            Files.createDirectories(folder);
        } catch (IOException e) {
            logger.log(Level.SEVERE, "备份失败：无法创建备份目录 " + folder + "，原因：" + e.getMessage());
            return Optional.empty();
        }

        String safeReason = reason == null ? "manual" : reason.replaceAll("[^A-Za-z0-9_-]", "_");
        String fileName = "rainylogin-" + FILE_TIME.format(Instant.now(clock)) + "-" + safeReason + ".db";
        Path target = folder.resolve(fileName);
        int suffix = 1;
        while (Files.exists(target)) {
            target = folder.resolve("rainylogin-" + FILE_TIME.format(Instant.now(clock))
                    + "-" + safeReason + "-" + suffix++ + ".db");
        }
        String escapedPath = target.toAbsolutePath().toString().replace("'", "''");
        try {
            final Path backupTarget = target;
            database.withConnection(connection -> {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("VACUUM INTO '" + escapedPath + "'");
                }
                return null;
            });
            prune(folder, config.maxBackups());
            logger.info("数据库备份成功（" + reason + "）：" + backupTarget.getFileName());
            return Optional.of(target);
        } catch (RuntimeException e) {
            try {
                Files.deleteIfExists(target);
            } catch (IOException ignored) {
                // 清理失败不影响主错误日志
            }
            Throwable cause = e.getCause() instanceof SQLException ? e.getCause() : e;
            logger.log(Level.SEVERE, "数据库备份失败（" + reason + "）：" + cause.getMessage());
            return Optional.empty();
        }
    }

    private Path resolveFolder(String configured) {
        Path dataFolder = database.dataFolder();
        String value = configured == null || configured.isBlank() ? "backups" : configured.trim();
        Path path = Path.of(value);
        if (!path.isAbsolute()) {
            path = dataFolder.resolve(path);
        }
        return path.toAbsolutePath().normalize();
    }

    private void prune(Path folder, int maxBackups) {
        List<Path> files = new ArrayList<>();
        try (Stream<Path> stream = Files.list(folder)) {
            stream.filter(Files::isRegularFile)
                    .filter(path -> {
                        String name = path.getFileName().toString();
                        return name.startsWith("rainylogin-") && name.endsWith(".db");
                    })
                    .forEach(files::add);
        } catch (IOException e) {
            logger.warning("清理旧备份时无法读取备份目录：" + e.getMessage());
            return;
        }
        files.sort(Comparator.comparingLong(BackupService::lastModified).reversed());
        for (int i = Math.max(1, maxBackups); i < files.size(); i++) {
            Path old = files.get(i);
            try {
                Files.deleteIfExists(old);
            } catch (IOException e) {
                logger.warning("删除旧备份失败：" + old.getFileName() + "，" + e.getMessage());
            }
        }
    }

    private static long lastModified(Path path) {
        try {
            return Files.getLastModifiedTime(path).toMillis();
        } catch (IOException e) {
            return 0L;
        }
    }
}
