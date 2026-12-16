package com.rainy.login.auth;

import com.rainy.login.model.PlayerLocation;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 在线玩家认证状态管理，全部以 UUID 为键，并在退出/关闭时清理。
 */
public final class AuthStateService {

    private final ConcurrentHashMap<UUID, PlayerSession> sessions = new ConcurrentHashMap<>();
    private final AtomicLong generationSequence = new AtomicLong();

    public PlayerSession beginJoin(UUID uuid, String ip) {
        PlayerSession session = new PlayerSession(uuid, generationSequence.incrementAndGet(), ip,
                Instant.now(), AuthState.AUTHENTICATING);
        sessions.put(uuid, session);
        return session;
    }

    public Optional<PlayerSession> current(UUID uuid) {
        return Optional.ofNullable(sessions.get(uuid));
    }

    public boolean isCurrent(UUID uuid, long generation) {
        PlayerSession session = sessions.get(uuid);
        return session != null && session.generation() == generation;
    }

    public AuthState state(UUID uuid) {
        PlayerSession session = sessions.get(uuid);
        return session == null ? null : session.state();
    }

    public boolean isAuthenticated(UUID uuid) {
        PlayerSession session = sessions.get(uuid);
        return session != null && session.state() == AuthState.AUTHENTICATED;
    }

    public boolean setState(UUID uuid, long generation, AuthState state) {
        PlayerSession session = sessions.get(uuid);
        if (session == null || session.generation() != generation) {
            return false;
        }
        session.stateReference().set(state);
        return true;
    }

    public boolean setState(UUID uuid, long generation, AuthState expected, AuthState next) {
        PlayerSession session = sessions.get(uuid);
        if (session == null || session.generation() != generation) {
            return false;
        }
        return session.stateReference().compareAndSet(expected, next);
    }

    /**
     * 开始一次互斥的异步认证操作（登录/注册/改密）。
     *
     * @return 操作令牌；-1 表示当前状态不允许或已有操作进行中
     */
    public int beginOperation(UUID uuid, long generation, AuthState... allowedStates) {
        PlayerSession session = sessions.get(uuid);
        if (session == null || session.generation() != generation) {
            return -1;
        }
        AuthState current = session.state();
        boolean allowed = false;
        for (AuthState state : allowedStates) {
            if (current == state) {
                allowed = true;
                break;
            }
        }
        if (!allowed || !session.operationBusy().compareAndSet(false, true)) {
            return -1;
        }
        return session.operationSerial().get();
    }

    public boolean isOperationValid(UUID uuid, long generation, int token) {
        PlayerSession session = sessions.get(uuid);
        return session != null && session.generation() == generation
                && session.operationSerial().get() == token;
    }

    /**
     * 仅释放仍有效的操作占位；已被管理员操作取消的旧操作不会误释放新操作。
     */
    public boolean finishOperation(UUID uuid, long generation, int token) {
        PlayerSession session = sessions.get(uuid);
        if (session == null || session.generation() != generation
                || session.operationSerial().get() != token) {
            return false;
        }
        session.operationBusy().set(false);
        return true;
    }

    public void cancelOperations(UUID uuid, long generation) {
        PlayerSession session = sessions.get(uuid);
        if (session != null && session.generation() == generation) {
            session.operationSerial().incrementAndGet();
            session.operationBusy().set(false);
        }
    }

    public PlayerSession remove(UUID uuid, long generation) {
        PlayerSession session = sessions.get(uuid);
        if (session == null || session.generation() != generation) {
            return null;
        }
        sessions.remove(uuid, session);
        return session;
    }

    public PlayerSession remove(UUID uuid) {
        return sessions.remove(uuid);
    }

    public List<PlayerSession> snapshot() {
        return new ArrayList<>(sessions.values());
    }

    public void clear() {
        sessions.clear();
    }

    public static PlayerLocation intendedLocationOf(PlayerSession session) {
        return session == null ? null : session.intendedLocation();
    }
}
