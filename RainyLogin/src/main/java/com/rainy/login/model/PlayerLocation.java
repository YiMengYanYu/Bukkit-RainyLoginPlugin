package com.rainy.login.model;

/**
 * 与 Bukkit 解耦的玩家位置快照，用于保存退出位置并在登录成功后恢复。
 */
public record PlayerLocation(String world, double x, double y, double z, float yaw, float pitch) {
}
