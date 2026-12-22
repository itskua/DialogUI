package dev.kowa.dialogui.menu.widget;

import dev.kowa.dialogui.api.DialogTheme;
import dev.kowa.dialogui.api.PlaceholderApiBridge;
import dev.kowa.dialogui.api.ThemePalette;
import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.menu.YamlMenu;
import dev.kowa.dialogui.pack.PackIO;
import dev.kowa.dialogui.pack.SpriteAtlas;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.awt.image.BufferedImage;
import java.util.*;

/**
 * Shared content-addressed sprite/hitbox registration, design-token palettes, and safe YAML value parsing
 * for all {@link Widget} implementations. Deduplicates rounded boxes and hitboxes across every menu to keep
 * the unified resource pack ultra-lean.
 */
public final class WidgetSupport {

    public record TonePalette(int fill, int border, int sheen, int accent, int text) {}

    private static final TonePalette TONE_INFO = new TonePalette(
        0x121B28, DialogTheme.ACCENT_CYAN, 0x172436, DialogTheme.ACCENT_CYAN, DialogTheme.TEXT_PRIMARY);
    private static final TonePalette TONE_SUCCESS = new TonePalette(
        0x112119, DialogTheme.ACCENT_GREEN, 0x162C21, DialogTheme.ACCENT_GREEN, DialogTheme.TEXT_PRIMARY);
    private static final TonePalette TONE_WARN = new TonePalette(
        0x241B10, DialogTheme.ACCENT_GOLD, 0x2F2315, DialogTheme.ACCENT_GOLD, DialogTheme.TEXT_PRIMARY);
    private static final TonePalette TONE_DANGER = new TonePalette(
        0x261217, DialogTheme.ACCENT_RED, 0x32181E, DialogTheme.ACCENT_RED, DialogTheme.TEXT_PRIMARY);

    private static final char[] HEX_LOWER = "0123456789abcdef".toCharArray();

    private WidgetSupport() {}

    // ---- Content-Addressed Deduplicated Box & Hitbox Helpers ----

    public static String boxSpriteId(int w, int h, int fillRgb, int borderRgb) {
        StringBuilder sb = new StringBuilder(28);
        sb.append("wb_").append(w).append('x').append(h).append('_');
        appendHex6(sb, fillRgb);
        sb.append('_');
        appendHex6(sb, borderRgb);
        return sb.toString();
    }

    private static void appendHex6(StringBuilder sb, int rgb) {
        sb.append(HEX_LOWER[(rgb >>> 20) & 0xF])
          .append(HEX_LOWER[(rgb >>> 16) & 0xF])
          .append(HEX_LOWER[(rgb >>> 12) & 0xF])
          .append(HEX_LOWER[(rgb >>> 8) & 0xF])
          .append(HEX_LOWER[(rgb >>> 4) & 0xF])
          .append(HEX_LOWER[rgb & 0xF]);
    }

    public static String hitSpriteId(int w, int h) {
        return "hit_" + w + "x" + h;
    }

    /** Registers (or reuses) a rounded box sprite and binds it to the specified canvas Y coordinates. */
    public static void registerRoundedBox(SpriteAtlas atlas, int w, int h, int fillRgb, int borderRgb, int sheenRgb, int... ys) {
        if (atlas == null || w < 1 || h < 1 || w > 992 || h > SpriteAtlas.MAX_CANVAS_HEIGHT) return;
        String id = boxSpriteId(w, h, fillRgb, borderRgb);
        SpriteAtlas.Sprite existing = atlas.getOrNull(id);
        if (existing == null) {
            BufferedImage img = PackIO.roundedBox(w, h,
                DialogTheme.argb(fillRgb), DialogTheme.argb(borderRgb), DialogTheme.argb(sheenRgb));
            if (w <= 24 && h <= 24) {
                existing = atlas.registerIcon(id, img);
            } else {
                int ch = Math.max(8, h);
                if (ch != h) {
                    BufferedImage pad = new BufferedImage(w, ch, BufferedImage.TYPE_INT_ARGB);
                    PackIO.blit(pad, img, 0, 0);
                    img = pad;
                }
                existing = atlas.registerStandalone(id, img, null);
            }
        }
        for (int y : ys) {
            if (y >= 0 && y < SpriteAtlas.MAX_CANVAS_HEIGHT) {
                if (existing.standalone()) atlas.bindStandaloneToY(existing, y);
                else atlas.registerIconYs(y);
            }
        }
    }

    /** Draws a previously registered deduplicated rounded box if present and bound at {@code y}. */
    public static void drawRoundedBox(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                                      int x, int y, int w, int h, int fillRgb, int borderRgb) {
        long absY = (long) target.offsetY() + (long) y;
        if (absY < 0 || absY >= root.height()) return;
        SpriteAtlas.Sprite sp = atlas.getOrNull(boxSpriteId(w, h, fillRgb, borderRgb));
        if (sp != null && atlas.isBoundAtY(sp, (int) absY)) {
            target.drawSprite(sp, x, y, 0xFFFFFF);
        }
    }

