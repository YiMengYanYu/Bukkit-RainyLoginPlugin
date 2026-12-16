package com.rainy.login.service;

import com.rainy.login.model.WhitelistEntry;
import com.rainy.login.storage.WhitelistRepository;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 账号白名单服务。写操作在异步线程调用，登录门禁只读并发缓存。
 */
public final class WhitelistService {

    private final WhitelistRepository repository;
    private final Clock clock;
    private final ConcurrentHashMap<String, WhitelistEntry> cache = new ConcurrentHashMap<>();

    public WhitelistService(WhitelistRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    public void loadInitial() {
        List<WhitelistEntry> entries = repository.findAll();
        cache.clear();
        for (WhitelistEntry entry : entries) {
            cache.put(entry.nameKey(), entry);
        }
    }

    public boolean isWhitelisted(String playerName) {
        return cache.containsKey(WhitelistEntry.keyOf(playerName));
    }

    public WhitelistEntry add(String playerName, String addedBy) {
        String cleaned = cleanName(playerName);
        WhitelistEntry entry = new WhitelistEntry(WhitelistEntry.keyOf(cleaned), cleaned,
                addedBy == null || addedBy.isBlank() ? "未知" : addedBy, clock.instant());
        repository.upsert(entry);
        cache.put(entry.nameKey(), entry);
        return entry;
    }

    public boolean remove(String playerName) {
        String key = WhitelistEntry.keyOf(playerName);
        if (key.isEmpty()) {
            return false;
        }
        boolean existed = cache.containsKey(key);
        boolean deleted = repository.delete(key);
        cache.remove(key);
        return existed || deleted;
    }

    public List<WhitelistEntry> list() {
        List<WhitelistEntry> result = new ArrayList<>(cache.values());
        result.sort(Comparator.comparing(WhitelistEntry::nameKey));
        return result;
    }

    public int size() {
        return cache.size();
    }

    private static String cleanName(String playerName) {
        if (playerName == null || playerName.trim().isEmpty()) {
            throw new IllegalArgumentException("玩家名称不能为空");
        }
        String cleaned = playerName.trim();
        if (cleaned.length() > 64) {
            throw new IllegalArgumentException("玩家名称过长");
        }
        return cleaned;
    }
}
