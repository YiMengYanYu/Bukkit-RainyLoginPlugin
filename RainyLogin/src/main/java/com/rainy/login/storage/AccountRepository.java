package com.rainy.login.storage;

import com.rainy.login.model.PlayerAccount;
import com.rainy.login.model.PlayerLocation;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 账号数据访问接口。实现类只负责 SQL，不包含登录业务判断。
 */
public interface AccountRepository {

    Optional<PlayerAccount> findById(UUID uuid);

    Optional<PlayerAccount> findByName(String name);

    long count();

    void insert(PlayerAccount account);

    /**
     * 迁移用批量写入：UUID 已存在则跳过，返回实际新增数量。
     */
    int importIfAbsent(List<PlayerAccount> accounts);

    void updatePassword(UUID uuid, String passwordHash, boolean mustChangePassword);

    void updateLogin(UUID uuid, String name, Instant loginAt, String lastIp);

    /**
     * @return 账号存在并更新成功时返回 true
     */
    boolean updateLocation(UUID uuid, PlayerLocation location);

    void delete(UUID uuid);

    boolean existsOtherAccountWithIp(String ip, UUID excludedUuid);
}
