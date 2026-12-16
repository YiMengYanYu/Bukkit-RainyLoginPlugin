package com.rainy.login.model;

import java.time.Instant;
import java.util.UUID;

/**
 * 会话镜像记录。数据库中只保存随机令牌的 SHA-256 摘要，不保存令牌原文。
 */
public record StoredSession(
        String sessionId,
        UUID uuid,
        String tokenHash,
        String ip,
        Instant createdAt,
        Instant expiresAt
) {
}
