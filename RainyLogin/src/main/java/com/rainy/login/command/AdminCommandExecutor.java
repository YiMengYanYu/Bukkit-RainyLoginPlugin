package com.rainy.login.command;

import com.rainy.login.RainyLoginPlugin;
import com.rainy.login.auth.AuthService;
import com.rainy.login.config.ConfigException;
import com.rainy.login.config.ConfigManager;
import com.rainy.login.config.MessageKey;
import com.rainy.login.model.WhitelistEntry;
import com.rainy.login.service.AuditLogger;
import com.rainy.login.service.BackupService;
import com.rainy.login.service.WhitelistService;
import com.rainy.login.storage.StorageException;
import com.rainy.login.util.AsyncExecutor;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Logger;

/**
 * 统一管理命令 /rainylogin。子命令权限逐项校验，敏感操作写入审计日志。
 */
public final class AdminCommandExecutor implements TabExecutor {

    private static final DateTimeFormatter TIME = DateTimeFormatter
            .ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());
    private static final Map<String, String> SUB_PERMISSIONS = subPermissions();

    private final RainyLoginPlugin plugin;
    private final ConfigManager configManager;
    private final AuthService authService;
    private final WhitelistService whitelistService;
    private final BackupService backupService;
    private final AsyncExecutor async;
    private final AuditLogger audit;
    private final Logger logger;

    public AdminCommandExecutor(RainyLoginPlugin plugin, ConfigManager configManager,
                                AuthService authService, WhitelistService whitelistService,
                                BackupService backupService, AsyncExecutor async,
                                AuditLogger audit, Logger logger) {
        this.plugin = plugin;
        this.configManager = configManager;
        this.authService = authService;
        this.whitelistService = whitelistService;
        this.backupService = backupService;
        this.async = async;
        this.audit = audit;
        this.logger = logger;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!hasAnyAdminPermission(sender)) {
            configManager.messages().send(sender, MessageKey.NO_PERMISSION);
            return true;
        }
        if (args.length == 0) {
            handleHelp(sender);
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "help" -> handleHelp(sender);
            case "reload" -> handleReload(sender);
            case "info" -> handleInfo(sender);
            case "status" -> handleStatus(sender, args);
            case "player" -> handlePlayer(sender, args);
            case "unregister" -> handleUnregister(sender, args);
            case "resetpassword" -> handleResetPassword(sender, args);
            case "whitelist" -> handleWhitelist(sender, args);
            case "backup" -> handleBackup(sender);
            default -> configManager.messages().send(sender, MessageKey.ADMIN_UNKNOWN_SUBCOMMAND);
        }
        return true;
    }

    private boolean require(CommandSender sender, String node) {
        if (sender.hasPermission(node) || sender.hasPermission("rainylogin.admin")) {
            return true;
        }
        configManager.messages().send(sender, MessageKey.NO_PERMISSION);
        return false;
    }

    private void handleHelp(CommandSender sender) {
        configManager.messages().lines(MessageKey.ADMIN_HELP).forEach(sender::sendMessage);
    }

    private void handleReload(CommandSender sender) {
        if (!require(sender, "rainylogin.admin.reload")) {
            return;
        }
        try {
            List<String> warnings = plugin.reloadRuntimeConfig();
            configManager.messages().send(sender, MessageKey.ADMIN_RELOAD_SUCCESS);
            for (String warning : warnings) {
                sender.sendMessage(com.rainy.login.config.Messages.color("&e[提示] " + warning));
            }
            audit.log(sender.getName(), "reload", "config");
        } catch (ConfigException e) {
            configManager.messages().send(sender, MessageKey.ADMIN_RELOAD_FAILED,
                    "error", e.getMessage());
        } catch (RuntimeException e) {
            logger.severe("重载配置时发生异常：" + e.getMessage());
            configManager.messages().send(sender, MessageKey.ADMIN_RELOAD_FAILED,
                    "error", "内部错误，请查看控制台");
        }
    }

    private void handleInfo(CommandSender sender) {
        if (!require(sender, "rainylogin.admin.info")) {
            return;
        }
        configManager.messages().send(sender, MessageKey.ADMIN_INFO,
                "version", plugin.getDescription().getVersion(),
                "ready", plugin.isReady() ? "就绪 (READY)" : "未就绪",
                "storage", configManager.databaseConfig().toString(),
                "sessions", plugin.sessionService().activeSessionCount(),
                "whitelist", whitelistService.size());
    }

    private void handleStatus(CommandSender sender, String[] args) {
        if (!require(sender, "rainylogin.admin.status")) {
            return;
        }
        Player target;
        if (args.length >= 2) {
            target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                configManager.messages().send(sender, MessageKey.ADMIN_TARGET_OFFLINE);
                return;
            }
        } else if (sender instanceof Player player) {
            target = player;
        } else {
            configManager.messages().send(sender, MessageKey.ADMIN_TARGET_REQUIRED);
            return;
        }
        authService.adminStatus(sender, target);
    }

    private void handlePlayer(CommandSender sender, String[] args) {
        if (!require(sender, "rainylogin.admin.player")) {
            return;
        }
        if (args.length < 2) {
            configManager.messages().send(sender, MessageKey.ADMIN_TARGET_REQUIRED);
            return;
        }
        authService.adminPlayerInfo(sender, args[1]);
    }

    private void handleUnregister(CommandSender sender, String[] args) {
        if (!require(sender, "rainylogin.admin.unregister")) {
            return;
        }
        if (args.length < 2) {
            configManager.messages().send(sender, MessageKey.ADMIN_TARGET_REQUIRED);
            return;
        }
        authService.adminUnregister(sender, args[1]);
    }

    private void handleResetPassword(CommandSender sender, String[] args) {
        if (!require(sender, "rainylogin.admin.resetpassword")) {
            return;
        }
        if (!(sender instanceof Player)) {
            configManager.messages().send(sender, MessageKey.ADMIN_RESET_CONSOLE);
            return;
        }
        if (args.length < 2) {
            configManager.messages().send(sender, MessageKey.ADMIN_TARGET_REQUIRED);
            return;
        }
        authService.adminResetPassword(sender, args[1]);
    }

    private void handleWhitelist(CommandSender sender, String[] args) {
        if (!require(sender, "rainylogin.admin.whitelist")) {
            return;
        }
        if (args.length < 2) {
            configManager.messages().send(sender, MessageKey.ADMIN_WHITELIST_USAGE);
            return;
        }
        String action = args[1].toLowerCase(Locale.ROOT);
        switch (action) {
            case "list" -> {
                List<WhitelistEntry> entries = whitelistService.list();
                if (entries.isEmpty()) {
                    configManager.messages().send(sender, MessageKey.ADMIN_WHITELIST_LIST_EMPTY);
                    return;
                }
                configManager.messages().send(sender, MessageKey.ADMIN_WHITELIST_LIST_HEADER,
                        "count", entries.size());
                for (WhitelistEntry entry : entries) {
                    configManager.messages().send(sender, MessageKey.ADMIN_WHITELIST_LIST_ENTRY,
                            "player", entry.playerName(),
                            "added_by", entry.addedBy() == null ? "-" : entry.addedBy(),
                            "added_at", TIME.format(entry.addedAt()));
                }
            }
            case "add", "remove" -> {
                if (args.length < 3) {
                    configManager.messages().send(sender, MessageKey.ADMIN_WHITELIST_USAGE);
                    return;
                }
                String target = args[2];
                String actor = sender.getName();
                async.executeGlobal(() -> {
                    try {
                        if ("add".equals(action)) {
                            whitelistService.add(target, actor);
                            audit.log(actor, "whitelist.add", target);
                            plugin.runSync(() -> configManager.messages().send(sender,
                                    MessageKey.ADMIN_WHITELIST_ADDED, "player", target));
                        } else {
                            boolean removed = whitelistService.remove(target);
                            if (removed) {
                                audit.log(actor, "whitelist.remove", target);
                                plugin.runSync(() -> configManager.messages().send(sender,
                                        MessageKey.ADMIN_WHITELIST_REMOVED, "player", target));
                            } else {
                                plugin.runSync(() -> configManager.messages().send(sender,
                                        MessageKey.ADMIN_WHITELIST_NOT_FOUND, "player", target));
                            }
                        }
                    } catch (IllegalArgumentException e) {
                        plugin.runSync(() -> configManager.messages().send(sender,
                                MessageKey.ADMIN_WHITELIST_USAGE));
                    } catch (StorageException e) {
                        logger.severe("更新账号白名单失败：" + e.getMessage());
                        plugin.runSync(() -> configManager.messages().send(sender,
                                MessageKey.STORAGE_ERROR));
                    }
                });
            }
            default -> configManager.messages().send(sender, MessageKey.ADMIN_WHITELIST_USAGE);
        }
    }

    private void handleBackup(CommandSender sender) {
        if (!require(sender, "rainylogin.admin.backup")) {
            return;
        }
        if (!backupService.supportsFileBackup()) {
            configManager.messages().send(sender, MessageKey.ADMIN_BACKUP_UNSUPPORTED);
            return;
        }
        async.executeGlobal(() -> {
            Optional<Path> result = backupService.backupNowBlocking("manual");
            if (result.isPresent()) {
                audit.log(sender.getName(), "backup", result.get().getFileName().toString());
                plugin.runSync(() -> configManager.messages().send(sender,
                        MessageKey.ADMIN_BACKUP_SUCCESS,
                        "file", result.get().getFileName().toString()));
            } else {
                plugin.runSync(() -> configManager.messages().send(sender,
                        MessageKey.ADMIN_BACKUP_FAILED));
            }
        });
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> result = new ArrayList<>();
        if (args.length == 1) {
            for (String sub : SUB_PERMISSIONS.keySet()) {
                if (canUse(sender, sub)) {
                    addMatches(result, args[0], List.of(sub));
                }
            }
            return result;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (!canUse(sender, sub)) {
            return result;
        }
        if (args.length == 2) {
            if (List.of("status", "player", "unregister", "resetpassword").contains(sub)) {
                addMatches(result, args[1], onlineNames());
            } else if ("whitelist".equals(sub)) {
                addMatches(result, args[1], List.of("add", "remove", "list"));
            }
            return result;
        }
        if (args.length == 3 && "whitelist".equals(sub)
                && !"list".equalsIgnoreCase(args[1])) {
            addMatches(result, args[2], onlineNames());
        }
        return result;
    }

    private static List<String> onlineNames() {
        List<String> names = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            names.add(player.getName());
        }
        return names;
    }

    private boolean hasAnyAdminPermission(CommandSender sender) {
        if (sender.hasPermission("rainylogin.admin")) {
            return true;
        }
        for (String node : SUB_PERMISSIONS.values()) {
            if (sender.hasPermission(node)) {
                return true;
            }
        }
        return false;
    }

    private boolean canUse(CommandSender sender, String sub) {
        if ("help".equals(sub)) {
            return hasAnyAdminPermission(sender);
        }
        String node = SUB_PERMISSIONS.get(sub);
        return node != null && (sender.hasPermission(node) || sender.hasPermission("rainylogin.admin"));
    }

    private static Map<String, String> subPermissions() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("help", "rainylogin.admin");
        map.put("reload", "rainylogin.admin.reload");
        map.put("info", "rainylogin.admin.info");
        map.put("status", "rainylogin.admin.status");
        map.put("player", "rainylogin.admin.player");
        map.put("unregister", "rainylogin.admin.unregister");
        map.put("resetpassword", "rainylogin.admin.resetpassword");
        map.put("whitelist", "rainylogin.admin.whitelist");
        map.put("backup", "rainylogin.admin.backup");
        return java.util.Collections.unmodifiableMap(map);
    }

    private static void addMatches(List<String> result, String prefix, List<String> options) {
        String lower = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        for (String option : options) {
            if (option.toLowerCase(Locale.ROOT).startsWith(lower)) {
                result.add(option);
            }
        }
    }
}
