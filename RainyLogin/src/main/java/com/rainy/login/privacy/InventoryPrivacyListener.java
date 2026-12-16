package com.rainy.login.privacy;

import com.rainy.login.RainyLoginPlugin;
import com.rainy.login.config.ConfigManager;
import com.rainy.login.config.MessageKey;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 客户端背包处于“空数据”状态时，禁止背包/手持操作，避免客户端在看不到真实物品的情况下
 * 触发服务端槽位点击、丢弃、合成等操作；同时防止这些操作带来新的客户端背包同步。
 * 监听器自身不读取、不修改服务端 PlayerInventory。
 */
public final class InventoryPrivacyListener implements Listener {

    private static final long NOTICE_INTERVAL_MILLIS = 1500L;

    private final RainyLoginPlugin plugin;
    private final InventoryPrivacyService privacyService;
    private final ConfigManager configManager;
    private final Map<UUID, Long> lastNoticeAt = new ConcurrentHashMap<>();

    public InventoryPrivacyListener(RainyLoginPlugin plugin, InventoryPrivacyService privacyService,
                                    ConfigManager configManager) {
        this.plugin = plugin;
        this.privacyService = privacyService;
        this.configManager = configManager;
    }

    private boolean hidden(Player player) {
        return player != null && privacyService.isHidden(player.getUniqueId());
    }

    private void notifyLocked(Player player) {
        long now = System.currentTimeMillis();
        Long previous = lastNoticeAt.get(player.getUniqueId());
        if (previous != null && now - previous < NOTICE_INTERVAL_MILLIS) {
            return;
        }
        lastNoticeAt.put(player.getUniqueId(), now);
        configManager.messages().send(player, MessageKey.PRIVACY_INVENTORY_LOCKED);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        if (!hidden(event.getPlayer())) {
            return;
        }
        event.setCancelled(true);
        notifyLocked(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player && hidden(player)) {
            event.setCancelled(true);
            notifyLocked(player);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (!hidden(event.getPlayer())) {
            return;
        }
        event.setCancelled(true);
        notifyLocked(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        if (!hidden(event.getPlayer())) {
            return;
        }
        event.setCancelled(true);
        notifyLocked(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInteractAtEntity(PlayerInteractAtEntityEvent event) {
        if (!hidden(event.getPlayer())) {
            return;
        }
        event.setCancelled(true);
        notifyLocked(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onSwapHands(PlayerSwapHandItemsEvent event) {
        if (!hidden(event.getPlayer())) {
            return;
        }
        event.setCancelled(true);
        notifyLocked(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent event) {
        if (!hidden(event.getPlayer())) {
            return;
        }
        event.setCancelled(true);
        notifyLocked(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        if (!hidden(event.getPlayer())) {
            return;
        }
        event.setCancelled(true);
        notifyLocked(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        if (!hidden(event.getPlayer())) {
            return;
        }
        event.setCancelled(true);
        notifyLocked(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player && hidden(player)) {
            event.setCancelled(true);
            notifyLocked(player);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player && hidden(player)) {
            event.setCancelled(true);
            notifyLocked(player);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player && hidden(player)) {
            event.setCancelled(true);
            notifyLocked(player);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (event.getWhoClicked() instanceof Player player && hidden(player)) {
            event.setCancelled(true);
            notifyLocked(player);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        rehideNextTick(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChangedWorld(PlayerChangedWorldEvent event) {
        rehideNextTick(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        lastNoticeAt.remove(uuid);
        privacyService.discard(uuid);
    }

    private void rehideNextTick(Player player) {
        UUID uuid = player.getUniqueId();
        if (!privacyService.isHidden(uuid)) {
            return;
        }
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!plugin.isEnabled() || !privacyService.isHidden(uuid)) {
                return;
            }
            Player online = Bukkit.getPlayer(uuid);
            if (online != null && online.isOnline()) {
                privacyService.hide(online);
            }
        });
    }
}
