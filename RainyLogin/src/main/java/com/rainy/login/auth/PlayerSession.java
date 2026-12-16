package com.rainy.login.auth;

import com.rainy.login.model.PlayerLocation;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 一次在线连接的认证快照。generation 用于隔离退出重连后的旧异步回调。
 */
public final class PlayerSession {

    private final UUID uuid;
    private final long generation;
    private final String ip;
    private final Instant joinedAt;
    private final AtomicReference<AuthState> state;
    private final AtomicInteger operationSerial = new AtomicInteger(1);
    private final AtomicBoolean operationBusy = new AtomicBoolean(false);
    private volatile PlayerLocation intendedLocation;
    private volatile int timeoutTaskId = -1;
    private volatile int reminderTaskId = -1;

    PlayerSession(UUID uuid, long generation, String ip, Instant joinedAt, AuthState initialState) {
        this.uuid = uuid;
        this.generation = generation;
        this.ip = ip;
        this.joinedAt = joinedAt;
        this.state = new AtomicReference<>(initialState);
    }

    public UUID uuid() {
        return uuid;
    }

    public long generation() {
        return generation;
    }

    public String ip() {
        return ip;
    }

    public Instant joinedAt() {
        return joinedAt;
    }

    public AuthState state() {
        return state.get();
    }

    AtomicReference<AuthState> stateReference() {
        return state;
    }

    AtomicInteger operationSerial() {
        return operationSerial;
    }

    AtomicBoolean operationBusy() {
        return operationBusy;
    }

    public PlayerLocation intendedLocation() {
        return intendedLocation;
    }

    public void intendedLocation(PlayerLocation intendedLocation) {
        this.intendedLocation = intendedLocation;
    }

    public int timeoutTaskId() {
        return timeoutTaskId;
    }

    public void timeoutTaskId(int timeoutTaskId) {
        this.timeoutTaskId = timeoutTaskId;
    }

    public int reminderTaskId() {
        return reminderTaskId;
    }

    public void reminderTaskId(int reminderTaskId) {
        this.reminderTaskId = reminderTaskId;
    }
}
