package com.rainy.login.captcha;

import org.bukkit.map.MapCanvas;
import org.bukkit.map.MapCursorCollection;
import org.bukkit.map.MapPalette;

import java.awt.Color;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

/**
 * 纯字节码点阵绘制的验证码地图：
 * - 不依赖 AWT 字体/系统字体，服务端无头环境结果稳定；
 * - 每个像素只调用一次 MapCanvas#setPixel，单次渲染约 1.6 万次简单写入；
 * - 点阵只包含去歧义字符 A-Z（去 I/L/O）与 2-9，避免 0/O、1/I 看错。
 */
@SuppressWarnings("deprecation")
final class CaptchaMapPainter {

    private static final int SIZE = 128;
    private static final byte[] BACKGROUND = {
            color(24, 38, 54), color(31, 48, 66), color(38, 57, 77), color(45, 66, 88)
    };
    private static final byte[] NOISE = {
            color(70, 92, 112), color(92, 116, 136), color(120, 145, 160), color(54, 78, 98)
    };
    private static final byte[] TEXT = {
            color(255, 255, 255), color(255, 232, 96), color(140, 235, 255),
            color(255, 170, 80), color(170, 255, 150), color(255, 150, 190)
    };
    private static final byte BORDER = color(255, 232, 96);
    private static final byte SHADOW = color(8, 12, 18);
    private static final Map<Character, String[]> GLYPHS = createGlyphs();

    private CaptchaMapPainter() {
    }

    static void paintIdle(MapCanvas canvas) {
        clearCursors(canvas);
        fillBackground(canvas);
        drawBorder(canvas);
    }

    static void paint(MapCanvas canvas, String code, long seed) {
        clearCursors(canvas);
        fillBackground(canvas);
        Random random = new Random(seed);

        // 斜线干扰：只画在文字下方，保证验证码仍然清晰可读
        for (int line = 0; line < 5; line++) {
            int startY = random.nextInt(SIZE);
            int slope = random.nextInt(3) - 1;
            byte noise = NOISE[random.nextInt(NOISE.length)];
            for (int x = 0; x < SIZE; x++) {
                int y = startY + (x * slope) / 14;
                if (y >= 0 && y < SIZE) {
                    canvas.setPixel(x, y, noise);
                }
            }
        }
        for (int i = 0; i < 280; i++) {
            canvas.setPixel(random.nextInt(SIZE), random.nextInt(SIZE),
                    NOISE[random.nextInt(NOISE.length)]);
        }
        drawBorder(canvas);
        drawCode(canvas, code, random);
    }

