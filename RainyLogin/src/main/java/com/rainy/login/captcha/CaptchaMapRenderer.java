package com.rainy.login.captcha;

import org.bukkit.entity.Player;
import org.bukkit.map.MapCanvas;
import org.bukkit.map.MapRenderer;
import org.bukkit.map.MapView;

/**
 * 所有玩家共享一个内部地图视图，但渲染时按查看者 UUID 取各自的验证码，
 * 不向任何玩家背包写入物品，也不会把 A 玩家的验证码画给 B 玩家。
 */
final class CaptchaMapRenderer extends MapRenderer {

    private final CaptchaService captchaService;

    CaptchaMapRenderer(CaptchaService captchaService) {
        this.captchaService = captchaService;
    }

    @Override
    public void render(MapView map, MapCanvas canvas, Player player) {
        CaptchaManager.Challenge challenge = captchaService.challengeForRender(player.getUniqueId());
        if (challenge == null) {
            CaptchaMapPainter.paintIdle(canvas);
        } else {
            CaptchaMapPainter.paint(canvas, challenge.code(), challenge.seed());
        }
    }
}
