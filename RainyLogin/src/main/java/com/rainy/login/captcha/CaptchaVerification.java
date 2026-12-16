package com.rainy.login.captcha;

/**
 * 验证码校验结果；不包含正确验证码，避免调用方误将答案写进日志或消息。
 */
public record CaptchaVerification(
        CaptchaResult result,
        int attemptsRemaining,
        long cooldownRemainingMillis
) {

    public boolean ok() {
        return result == CaptchaResult.OK;
    }
}
