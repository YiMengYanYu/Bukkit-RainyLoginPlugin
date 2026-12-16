package com.rainy.login.security;

import com.rainy.login.config.AppConfig;
import com.rainy.login.support.MutableClock;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoginFailureGuardTest {

    private static final AppConfig.Failure SETTINGS = new AppConfig.Failure(2, 1_000, 2, 5, 10);

    @Test
    void enforcesAttemptCooldownAndLocksAfterMaxFailures() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        LoginFailureGuard guard = new LoginFailureGuard(clock);
        UUID uuid = UUID.randomUUID();

        assertTrue(guard.tryAcquire(uuid, SETTINGS).allowed());
        LoginFailureGuard.Decision cooldown = guard.tryAcquire(uuid, SETTINGS);
        assertEquals(LoginFailureGuard.Status.COOLDOWN, cooldown.status());
        assertTrue(cooldown.remainingMillis() > 0);

        clock.advance(Duration.ofSeconds(1));
        LoginFailureGuard.Failure first = guard.recordFailure(uuid, SETTINGS);
        assertFalse(first.locked());
        assertEquals(1, first.failures());

        clock.advance(Duration.ofSeconds(2));
        assertTrue(guard.tryAcquire(uuid, SETTINGS).allowed());
        LoginFailureGuard.Failure second = guard.recordFailure(uuid, SETTINGS);
        assertTrue(second.locked());
        assertEquals(2, second.failures());

        clock.advance(Duration.ofSeconds(1));
        LoginFailureGuard.Decision locked = guard.tryAcquire(uuid, SETTINGS);
        assertEquals(LoginFailureGuard.Status.LOCKED, locked.status());
        assertTrue(locked.remainingMillis() > 0);
        assertEquals(2, guard.failures(uuid));
    }

    @Test
    void lockoutAndFailureCountExpireAutomatically() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        LoginFailureGuard guard = new LoginFailureGuard(clock);
        UUID uuid = UUID.randomUUID();

        guard.tryAcquire(uuid, SETTINGS);
        guard.recordFailure(uuid, SETTINGS);
        clock.advance(Duration.ofSeconds(2));
        guard.tryAcquire(uuid, SETTINGS);
        guard.recordFailure(uuid, SETTINGS);
        assertTrue(guard.inspect(uuid, SETTINGS).status() == LoginFailureGuard.Status.LOCKED);

        clock.advance(Duration.ofSeconds(5));
        LoginFailureGuard.Decision recovered = guard.tryAcquire(uuid, SETTINGS);
        assertTrue(recovered.allowed());
        assertEquals(0, recovered.failures());
        assertEquals(0, guard.failures(uuid));

        clock.advance(Duration.ofSeconds(2));
        guard.tryAcquire(uuid, SETTINGS);
        guard.recordFailure(uuid, SETTINGS);
        clock.advance(Duration.ofSeconds(11));
        assertEquals(0, guard.inspect(uuid, SETTINGS).failures(),
                "超过失败计数恢复时间后，下一次观察应看到失败计数归零");
    }

    @Test
    void successResetsFailuresAndCleanupRemovesIdleEntries() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        LoginFailureGuard guard = new LoginFailureGuard(clock);
        UUID uuid = UUID.randomUUID();
        guard.tryAcquire(uuid, SETTINGS);
        guard.recordFailure(uuid, SETTINGS);
        assertEquals(1, guard.failures(uuid));
        guard.recordSuccess(uuid);
        assertEquals(0, guard.failures(uuid));

        UUID idle = UUID.randomUUID();
        guard.tryAcquire(idle, SETTINGS);
        clock.advance(Duration.ofSeconds(2));
        guard.recordFailure(idle, SETTINGS);
        clock.advance(Duration.ofSeconds(11));
        guard.cleanupExpired(SETTINGS);
        assertEquals(0, guard.failures(idle));
        assertTrue(guard.inspect(idle, SETTINGS).allowed());
    }
}
