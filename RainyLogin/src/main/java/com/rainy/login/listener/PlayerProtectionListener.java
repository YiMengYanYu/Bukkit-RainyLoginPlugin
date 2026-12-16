package com.rainy.login.listener;

import com.rainy.login.RainyLoginPlugin;
import com.rainy.login.auth.AuthService;
import com.rainy.login.config.AppConfig;
import com.rainy.login.config.ConfigManager;
import com.rainy.login.config.MessageKey;
import com.rainy.login.protection.CommandAllowlist;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.projectiles.ProjectileSource;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 未登录保护监听器。每个开关独立判断，未认证状态 fail-closed；
 * 移动保护完全由事件驱动，不使用轮询任务。
 */
@SuppressWarnings("deprecation")
public final class PlayerProtectionListener implements Listener {

    private static final long NOTICE_INTERVAL_MILLIS = 1500L;

    private final RainyLoginPlugin plugin;
    private final AuthService authService;
    private final ConfigManager configManager;
    private final CommandAllowlist commandAllowlist;
    private final Map<UUID, Long> lastNoticeAt = new ConcurrentHashMap<>();

    public PlayerProtectionListener(RainyLoginPlugin plugin, AuthService authService,
                                    ConfigManager configManager, CommandAllowlist commandAllowlist) {
        this.plugin = plugin;
        this.authService = authService;
        this.configManager = configManager;
        this.commandAllowlist = commandAllowlist;
    }

    private boolean locked(Player player) {
        return player != null && !authService.isAuthenticated(player.getUniqueId());
    }

