package com.rainy.login.support;

import com.rainy.login.model.StoredSession;
import com.rainy.login.storage.SessionRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 会话服务单元测试用的内存镜像仓库。
 */
public final class MemorySessionRepository implements SessionRepository {

    private final Map<String, StoredSession> byId = new LinkedHashMap<>();

    @Override
    public synchronized Optional<StoredSession> findById(String sessionId) {
        return Optional.ofNullable(byId.get(sessionId));
    }

    @Override
    public synchronized List<StoredSession> findByUuid(UUID uuid) {
        List<StoredSession> result = new ArrayList<>();
        for (StoredSession session : byId.values()) {
            if (session.uuid().equals(uuid)) {
                result.add(session);
            }
        }
        result.sort(Comparator.comparing(StoredSession::createdAt).reversed());
        return result;
    }

    @Override
    public synchronized void replaceForUuid(UUID uuid, List<StoredSession> sessions) {
        byId.values().removeIf(session -> session.uuid().equals(uuid));
        for (StoredSession session : sessions) {
            byId.put(session.sessionId(), session);
        }
    }

    @Override
    public synchronized int deleteExpired(Instant now) {
        int before = byId.size();
        byId.values().removeIf(session -> !session.expiresAt().isAfter(now));
        return before - byId.size();
    }

    @Override
    public synchronized long count() {
        return byId.size();
    }
}
