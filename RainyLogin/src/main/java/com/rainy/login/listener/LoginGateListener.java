package com.rainy.login.listener;

import com.rainy.login.RainyLoginPlugin;
import com.rainy.login.config.AppConfig;
import com.rainy.login.config.ConfigManager;
import com.rainy.login.config.MessageKey;
import com.rainy.login.service.WhitelistService;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerLoginEvent;

import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 登录门禁：初始化就绪检查、玩家名称校验、独立账号白名单。
 */
public final class LoginGateListener implements Listener {

    private static final Pattern FALLBACK_NAME_PATTERN = Pattern.compile("^[A-Za-z0-9_]{2,16}$");

    private final RainyLoginPlugin plugin;
    private final ConfigManager configManager;
    private final WhitelistService whitelistService;

    public LoginGateListener(RainyLoginPlugin plugin, ConfigManager configManager,
                             WhitelistService whitelistService) {
        this.plugin = plugin;
        this.configManager = configManager;
        this.whitelistService = whitelistService;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onAsyncPreLogin(AsyncPlayerPreLoginEvent event) {
        if (!plugin.isReady()) {
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER,
                    configManager.messages().format(MessageKey.NOT_READY));
            return;
        }
        AppConfig.Security security = configManager.config().security();
        if (security.validatePlayerNames() && !matchesName(event.getName(), security.playerNamePattern())) {
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER,
                    configManager.messages().format(MessageKey.LOGIN_NAME_INVALID));
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerLogin(PlayerLoginEvent event) {
        if (!plugin.isReady()) {
            event.disallow(PlayerLoginEvent.Result.KICK_OTHER,
                    configManager.messages().format(MessageKey.NOT_READY));
            return;
        }
        if (configManager.config().whitelist().enabled()
                && !whitelistService.isWhitelisted(event.getPlayer().getName())) {
            event.disallow(PlayerLoginEvent.Result.KICK_WHITELIST,
                    configManager.messages().format(MessageKey.WHITELIST_KICK));
        }
    }

    private static boolean matchesName(String name, String patternText) {
        if (name == null) {
            return false;
        }
        try {
            return Pattern.compile(patternText).matcher(name).matches();
        } catch (PatternSyntaxException e) {
            return FALLBACK_NAME_PATTERN.matcher(name).matches();
        }
    }
}
