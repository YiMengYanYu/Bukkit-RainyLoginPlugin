package com.rainy.login.security;

import com.rainy.login.config.AppConfig;

import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 按 UUID 记录登录尝试频率、连续失败次数与临时锁定，状态随时间自动恢复。
 */
public final class LoginFailureGuard {

    public enum Status {
        ALLOWED,
        COOLDOWN,
        LOCKED
    }

    public record Decision(Status status, long remainingMillis, int failures) {
        public boolean allowed() {
            return status == Status.ALLOWED;
        }
    }

    public record Failure(int failures, int maxFailures, boolean locked, long remainingMillis) {
    }

    private final Clock clock;
    private final ConcurrentHashMap<UUID, Attempts> attempts = new ConcurrentHashMap<>();

    public LoginFailureGuard(Clock clock) {
        this.clock = clock;
    }

    /**
     * 检查是否允许发起一次验证；允许时会记录本次尝试时间，用于限制提交频率。
     */
    public Decision tryAcquire(UUID uuid, AppConfig.Failure settings) {
        long now = clock.millis();
        Attempts state = attempts.computeIfAbsent(uuid, ignored -> new Attempts());
        synchronized (state) {
            expireIfNeeded(state, now, settings);
            if (state.lockedUntil > now) {
                return new Decision(Status.LOCKED, state.lockedUntil - now, state.failures);
            }
            long cooldownUntil = Math.max(state.lastAttemptAt + settings.attemptCooldownMillis(),
                    state.failureCooldownUntil);
            if (cooldownUntil > now) {
                return new Decision(Status.COOLDOWN, cooldownUntil - now, state.failures);
            }
            state.lastAttemptAt = now;
            return new Decision(Status.ALLOWED, 0, state.failures);
        }
    }

    /**
     * 只观察当前状态，不消耗尝试次数、也不更新时间戳。
     */
    public Decision inspect(UUID uuid, AppConfig.Failure settings) {
        long now = clock.millis();
        Attempts state = attempts.get(uuid);
        if (state == null) {
            return new Decision(Status.ALLOWED, 0, 0);
        }
        synchronized (state) {
            expireIfNeeded(state, now, settings);
            if (state.lockedUntil > now) {
                return new Decision(Status.LOCKED, state.lockedUntil - now, state.failures);
            }
            long cooldownUntil = Math.max(state.lastAttemptAt + settings.attemptCooldownMillis(),
                    state.failureCooldownUntil);
            if (cooldownUntil > now) {
                return new Decision(Status.COOLDOWN, cooldownUntil - now, state.failures);
            }
            return new Decision(Status.ALLOWED, 0, state.failures);
        }
    }

    public Failure recordFailure(UUID uuid, AppConfig.Failure settings) {
        long now = clock.millis();
        Attempts state = attempts.computeIfAbsent(uuid, ignored -> new Attempts());
        synchronized (state) {
            if (state.lockedUntil > 0 && state.lockedUntil <= now) {
                state.failures = 0;
                state.lockedUntil = 0;
            }
            if (state.lastFailureAt > 0 && now - state.lastFailureAt > settings.failureExpirySeconds() * 1000L) {
                state.failures = 0;
            }
            state.failures++;
            state.lastFailureAt = now;
            state.failureCooldownUntil = now + settings.failureCooldownSeconds() * 1000L;
            if (state.failures >= settings.maxFailures()) {
                state.lockedUntil = now + settings.lockoutSeconds() * 1000L;
                return new Failure(state.failures, settings.maxFailures(), true,
                        state.lockedUntil - now);
            }
            return new Failure(state.failures, settings.maxFailures(), false,
                    Math.max(0, state.failureCooldownUntil - now));
        }
    }

    public void recordSuccess(UUID uuid) {
        attempts.remove(uuid);
    }

    public void reset(UUID uuid) {
        attempts.remove(uuid);
    }

    public int failures(UUID uuid) {
        Attempts state = attempts.get(uuid);
        if (state == null) {
            return 0;
        }
        synchronized (state) {
            return state.failures;
        }
    }

    /**
     * 清理长时间未再失败且未处于锁定状态的记录，防止缓存无限增长。
     */
    public void cleanupExpired(AppConfig.Failure settings) {
        long now = clock.millis();
        attempts.forEach((uuid, state) -> {
            boolean remove;
            synchronized (state) {
                expireIfNeeded(state, now, settings);
                remove = state.failures == 0 && state.lockedUntil == 0;
            }
            if (remove) {
                attempts.remove(uuid, state);
            }
        });
    }

    private static void expireIfNeeded(Attempts state, long now, AppConfig.Failure settings) {
        if (state.lockedUntil > 0 && state.lockedUntil <= now) {
            state.lockedUntil = 0;
            state.failures = 0;
            state.lastFailureAt = 0;
            state.failureCooldownUntil = 0;
            return;
        }
        if (state.lockedUntil == 0 && state.lastFailureAt > 0
                && now - state.lastFailureAt > settings.failureExpirySeconds() * 1000L) {
            state.failures = 0;
            state.lastAttemptAt = 0;
            state.failureCooldownUntil = 0;
        }
    }

    private static final class Attempts {
        private long lastAttemptAt;
        private long lastFailureAt;
        private long failureCooldownUntil;
        private long lockedUntil;
        private int failures;
    }
}
