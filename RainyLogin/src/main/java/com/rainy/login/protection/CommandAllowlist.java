package com.rainy.login.protection;

import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

/**
 * 登录前命令白名单。解析时统一小写、去除命名空间、跳过空白，避免大小写/空格绕过；
 * 同时展开插件命令的规范名与全部别名。
 */
public final class CommandAllowlist {

    private volatile Set<String> allowed = Set.of();

    public void rebuild(Collection<String> configured, Function<String, Collection<String>> aliasResolver) {
        Set<String> next = new HashSet<>();
        if (configured != null) {
            for (String raw : configured) {
                String token = normalize(raw);
                if (token.isEmpty()) {
                    continue;
                }
                next.add(token);
                if (aliasResolver != null) {
                    Collection<String> aliases = aliasResolver.apply(token);
                    if (aliases != null) {
                        for (String alias : aliases) {
                            String normalized = normalize(alias);
                            if (!normalized.isEmpty()) {
                                next.add(normalized);
                            }
                        }
                    }
                }
            }
        }
        this.allowed = Set.copyOf(next);
    }

    public boolean isAllowedToken(String token) {
        return allowed.contains(normalize(token));
    }

    public boolean isAllowedMessage(String rawMessage) {
        return allowed.contains(extractCommandToken(rawMessage));
    }

    public Set<String> allowedTokens() {
        return allowed;
    }

    /**
     * 规范化为小写、无点号前导、无插件命名空间的命令名。
     */
    public static String normalize(String raw) {
        if (raw == null) {
            return "";
        }
        String token = raw.trim();
        while (token.startsWith("/")) {
            token = token.substring(1).trim();
        }
        int colon = token.lastIndexOf(':');
        if (colon >= 0) {
            token = token.substring(colon + 1);
        }
        return token.toLowerCase(Locale.ROOT);
    }

    /**
     * 从 PlayerCommandPreprocessEvent#getMessage 中提取命令名。
     * 例如 "  /LOGIN  123456" -> "login"；"/rainylogin:help" -> "help" 的前缀由 Bukkit 解析，
     * 这里对命名空间统一取冒号后的部分以与 normalize 保持一致。
     */
    public static String extractCommandToken(String rawMessage) {
        if (rawMessage == null) {
            return "";
        }
        String message = rawMessage.trim();
        while (message.startsWith("/")) {
            message = message.substring(1).trim();
        }
        if (message.isEmpty()) {
            return "";
        }
        int end = 0;
        while (end < message.length() && !Character.isWhitespace(message.charAt(end))) {
            end++;
        }
        return normalize(message.substring(0, end));
    }
}
