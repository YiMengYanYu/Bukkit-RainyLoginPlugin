package com.rainy.login.session;

import com.rainy.login.config.AppConfig;
import com.rainy.login.model.StoredSession;
import com.rainy.login.storage.SessionRepository;
import com.rainy.login.storage.StorageException;
import com.rainy.login.util.AsyncExecutor;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 会话登录服务。内存中保存 256 位随机令牌作为权威快照，数据库只保存令牌摘要镜像。
 * 插件重启后内存令牌清空，因此旧会话自动失效，不会仅凭 UUID 无条件信任。
 */
public final class SessionService {

    private static final int TOKEN_BYTES = 32;
    private static final int MAX_SESSIONS_PER_UUID = 5;

    public record ActiveSession(String sessionId, String token, String ip,
                                Instant createdAt, Instant expiresAt) {
        StoredSession toStored(UUID uuid) {
            return new StoredSession(sessionId, uuid, tokenHash(token), ip, createdAt, expiresAt);
        }
    }

    private final SessionRepository repository;
    private final AsyncExecutor async;
    private final Supplier<AppConfig.Session> settings;
    private final Logger logger;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final Map<UUID, List<ActiveSession>> active = new HashMap<>();

    public SessionService(SessionRepository repository, AsyncExecutor async,
                          Supplier<AppConfig.Session> settings, Logger logger, Clock clock) {
        this.repository = repository;
        this.async = async;
        this.settings = settings;
        this.logger = logger;
        this.clock = clock;
    }

    /**
     * 密码验证成功后创建会话。必须在 UUID 分片的异步线程调用，内部包含数据库镜像写入。
     */
    public void createBlocking(UUID uuid, String ip) {
        AppConfig.Session config = settings.get();
        if (!config.enabled()) {
            return;
        }
        Instant now = clock.instant();
        synchronized (active) {
            List<ActiveSession> sessions = mutableSessions(uuid);
            pruneExpired(sessions, now);
            if (!config.allowConcurrentLogin()) {
                sessions.clear();
            }
            sessions.add(newActive(config, ip, now));
            trimAndSort(sessions);
            if (sessions.isEmpty()) {
                active.remove(uuid);
            } else {
                active.put(uuid, sessions);
            }
        }
        persistBlocking(uuid);
    }

    /**
     * 尝试用有效会话自动登录。每次恢复都会轮换令牌并滑动延长有效期。
     */
    public boolean restoreBlocking(UUID uuid, String ip) {
        AppConfig.Session config = settings.get();
        if (!config.enabled()) {
            return false;
        }
        Instant now = clock.instant();
        ActiveSession chosen = null;
        ActiveSession rotated = null;
        synchronized (active) {
            List<ActiveSession> sessions = active.get(uuid);
            if (sessions == null || sessions.isEmpty()) {
                return false;
            }
            pruneExpired(sessions, now);
            sessions.sort(Comparator.comparing(ActiveSession::createdAt).reversed());
            for (ActiveSession session : sessions) {
                if (!config.bindIp() || session.ip().equals(ip)) {
                    chosen = session;
                    break;
                }
            }
            if (chosen == null) {
                // IP 已变化且没有匹配的绑定会话：撤销该账号当前所有会话，必须重新输入密码
                active.remove(uuid);
            } else {
                rotated = new ActiveSession(chosen.sessionId(), newToken(), ip,
                        chosen.createdAt(), now.plusSeconds(config.lifetimeMinutes() * 60L));
                int index = sessions.indexOf(chosen);
                sessions.set(index, rotated);
                trimAndSort(sessions);
                active.put(uuid, sessions);
            }
        }
        if (rotated == null) {
            persistBlocking(uuid);
            return false;
        }
        // 数据库镜像仅用于审计/清理；若行存在则校验摘要，防止镜像被替换成不匹配内容
        try {
            java.util.Optional<StoredSession> stored = repository.findById(rotated.sessionId());
            if (stored.isPresent() && !constantTimeEquals(stored.get().tokenHash(), tokenHash(chosen.token()))) {
                revokeAllBlocking(uuid);
                logger.warning("检测到会话令牌摘要不一致，已撤销该账号会话并要求重新登录。");
                return false;
            }
        } catch (StorageException e) {
            logger.log(Level.WARNING, "读取会话镜像失败，将仅依据内存中的随机会话继续：" + e.getMessage());
        }
        persistBlocking(uuid);
        return true;
    }

