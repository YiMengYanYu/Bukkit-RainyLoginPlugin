package com.rainy.login.captcha;

public enum CaptchaResult {
    OK,
    MISSING,
    INVALID,
    EXPIRED,
    EXHAUSTED,
    COOLDOWN
}
