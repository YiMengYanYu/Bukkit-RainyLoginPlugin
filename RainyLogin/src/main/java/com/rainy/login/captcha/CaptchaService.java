package com.rainy.login.captcha;

import com.rainy.login.RainyLoginPlugin;
import com.rainy.login.config.ConfigManager;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.map.MapRenderer;
import org.bukkit.map.MapView;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 地图验证码展示服务。
 *
 * 关键实现：使用 Player#sendEquipmentChange 只向客户端发送“主手拿着地图”的虚拟装备包，
 * 再通过 Player#sendMap 发送地图内容；服务端背包/物品栏从未写入地图，也不会消耗玩家原有物品。
 * 验证结束或退出时只需把服务端真实主手物品重新同步给客户端即可恢复，不存在回滚物品的风险。
 */
public final class CaptchaService {

    private final RainyLoginPlugin plugin;
    private final ConfigManager configManager;
    private final Logger logger;
    private final CaptchaManager manager;
    private final Set<UUID> displayShown = ConcurrentHashMap.newKeySet();
    private volatile MapView mapView;

    public CaptchaService(RainyLoginPlugin plugin, ConfigManager configManager, Clock clock) {
        this.plugin = plugin;
        this.configManager = configManager;
        this.logger = plugin.getLogger();
        this.manager = new CaptchaManager(clock, () -> configManager.config().captcha());
    }

    /**
     * 生成全新验证码并发送到玩家客户端（主线程调用）。
     */
    public void issue(Player player) {
        if (player == null || !configManager.config().captcha().enabled()) {
            return;
        }
        manager.issue(player.getUniqueId());
        sendDisplay(player);
    }

    /**
     * 保证玩家当前有未过期的验证码，并重新发送客户端地图。
     *
     * @return true 表示本次新生成了验证码
     */
    public boolean ensurePresent(Player player) {
        if (player == null || !configManager.config().captcha().enabled()) {
            return false;
        }
        boolean issued = manager.ensure(player.getUniqueId());
        sendDisplay(player);
        return issued;
    }

    public CaptchaVerification verifyAndConsume(UUID uuid, String input) {
        if (!configManager.config().captcha().enabled()) {
            return new CaptchaVerification(CaptchaResult.OK, 0, 0);
        }
        return manager.verifyAndConsume(uuid, input);
    }

    public boolean isLocked(UUID uuid) {
        return configManager.config().captcha().enabled() && manager.isLocked(uuid);
    }

    /**
     * 取消当前挑战（若有）并恢复客户端真实主手物品显示。
     */
    public void release(Player player) {
        if (player == null) {
            return;
        }
        manager.remove(player.getUniqueId());
        restoreIfShown(player);
    }

    /**
     * 验证码已消费成功后调用：挑战已被移除，这里只恢复客户端手部显示。
     */
    public void restoreAfterVerification(Player player) {
        if (player != null) {
            restoreIfShown(player);
        }
    }

    public void discard(UUID uuid) {
        if (uuid == null) {
            return;
        }
        manager.remove(uuid);
        displayShown.remove(uuid);
    }

    public void releaseAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            release(player);
        }
        displayShown.clear();
        manager.clear();
    }

    /**
     * 玩家尝试切换手持物品（客户端预测切换）时，在下一 tick 重发虚拟地图，避免地图消失。
     */
    public void scheduleRefresh(Player player) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        if (!isLocked(uuid)) {
            return;
        }
        CaptchaManager.Challenge challenge = manager.current(uuid);
        if (challenge == null || !challenge.refreshQueued().compareAndSet(false, true)) {
            return;
        }
        try {
            Bukkit.getScheduler().runTask(plugin, () -> {
                challenge.refreshQueued().set(false);
                if (!plugin.isEnabled() || !isLocked(uuid)) {
                    return;
                }
                Player online = Bukkit.getPlayer(uuid);
                if (online != null && online.isOnline()) {
                    // 先纠正客户端对快捷栏/副手切换的预测结果，再重新套上虚拟地图
                    online.updateInventory();
                    sendDisplay(online);
                }
            });
        } catch (RuntimeException e) {
            challenge.refreshQueued().set(false);
        }
    }

    CaptchaManager.Challenge challengeForRender(UUID uuid) {
        return manager.current(uuid);
    }

    /**
     * 仅供同包测试读取当前验证码，不对外暴露为插件 API。
     */
    String codeForTesting(UUID uuid) {
        return manager.currentCode(uuid);
    }

    private void sendDisplay(Player player) {
        CaptchaManager.Challenge challenge = manager.current(player.getUniqueId());
        if (challenge == null) {
            return;
        }
        MapView view = ensureMapView();
        if (view == null) {
            return;
        }
        ItemStack mapItem = createDisplayMap(view);
        try {
            player.sendEquipmentChange(player, EquipmentSlot.HAND, mapItem);
            player.sendMap(view);
            displayShown.add(player.getUniqueId());
        } catch (RuntimeException e) {
            logger.log(Level.WARNING, "发送验证码地图失败：" + e.getMessage());
        }
    }

    private void restoreIfShown(Player player) {
        if (!displayShown.remove(player.getUniqueId())) {
            return;
        }
        if (!player.isOnline()) {
            return;
        }
        try {
            ItemStack actual = player.getInventory().getItemInMainHand();
            player.sendEquipmentChange(player, EquipmentSlot.HAND,
                    actual == null ? new ItemStack(Material.AIR) : actual.clone());
            player.updateInventory();
        } catch (RuntimeException e) {
            logger.log(Level.WARNING, "恢复玩家主手物品显示失败：" + e.getMessage());
        }
    }

    private MapView ensureMapView() {
        MapView existing = mapView;
        if (existing != null) {
            return existing;
        }
        List<World> worlds = Bukkit.getWorlds();
        if (worlds.isEmpty()) {
            logger.warning("服务器尚未加载世界，暂时无法创建验证码地图视图。");
            return null;
        }
        try {
            MapView view = Bukkit.createMap(worlds.get(0));
            for (MapRenderer renderer : new ArrayList<>(view.getRenderers())) {
                view.removeRenderer(renderer);
            }
            view.setTrackingPosition(false);
            view.setUnlimitedTracking(false);
            view.addRenderer(new CaptchaMapRenderer(this));
            mapView = view;
            return view;
        } catch (RuntimeException e) {
            logger.log(Level.WARNING, "创建验证码地图视图失败：" + e.getMessage());
            return null;
        }
    }

    private static ItemStack createDisplayMap(MapView view) {
        ItemStack item = new ItemStack(Material.FILLED_MAP);
        if (item.getItemMeta() instanceof MapMeta meta) {
            meta.setMapView(view);
            item.setItemMeta(meta);
        }
        return item;
    }
}
