package com.rainy.login.storage;

import com.rainy.login.model.PlayerAccount;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 在线玩家账号缓存。退出时由退出流程移除，避免长期运行无限增长。
 */
public final class AccountCache {

    private final ConcurrentHashMap<UUID, PlayerAccount> cache = new ConcurrentHashMap<>();

    public Optional<PlayerAccount> get(UUID uuid) {
        return Optional.ofNullable(cache.get(uuid));
    }

    public void put(UUID uuid, PlayerAccount account) {
        cache.put(uuid, account);
    }

    public PlayerAccount remove(UUID uuid) {
        return cache.remove(uuid);
    }

    public boolean remove(UUID uuid, PlayerAccount expected) {
        return cache.remove(uuid, expected);
    }

    public int size() {
        return cache.size();
    }

    public void clear() {
        cache.clear();
    }
}
