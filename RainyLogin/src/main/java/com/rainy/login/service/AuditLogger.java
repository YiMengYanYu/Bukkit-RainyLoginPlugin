package com.rainy.login.service;

import com.rainy.login.config.AppConfig;
import com.rainy.login.config.ConfigManager;
import com.rainy.login.util.AsyncExecutor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 管理员敏感操作审计。只记录操作者、动作与目标，绝不传入密码或临时密码。
 */
public final class AuditLogger {

    private final Logger logger;
    private final AsyncExecutor async;
    private final ConfigManager configManager;
    private final Path auditFile;

    public AuditLogger(Logger logger, AsyncExecutor async, ConfigManager configManager, Path dataFolder) {
        this.logger = logger;
        this.async = async;
        this.configManager = configManager;
        this.auditFile = dataFolder.resolve("logs").resolve("audit.log");
        try {
            Files.createDirectories(auditFile.getParent());
        } catch (IOException e) {
            logger.log(Level.WARNING, "无法创建审计日志目录：" + e.getMessage());
        }
    }

    public void log(String actor, String action, String target) {
        String line = DateTimeFormatter.ISO_INSTANT.format(Instant.now()) + " | "
                + sanitize(actor) + " | " + sanitize(action) + " | " + sanitize(target);
        logger.info("[审计] " + line);
        AppConfig.Logging logging = configManager.config().logging();
        if (!logging.auditFile() || !async.isAccepting()) {
            return;
        }
        async.executeGlobal(() -> {
            try {
                Files.writeString(auditFile, line + System.lineSeparator(), StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                logger.log(Level.WARNING, "写入审计日志失败：" + e.getMessage());
            }
        });
    }

    private static String sanitize(String value) {
        if (value == null || value.isBlank()) {
            return "-";
        }
        return value.replace('\r', ' ').replace('\n', ' ').replace('|', '/');
    }
}