    // ---- Theme Runtime-Tinted Universal 9-Slice Box & Rule Sprites (Zero-Reload) ----

    public static final String WT9_TL = "wt9_tl";
    public static final String WT9_T  = "wt9_t";
    public static final String WT9_TR = "wt9_tr";
    public static final String WT9_L  = "wt9_l";
    public static final String WT9_C  = "wt9_c";
    public static final String WT9_R  = "wt9_r";
    public static final String WT9_BL = "wt9_bl";
    public static final String WT9_B  = "wt9_b";
    public static final String WT9_BR = "wt9_br";
    public static final String WT9_C16 = "wt9_c16";

    private static final int[] FILL_SMALL_H = {8, 6, 4, 2, 1};
    private static final int[] FILL_SMALL_W = {16, 8, 4, 2, 1};

    public static String themedFillId(int w, int h) { return "wt_f_" + w + "x" + h; }
    public static String themedBorderId(int w, int h) { return "wt_b_" + w + "x" + h; }
    public static String themedSheenId(int w) { return "wt_s_" + w; }
    public static String themedRuleId(int w) { return "wt_r_" + w; }

    /**
     * Registers the single shared tintable 9-slice icon set ({@code wt9_tl..wt9_br} + fill/strip icons)
     * in {@code atlas} so themed boxes and rules of any dimension render with zero standalone PNGs
     * and zero client pack reloads during live edits.
     */
    public static void registerUniversalNineSlice(SpriteAtlas atlas) {
        if (atlas == null) return;
        atlas.registerSmoothBarIcons();
        if (atlas.getOrNull(WT9_TL) == null) {
            atlas.registerIcon(WT9_TL, corner2x2(false, true, true, true));
            atlas.registerIcon(WT9_TR, corner2x2(true, false, true, true));
            atlas.registerIcon(WT9_BL, corner2x2(true, true, false, true));
            atlas.registerIcon(WT9_BR, corner2x2(true, true, true, false));
            atlas.registerIcon(WT9_T, PackIO.solidRect(24, 1, 0xFFFFFFFF));
            atlas.registerIcon(WT9_B, PackIO.solidRect(24, 1, 0xFFFFFFFF));
            atlas.registerIcon(WT9_L, PackIO.solidRect(1, 24, 0xFFFFFFFF));
            atlas.registerIcon(WT9_R, PackIO.solidRect(1, 24, 0xFFFFFFFF));
            atlas.registerIcon(WT9_C, PackIO.solidRect(24, 24, 0xFFFFFFFF));
            atlas.registerIcon(WT9_C16, PackIO.solidRect(16, 16, 0xFFFFFFFF));
        }
    }

