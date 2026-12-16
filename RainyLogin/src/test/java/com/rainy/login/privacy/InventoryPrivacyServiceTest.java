package com.rainy.login.privacy;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import com.rainy.login.RainyLoginPlugin;
import org.bukkit.Material;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InventoryPrivacyServiceTest {

    private ServerMock server;
    private RainyLoginPlugin plugin;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        plugin = MockBukkit.load(RainyLoginPlugin.class);
        long deadline = System.currentTimeMillis() + 15_000;
        while (!plugin.isReady() && System.currentTimeMillis() < deadline) {
            server.getScheduler().performTicks(1);
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        assertTrue(plugin.isReady(), "隐私测试前插件应已就绪");
    }

    @AfterEach
    void tearDown() {
        if (plugin != null && plugin.isEnabled()) {
            server.getPluginManager().disablePlugin(plugin);
        }
        MockBukkit.unmock();
    }

    @Test
    void hideAndRevealOnlySendClientPacketsAndNeverTouchRealInventory() {
        PlayerMock player = server.addPlayer("PrivacyProbe");
        UUID uuid = player.getUniqueId();
        FakeSender sender = new FakeSender(true);
        InventoryPrivacyService service = new InventoryPrivacyService(plugin, plugin.configManager(), sender);

        player.getInventory().setItemInMainHand(new ItemStack(Material.IRON_SWORD));
        player.getInventory().setItem(8, new ItemStack(Material.DIAMOND, 3));
        player.getInventory().setHelmet(new ItemStack(Material.DIAMOND_HELMET));

        assertTrue(service.hide(player));
        assertTrue(service.isHidden(uuid));
        assertEquals(1, sender.emptyCalls);
        assertEquals(Material.IRON_SWORD, player.getInventory().getItemInMainHand().getType(),
                "发送空背包数据不得清空真实主手物品");
        assertEquals(3, player.getInventory().getItem(8).getAmount(),
                "发送空背包数据不得清空真实背包槽位");
        assertEquals(Material.DIAMOND_HELMET, player.getInventory().getHelmet().getType(),
                "发送空背包数据不得清空真实头盔");

        service.reveal(player);
        assertFalse(service.isHidden(uuid));
        assertEquals(1, sender.emptyCalls, "恢复真实背包显示不应再次发送空背包数据");
        assertEquals(Material.IRON_SWORD, player.getInventory().getItemInMainHand().getType());
        assertEquals(3, player.getInventory().getItem(8).getAmount());
        assertEquals(Material.DIAMOND_HELMET, player.getInventory().getHelmet().getType());

        // 退出清理只影响内存隐藏状态，不再发送数据包或改动物品
        assertTrue(service.hide(player));
        service.discard(uuid);
        assertFalse(service.isHidden(uuid));
        assertEquals(Material.IRON_SWORD, player.getInventory().getItemInMainHand().getType());
    }

    @Test
    void failedSenderRecordsHiddenStateInNonCraftTestEnvironment() {
        PlayerMock player = server.addPlayer("PrivacyFallbackProbe");
        FakeSender sender = new FakeSender(false);
        InventoryPrivacyService service = new InventoryPrivacyService(plugin, plugin.configManager(), sender);
        player.getInventory().setItemInMainHand(new ItemStack(Material.GOLDEN_APPLE, 2));

        assertFalse(service.hide(player), "数据包失败应返回 false");
        assertTrue(service.isHidden(player.getUniqueId()),
                "非 CraftPlayer 测试环境仍记录逻辑隐藏状态，供集成测试断言");
        assertEquals(Material.GOLDEN_APPLE, player.getInventory().getItemInMainHand().getType());
        assertEquals(2, player.getInventory().getItemInMainHand().getAmount(),
                "即使数据包失败也不得以修改真实背包作为回退");

        service.reveal(player);
        assertFalse(service.isHidden(player.getUniqueId()));
        assertEquals(2, player.getInventory().getItemInMainHand().getAmount());
    }

    @Test
    void emptyArmorAndOffhandSlotsAreSentAsAirNotNull() {
        List<EquipmentSlot> nullItems = new ArrayList<>();
        Set<EquipmentSlot> sentSlots = EnumSet.noneOf(EquipmentSlot.class);
        PlayerMock player = new PlayerMock(server, "EmptyArmorProbe") {
            @Override
            public void sendEquipmentChange(LivingEntity entity, EquipmentSlot slot, ItemStack item) {
                if (item == null) {
                    nullItems.add(slot);
                    throw new NullPointerException("Map.of rejects null equipment item");
                }
                sentSlots.add(slot);
                super.sendEquipmentChange(entity, slot, item);
            }
        };
        server.addPlayer(player);
        player.getInventory().clear();
        FakeSender sender = new FakeSender(true);
        InventoryPrivacyService service = new InventoryPrivacyService(plugin, plugin.configManager(), sender);

        assertTrue(service.hide(player));
        assertTrue(service.isHidden(player.getUniqueId()));
        service.reveal(player);

        assertTrue(nullItems.isEmpty(),
                "空护甲/空副手必须转换为 AIR，不能向 sendEquipmentChange 传入 null");
        assertTrue(sentSlots.containsAll(Set.of(EquipmentSlot.HAND, EquipmentSlot.OFF_HAND,
                EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)),
                "恢复真实背包显示时应同步全部六个装备槽");
        assertFalse(service.isHidden(player.getUniqueId()));
    }

    private static final class FakeSender implements ClientInventorySender {
        private final boolean result;
        private int emptyCalls;

        private FakeSender(boolean result) {
            this.result = result;
        }

        @Override
        public boolean sendEmptyInventory(Player player) {
            emptyCalls++;
            return result;
        }
    }
}
