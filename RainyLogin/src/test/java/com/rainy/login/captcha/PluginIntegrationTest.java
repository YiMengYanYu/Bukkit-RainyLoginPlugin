package com.rainy.login.captcha;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import com.rainy.login.RainyLoginPlugin;
import com.rainy.login.auth.AuthState;
import com.rainy.login.model.PlayerAccount;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.net.InetSocketAddress;
import java.io.File;
import java.time.Duration;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 基于 MockBukkit 的端到端测试：真实加载插件，触发加入/移动/命令事件并验证数据库结果。
 */
class PluginIntegrationTest {

    private ServerMock server;
    private RainyLoginPlugin plugin;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        plugin = MockBukkit.load(RainyLoginPlugin.class);
        waitFor("插件初始化就绪", 15_000, plugin::isReady);
    }

    @AfterEach
    void tearDown() {
        if (plugin != null && plugin.isEnabled()) {
            server.getPluginManager().disablePlugin(plugin);
        }
        MockBukkit.unmock();
    }

    @Test
    void fullPlayerLifecycleAndAdminCommands() throws Exception {
        PlayerMock player = server.addPlayer("Alice");
        UUID uuid = player.getUniqueId();

        waitFor("首次加入应加载为未注册", 5_000,
                () -> plugin.authService().authState(uuid) == AuthState.UNREGISTERED);
        waitFor("未注册玩家应恢复真实背包显示", 5_000,
                () -> !plugin.inventoryPrivacyService().isHidden(uuid));
        waitForMessage(player, "/register", 5_000);
        String firstCaptcha = waitForCaptchaCode(uuid);
        assertTrue(plugin.captchaService().isLocked(uuid), "首次注册应展示验证码地图并锁定物品操作");

        // 地图只通过客户端虚拟装备包显示，不写入玩家背包，也不替换/吞掉原有物品
        ItemStack sword = new ItemStack(Material.DIAMOND_SWORD);
        player.getInventory().setItemInMainHand(sword);
        assertFalse(containsMaterial(player, Material.FILLED_MAP),
                "验证码地图不得出现在玩家真实背包中");
        assertEquals(Material.DIAMOND_SWORD, player.getInventory().getItemInMainHand().getType());

        // 未注册/未登录状态下所有坐标移动被取消
        PlayerMoveEvent lockedMove = player.simulatePlayerMove(
                player.getLocation().clone().add(2.0, 0.0, 0.0));
        assertTrue(lockedMove.isCancelled(), "未登录玩家移动应被取消");

        PlayerCommandPreprocessEvent deniedCommand = new PlayerCommandPreprocessEvent(player, "/version");
        Bukkit.getPluginManager().callEvent(deniedCommand);
        assertTrue(deniedCommand.isCancelled(), "未登录玩家不得执行非白名单命令");

        PlayerCommandPreprocessEvent allowedCommand = new PlayerCommandPreprocessEvent(player,
                "/register Rainy2026 Rainy2026");
        Bukkit.getPluginManager().callEvent(allowedCommand);
        assertFalse(allowedCommand.isCancelled(), "登录/注册白名单命令不得被误伤");

        // 只填密码不填验证码时，给出明确引导且不改变认证状态
        assertTrue(player.performCommand("register Rainy2026 Rainy2026"));
        waitForMessage(player, "验证码", 5_000);
        assertEquals(AuthState.UNREGISTERED, plugin.authService().authState(uuid));
        assertEquals(firstCaptcha, plugin.captchaService().codeForTesting(uuid),
                "重复提示不应无故刷新仍有效的验证码");

        // 错误验证码不改变注册状态，也不累计密码登录失败次数；正确验证码随后可注册
        String wrongCode = "ZZZZZ".equals(firstCaptcha) ? "YYYYY" : "ZZZZZ";
        assertTrue(player.performCommand("register Rainy2026 Rainy2026 " + wrongCode));
        waitForMessage(player, "验证码错误", 5_000);
        assertEquals(AuthState.UNREGISTERED, plugin.authService().authState(uuid));
        assertEquals(0, plugin.authService().failureCount(uuid));
        assertFalse(containsMaterial(player, Material.FILLED_MAP));
        pause(700);
        assertTrue(player.performCommand("register Rainy2026 Rainy2026 " + firstCaptcha));
        waitFor("注册后应自动登录", 10_000, () -> plugin.authService().isAuthenticated(uuid));
        waitFor("注册登录后应恢复真实背包显示", 5_000,
                () -> !plugin.inventoryPrivacyService().isHidden(uuid));
        PlayerAccount account = plugin.accountRepository().findById(uuid).orElse(null);
        assertNotNull(account);
        assertFalse(account.passwordHash().contains("Rainy2026"), "数据库中不得出现明文密码");
        assertTrue(account.passwordHash().startsWith("pbkdf2_sha256$600000$"));
        waitForMessage(player, "注册成功", 5_000);
        assertFalse(plugin.captchaService().isLocked(uuid), "注册成功后应解除验证码锁定");
        assertFalse(containsMaterial(player, Material.FILLED_MAP),
                "注册完成后玩家真实背包中仍不得出现验证码地图");
        assertEquals(Material.DIAMOND_SWORD, player.getInventory().getItemInMainHand().getType(),
                "验证码流程不得吞掉或替换玩家原有物品");

        PlayerMoveEvent freeMove = player.simulatePlayerMove(
                player.getLocation().clone().add(2.0, 0.0, 0.0));
        assertFalse(freeMove.isCancelled(), "登录后移动限制应解除");
        PlayerCommandPreprocessEvent allowedAfterLogin = new PlayerCommandPreprocessEvent(player, "/version");
        Bukkit.getPluginManager().callEvent(allowedAfterLogin);
        assertFalse(allowedAfterLogin.isCancelled(), "登录后普通命令应恢复正常");

        // 注销后重新进入未登录保护状态
        assertTrue(player.performCommand("logout"));
        assertEquals(AuthState.UNAUTHENTICATED, plugin.authService().authState(uuid));
        waitFor("注销后已注册玩家应隐藏真实背包内容", 5_000,
                () -> plugin.inventoryPrivacyService().isHidden(uuid));
        assertEquals(Material.DIAMOND_SWORD, player.getInventory().getItemInMainHand().getType(),
                "隐藏背包只发送客户端空数据，服务端真实物品必须保持不变");
        PlayerMoveEvent afterLogoutMove = player.simulatePlayerMove(
                player.getLocation().clone().add(2.0, 0.0, 0.0));
        assertTrue(afterLogoutMove.isCancelled(), "主动注销后应重新限制移动");
        waitForMessage(player, "已安全注销", 5_000);

        // 错误密码不得改变未登录状态，并累计失败次数
        pauseForFailureCooldown();
        assertTrue(player.performCommand("login WrongPass1"));
        waitFor("错误密码应累计失败次数", 10_000, () -> plugin.authService().failureCount(uuid) == 1);
        waitFor("错误密码后应保持未登录", 5_000,
                () -> plugin.authService().authState(uuid) == AuthState.UNAUTHENTICATED);
        waitForMessage(player, "密码错误", 5_000);

        pauseForFailureCooldown();
        assertTrue(player.performCommand("login Rainy2026"));
        waitFor("正确密码应登录成功", 10_000, () -> plugin.authService().isAuthenticated(uuid));
        waitFor("登录成功后应恢复真实背包显示", 5_000,
                () -> !plugin.inventoryPrivacyService().isHidden(uuid));

        // 修改密码后数据库哈希更新，旧密码失效、新密码可登录
        String oldHash = plugin.accountRepository().findById(uuid).orElseThrow().passwordHash();
        pauseForFailureCooldown();
        assertTrue(player.performCommand("changepassword Rainy2026 NewPass4827 NewPass4827"));
        waitFor("修改密码应更新数据库哈希", 10_000, () -> {
            PlayerAccount current = plugin.accountRepository().findById(uuid).orElse(null);
            return current != null && !current.passwordHash().equals(oldHash);
        });
        pause(150);
        assertTrue(player.performCommand("logout"));
        waitFor("注销后状态", 5_000,
                () -> plugin.authService().authState(uuid) == AuthState.UNAUTHENTICATED);
        pauseForFailureCooldown();
        assertTrue(player.performCommand("login NewPass4827"));
        waitFor("新密码应登录成功", 10_000, () -> plugin.authService().isAuthenticated(uuid));

        // 管理员查询、白名单、备份命令
        player.setOp(true);
        assertTrue(player.performCommand("rainylogin player Alice"));
        String info = waitForMessage(player, "玩家账号：Alice", 10_000);
        assertTrue(info.contains(uuid.toString()));

        assertTrue(player.performCommand("rainylogin whitelist add Bob"));
        waitFor("白名单应更新", 5_000, () -> plugin.whitelistService().isWhitelisted("Bob"));
        waitForMessage(player, "加入账号白名单", 5_000);
        assertTrue(player.performCommand("rainylogin whitelist list"));
        waitForMessage(player, "白名单列表", 5_000);
        String entry = waitForMessage(player, "Bob", 5_000);
        assertTrue(entry.contains("Bob"));
        assertTrue(player.performCommand("rainylogin whitelist remove Bob"));
        waitFor("白名单应移除", 5_000, () -> !plugin.whitelistService().isWhitelisted("Bob"));
        waitForMessage(player, "移出账号白名单", 5_000);

        assertTrue(player.performCommand("rainylogin backup"));
        waitFor("手动备份应生成文件", 10_000, () -> {
            Path backups = plugin.getDataFolder().toPath().resolve("backups");
            if (!Files.isDirectory(backups)) {
                return false;
            }
            try (var stream = Files.list(backups)) {
                return stream.anyMatch(path -> path.getFileName().toString().startsWith("rainylogin-")
                        && path.getFileName().toString().endsWith(".db"));
            } catch (Exception e) {
                return false;
            }
        });
        waitForMessage(player, "备份创建成功", 5_000);

        // 管理员重置为临时密码：撤销登录状态、旧密码失效、临时密码可用
        assertTrue(player.performCommand("rainylogin resetpassword Alice"));
        String resetMessage = waitForMessage(player, "已重置玩家", 10_000);
        String plain = resetMessage.replaceAll("§.", "");
        Matcher matcher = Pattern.compile("临时密码：([A-Za-z0-9!@#$%^&*_=+\\-]+)").matcher(plain);
        assertTrue(matcher.find(), "重置消息应包含临时密码，实际：" + plain);
        String temporaryPassword = matcher.group(1);
        waitFor("重置密码后应回到未登录", 5_000,
                () -> plugin.authService().authState(uuid) == AuthState.UNAUTHENTICATED);
        waitFor("管理员重置密码后应重新隐藏背包", 5_000,
                () -> plugin.inventoryPrivacyService().isHidden(uuid));
        pauseForFailureCooldown();
        assertTrue(player.performCommand("login " + temporaryPassword));
        waitFor("临时密码应可登录", 10_000, () -> plugin.authService().isAuthenticated(uuid));
        waitFor("临时密码登录后应恢复真实背包显示", 5_000,
                () -> !plugin.inventoryPrivacyService().isHidden(uuid));
        waitForMessage(player, "管理员重置", 5_000);

        // 注销账号后移除数据库记录并回到未注册保护
        assertTrue(player.performCommand("rainylogin unregister Alice"));
        waitFor("账号应被注销", 10_000,
                () -> plugin.authService().authState(uuid) == AuthState.UNREGISTERED);
        waitFor("管理员注销账号后应恢复未注册背包显示", 5_000,
                () -> !plugin.inventoryPrivacyService().isHidden(uuid));
        assertTrue(plugin.accountRepository().findById(uuid).isEmpty());
        waitForCaptchaCode(uuid);
        assertTrue(plugin.captchaService().isLocked(uuid), "管理员注销后应重新发地图验证码");
        assertFalse(containsMaterial(player, Material.FILLED_MAP));
        assertEquals(Material.DIAMOND_SWORD, player.getInventory().getItemInMainHand().getType(),
                "经历注册、登录、管理员重置与注销验证码后，玩家原物品仍应完整保留");
        PlayerMoveEvent afterUnregisterMove = player.simulatePlayerMove(
                player.getLocation().clone().add(2.0, 0.0, 0.0));
        assertTrue(afterUnregisterMove.isCancelled(), "管理员注销账号后应重新受限");
    }

    @Test
    void sessionLoginRestoresPlayerAfterReconnect() throws Exception {
        // 会话自动登录默认关闭；本用例显式开启，验证开启后的行为
        File configFile = new File(plugin.getDataFolder(), "config.yml");
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(configFile);
        yaml.set("session.enabled", true);
        yaml.save(configFile);
        plugin.reloadRuntimeConfig();

        PlayerMock first = server.addPlayer("Bob");
        UUID uuid = first.getUniqueId();
        waitFor("Bob 首次加入", 5_000,
                () -> plugin.authService().authState(uuid) == AuthState.UNREGISTERED);
        pause(850);
        registerPlayer(first, "BobPass456");
        waitFor("Bob 注册登录", 10_000, () -> plugin.authService().isAuthenticated(uuid));
        assertEquals(1, plugin.sessionService().activeSessionCount());

        InetSocketAddress sameAddress = first.getAddress();
        assertTrue(first.disconnect());
        waitFor("退出后认证状态应清理", 5_000, () -> plugin.authService().authState(uuid) == null);
        pause(150);

        PlayerMock second = new PlayerMock(server, "Bob", uuid);
        second.setAddress(sameAddress);
        server.addPlayer(second);
        waitFor("有效会话应在重连后自动登录", 10_000,
                () -> plugin.authService().isAuthenticated(uuid));
        PlayerMoveEvent move = second.simulatePlayerMove(
                second.getLocation().clone().add(2.0, 0.0, 0.0));
        assertFalse(move.isCancelled(), "会话自动登录后应解除保护");
    }

    @Test
    void sessionLoginIsDisabledByDefault() {
        PlayerMock first = server.addPlayer("Dave");
        UUID uuid = first.getUniqueId();
        waitFor("Dave 首次加入", 5_000,
                () -> plugin.authService().authState(uuid) == AuthState.UNREGISTERED);
        pause(900);
        registerPlayer(first, "DavePass246");
        waitFor("Dave 注册并自动登录", 10_000, () -> plugin.authService().isAuthenticated(uuid));
        assertEquals(0, plugin.sessionService().activeSessionCount(),
                "默认关闭会话登录时不应创建任何会话令牌");

        InetSocketAddress sameAddress = first.getAddress();
        assertTrue(first.disconnect());
        waitFor("Dave 退出清理", 5_000, () -> plugin.authService().authState(uuid) == null);
        pause(200);

        PlayerMock second = new PlayerMock(server, "Dave", uuid);
        second.setAddress(sameAddress);
        server.addPlayer(second);
        waitFor("默认关闭会话后重进应要求密码", 10_000,
                () -> plugin.authService().authState(uuid) == AuthState.UNAUTHENTICATED);
        assertFalse(plugin.authService().isAuthenticated(uuid));
        waitForMessage(second, "/login", 5_000);
    }

    @Test
    void captchaCanBeDisabledForTwoArgumentRegistration() throws Exception {
        File configFile = new File(plugin.getDataFolder(), "config.yml");
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(configFile);
        yaml.set("captcha.enabled", false);
        yaml.save(configFile);
        plugin.reloadRuntimeConfig();

        PlayerMock player = server.addPlayer("Erin");
        UUID uuid = player.getUniqueId();
        waitFor("Erin 首次加入", 5_000,
                () -> plugin.authService().authState(uuid) == AuthState.UNREGISTERED);
        assertFalse(plugin.captchaService().isLocked(uuid));
        pause(900);
        assertTrue(player.performCommand("register ErinPass357 ErinPass357"));
        waitFor("关闭验证码后两参数注册应可用", 10_000,
                () -> plugin.authService().isAuthenticated(uuid));
        assertFalse(containsMaterial(player, Material.FILLED_MAP));
    }

    @Test
    void ipLoginIsOptInAndRequiresMatchingIpByDefault() throws Exception {
        PlayerMock first = server.addPlayer("Carol");
        UUID uuid = first.getUniqueId();
        waitFor("Carol 首次加入", 5_000,
                () -> plugin.authService().authState(uuid) == AuthState.UNREGISTERED);
        pause(900);
        registerPlayer(first, "CarolPass789");
        waitFor("Carol 注册并自动登录", 10_000, () -> plugin.authService().isAuthenticated(uuid));
        PlayerAccount account = plugin.accountRepository().findById(uuid).orElseThrow();
        assertNotNull(account.lastIp(), "注册自动登录后也应记录最近登录 IP");
        assertEquals(1, account.loginCount(), "注册自动登录应计入登录统计");

        // 默认关闭 IP 自动登录；通过热重载开启并配合“注销清除会话”隔离验证
        File configFile = new File(plugin.getDataFolder(), "config.yml");
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(configFile);
        yaml.set("ip-login.enabled", true);
        yaml.save(configFile);
        plugin.reloadRuntimeConfig();

        InetSocketAddress originalAddress = first.getAddress();
        assertTrue(first.performCommand("logout"));
        waitFor("Carol 注销", 5_000,
                () -> plugin.authService().authState(uuid) == AuthState.UNAUTHENTICATED);
        assertTrue(first.disconnect());
        waitFor("Carol 退出清理", 5_000, () -> plugin.authService().authState(uuid) == null);
        pause(200);

        PlayerMock sameIp = new PlayerMock(server, "Carol", uuid);
        sameIp.setAddress(originalAddress);
        server.addPlayer(sameIp);
        waitFor("同 IP 重进应通过 IP 自动登录", 10_000,
                () -> plugin.authService().isAuthenticated(uuid));
        waitForMessage(sameIp, "自动登录", 5_000);

        assertTrue(sameIp.performCommand("logout"));
        waitFor("Carol 再次注销", 5_000,
                () -> plugin.authService().authState(uuid) == AuthState.UNAUTHENTICATED);
        assertTrue(sameIp.disconnect());
        waitFor("Carol 再次退出", 5_000, () -> plugin.authService().authState(uuid) == null);
        pause(200);

        PlayerMock changedIp = new PlayerMock(server, "Carol", uuid);
        changedIp.setAddress(new InetSocketAddress("203.0.113.9", 41234));
        server.addPlayer(changedIp);
        waitFor("IP 变化后应回退为密码登录", 10_000,
                () -> plugin.authService().authState(uuid) == AuthState.UNAUTHENTICATED);
        assertFalse(plugin.authService().isAuthenticated(uuid));
        waitForMessage(changedIp, "/login", 5_000);
    }

    private void pauseForFailureCooldown() {
        pause(3_100);
    }

    private String waitForCaptchaCode(UUID uuid) {
        waitFor("地图验证码应生成", 5_000,
                () -> plugin.captchaService().codeForTesting(uuid) != null);
        return plugin.captchaService().codeForTesting(uuid);
    }

    private void registerPlayer(PlayerMock player, String password) {
        String code = waitForCaptchaCode(player.getUniqueId());
        assertTrue(player.performCommand("register " + password + " " + password + " " + code));
    }

    private static boolean containsMaterial(PlayerMock player, Material material) {
        for (ItemStack item : player.getInventory().getContents()) {
            if (item != null && item.getType() == material) {
                return true;
            }
        }
        return false;
    }

    private void pause(long millis) {
        long deadline = System.currentTimeMillis() + millis;
        while (System.currentTimeMillis() < deadline) {
            server.getScheduler().performTicks(1);
            try {
                Thread.sleep(Math.min(25, Math.max(1, deadline - System.currentTimeMillis())));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    private String waitForMessage(PlayerMock player, String needle, long timeoutMillis) {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        StringBuilder seen = new StringBuilder();
        while (System.currentTimeMillis() < deadline) {
            server.getScheduler().performTicks(1);
            String message;
            while ((message = player.nextMessage()) != null) {
                seen.append(message).append('\n');
                if (message.contains(needle)) {
                    return message;
                }
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        fail("等待消息超时：" + needle + "；已收到：" + seen);
        return null;
    }

    private void waitFor(String description, long timeoutMillis, BooleanSupplier condition) {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            server.getScheduler().performTicks(1);
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        if (condition.getAsBoolean()) {
            return;
        }
        fail(description + "（ready=" + plugin.isReady() + "，error=" + plugin.initializationError() + "）");
    }
}
