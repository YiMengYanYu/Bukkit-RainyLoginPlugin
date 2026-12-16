package com.rainy.login.privacy;

import com.rainy.login.RainyLoginPlugin;
import com.rainy.login.config.ConfigManager;
import com.rainy.login.config.MessageKey;
import org.bukkit.entity.Player;
import org.bukkit.Material;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 已注册但未登录玩家的背包隐私保护。
 *
 * 只发送“客户端空背包数据包”并记录隐藏状态；服务端真实背包、装备与存档始终不动。
 * 登录成功后调用 updateInventory + 装备同步把真实背包重新发给客户端，而不是把物品放回背包。
 */
public final class InventoryPrivacyService {

    private final RainyLoginPlugin plugin;
    private final ConfigManager configManager;
    private final ClientInventorySender sender;
    private final Logger logger;
    private final Set<UUID> hidden = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean failureReported = new AtomicBoolean(false);

    public InventoryPrivacyService(RainyLoginPlugin plugin, ConfigManager configManager,
                                   ClientInventorySender sender) {
        this.plugin = plugin;
        this.configManager = configManager;
        this.sender = sender;
        this.logger = plugin.getLogger();
    }

    public boolean isEnabled() {
        return configManager.config().privacy().hideInventoryUntilLogin();
    }

    public boolean isHidden(UUID uuid) {
        return uuid != null && hidden.contains(uuid);
    }

    /**
     * 向客户端发送空背包数据并进入隐藏状态；主线程调用。
     *
     * @return 客户端数据包成功发出时返回 true
     */
    public boolean hide(Player player) {
        if (player == null || !isEnabled()) {
            return false;
        }
        UUID uuid = player.getUniqueId();
        // 关闭可能打开着的容器，避免客户端继续在旧容器界面中操作
        try {
            player.closeInventory();
        } catch (RuntimeException ignored) {
            // 没有打开的容器时无需处理
        }
        boolean sent = sender.sendEmptyInventory(player);
        hidden.add(uuid);
        if (sent) {
            clearClientEquipment(player);
            return true;
        }
        if (isCraftPlayer(player)) {
            // 正式服务端上解析/发送失败时按 fail-closed 处理，宁可踢出也不暴露真实背包数据
            if (failureReported.compareAndSet(false, true)) {
                logger.severe("客户端空背包数据包发送失败：当前服务端版本/映射可能尚未适配，"
                        + "为避免未登录玩家看到背包内容，已断开受影响玩家。可在 config.yml 中关闭 "
                        + "privacy.hide-inventory-until-login。");
            }
            try {
                player.kickPlayer(configManager.messages().format(MessageKey.INVENTORY_PRIVACY_UNAVAILABLE));
            } catch (RuntimeException e) {
                logger.log(Level.WARNING, "断开玩家以保护背包隐私时发生异常：" + e.getMessage());
            }
        }
        return false;
    }

    /**
     * 登录成功/账号注销为未注册时调用：把服务端真实背包重新同步给客户端。
     */
    public void reveal(Player player) {
        if (player == null || !hidden.remove(player.getUniqueId())) {
            return;
        }
        if (player.isOnline()) {
            syncRealInventory(player);
        }
    }

    /**
     * 热重载关闭功能或插件关闭时调用：恢复所有客户端的真实背包显示。
     */
    public void revealAll() {
        if (hidden.isEmpty()) {
            return;
        }
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            if (hidden.remove(player.getUniqueId()) && player.isOnline()) {
                syncRealInventory(player);
            }
        }
        hidden.clear();
    }

    /**
     * 玩家退出时只清理状态，不再发送无意义的数据包。
     */
    public void discard(UUID uuid) {
        if (uuid != null) {
            hidden.remove(uuid);
        }
    }

    private void clearClientEquipment(Player player) {
        try {
            ItemStack air = new ItemStack(Material.AIR);
            for (EquipmentSlot slot : new EquipmentSlot[]{
                    EquipmentSlot.HAND, EquipmentSlot.OFF_HAND, EquipmentSlot.HEAD,
                    EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
                player.sendEquipmentChange(player, slot, air.clone());
            }
        } catch (RuntimeException e) {
            logger.log(Level.FINE, "清空客户端装备显示时发生异常：" + e.getMessage());
        }
    }

    private void syncRealInventory(Player player) {
        PlayerInventory inventory = player.getInventory();
        try {
            player.updateInventory();
        } catch (RuntimeException e) {
            logger.log(Level.WARNING, "同步客户端背包内容失败（" + describe(e) + "）", e);
        }
        sendEquipment(player, EquipmentSlot.HAND, inventory.getItemInMainHand());
        sendEquipment(player, EquipmentSlot.OFF_HAND, inventory.getItemInOffHand());
        sendEquipment(player, EquipmentSlot.HEAD, inventory.getHelmet());
        sendEquipment(player, EquipmentSlot.CHEST, inventory.getChestplate());
        sendEquipment(player, EquipmentSlot.LEGS, inventory.getLeggings());
        sendEquipment(player, EquipmentSlot.FEET, inventory.getBoots());
    }

    private void sendEquipment(Player player, EquipmentSlot slot, org.bukkit.inventory.ItemStack item) {
        try {
            player.sendEquipmentChange(player, slot, safeItem(item));
        } catch (RuntimeException e) {
            logger.log(Level.WARNING, "同步客户端装备槽 " + slot + " 失败（" + describe(e) + "）", e);
        }
    }

    private static ItemStack safeItem(ItemStack item) {
        // CraftPlayer#sendEquipmentChange 单槽重载内部使用 Map.of，传入 null 会抛 NPE；空槽必须发送 AIR 物品栈
        return item == null ? new ItemStack(Material.AIR) : item;
    }

    private static String describe(Throwable error) {
        return error.getMessage() == null ? error.getClass().getName() : error.getMessage();
    }

    private static boolean isCraftPlayer(Player player) {
        return player.getClass().getName().startsWith("org.bukkit.craftbukkit.");
    }
}
