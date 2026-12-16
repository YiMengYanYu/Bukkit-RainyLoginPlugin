package com.rainy.login.model;

import java.time.Instant;
import java.util.UUID;

/**
 * 账号白名单条目。nameKey 为小写规范化名称，用于大小写无关匹配。
 */
public record WhitelistEntry(String nameKey, String playerName, String addedBy, Instant addedAt) {

    public static String keyOf(String name) {
        return name == null ? "" : name.trim().toLowerCase(java.util.Locale.ROOT);
    }
}
