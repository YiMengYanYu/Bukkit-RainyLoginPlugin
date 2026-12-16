package com.rainy.login.config;

import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 集中读取 messages.yml，执行取色与占位符替换。
 */
public final class Messages {

    private final YamlConfiguration yaml;
    private final String prefix;

    public Messages(YamlConfiguration yaml) {
        this.yaml = yaml;
        this.prefix = color(yaml.getString("prefix", ""));
    }

    public static String color(String text) {
        return text == null ? "" : ChatColor.translateAlternateColorCodes('&', text);
    }

    public String format(MessageKey key, Object... pairs) {
        String body = formatRaw(key, pairs);
        return body.isBlank() ? "" : prefix + body;
    }

    public String formatRaw(MessageKey key, Object... pairs) {
        String template = yaml.getString(key.path(), key.defaultText());
        if (template == null) {
            template = key.defaultText();
        }
        // 先翻译模板中的 & 颜色代码，再替换占位符，避免玩家名称/临时密码中的 & 被误当作颜色代码。
        return replace(color(template), pairs);
    }

    public String format(MessageKey key, Map<String, ?> placeholders) {
        String body = formatRaw(key, placeholders);
        return body.isBlank() ? "" : prefix + body;
    }

    public String formatRaw(MessageKey key, Map<String, ?> placeholders) {
        String template = yaml.getString(key.path(), key.defaultText());
        if (template == null) {
            template = key.defaultText();
        }
        String result = color(template);
        if (placeholders != null) {
            for (Map.Entry<String, ?> entry : placeholders.entrySet()) {
                result = result.replace("{" + entry.getKey() + "}", String.valueOf(entry.getValue()));
            }
        }
        return result;
    }

    public List<String> lines(MessageKey key, Object... pairs) {
        String formatted = format(key, pairs);
        List<String> result = new ArrayList<>();
        for (String line : formatted.split("\\r?\\n", -1)) {
            if (!line.isBlank()) {
                result.add(line);
            }
        }
        return result;
    }

    public void send(CommandSender sender, MessageKey key, Object... pairs) {
        String message = format(key, pairs);
        if (!message.isBlank()) {
            sender.sendMessage(message);
        }
    }

    private static String replace(String template, Object... pairs) {
        String result = template;
        if (pairs == null) {
            return result;
        }
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            result = result.replace("{" + pairs[i] + "}", String.valueOf(pairs[i + 1]));
        }
        return result;
    }
}
