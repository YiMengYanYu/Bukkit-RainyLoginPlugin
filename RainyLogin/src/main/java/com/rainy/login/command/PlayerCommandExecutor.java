package com.rainy.login.command;

import com.rainy.login.RainyLoginPlugin;
import com.rainy.login.auth.AuthService;
import com.rainy.login.config.ConfigManager;
import com.rainy.login.config.MessageKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;

/**
 * 玩家命令统一入口：/login /register /logout /changepassword。
 * 命令层只解析参数与输出用法，业务全部委托给 AuthService。
 */
public final class PlayerCommandExecutor implements TabExecutor {

    private final RainyLoginPlugin plugin;
    private final ConfigManager configManager;
    private final AuthService authService;

    public PlayerCommandExecutor(RainyLoginPlugin plugin, ConfigManager configManager,
                                 AuthService authService) {
        this.plugin = plugin;
        this.configManager = configManager;
        this.authService = authService;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            configManager.messages().send(sender, MessageKey.PLAYER_ONLY);
            return true;
        }
        if (!plugin.isReady()) {
            configManager.messages().send(player, MessageKey.NOT_READY);
            return true;
        }
        String name = command.getName().toLowerCase(Locale.ROOT);
        MessageKey usageError = CommandArguments.usageError(name, args.length);
        if (usageError != null) {
            configManager.messages().send(player, usageError);
            return true;
        }
        switch (name) {
            case "login" -> {
                authService.login(player, args[0]);
            }
            case "register" -> {
                String captcha = args.length >= 3 ? args[2] : null;
                authService.register(player, args[0], args[1], captcha);
            }
            case "logout" -> {
                authService.logout(player);
            }
            case "changepassword" -> {
                authService.changePassword(player, args[0], args[1], args[2]);
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        // 不补全密码参数、不暴露任何敏感信息
        return List.of();
    }
}
