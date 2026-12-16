package com.rainy.login.session;

import com.rainy.login.config.AppConfig;
import com.rainy.login.model.StoredSession;
import com.rainy.login.support.MemorySessionRepository;
import com.rainy.login.support.MutableClock;
import com.rainy.login.util.AsyncExecutor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionServiceTest {

    private final Logger logger = Logger.getLogger("RainyLoginSessionTest");
    private AsyncExecutor async;

    @AfterEach
    void tearDown() {
        if (async != null) {
            async.shutdownAndAwait(2_000);
        }
    }

    @Test
    void tokensAreRandomHashedAndRotatedOnRestore() {
        MemorySessionRepository repo = new MemorySessionRepository();
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        AtomicReference<AppConfig.Session> settings = new AtomicReference<>(
                new AppConfig.Session(true, 30, true, false, true, 10));
        async = new AsyncExecutor(1, "session-test", logger);
        SessionService service = new SessionService(repo, async, settings::get, logger, clock);
        UUID uuid = UUID.randomUUID();

        service.createBlocking(uuid, "10.0.0.1");
        List<SessionService.ActiveSession> created = service.snapshot(uuid);
        assertEquals(1, created.size());
        String firstToken = created.get(0).token();
        assertEquals(43, firstToken.length(), "32 字节随机数的 Base64URL 长度应为 43");
        StoredSession persisted = repo.findByUuid(uuid).get(0);
        assertEquals(SessionService.tokenHash(firstToken), persisted.tokenHash());
        assertNotEquals(firstToken, persisted.tokenHash());
        assertEquals(64, persisted.tokenHash().length());

        assertFalse(service.restoreBlocking(uuid, "10.0.0.2"),
                "绑定 IP 的会话在 IP 变化后必须重新验证密码");
        assertTrue(service.snapshot(uuid).isEmpty());
        assertTrue(repo.findByUuid(uuid).isEmpty());

        service.createBlocking(uuid, "10.0.0.1");
        String beforeRestore = service.snapshot(uuid).get(0).token();
        clock.advance(Duration.ofMinutes(10));
        assertTrue(service.restoreBlocking(uuid, "10.0.0.1"));
        SessionService.ActiveSession rotated = service.snapshot(uuid).get(0);
        assertNotEquals(beforeRestore, rotated.token(), "恢复会话应轮换令牌");
        assertEquals(clock.instant().plusSeconds(30 * 60), rotated.expiresAt(),
                "恢复会话应滑动延长有效期");
        assertEquals(SessionService.tokenHash(rotated.token()), repo.findByUuid(uuid).get(0).tokenHash());

        clock.advance(Duration.ofMinutes(30).plusSeconds(1));
        assertFalse(service.restoreBlocking(uuid, "10.0.0.1"), "过期会话必须失效");
        assertTrue(service.snapshot(uuid).isEmpty());
    }

    @Test
    void concurrentPolicyCapsSessionsAndRestartInvalidatesMemoryTokens() {
        MemorySessionRepository repo = new MemorySessionRepository();
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        AtomicReference<AppConfig.Session> settings = new AtomicReference<>(
                new AppConfig.Session(true, 30, false, true, true, 10));
        async = new AsyncExecutor(1, "session-test", logger);
        SessionService service = new SessionService(repo, async, settings::get, logger, clock);
        UUID uuid = UUID.randomUUID();

        service.createBlocking(uuid, "10.0.0.1");
        service.createBlocking(uuid, "10.0.0.2");
        List<SessionService.ActiveSession> sessions = service.snapshot(uuid);
        assertEquals(2, sessions.size());
        assertNotEquals(sessions.get(0).token(), sessions.get(1).token());
        assertEquals(2, repo.findByUuid(uuid).size());

        settings.set(new AppConfig.Session(true, 30, false, false, true, 10));
        service.createBlocking(uuid, "10.0.0.3");
        assertEquals(1, service.snapshot(uuid).size(), "禁止并发的配置下新登录应撤销旧会话");
        assertEquals(1, repo.findByUuid(uuid).size());

        service.revokeAllBlocking(uuid);
        assertTrue(service.snapshot(uuid).isEmpty());
        assertTrue(repo.findByUuid(uuid).isEmpty());

        service.createBlocking(uuid, "10.0.0.3");
        assertEquals(1, repo.findByUuid(uuid).size());
        // 模拟插件重启：内存令牌清空，数据库仅存摘要镜像，不得据此无条件自动登录
        service.clearMemory();
        SessionService restarted = new SessionService(repo, async, settings::get, logger, clock);
        assertFalse(restarted.restoreBlocking(uuid, "10.0.0.3"));
    }

    @Test
    void disabledSessionFeatureDoesNotCreateTokens() {
        MemorySessionRepository repo = new MemorySessionRepository();
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        AtomicReference<AppConfig.Session> settings = new AtomicReference<>(
                new AppConfig.Session(false, 30, true, false, true, 10));
        async = new AsyncExecutor(1, "session-test", logger);
        SessionService service = new SessionService(repo, async, settings::get, logger, clock);
        UUID uuid = UUID.randomUUID();
        service.createBlocking(uuid, "10.0.0.1");
        assertTrue(service.snapshot(uuid).isEmpty());
        assertFalse(service.restoreBlocking(uuid, "10.0.0.1"));
    }

}