    private static void fillBackground(MapCanvas canvas) {
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                canvas.setPixel(x, y, BACKGROUND[((x / 12) + (y / 12)) & 3]);
            }
        }
    }

    private static void drawBorder(MapCanvas canvas) {
        for (int i = 0; i < SIZE; i++) {
            for (int width = 0; width < 2; width++) {
                canvas.setPixel(i, width, BORDER);
                canvas.setPixel(i, SIZE - 1 - width, BORDER);
                canvas.setPixel(width, i, BORDER);
                canvas.setPixel(SIZE - 1 - width, i, BORDER);
            }
        }
    }

    private static void drawCode(MapCanvas canvas, String code, Random random) {
        String normalized = code == null ? "" : code.toUpperCase(java.util.Locale.ROOT);
        int length = normalized.length();
        int scale = length <= 5 ? 4 : 3;
        int gap = scale == 4 ? 4 : 3;
        int glyphWidth = 5 * scale;
        int glyphHeight = 7 * scale;
        int totalWidth = length * glyphWidth + Math.max(0, length - 1) * gap;
        int startX = Math.max(3, (SIZE - totalWidth) / 2);
        int baseY = (SIZE - glyphHeight) / 2;

        for (int i = 0; i < length; i++) {
            String[] glyph = GLYPHS.get(normalized.charAt(i));
            if (glyph == null) {
                continue;
            }
            int jitterX = random.nextInt(3) - 1;
            int jitterY = random.nextInt(7) - 3;
            int x = clamp(startX + i * (glyphWidth + gap) + jitterX, 3, SIZE - 3 - glyphWidth);
            int y = clamp(baseY + jitterY, 3, SIZE - 3 - glyphHeight);
            drawGlyph(canvas, glyph, x, y, scale, TEXT[random.nextInt(TEXT.length)]);
        }
    }

    private static void drawGlyph(MapCanvas canvas, String[] glyph, int x, int y,
                                  int scale, byte color) {
        // 先画偏移 1 像素的深色阴影，再画亮色笔画，保证在噪点背景上足够清晰
        for (int pass = 0; pass < 2; pass++) {
            byte pixel = pass == 0 ? SHADOW : color;
            int offset = pass == 0 ? 1 : 0;
            for (int row = 0; row < 7; row++) {
                String line = glyph[row];
                for (int col = 0; col < 5; col++) {
                    if (line.charAt(col) != '#') {
                        continue;
                    }
                    int px = x + col * scale + offset;
                    int py = y + row * scale + offset;
                    for (int dy = 0; dy < scale; dy++) {
                        for (int dx = 0; dx < scale; dx++) {
                            int xx = px + dx;
                            int yy = py + dy;
                            if (xx >= 0 && xx < SIZE && yy >= 0 && yy < SIZE) {
                                canvas.setPixel(xx, yy, pixel);
                            }
                        }
                    }
                }
            }
        }
    }

    private static void clearCursors(MapCanvas canvas) {
        MapCursorCollection cursors = canvas.getCursors();
        if (cursors != null) {
            while (cursors.size() > 0) {
                cursors.removeCursor(cursors.getCursor(0));
            }
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(Math.max(min, max), value));
    }

    private static byte color(int red, int green, int blue) {
        return MapPalette.matchColor(new Color(red, green, blue));
    }

    private static Map<Character, String[]> createGlyphs() {
        Map<Character, String[]> map = new HashMap<>();
        add(map, 'A', ".###.", "#...#", "#...#", "#####", "#...#", "#...#", "#...#");
        add(map, 'B', "####.", "#...#", "#...#", "####.", "#...#", "#...#", "####.");
        add(map, 'C', ".###.", "#...#", "#....", "#....", "#....", "#...#", ".###.");
        add(map, 'D', "####.", "#...#", "#...#", "#...#", "#...#", "#...#", "####.");
        add(map, 'E', "#####", "#....", "#....", "####.", "#....", "#....", "#####");
        add(map, 'F', "#####", "#....", "#....", "####.", "#....", "#....", "#....");
        add(map, 'G', ".###.", "#...#", "#....", "#.###", "#...#", "#...#", ".###.");
        add(map, 'H', "#...#", "#...#", "#...#", "#####", "#...#", "#...#", "#...#");
        add(map, 'J', "..###", "...#.", "...#.", "...#.", "...#.", "#..#.", ".##..");
        add(map, 'K', "#...#", "#..#.", "#.#..", "##...", "#.#..", "#..#.", "#...#");
        add(map, 'M', "#...#", "##.##", "#.#.#", "#.#.#", "#...#", "#...#", "#...#");
        add(map, 'N', "#...#", "##..#", "#.#.#", "#..##", "#...#", "#...#", "#...#");
        add(map, 'P', "####.", "#...#", "#...#", "####.", "#....", "#....", "#....");
        add(map, 'Q', ".###.", "#...#", "#...#", "#...#", "#.#.#", "#..#.", ".##.#");
        add(map, 'R', "####.", "#...#", "#...#", "####.", "#.#..", "#..#.", "#...#");
        add(map, 'S', ".####", "#....", "#....", ".###.", "....#", "....#", "####.");
        add(map, 'T', "#####", "..#..", "..#..", "..#..", "..#..", "..#..", "..#..");
        add(map, 'U', "#...#", "#...#", "#...#", "#...#", "#...#", "#...#", ".###.");
        add(map, 'V', "#...#", "#...#", "#...#", "#...#", "#...#", ".#.#.", "..#..");
        add(map, 'W', "#...#", "#...#", "#...#", "#.#.#", "#.#.#", "##.##", "#...#");
        add(map, 'X', "#...#", "#...#", ".#.#.", "..#..", ".#.#.", "#...#", "#...#");
        add(map, 'Y', "#...#", "#...#", ".#.#.", "..#..", "..#..", "..#..", "..#..");
        add(map, 'Z', "#####", "....#", "...#.", "..#..", ".#...", "#....", "#####");
        add(map, '2', ".###.", "#...#", "....#", "...#.", "..#..", ".#...", "#####");
        add(map, '3', "####.", "....#", "....#", ".###.", "....#", "....#", "####.");
        add(map, '4', "...#.", "..##.", ".#.#.", "#..#.", "#####", "...#.", "...#.");
        add(map, '5', "#####", "#....", "#....", "####.", "....#", "#...#", ".###.");
        add(map, '6', "..##.", ".#...", "#....", "#####", "#...#", "#...#", ".###.");
        add(map, '7', "#####", "....#", "...#.", "..#..", ".#...", ".#...", ".#...");
        add(map, '8', ".###.", "#...#", "#...#", ".###.", "#...#", "#...#", ".###.");
        add(map, '9', ".###.", "#...#", "#...#", ".####", "....#", "...#.", ".##..");
        return Map.copyOf(map);
    }

    private static void add(Map<Character, String[]> map, char character, String... rows) {
        if (rows.length != 7) {
            throw new IllegalStateException("点阵必须为 7 行：" + character);
        }
        map.put(character, rows);
    }
}
