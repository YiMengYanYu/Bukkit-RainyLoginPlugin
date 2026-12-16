package com.rainy.login.storage;

import com.rainy.login.model.WhitelistEntry;

import java.util.List;

public interface WhitelistRepository {

    List<WhitelistEntry> findAll();

    void upsert(WhitelistEntry entry);

    /**
     * @return 实际写入/更新的条目数
     */
    int importAll(List<WhitelistEntry> entries);

    boolean delete(String nameKey);
}
