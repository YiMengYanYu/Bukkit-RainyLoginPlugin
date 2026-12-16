package com.rainy.login.model;

import java.time.Instant;
import java.util.UUID;

/**
 * 账号领域模型。仅保存认证与统计所需的最小数据，不保存明文密码。
 */
public record PlayerAccount(
        UUID uuid,
        String name,
        String passwordHash,
        Instant registeredAt,
        Instant lastLoginAt,
        String lastIp,
        int loginCount,
        boolean mustChangePassword,
        PlayerLocation lastLocation
) {

    public PlayerAccount withPassword(String newHash, boolean requireChange) {
        return new PlayerAccount(uuid, name, newHash, registeredAt, lastLoginAt, lastIp,
                loginCount, requireChange, lastLocation);
    }

    public PlayerAccount withLogin(String newName, Instant loginAt, String ip, int newLoginCount) {
        return new PlayerAccount(uuid, newName, passwordHash, registeredAt, loginAt, ip,
                newLoginCount, mustChangePassword, lastLocation);
    }

    public PlayerAccount withLocation(PlayerLocation location) {
        return new PlayerAccount(uuid, name, passwordHash, registeredAt, lastLoginAt, lastIp,
                loginCount, mustChangePassword, location);
    }
}
