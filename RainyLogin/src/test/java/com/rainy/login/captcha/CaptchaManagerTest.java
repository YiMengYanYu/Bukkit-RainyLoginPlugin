package com.rainy.login.captcha;

import com.rainy.login.config.AppConfig;
import com.rainy.login.support.MutableClock;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CaptchaManagerTest {

    private static final AppConfig.Captcha CONFIG = new AppConfig.Captcha(true, 5, 60, 3, 600);

    @Test
    void generatesReadableLengthCodesAndVerifiesCaseInsensitively() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        CaptchaManager manager = new CaptchaManager(clock, () -> CONFIG);
        UUID uuid = UUID.randomUUID();

        CaptchaManager.Challenge challenge = manager.issue(uuid);
        assertEquals(5, challenge.code().length());
        for (char c : challenge.code().toCharArray()) {
            assertTrue(CaptchaManager.ALPHABET.indexOf(c) >= 0, "验证码字符必须来自去歧义字符集");
        }
        assertEquals(3, challenge.attemptsRemaining());
        assertTrue(manager.isLocked(uuid));
        assertEquals(challenge.code(), manager.currentCode(uuid));

        CaptchaVerification ok = manager.verifyAndConsume(uuid, "  " + challenge.code().toLowerCase() + " ");
        assertTrue(ok.ok());
        assertFalse(manager.isLocked(uuid));
        assertNull(manager.currentCode(uuid));
        assertEquals(CaptchaResult.MISSING, manager.verifyAndConsume(uuid, challenge.code()).result(),
                "正确验证码只能消费一次");
    }

    @Test
    void wrongAttemptsAreCappedAndExhaustionRefreshesChallenge() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        CaptchaManager manager = new CaptchaManager(clock, () -> CONFIG);
        UUID uuid = UUID.randomUUID();
        String code = manager.issue(uuid).code();
        String wrong = wrongCode(code);

        clock.advance(Duration.ofMillis(600));
        CaptchaVerification first = manager.verifyAndConsume(uuid, wrong);
        assertEquals(CaptchaResult.INVALID, first.result());
        assertEquals(2, first.attemptsRemaining());
        assertEquals(code, manager.currentCode(uuid), "输错但仍有次数时不应刷新验证码");

        clock.advance(Duration.ofMillis(600));
        assertEquals(CaptchaResult.INVALID, manager.verifyAndConsume(uuid, wrong).result());
        clock.advance(Duration.ofMillis(600));
        CaptchaVerification exhausted = manager.verifyAndConsume(uuid, wrong);
        assertEquals(CaptchaResult.EXHAUSTED, exhausted.result());
        assertNull(manager.currentCode(uuid));

        assertTrue(manager.ensure(uuid), "次数耗尽后应生成新的验证码");
        assertNotNull(manager.currentCode(uuid));
        clock.advance(Duration.ofMillis(600));
        CaptchaVerification afterRefresh = manager.verifyAndConsume(uuid,
                manager.currentCode(uuid).toLowerCase());
        assertTrue(afterRefresh.ok());
    }

    @Test
    void cooldownBlocksRapidSubmissionsWithoutConsumingAttempts() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        CaptchaManager manager = new CaptchaManager(clock, () -> CONFIG);
        UUID uuid = UUID.randomUUID();
        String code = manager.issue(uuid).code();

        CaptchaVerification first = manager.verifyAndConsume(uuid, wrongCode(code));
        assertEquals(CaptchaResult.INVALID, first.result());
        assertEquals(2, first.attemptsRemaining());

        CaptchaVerification rapid = manager.verifyAndConsume(uuid, code);
        assertEquals(CaptchaResult.COOLDOWN, rapid.result());
        assertTrue(rapid.cooldownRemainingMillis() > 0);
        assertEquals(2, rapid.attemptsRemaining(), "冷却期内的提交不得消耗错误次数");
        assertEquals(code, manager.currentCode(uuid));

        clock.advance(Duration.ofMillis(600));
        assertTrue(manager.verifyAndConsume(uuid, code).ok());
    }

    @Test
    void expiredChallengeFailsSafelyAndCanBeReissued() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        CaptchaManager manager = new CaptchaManager(clock, () -> CONFIG);
        UUID uuid = UUID.randomUUID();
        String code = manager.issue(uuid).code();

        clock.advance(Duration.ofSeconds(61));
        assertFalse(manager.isLocked(uuid));
        assertNull(manager.currentCode(uuid));
        assertEquals(CaptchaResult.EXPIRED, manager.verifyAndConsume(uuid, code).result());
        assertTrue(manager.ensure(uuid));
        assertNotNull(manager.currentCode(uuid));
    }

    @Test
    void resetClearsCooldownAndRemovalIsSafeForUnknownPlayers() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        CaptchaManager manager = new CaptchaManager(clock, () -> new AppConfig.Captcha(true, 7, 60, 2, 600));
        UUID uuid = UUID.randomUUID();
        String code = manager.issue(uuid).code();
        assertEquals(7, code.length());
        assertEquals(CaptchaResult.INVALID, manager.verifyAndConsume(uuid, wrongCode(code)).result());
        assertNotNull(manager.currentCode(uuid));

        manager.remove(uuid);
        String refreshed = manager.issue(uuid).code();
        clock.advance(Duration.ofMillis(100));
        CaptchaVerification verification = manager.verifyAndConsume(uuid, refreshed);
        assertTrue(verification.ok(), "重新开始挑战后不应继承旧冷却");

        assertNull(manager.remove(UUID.randomUUID()));
    }

    private static String wrongCode(String code) {
        return code.equals("ZZZZZZZ") ? "YYYYYYY" : "ZZZZZZZ";
    }
}
