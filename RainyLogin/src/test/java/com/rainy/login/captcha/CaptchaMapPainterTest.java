package com.rainy.login.captcha;

import org.bukkit.map.MapCanvas;
import org.bukkit.map.MapCursorCollection;
import org.bukkit.map.MapPalette;
import org.bukkit.map.MapView;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.Image;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SuppressWarnings("deprecation")
class CaptchaMapPainterTest {

    @Test
    void paintsDeterministicNoisyImageAndDistinctCodesDiffer() {
        TestCanvas first = new TestCanvas();
        CaptchaMapPainter.paint(first, "ABC23", 42L);
        TestCanvas second = new TestCanvas();
        CaptchaMapPainter.paint(second, "ABC23", 42L);
        assertEquals(first.toString(), second.toString(), "同一挑战重复渲染结果必须一致");

        Set<Byte> colors = new HashSet<>();
        for (byte pixel : first.pixels) {
            colors.add(pixel);
        }
        assertTrue(colors.size() >= 6, "地图应包含背景、噪点、边框与文字颜色");

        TestCanvas other = new TestCanvas();
        CaptchaMapPainter.paint(other, "XYZ78", 42L);
        assertFalse(first.toString().equals(other.toString()), "不同验证码应绘制出不同图像");

        TestCanvas idle = new TestCanvas();
        CaptchaMapPainter.paintIdle(idle);
        assertFalse(first.toString().equals(idle.toString()));
        assertEquals(0, idle.cursors.size());
    }

    @Test
    void everyAlphabetCharacterHasBrightReadableGlyph() {
        for (char c : CaptchaManager.ALPHABET.toCharArray()) {
            TestCanvas canvas = new TestCanvas();
            CaptchaMapPainter.paint(canvas, String.valueOf(c), 7L);
            int brightInteriorPixels = 0;
            for (int y = 4; y < 124; y++) {
                for (int x = 4; x < 124; x++) {
                    Color color = MapPalette.getColor(canvas.pixels[y * 128 + x]);
                    int brightness = color.getRed() + color.getGreen() + color.getBlue();
                    if (brightness > 450) {
                        brightInteriorPixels++;
                    }
                }
            }
            assertTrue(brightInteriorPixels > 150,
                    "字符 " + c + " 必须有足够清晰的亮色笔画，实际亮像素：" + brightInteriorPixels);
        }
    }

    private static final class TestCanvas implements MapCanvas {
        private final byte[] pixels = new byte[128 * 128];
        private final MapCursorCollection cursors = new MapCursorCollection();

        @Override
        public MapView getMapView() {
            return null;
        }

        @Override
        public MapCursorCollection getCursors() {
            return cursors;
        }

        @Override
        public void setCursors(MapCursorCollection cursors) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void setPixelColor(int x, int y, Color color) {
            setPixel(x, y, MapPalette.matchColor(color));
        }

        @Override
        public Color getPixelColor(int x, int y) {
            return MapPalette.getColor(pixels[y * 128 + x]);
        }

        @Override
        public Color getBasePixelColor(int x, int y) {
            return getPixelColor(x, y);
        }

        @Override
        public void setPixel(int x, int y, byte color) {
            if (x >= 0 && x < 128 && y >= 0 && y < 128) {
                pixels[y * 128 + x] = color;
            }
        }

        @Override
        public byte getPixel(int x, int y) {
            return pixels[y * 128 + x];
        }

        @Override
        public byte getBasePixel(int x, int y) {
            return getPixel(x, y);
        }

        @Override
        public void drawImage(int x, int y, Image image) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void drawText(int x, int y, org.bukkit.map.MapFont font, String text) {
            throw new UnsupportedOperationException();
        }

        @Override
        public String toString() {
            return java.util.Arrays.toString(pixels);
        }
    }
}
