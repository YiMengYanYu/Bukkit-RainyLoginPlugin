package com.rainy.login.captcha;

import com.rainy.login.config.AppConfig;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * 纯内存的验证码状态机：生成、过期、错误次数、刷新与提交冷却。
 * 验证码与注册密码相互独立，不写入日志、数据库或聊天记录。
 */
final class CaptchaManager {

    static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";

    private final SecureRandom random = new SecureRandom();
    private final Clock clock;
    private final Supplier<AppConfig.Captcha> settings;
    private final ConcurrentHashMap<UUID, Challenge> challenges = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Long> lastAttemptAt = new ConcurrentHashMap<>();

    CaptchaManager(Clock clock, Supplier<AppConfig.Captcha> settings) {
        this.clock = clock;
        this.settings = settings;
    }

    static final class Challenge {
        private final String code;
        private final long seed;
        private final long expiresAtMillis;
        private volatile int attemptsRemaining;
        private final AtomicBoolean refreshQueued = new AtomicBoolean(false);

        private Challenge(String code, long seed, long expiresAtMillis, int attemptsRemaining) {
            this.code = code;
            this.seed = seed;
            this.expiresAtMillis = expiresAtMillis;
            this.attemptsRemaining = attemptsRemaining;
        }

        String code() {
            return code;
        }

        long seed() {
            return seed;
        }

        long expiresAtMillis() {
            return expiresAtMillis;
        }

        int attemptsRemaining() {
            return attemptsRemaining;
        }

        AtomicBoolean refreshQueued() {
            return refreshQueued;
        }
    }

    Challenge issue(UUID uuid) {
        AppConfig.Captcha config = settings.get();
        int length = Math.max(4, Math.min(7, config.length()));
        StringBuilder code = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            code.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        Challenge challenge = new Challenge(code.toString(), random.nextLong(),
                clock.millis() + config.expireSeconds() * 1000L,
                Math.max(1, config.maxAttempts()));
        challenges.put(uuid, challenge);
        return challenge;
    }

    /**
     * 没有有效挑战时生成一个。
     *
     * @return true 表示本次新生成了验证码
     */
    boolean ensure(UUID uuid) {
        Challenge existing = challenges.get(uuid);
        if (existing != null && !isExpired(existing)) {
            return false;
        }
        issue(uuid);
        return true;
    }

    CaptchaVerification verifyAndConsume(UUID uuid, String input) {
        Challenge challenge = challenges.get(uuid);
        if (challenge == null) {
            return new CaptchaVerification(CaptchaResult.MISSING, 0, 0);
        }
        long now = clock.millis();
        if (challenge.expiresAtMillis() <= now) {
            challenges.remove(uuid, challenge);
            return new CaptchaVerification(CaptchaResult.EXPIRED, 0, 0);
        }

        long cooldown = Math.max(0, settings.get().cooldownMillis());
        Long last = lastAttemptAt.get(uuid);
        if (last != null && cooldown > 0) {
            long remaining = last + cooldown - now;
            if (remaining > 0) {
                return new CaptchaVerification(CaptchaResult.COOLDOWN, challenge.attemptsRemaining(), remaining);
            }
        }
        lastAttemptAt.put(uuid, now);

        String normalized = normalize(input);
        if (constantTimeEquals(challenge.code(), normalized)) {
            challenges.remove(uuid, challenge);
            lastAttemptAt.remove(uuid);
            return new CaptchaVerification(CaptchaResult.OK, 0, 0);
        }

        int remaining;
        synchronized (challenge) {
            if (challenges.get(uuid) != challenge) {
                return new CaptchaVerification(CaptchaResult.MISSING, 0, 0);
            }
            challenge.attemptsRemaining--;
            remaining = challenge.attemptsRemaining;
            if (remaining <= 0) {
                challenges.remove(uuid, challenge);
                return new CaptchaVerification(CaptchaResult.EXHAUSTED, 0, 0);
            }
        }
        return new CaptchaVerification(CaptchaResult.INVALID, remaining, 0);
    }

    boolean isLocked(UUID uuid) {
        Challenge challenge = challenges.get(uuid);
        return challenge != null && !isExpired(challenge) && challenge.attemptsRemaining() > 0;
    }

    Challenge current(UUID uuid) {
        Challenge challenge = challenges.get(uuid);
        if (challenge == null || isExpired(challenge)) {
            return null;
        }
        return challenge;
    }

    String currentCode(UUID uuid) {
        Challenge challenge = current(uuid);
        return challenge == null ? null : challenge.code();
    }

    Challenge remove(UUID uuid) {
        lastAttemptAt.remove(uuid);
        return challenges.remove(uuid);
    }

    void clear() {
        challenges.clear();
        lastAttemptAt.clear();
    }

    private boolean isExpired(Challenge challenge) {
        return challenge.expiresAtMillis() <= clock.millis();
    }

    private static String normalize(String input) {
        return input == null ? "" : input.trim().toUpperCase(Locale.ROOT);
    }

    private static boolean constantTimeEquals(String expected, String actual) {
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8));
    }
}
