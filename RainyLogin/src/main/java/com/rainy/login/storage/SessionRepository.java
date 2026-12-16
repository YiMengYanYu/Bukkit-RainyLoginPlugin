package com.rainy.login.storage;

import com.rainy.login.model.StoredSession;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SessionRepository {

    Optional<StoredSession> findById(String sessionId);

    List<StoredSession> findByUuid(UUID uuid);

    /**
     * 事务内替换某 UUID 的全部会话镜像，保证数据库与内存快照一致。
     */
    void replaceForUuid(UUID uuid, List<StoredSession> sessions);

    int deleteExpired(Instant now);

    long count();
}