    private void deny(Player player, MessageKey key) {
        long now = System.currentTimeMillis();
        Long previous = lastNoticeAt.get(player.getUniqueId());
        if (previous != null && now - previous < NOTICE_INTERVAL_MILLIS) {
            return;
        }
        lastNoticeAt.put(player.getUniqueId(), now);
        UUID uuid = player.getUniqueId();
        Runnable notice = () -> {
            Player online = Bukkit.getPlayer(uuid);
            if (online != null) {
                configManager.messages().send(online, key);
            }
        };
        if (Bukkit.isPrimaryThread()) {
            notice.run();
        } else {
            plugin.runSync(notice);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (!locked(player)) {
            return;
        }
        AppConfig.Protection protection = configManager.config().protection();
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null) {
            return;
        }
        if (protection.preventMovement()
                && (Math.abs(from.getX() - to.getX()) > 1.0E-6
                || Math.abs(from.getY() - to.getY()) > 1.0E-6
                || Math.abs(from.getZ() - to.getZ()) > 1.0E-6)) {
            event.setCancelled(true);
            deny(player, MessageKey.PROTECTION_DENIED);
            return;
        }
        if (protection.preventJump() && to.getY() - from.getY() > 0.001) {
            event.setCancelled(true);
            deny(player, MessageKey.PROTECTION_DENIED);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        if (!configManager.config().protection().preventBlockBreak() || !locked(event.getPlayer())) {
            return;
        }
        event.setCancelled(true);
        deny(event.getPlayer(), MessageKey.PROTECTION_DENIED);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        if (!configManager.config().protection().preventBlockPlace() || !locked(event.getPlayer())) {
            return;
        }
        event.setCancelled(true);
        deny(event.getPlayer(), MessageKey.PROTECTION_DENIED);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (!locked(player)) {
            return;
        }
        AppConfig.Protection protection = configManager.config().protection();
        if (event.getAction() == org.bukkit.event.block.Action.LEFT_CLICK_BLOCK
                && protection.preventBlockBreak()) {
            event.setCancelled(true);
            deny(player, MessageKey.PROTECTION_DENIED);
            return;
        }
        if (protection.preventItemUse() && event.getItem() != null
                && (event.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_AIR
                || event.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK)) {
            event.setCancelled(true);
            deny(player, MessageKey.PROTECTION_DENIED);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent event) {
        if (configManager.config().protection().preventItemUse() && locked(event.getPlayer())) {
            event.setCancelled(true);
            deny(event.getPlayer(), MessageKey.PROTECTION_DENIED);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        if (configManager.config().protection().preventItemUse() && locked(event.getPlayer())) {
            event.setCancelled(true);
            deny(event.getPlayer(), MessageKey.PROTECTION_DENIED);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        if (configManager.config().protection().preventItemUse() && locked(event.getPlayer())) {
            event.setCancelled(true);
            deny(event.getPlayer(), MessageKey.PROTECTION_DENIED);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onSwapHands(PlayerSwapHandItemsEvent event) {
        if (configManager.config().protection().preventItemUse() && locked(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        if (configManager.config().protection().preventItemDrop() && locked(event.getPlayer())) {
            event.setCancelled(true);
            deny(event.getPlayer(), MessageKey.PROTECTION_DENIED);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (configManager.config().protection().preventItemPickup()
                && event.getEntity() instanceof Player player && locked(player)) {
            event.setCancelled(true);
            deny(player, MessageKey.PROTECTION_DENIED);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDamageByEntity(EntityDamageByEntityEvent event) {
        AppConfig.Protection protection = configManager.config().protection();
        Player attacker = resolveAttacker(event);
        if (protection.preventAttack() && attacker != null && locked(attacker)) {
            event.setCancelled(true);
            deny(attacker, MessageKey.PROTECTION_DENIED);
        }
        if (protection.preventDamage() && event.getEntity() instanceof Player victim && locked(victim)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (configManager.config().protection().preventDamage()
                && event.getEntity() instanceof Player player && locked(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        if (configManager.config().protection().preventEntityInteraction() && locked(event.getPlayer())) {
            event.setCancelled(true);
            deny(event.getPlayer(), MessageKey.PROTECTION_DENIED);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInteractAtEntity(PlayerInteractAtEntityEvent event) {
        if (configManager.config().protection().preventEntityInteraction() && locked(event.getPlayer())) {
            event.setCancelled(true);
            deny(event.getPlayer(), MessageKey.PROTECTION_DENIED);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent event) {
        if (configManager.config().protection().preventContainerOpen()
                && event.getPlayer() instanceof Player player && locked(player)) {
            event.setCancelled(true);
            deny(player, MessageKey.PROTECTION_DENIED);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (configManager.config().protection().preventInventoryClick()
                && event.getWhoClicked() instanceof Player player && locked(player)) {
            event.setCancelled(true);
            deny(player, MessageKey.PROTECTION_DENIED);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (configManager.config().protection().preventCrafting()
                && event.getWhoClicked() instanceof Player player && locked(player)) {
            event.setCancelled(true);
            deny(player, MessageKey.PROTECTION_DENIED);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onChat(AsyncPlayerChatEvent event) {
        if (configManager.config().protection().preventChat() && locked(event.getPlayer())) {
            event.setCancelled(true);
            deny(event.getPlayer(), MessageKey.PROTECTION_DENIED);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        if (!locked(player)) {
            return;
        }
        AppConfig.Protection protection = configManager.config().protection();
        if (!protection.enforceCommandWhitelist()) {
            return;
        }
        String bypass = protection.commandBypassPermission();
        if (bypass != null && !bypass.isBlank() && player.hasPermission(bypass)) {
            return;
        }
        String token = CommandAllowlist.extractCommandToken(event.getMessage());
        if (!commandAllowlist.isAllowedToken(token)) {
            event.setCancelled(true);
            deny(player, MessageKey.PROTECTION_COMMAND_DENIED);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        lastNoticeAt.remove(event.getPlayer().getUniqueId());
    }

    private static Player resolveAttacker(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player player) {
            return player;
        }
        if (event.getDamager() instanceof Projectile projectile) {
            ProjectileSource shooter = projectile.getShooter();
            if (shooter instanceof Player player) {
                return player;
            }
        }
        return null;
    }
}