    private static BufferedImage corner2x2(boolean tl, boolean tr, boolean bl, boolean br) {
        BufferedImage img = new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB);
        if (tl) img.setRGB(0, 0, 0xFFFFFFFF);
        if (tr) img.setRGB(1, 0, 0xFFFFFFFF);
        if (bl) img.setRGB(0, 1, 0xFFFFFFFF);
        if (br) img.setRGB(1, 1, 0xFFFFFFFF);
        return img;
    }

    /**
     * Registers pure-white tintable masks for a themed box (fast 2-glyph path, height-packed by
     * {@link SpriteAtlas}) and ensures the universal 9-slice icon set ({@code wt9_tl..wt9_br}) is
     * registered for zero-pack-reload live resizing/editing fallback.
     */
    public static void registerThemedBox(SpriteAtlas atlas, int w, int h, int... ys) {
        if (atlas == null || w < 1 || h < 1 || w > 992 || h > SpriteAtlas.MAX_CANVAS_HEIGHT) return;
        registerUniversalNineSlice(atlas);
        registerTintedMask(atlas, themedFillId(w, h), PackIO.roundedBoxFillMask(w, h), ys);
        registerTintedMask(atlas, themedBorderId(w, h), PackIO.roundedBoxBorderMask(w, h), ys);
        if (h >= 64 && w >= 4) {
            registerTintedMask(atlas, themedSheenId(w), PackIO.roundedBoxSheenMask(w), ys);
        }
    }

    /**
     * Binds all icon Y-bands required to draw a {@code w x h} box purely with universal 9-slice icons
     * at {@code ys} (used for dynamic/auto-sized boxes and live dev hot-reloads).
     */
    public static void registerUniversalNineSliceBoxYs(SpriteAtlas atlas, int w, int h, int... ys) {
        if (atlas == null || w < 1 || h < 1 || w > 992 || h > SpriteAtlas.MAX_CANVAS_HEIGHT) return;
        registerUniversalNineSlice(atlas);
        for (int baseY : ys) {
            bindThemedBoxYs(atlas, w, h, baseY);
        }
    }

    private static void registerTintedMask(SpriteAtlas atlas, String id, BufferedImage img, int... ys) {
        SpriteAtlas.Sprite existing = atlas.getOrNull(id);
        if (existing == null) {
            if (img.getWidth() <= 24 && img.getHeight() <= 24) {
                existing = atlas.registerIcon(id, img);
            } else {
                int ch = Math.max(8, img.getHeight());
                if (ch != img.getHeight()) {
                    BufferedImage pad = new BufferedImage(img.getWidth(), ch, BufferedImage.TYPE_INT_ARGB);
                    PackIO.blit(pad, img, 0, 0);
                    img = pad;
                }
                existing = atlas.registerStandalone(id, img, null);
            }
        }
        for (int y : ys) {
            if (y >= 0 && y < SpriteAtlas.MAX_CANVAS_HEIGHT) {
                if (existing.standalone()) atlas.bindStandaloneToY(existing, y);
                else atlas.registerIconYs(y);
            }
        }
    }

    private static void bindThemedBoxYs(SpriteAtlas atlas, int w, int h, int baseY) {
        if (w < 4 || h < 4) {
            bindSolidFillYs(atlas, w, h, baseY);
            return;
        }
        bindIconYIfValid(atlas, baseY);
        bindIconYIfValid(atlas, baseY + 1);
        bindIconYIfValid(atlas, baseY + h - 2);
        bindIconYIfValid(atlas, baseY + h - 1);
        bindSolidFillYs(atlas, w, h - 2, baseY + 1);
        int edgeSpan = h - 4;
        if (edgeSpan >= 24) {
            int maxOff = edgeSpan - 24;
            for (int off = 0; off < edgeSpan; off += 24) {
                bindIconYIfValid(atlas, baseY + 2 + Math.min(off, maxOff));
            }
        } else if (edgeSpan > 0) {
            int curY = baseY + 2;
            int rem = edgeSpan;
            while (rem > 0) {
                bindIconYIfValid(atlas, curY);
                int step = pickGreedy(rem, FILL_SMALL_H);
                curY += step;
                rem -= step;
            }
        }
    }

    private static void bindSolidFillYs(SpriteAtlas atlas, int rw, int rh, int startY) {
        if (rw <= 0 || rh <= 0) return;
        int curY = startY;
        int remH = rh;
        while (remH > 0) {
            bindIconYIfValid(atlas, curY);
            int step;
            if (rw >= 24 && remH >= 24) step = 24;
            else if (rw >= 16 && remH >= 16) step = 16;
            else step = pickGreedy(remH, FILL_SMALL_H);
            curY += step;
            remH -= step;
        }
    }

    private static void bindIconYIfValid(SpriteAtlas atlas, int y) {
        if (y >= 0 && y < SpriteAtlas.MAX_CANVAS_HEIGHT) atlas.registerIconYs(y);
    }

    public static void drawThemedBox(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                                     int x, int y, int w, int h, int fillRgb, int borderRgb, int sheenRgb) {
        if (w < 1 || h < 1 || atlas == null) return;
        long absY = (long) target.offsetY() + (long) y;
        if (absY < 0 || absY >= root.height()) return;
        int iy = (int) absY;
        // Fast path: 2-glyph height-packed mask when pre-baked at this exact size & Y.
        SpriteAtlas.Sprite fill = atlas.getOrNull(themedFillId(w, h));
        SpriteAtlas.Sprite border = atlas.getOrNull(themedBorderId(w, h));
        if (fill != null && border != null && atlas.isBoundAtY(fill, iy) && atlas.isBoundAtY(border, iy)) {
            target.drawSprite(fill, x, y, fillRgb);
            if (h >= 64 && sheenRgb != fillRgb) {
                SpriteAtlas.Sprite sheen = atlas.getOrNull(themedSheenId(w));
                if (sheen != null && atlas.isBoundAtY(sheen, iy)) target.drawSprite(sheen, x, y, sheenRgb);
            }
            target.drawSprite(border, x, y, borderRgb);
            return;
        }
        // Universal 9-slice fallback: renders arbitrary resized/live-edited/dynamic-width boxes with zero pack reload.
        drawUniversalNineSliceBox(root, target, atlas, x, y, w, h, fillRgb, borderRgb, sheenRgb);
    }

    /** Renders a themed rounded box purely from the shared universal 9-slice icon set ({@code wt9_*}). */
    public static void drawUniversalNineSliceBox(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                                                 int x, int y, int w, int h, int fillRgb, int borderRgb, int sheenRgb) {
        if (w < 1 || h < 1 || atlas == null) return;
        long absY = (long) target.offsetY() + (long) y;
        if (absY < 0 || absY >= root.height()) return;
        if (w < 4 || h < 4) {
            drawSolidFill(root, target, atlas, x, y, w, h, borderRgb);
            return;
        }
        drawHorizontalStrip(root, target, atlas, x + 1, y, w - 2, fillRgb, WT9_T);
        drawSolidFill(root, target, atlas, x, y + 1, w, h - 2, fillRgb);
        drawHorizontalStrip(root, target, atlas, x + 1, y + h - 1, w - 2, fillRgb, WT9_B);

        if (h >= 64 && sheenRgb != fillRgb) {
            drawHorizontalStrip(root, target, atlas, x + 1, y + 1, w - 2, sheenRgb, WT9_T);
        }

        drawIconIfBound(root, target, atlas, WT9_TL, x, y, borderRgb);
        drawIconIfBound(root, target, atlas, WT9_TR, x + w - 2, y, borderRgb);
        drawIconIfBound(root, target, atlas, WT9_BL, x, y + h - 2, borderRgb);
        drawIconIfBound(root, target, atlas, WT9_BR, x + w - 2, y + h - 2, borderRgb);
        if (w > 4) {
            drawHorizontalStrip(root, target, atlas, x + 2, y, w - 4, borderRgb, WT9_T);
            drawHorizontalStrip(root, target, atlas, x + 2, y + h - 1, w - 4, borderRgb, WT9_B);
        }
        if (h > 4) {
            drawVerticalStrip(root, target, atlas, x, y + 2, h - 4, borderRgb, WT9_L);
            drawVerticalStrip(root, target, atlas, x + w - 1, y + 2, h - 4, borderRgb, WT9_R);
        }
    }

    public static void drawThemedBox(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                                     int x, int y, int w, int h, int fillRgb, int borderRgb) {
        drawThemedBox(root, target, atlas, x, y, w, h, fillRgb, borderRgb, fillRgb);
    }

    private static void drawSolidFill(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                                      int rx, int ry, int rw, int rh, int rgb) {
        if (rw <= 0 || rh <= 0) return;
        int curY = ry;
        int remH = rh;
        while (remH > 0) {
            if (rw >= 24 && remH >= 24) {
                int maxOff = rw - 24;
                for (int off = 0; off < rw; off += 24) {
                    drawIconIfBound(root, target, atlas, WT9_C, rx + Math.min(off, maxOff), curY, rgb);
                }
                curY += 24;
                remH -= 24;
            } else if (rw >= 16 && remH >= 16) {
                int maxOff = rw - 16;
                for (int off = 0; off < rw; off += 16) {
                    drawIconIfBound(root, target, atlas, WT9_C16, rx + Math.min(off, maxOff), curY, rgb);
                }
                curY += 16;
                remH -= 16;
            } else {
                int sh = pickGreedy(remH, FILL_SMALL_H);
                if (rw >= 16) {
                    String stripId = "px_16x" + sh;
                    int maxOff = rw - 16;
                    for (int off = 0; off < rw; off += 16) {
                        drawIconIfBound(root, target, atlas, stripId, rx + Math.min(off, maxOff), curY, rgb);
                    }
                } else {
                    int curX = rx;
                    int remW = rw;
                    while (remW > 0) {
                        int sw = pickGreedy(remW, FILL_SMALL_W);
                        String id = sw == sh ? ("px_" + sw) : ("px_" + sw + "x" + sh);
                        drawIconIfBound(root, target, atlas, id, curX, curY, rgb);
                        curX += sw;
                        remW -= sw;
                    }
                }
                curY += sh;
                remH -= sh;
            }
        }
    }

    private static void drawHorizontalStrip(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                                            int rx, int ry, int span, int rgb, String strip24Id) {
        if (span <= 0) return;
        if (span >= 24) {
            int maxOff = span - 24;
            for (int off = 0; off < span; off += 24) {
                drawIconIfBound(root, target, atlas, strip24Id, rx + Math.min(off, maxOff), ry, rgb);
            }
            return;
        }
        int curX = rx;
        int rem = span;
        while (rem > 0) {
            int sw = pickGreedy(rem, FILL_SMALL_W);
            String id = sw == 1 ? "px_1" : ("px_" + sw + "x1");
            drawIconIfBound(root, target, atlas, id, curX, ry, rgb);
            curX += sw;
            rem -= sw;
        }
    }

    private static void drawVerticalStrip(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                                          int rx, int ry, int span, int rgb, String strip24Id) {
        if (span <= 0) return;
        if (span >= 24) {
            int maxOff = span - 24;
            for (int off = 0; off < span; off += 24) {
                drawIconIfBound(root, target, atlas, strip24Id, rx, ry + Math.min(off, maxOff), rgb);
            }
            return;
        }
        int curY = ry;
        int rem = span;
        while (rem > 0) {
            int sh = pickGreedy(rem, FILL_SMALL_H);
            String id = sh == 1 ? "px_1" : ("px_1x" + sh);
            drawIconIfBound(root, target, atlas, id, rx, curY, rgb);
            curY += sh;
            rem -= sh;
        }
    }

    private static int pickGreedy(int value, int[] sizes) {
        for (int s : sizes) if (s <= value) return s;
        return 1;
    }

    /** Registers a pure-white 1px horizontal rule ({@code w x 8}, row 0) with universal strip fallback. */
    public static void registerThemedRule(SpriteAtlas atlas, int w, int... ys) {
        if (atlas == null || w < 1 || w > 992) return;
        registerUniversalNineSlice(atlas);
        BufferedImage img = new BufferedImage(w, 8, BufferedImage.TYPE_INT_ARGB);
        int[] row = new int[w];
        Arrays.fill(row, 0xFFFFFFFF);
        img.setRGB(0, 0, w, 1, row, 0, w);
        registerTintedMask(atlas, themedRuleId(w), img, ys);
    }

    public static void drawThemedRule(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                                      int x, int y, int w, int colorRgb) {
        if (w < 1 || atlas == null) return;
        long absY = (long) target.offsetY() + (long) y;
        if (absY < 0 || absY >= root.height()) return;
        SpriteAtlas.Sprite sp = atlas.getOrNull(themedRuleId(w));
        if (sp != null && atlas.isBoundAtY(sp, (int) absY)) {
            target.drawSprite(sp, x, y, colorRgb);
            return;
        }
        drawHorizontalStrip(root, target, atlas, x, y, w, colorRgb, WT9_T);
    }

    /** Registers (or reuses) a transparent hitbox sprite and binds it to the specified canvas Y coordinates. */
    public static void registerHitbox(SpriteAtlas atlas, int w, int h, int... ys) {
        if (atlas == null || w < 1 || h < 1 || w > 992 || h > SpriteAtlas.MAX_CANVAS_HEIGHT) return;
        int validCount = 0;
        for (int y : ys) if (y >= 0 && y < SpriteAtlas.MAX_CANVAS_HEIGHT) validCount++;
        int[] filtered = new int[validCount];
        int idx = 0;
        for (int y : ys) if (y >= 0 && y < SpriteAtlas.MAX_CANVAS_HEIGHT) filtered[idx++] = y;
        atlas.registerHitbox(hitSpriteId(w, h), w, h, filtered);
    }

    /**
     * Registers the disjoint backdrop hitboxes surrounding a floating overlay rect {@code (ox, oy, ow, oh)}.
     * The top strip is emitted only when {@code oy >= 8} because Minecraft hitbox glyphs have a minimum
     * physical height of 8px ({@code effH = max(8, h)}); omitting sub-8px top slivers guarantees zero
     * physical overlap into the overlay's top rows.
     */
    public static void registerBackdropHitboxes(SpriteAtlas atlas, int canvasW, int canvasH, int ox, int oy, int ow, int oh) {
        if (oy >= 8) registerHitbox(atlas, canvasW, oy, 0);
        int bottomY = oy + oh;
        int bottomH = canvasH - bottomY;
        if (bottomH > 0 && bottomY >= 0 && bottomY < canvasH) registerHitbox(atlas, canvasW, bottomH, bottomY);
        int clampedY = Math.max(0, oy);
        int clampedH = Math.min(canvasH, oy + oh) - clampedY;
        if (clampedH > 0) {
            if (ox > 0) registerHitbox(atlas, ox, clampedH, clampedY);
            int rightX = ox + ow;
            int rightW = canvasW - rightX;
            if (rightW > 0) registerHitbox(atlas, rightW, clampedH, clampedY);
        }
    }

    /**
     * Emits the disjoint backdrop hitboxes surrounding a floating overlay rect {@code (ox, oy, ow, oh)}.
     * Top strips thinner than 8px are skipped so Minecraft's 8px minimum hitbox glyph height never
     * bleeds down into the overlay panel's interactive rows.
     */
    public static void emitBackdropHitboxes(PixelCanvas root, SpriteAtlas atlas, int ox, int oy, int ow, int oh,
                                            String dismissAction, Component tooltip) {
        int canvasW = root.width();
        int canvasH = root.height();
        if (oy >= 8) addRootHitbox(root, atlas, 0, 0, canvasW, oy, dismissAction, tooltip);
        int bottomY = oy + oh;
        int bottomH = canvasH - bottomY;
        if (bottomH > 0 && bottomY >= 0 && bottomY < canvasH) {
            addRootHitbox(root, atlas, 0, bottomY, canvasW, bottomH, dismissAction, tooltip);
        }
        int clampedY = Math.max(0, oy);
        int clampedH = Math.min(canvasH, oy + oh) - clampedY;
        if (clampedH > 0) {
            if (ox > 0) addRootHitbox(root, atlas, 0, clampedY, ox, clampedH, dismissAction, tooltip);
            int rightX = ox + ow;
            int rightW = canvasW - rightX;
            if (rightW > 0) addRootHitbox(root, atlas, rightX, clampedY, rightW, clampedH, dismissAction, tooltip);
        }
    }

    public static void addRootHitbox(PixelCanvas root, SpriteAtlas atlas, int x, int y, int w, int h,
                                     String action, Component tooltip) {
        if (w < 1 || h < 1 || y < 0 || y >= root.height()) return;
        SpriteAtlas.Sprite sp = atlas.getOrNull(hitSpriteId(w, h));
        if (sp != null && atlas.isBoundAtY(sp, y)) {
            root.addHitbox(sp, x, y, action == null || action.isEmpty() ? "noop" : action, tooltip);
        }
    }

    public static void addHitbox(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                                 int x, int y, int w, int h, String action, Component tooltip) {
        if (w < 1 || h < 1) return;
        long absY = (long) target.offsetY() + (long) y;
        if (absY < 0 || absY >= root.height()) return;
        SpriteAtlas.Sprite sp = atlas.getOrNull(hitSpriteId(w, h));
        if (sp != null && atlas.isBoundAtY(sp, (int) absY)) {
            target.addHitbox(sp, x, y, action == null || action.isEmpty() ? "noop" : action, tooltip);
        }
    }

    public static void addItemHitbox(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                                     int x, int y, int w, int h, String action, ItemStack item) {
        if (w < 1 || h < 1 || item == null) return;
        long absY = (long) target.offsetY() + (long) y;
        if (absY < 0 || absY >= root.height()) return;
        SpriteAtlas.Sprite sp = atlas.getOrNull(hitSpriteId(w, h));
        if (sp != null && atlas.isBoundAtY(sp, (int) absY)) {
            target.addItemHitbox(sp, x, y, action == null || action.isEmpty() ? "noop" : action, item);
        }
    }

    public static void bindIconYs(SpriteAtlas atlas, int... ys) {
        if (atlas == null) return;
        for (int y : ys) {
            if (y >= 0 && y < SpriteAtlas.MAX_CANVAS_HEIGHT) atlas.registerIconYs(y);
        }
    }

    public static void drawIconIfBound(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                                       String iconId, int x, int y, int tintRgb) {
        long absY = (long) target.offsetY() + (long) y;
        if (absY < 0 || absY >= root.height()) return;
        SpriteAtlas.Sprite sp = atlas.getOrNull(iconId);
        if (sp != null && atlas.isBoundAtY(sp, (int) absY)) {
            target.drawSprite(sp, x, y, tintRgb);
        }
    }

    // ---- Palettes ----

    public static TonePalette tonePalette(String tone) {
        if (tone == null) return TONE_INFO;
        return switch (tone.trim().toLowerCase(Locale.ROOT)) {
            case "success", "ok", "green" -> TONE_SUCCESS;
            case "warn", "warning", "gold" -> TONE_WARN;
            case "danger", "error", "red" -> TONE_DANGER;
            default -> TONE_INFO;
        };
    }

    public static int rarityColor(String rarity) {
        if (rarity == null) return DialogTheme.TEXT_MUTED;
        return switch (rarity.trim().toLowerCase(Locale.ROOT)) {
            case "uncommon" -> DialogTheme.ACCENT_GREEN;
            case "rare" -> DialogTheme.ACCENT_CYAN;
            case "epic" -> 0xB77CFF;
            case "legendary" -> DialogTheme.ACCENT_GOLD;
            default -> DialogTheme.TEXT_MUTED;
        };
    }

    public static int raritySheen(String rarity) {
        if (rarity == null) return DialogTheme.SURFACE_ALT;
        return switch (rarity.trim().toLowerCase(Locale.ROOT)) {
            case "uncommon" -> 0x13261C;
            case "rare" -> 0x122330;
            case "epic" -> 0x1F1630;
            case "legendary" -> 0x292012;
            default -> DialogTheme.SURFACE_ALT;
        };
    }

    public static ThemePalette resolveTheme(Map<String, Object> state) {
        return ThemePalette.fromState(state);
    }

    public static int resolveColor(String spec, ThemePalette theme, int fallbackRgb) {
        return (theme != null ? theme : ThemePalette.OBSIDIAN_CYAN).resolveColor(spec, fallbackRgb);
    }

    /** Computes a semantic tone palette that adapts cleanly to both dark and light themes. */
    public static TonePalette tonePalette(ThemePalette theme, String tone) {
        ThemePalette t = theme != null ? theme : ThemePalette.OBSIDIAN_CYAN;
        int accent;
        if (tone == null) {
            accent = t.primary();
        } else {
            accent = switch (tone.trim().toLowerCase(Locale.ROOT)) {
                case "success", "ok", "green" -> t.success();
                case "warn", "warning", "gold" -> t.gold();
                case "danger", "error", "red" -> t.danger();
                default -> t.primary();
            };
        }
        double fillMix = t.light() ? 0.14d : 0.16d;
        double sheenMix = t.light() ? 0.20d : 0.22d;
        int fill = ThemePalette.blend(t.recess(), accent, fillMix);
        int sheen = ThemePalette.blend(t.recess(), accent, sheenMix);
        return new TonePalette(fill, accent, sheen, accent, t.text());
    }

    public static int rarityBorder(ThemePalette theme, String rarity) {
        ThemePalette t = theme != null ? theme : ThemePalette.OBSIDIAN_CYAN;
        if (rarity == null) return t.borderStrong();
        return switch (rarity.trim().toLowerCase(Locale.ROOT)) {
            case "uncommon" -> t.success();
            case "rare" -> t.primary();
            case "epic" -> t.epic();
            case "legendary" -> t.gold();
            default -> t.borderStrong();
        };
    }

    // ---- Pre-Compiled Value & State Helpers ----

    public static YamlMenu.Val valStr(String raw) {
        return makeVal(raw == null ? "" : raw, 0, 0, false);
    }

    public static YamlMenu.Val valInt(String raw, int def) {
        return makeVal(raw == null ? String.valueOf(def) : raw, 1, def, false);
    }

    public static YamlMenu.Val valCol(String raw, int defRgb) {
        return makeVal(raw == null ? DialogTheme.hex(defRgb) : raw, 2, defRgb & 0xFFFFFF, false);
    }

    public static YamlMenu.Val valBool(String raw, boolean def) {
        return makeVal(raw == null ? String.valueOf(def) : raw, 3, 0, def);
    }

    private static YamlMenu.Val makeVal(String raw, int kind, int defInt, boolean defBool) {
        String k = (raw != null && raw.length() > 2 && raw.charAt(0) == '{'
            && raw.indexOf('}', 1) == raw.length() - 1 && raw.indexOf('{', 1) < 0)
            ? raw.substring(1, raw.length() - 1) : null;
        boolean dyn = k != null || (raw != null && raw.indexOf('{') >= 0);
        if (dyn || kind == 0) return new YamlMenu.Val(raw == null ? "" : raw, k, dyn, defInt, defBool);
        if (kind == 1) {
            try { return new YamlMenu.Val(raw, null, false, Integer.parseInt(raw.trim()), false); }
            catch (Exception e) { return new YamlMenu.Val(raw, null, false, defInt, false); }
        }
        if (kind == 2) return new YamlMenu.Val(raw, null, false, YamlMenu.parseColor(raw, defInt, false), false);
        return new YamlMenu.Val(raw, null, false, 0, raw == null || raw.isBlank() ? defBool : Boolean.parseBoolean(raw.trim()));
    }

    public static String resolveText(YamlMenu.Val val, Map<String, Object> state, Player player) {
        if (val == null) return "";
        String s = val.asStr(state);
        if (s != null && s.indexOf('%') >= 0) s = PlaceholderApiBridge.resolve(player, s);
        return s == null ? "" : s;
    }

    public static Component resolveTooltip(YamlMenu.Val val, Map<String, Object> state, Player player) {
        if (val == null) return null;
        String text = resolveText(val, state, player);
        if (text.isEmpty()) return null;
        return parseMultilineComponent(text);
    }

    public static Component parseMultilineComponent(String text) {
        if (text == null || text.isEmpty()) return null;
        String normalized = text.indexOf('\r') >= 0 ? text.replace("\r\n", "\n").replace('\r', '\n') : text;
        int firstNl = normalized.indexOf('\n');
        if (firstNl < 0) return Component.text(normalized);
        Component out = Component.text(normalized.substring(0, firstNl));
        int start = firstNl + 1;
        while (true) {
            int nl = normalized.indexOf('\n', start);
            String line = nl < 0 ? normalized.substring(start) : normalized.substring(start, nl);
            out = out.append(Component.newline()).append(Component.text(line));
            if (nl < 0) break;
            start = nl + 1;
        }
        return out;
    }

    public static String combineActions(String primary, String secondary) {
        boolean p = primary != null && !primary.isBlank();
        boolean s = secondary != null && !secondary.isBlank();
        if (p && s) return primary.trim() + ";" + secondary.trim();
        if (p) return primary.trim();
        if (s) return secondary.trim();
        return "noop";
    }

    public static boolean isTruthy(Object v) {
        if (v == null) return false;
        if (v instanceof Boolean b) return b;
        if (v instanceof Number n) {
            double d = n.doubleValue();
            return Double.isFinite(d) && d != 0.0d;
        }
        String s = String.valueOf(v).trim();
        return !s.isEmpty() && !s.equalsIgnoreCase("false") && !s.equals("0");
    }

    public static String stateStr(Map<String, Object> state, String key, String def) {
        if (state == null || key == null) return def;
        Object v = state.get(key);
        if (v == null) return def;
        String s = String.valueOf(v);
        return s.isEmpty() ? def : s;
    }

    public static double stateDouble(Map<String, Object> state, String key, double def) {
        if (state == null || key == null) return def;
        Object v = state.get(key);
        if (v == null) return def;
        if (v instanceof Number n) {
            double d = n.doubleValue();
            return Double.isFinite(d) ? d : def;
        }
        try {
            double d = Double.parseDouble(String.valueOf(v).trim());
            return Double.isFinite(d) ? d : def;
        } catch (NumberFormatException ex) {
            return def;
        }
    }

    public static String formatNumber(double value, boolean preferInt) {
        if (!Double.isFinite(value)) return "0";
        if (preferInt || (value == Math.rint(value) && Math.abs(value) < 9.0e15)) {
            return String.valueOf((long) Math.rint(value));
        }
        if (Math.abs(value) < 9.0e11) {
            long scaled = Math.round(value * 10_000.0d);
            if (scaled == 0L) return "0";
            boolean neg = scaled < 0L;
            long abs = neg ? -scaled : scaled;
            long whole = abs / 10_000L;
            int frac = (int) (abs % 10_000L);
            if (frac == 0) return neg ? ("-" + whole) : String.valueOf(whole);
            StringBuilder sb = new StringBuilder(20);
            if (neg) sb.append('-');
            sb.append(whole).append('.');
            int d0 = frac / 1000;
            int d1 = (frac / 100) % 10;
            int d2 = (frac / 10) % 10;
            int d3 = frac % 10;
            sb.append((char) ('0' + d0));
            if (d1 != 0 || d2 != 0 || d3 != 0) sb.append((char) ('0' + d1));
            if (d2 != 0 || d3 != 0) sb.append((char) ('0' + d2));
            if (d3 != 0) sb.append((char) ('0' + d3));
            return sb.toString();
        }
        String formatted = String.format(Locale.ROOT, "%.4f", value);
        int end = formatted.length();
        while (end > 0 && formatted.charAt(end - 1) == '0') end--;
        if (end > 0 && formatted.charAt(end - 1) == '.') end--;
        return formatted.substring(0, end);
    }

    // ---- Safe YAML Map Readers ----

    public static String str(Map<?, ?> m, String k, String def) {
        Object v = m.get(k);
        return v == null ? def : String.valueOf(v);
    }

    public static int num(Map<?, ?> m, String k, int def) {
        Object v = m.get(k);
        if (v instanceof Number n) return n.intValue();
        if (v == null) return def;
        try { return Integer.parseInt(String.valueOf(v).trim()); }
        catch (Exception e) { return def; }
    }

    public static double dbl(Map<?, ?> m, String k, double def) {
        Object v = m.get(k);
        if (v instanceof Number n) {
            double d = n.doubleValue();
            return Double.isFinite(d) ? d : def;
        }
        if (v == null) return def;
        try {
            double d = Double.parseDouble(String.valueOf(v).trim());
            return Double.isFinite(d) ? d : def;
        } catch (Exception e) { return def; }
    }

    public static boolean bool(Map<?, ?> m, String k, boolean def) {
        Object v = m.get(k);
        return v instanceof Boolean b ? b : (v == null ? def : Boolean.parseBoolean(String.valueOf(v).trim()));
    }

    public static int color(Map<?, ?> m, String k, int defRgb) {
        Object v = m.get(k);
        if (v == null) return defRgb & 0xFFFFFF;
        return YamlMenu.parseColor(String.valueOf(v), defRgb, false) & 0xFFFFFF;
    }

    public static boolean yInBounds(PixelCanvas root, PixelCanvas.SubCanvas target, int y) {
        long ty = (long) target.offsetY() + (long) y;
        return ty >= 0 && ty < root.height();
    }

    // ---- Safe Headless-Compatible ItemStack Builder ----

    public static Material parseMaterial(String raw) {
        if (raw == null || raw.isBlank()) throw new IllegalArgumentException("Item widget requires a non-blank 'material'");
        Material mat = Material.matchMaterial(raw.trim());
        if (mat == null) throw new IllegalArgumentException("Unknown item material: " + raw);
        return mat;
    }

    public static ItemStack buildItemStack(Material material, int amount, String displayName, List<String> loreLines) {
        int clampedAmount = Math.clamp(amount, 1, 99);
        boolean serverAvailable;
        try { serverAvailable = Bukkit.getServer() != null; } catch (Throwable ignored) { serverAvailable = false; }
        ItemStack item = serverAvailable ? new ItemStack(material, clampedAmount) : new HeadlessItemStack(material, clampedAmount);
        if ((displayName != null && !displayName.isEmpty()) || (loreLines != null && !loreLines.isEmpty())) {
            try {
                ItemMeta meta = item.getItemMeta();
                if (meta != null) {
                    if (displayName != null && !displayName.isEmpty()) meta.displayName(Component.text(displayName));
                    if (loreLines != null && !loreLines.isEmpty()) {
                        List<Component> lore = new ArrayList<>(loreLines.size());
                        for (String line : loreLines) lore.add(Component.text(line));
                        meta.lore(lore);
                    }
                    item.setItemMeta(meta);
                }
            } catch (Throwable ignored) {
                // Headless test environments without Bukkit ItemFactory fall back to plain Material+amount hover.
            }
        }
        return item;
    }

    private static final class HeadlessItemStack extends ItemStack {
        private final Material material;
        private int count;

        HeadlessItemStack(Material material, int amount) {
            this.material = material;
            this.count = Math.max(1, amount);
        }

        @Override public Material getType() { return material; }
        @Override public int getAmount() { return count; }
        @Override public void setAmount(int amount) { this.count = amount; }
        @Override public int getMaxStackSize() { return 64; }
        @Override public ItemMeta getItemMeta() { return null; }
        @Override public boolean hasItemMeta() { return false; }
        @Override public boolean setItemMeta(ItemMeta itemMeta) { return false; }
        @Override public ItemStack clone() { return new HeadlessItemStack(material, count); }
        @Override public net.kyori.adventure.text.event.HoverEvent<net.kyori.adventure.text.event.HoverEvent.ShowItem> asHoverEvent(
            java.util.function.UnaryOperator<net.kyori.adventure.text.event.HoverEvent.ShowItem> op) {
            net.kyori.adventure.text.event.HoverEvent.ShowItem showItem =
                net.kyori.adventure.text.event.HoverEvent.ShowItem.showItem(
                    net.kyori.adventure.key.Key.key(material.getKey().asString()), count);
            return net.kyori.adventure.text.event.HoverEvent.showItem(op == null ? showItem : op.apply(showItem));
        }
    }
}
