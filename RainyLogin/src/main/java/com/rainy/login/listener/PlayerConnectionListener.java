package com.rainy.login.listener;

import com.rainy.login.RainyLoginPlugin;
import com.rainy.login.auth.AuthService;
import com.rainy.login.config.AppConfig;
import com.rainy.login.config.ConfigManager;
import com.rainy.login.config.MessageKey;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

/**
 * 玩家连接生命周期监听：加入时建立认证状态与保护任务，退出/重生时清理或约束。
 */
public final class PlayerConnectionListener implements Listener {

    private final RainyLoginPlugin plugin;
    private final ConfigManager configManager;
    private final AuthService authService;

    public PlayerConnectionListener(RainyLoginPlugin plugin, ConfigManager configManager,
                                    AuthService authService) {
        this.plugin = plugin;
        this.configManager = configManager;
        this.authService = authService;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (!plugin.isReady()) {
            player.kickPlayer(configManager.messages().format(MessageKey.NOT_READY));
            return;
        }
        AppConfig.Auth auth = configManager.config().auth();
        if (auth.hideJoinMessage()) {
            event.setJoinMessage(null);
        }
        authService.handleJoin(player);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        authService.handleQuit(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onRespawn(PlayerRespawnEvent event) {
        if (authService.isAuthenticated(event.getPlayer().getUniqueId())) {
            return;
        }
        if (!Bukkit.getWorlds().isEmpty()) {
            Location spawn = Bukkit.getWorlds().get(0).getSpawnLocation().clone();
            event.setRespawnLocation(spawn);
        }
    }
}
