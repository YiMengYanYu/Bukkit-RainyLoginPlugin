package com.rainy.login.config;

import com.rainy.login.security.PasswordPolicy;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResourceIntegrityTest {

    @Test
    void everyMessageKeyExistsInChineseResource() throws Exception {
        YamlConfiguration messagesYaml = load("/messages.yml");
        for (MessageKey key : MessageKey.values()) {
            assertNotNull(messagesYaml.getString(key.path()), "messages.yml 缺少消息键：" + key.path());
        }
        Messages messages = new Messages(messagesYaml);
        String formatted = messages.format(MessageKey.LOGIN_SUCCESS, "player", "Alex");
        assertTrue(formatted.contains("Alex"));
        assertTrue(formatted.contains("§e"), "颜色代码应被转换为 Minecraft 颜色符号");
        assertFalse(formatted.contains("&a"), "自定义消息中的 & 颜色代码应被翻译");
        assertTrue(formatted.contains("RainyLogin"), "所有消息应带可配置前缀");
        String sensitive = messages.format(MessageKey.ADMIN_RESET_SUCCESS,
                "player", "Alex", "password", "Ab1&aXy2");
        assertTrue(sensitive.contains("Ab1&aXy2"),
                "占位符内容中的 & 字符必须原样保留，不能被当成颜色代码吞掉");
        assertTrue(messages.format(MessageKey.ADMIN_PLAYER_INFO, "player", "Alex").contains("\n"));
    }

    @Test
    void defaultResourcesLoadWithExpectedDefaults() throws Exception {
        YamlConfiguration plugin = load("/plugin.yml");
        assertEquals("RainyLogin", plugin.getString("name"));
        assertEquals("com.rainy.login.RainyLoginPlugin", plugin.getString("main"));
        assertEquals("1.20", plugin.getString("api-version"));
        for (String command : List.of("login", "register", "logout", "changepassword", "rainylogin")) {
            assertNotNull(plugin.getConfigurationSection("commands." + command), "缺少命令：" + command);
        }
        assertFalse(plugin.getStringList("commands.register.aliases").isEmpty());

        YamlConfiguration policyYaml = load("/password-policy.yml");
        PasswordPolicy policy = PasswordPolicy.load(policyYaml, new ArrayList<>());
        assertTrue(policy.validate("Rainy2026").valid());
        assertFalse(policy.validate("12345678").valid());

        YamlConfiguration config = load("/config.yml");
        assertTrue(config.getBoolean("auth.allow-registration"));
        assertTrue(config.getBoolean("protection.prevent-movement"));
        assertTrue(config.getBoolean("protection.prevent-damage"));
        assertTrue(config.getBoolean("captcha.enabled"), "首次注册地图验证码应默认开启");
        assertEquals(5, config.getInt("captcha.length"));
        assertTrue(config.getBoolean("privacy.hide-inventory-until-login"),
                "已注册未登录玩家的空背包显示应默认开启");
        assertFalse(config.getBoolean("ip-login.enabled"));
        assertFalse(config.getBoolean("session.enabled"), "会话自动登录应默认关闭");
        assertNotNull(config.get("protection.command-whitelist"));

        YamlConfiguration database = load("/database.yml");
        assertEquals("sqlite", database.getString("type"));
        assertEquals("rainylogin_", database.getString("table-prefix"));
    }

    private static YamlConfiguration load(String resource) throws IOException {
        try (InputStream in = ResourceIntegrityTest.class.getResourceAsStream(resource)) {
            assertNotNull(in, "找不到测试资源：" + resource);
            YamlConfiguration yaml = new YamlConfiguration();
            try {
                yaml.load(new InputStreamReader(in, StandardCharsets.UTF_8));
            } catch (org.bukkit.configuration.InvalidConfigurationException e) {
                throw new IOException(e);
            }
            return yaml;
        }
    }
}
