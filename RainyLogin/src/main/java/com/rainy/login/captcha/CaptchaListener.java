package com.rainy.login.captcha;

import com.rainy.login.config.ConfigManager;
import com.rainy.login.config.MessageKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 验证码展示期间的物品栏/手持锁定：
 * 客户端此时看到的是虚拟地图，服务端背包并没有地图；为避免客户端根据假物品操作真实背包，
 * 在注册完成前临时取消切换手持、切副手、丢弃、交互、打开/点击背包、合成等操作。
 */
public final class CaptchaListener implements Listener {

    private static final long NOTICE_INTERVAL_MILLIS = 1500L;

    private final CaptchaService captchaService;
    private final ConfigManager configManager;
    private final Map<UUID, Long> lastNoticeAt = new ConcurrentHashMap<>();

    public CaptchaListener(CaptchaService captchaService, ConfigManager configManager) {
        this.captchaService = captchaService;
        this.configManager = configManager;
    }

    private boolean locked(Player player) {
        return player != null && captchaService.isLocked(player.getUniqueId());
    }

    private void notifyLocked(Player player) {
        long now = System.currentTimeMillis();
        Long previous = lastNoticeAt.get(player.getUniqueId());
        if (previous != null && now - previous < NOTICE_INTERVAL_MILLIS) {
            return;
        }
        lastNoticeAt.put(player.getUniqueId(), now);
        configManager.messages().send(player, MessageKey.CAPTCHA_LOCKED);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onItemHeld(PlayerItemHeldEvent event) {
        if (!locked(event.getPlayer())) {
            return;
        }
        // 不取消切换快捷栏：让服务端与客户端始终对“当前选中槽位”保持一致，
        // 下一 tick 把虚拟地图重新发到新的选中槽位，避免物品/槽位不同步。
        captchaService.scheduleRefresh(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onSwapHands(PlayerSwapHandItemsEvent event) {
        if (!locked(event.getPlayer())) {
            return;
        }
        event.setCancelled(true);
        captchaService.scheduleRefresh(event.getPlayer());
        notifyLocked(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (!locked(event.getPlayer())) {
            return;
        }
        event.setCancelled(true);
        notifyLocked(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent event) {
        if (!locked(event.getPlayer())) {
            return;
        }
        event.setCancelled(true);
        notifyLocked(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        if (!locked(event.getPlayer())) {
            return;
        }
        event.setCancelled(true);
        notifyLocked(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        if (!locked(event.getPlayer())) {
            return;
        }
        event.setCancelled(true);
        notifyLocked(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        if (!locked(event.getPlayer())) {
            return;
        }
        event.setCancelled(true);
        notifyLocked(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player && locked(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        if (!locked(event.getPlayer())) {
            return;
        }
        event.setCancelled(true);
        notifyLocked(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInteractAtEntity(PlayerInteractAtEntityEvent event) {
        if (!locked(event.getPlayer())) {
            return;
        }
        event.setCancelled(true);
        notifyLocked(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player && locked(player)) {
            event.setCancelled(true);
            notifyLocked(player);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player && locked(player)) {
            event.setCancelled(true);
            notifyLocked(player);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (event.getWhoClicked() instanceof Player player && locked(player)) {
            event.setCancelled(true);
            notifyLocked(player);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        lastNoticeAt.remove(uuid);
        captchaService.discard(uuid);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        if (captchaService.isLocked(event.getPlayer().getUniqueId())) {
            captchaService.scheduleRefresh(event.getPlayer());
        }
    }
}