    /**
     * 立即撤销内存会话，并异步同步数据库镜像。可用于主线程（如玩家主动注销）。
     */
    public void revokeAllAsync(UUID uuid) {
        synchronized (active) {
            active.remove(uuid);
        }
        async.execute(uuid, () -> persistBlocking(uuid));
    }

    /**
     * 在 UUID 分片线程中撤销并同步数据库镜像。
     */
    public void revokeAllBlocking(UUID uuid) {
        synchronized (active) {
            active.remove(uuid);
        }
        persistBlocking(uuid);
    }

    public void clearMemory() {
        synchronized (active) {
            active.clear();
        }
    }

    public int activeSessionCount() {
        Instant now = clock.instant();
        synchronized (active) {
            int count = 0;
            for (List<ActiveSession> sessions : active.values()) {
                for (ActiveSession session : sessions) {
                    if (session.expiresAt().isAfter(now)) {
                        count++;
                    }
                }
            }
            return count;
        }
    }

    /**
     * 清理过期会话：内存与数据库镜像同步清理。由维护线程调用。
     */
    public void cleanupExpired() {
        Instant now = clock.instant();
        synchronized (active) {
            java.util.Iterator<Map.Entry<UUID, List<ActiveSession>>> iterator = active.entrySet().iterator();
            while (iterator.hasNext()) {
                Map.Entry<UUID, List<ActiveSession>> entry = iterator.next();
                pruneExpired(entry.getValue(), now);
                if (entry.getValue().isEmpty()) {
                    iterator.remove();
                }
            }
        }
        try {
            repository.deleteExpired(now);
        } catch (StorageException e) {
            logger.warning("清理过期会话镜像失败：" + e.getMessage());
        }
    }

    /**
     * 测试/诊断辅助：返回当前内存中的会话快照。
     */
    public List<ActiveSession> snapshot(UUID uuid) {
        synchronized (active) {
            List<ActiveSession> sessions = active.get(uuid);
            return sessions == null ? List.of() : List.copyOf(sessions);
        }
    }

    private void persistBlocking(UUID uuid) {
        List<StoredSession> stored = new ArrayList<>();
        synchronized (active) {
            List<ActiveSession> sessions = active.get(uuid);
            if (sessions != null) {
                for (ActiveSession session : sessions) {
                    stored.add(session.toStored(uuid));
                }
            }
        }
        try {
            repository.replaceForUuid(uuid, stored);
        } catch (StorageException e) {
            logger.warning("写入会话镜像失败（不影响当前内存会话）：" + e.getMessage());
        }
    }

    private ActiveSession newActive(AppConfig.Session config, String ip, Instant now) {
        return new ActiveSession(UUID.randomUUID().toString(), newToken(), ip, now,
                now.plusSeconds(config.lifetimeMinutes() * 60L));
    }

    private String newToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private List<ActiveSession> mutableSessions(UUID uuid) {
        List<ActiveSession> existing = active.get(uuid);
        return existing == null ? new ArrayList<>() : new ArrayList<>(existing);
    }

    private static void pruneExpired(List<ActiveSession> sessions, Instant now) {
        sessions.removeIf(session -> !session.expiresAt().isAfter(now));
    }

    private static void trimAndSort(List<ActiveSession> sessions) {
        sessions.sort(Comparator.comparing(ActiveSession::createdAt).reversed());
        while (sessions.size() > MAX_SESSIONS_PER_UUID) {
            sessions.remove(sessions.size() - 1);
        }
    }

    public static String tokenHash(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("当前 Java 运行环境不支持 SHA-256", e);
        }
    }

    private static boolean constantTimeEquals(String first, String second) {
        if (first == null || second == null) {
            return false;
        }
        return MessageDigest.isEqual(first.getBytes(StandardCharsets.UTF_8),
                second.getBytes(StandardCharsets.UTF_8));
    }
}
