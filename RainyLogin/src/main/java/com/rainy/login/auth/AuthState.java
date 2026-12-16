package com.rainy.login.auth;

/**
 * 玩家认证状态。仅 AUTHENTICATED 视为已登录，其余状态一律按未登录保护处理（fail-closed）。
 */
public enum AuthState {
    UNREGISTERED,
    UNAUTHENTICATED,
    AUTHENTICATING,
    AUTHENTICATED,
    RESTRICTED
}
