package dev.kowa.dialogui.menu;

import dev.kowa.dialogui.pack.PackIO;
import dev.kowa.dialogui.pack.SpriteAtlas;
import org.bukkit.configuration.file.YamlConfiguration;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Package-private parser for inline {@code sprites:} blocks inside declarative {@link YamlMenu} files
 * ({@code rounded_box}, {@code solid_rect}, and {@code nine_slice} shapes with optional HiDPI scaling).
 */
final class InlineSpriteParser {

    private InlineSpriteParser() {}

    static List<YamlMenu.InlineSprite> parseInlineSprites(YamlConfiguration cfg) {
        List<YamlMenu.InlineSprite> sprites = new ArrayList<>();
        for (Map<?, ?> m : cfg.getMapList("sprites")) {
            String shape = str(m, "shape", "rounded_box");
            boolean isNine = "nine_slice".equalsIgnoreCase(shape) || "nineslice".equalsIgnoreCase(shape);
            String spriteId = str(m, "id", "");
            if (isNine) {
                int bw = num(m, "width", 16), bh = num(m, "height", 16);
                if (bw < 1 || bw > 992 || bh < 1 || bh > SpriteAtlas.MAX_CANVAS_HEIGHT) {
                    throw new IllegalArgumentException("Invalid sprite size: " + bw + "x" + bh);
                }
                String borderRaw = m.get("border") == null ? null : String.valueOf(m.get("border")).trim();
                boolean borderIsColor = borderRaw != null && !borderRaw.isEmpty()
                    && (borderRaw.startsWith("#") || borderRaw.startsWith("0x") || borderRaw.startsWith("0X"));
                String borderColorStr = m.get("border-color") == null ? null : String.valueOf(m.get("border-color")).trim();
                int uniform = 4;
                if (borderRaw != null && !borderRaw.isEmpty()) {
                    if (borderIsColor) {
                        if (borderColorStr == null || borderColorStr.isEmpty()) borderColorStr = borderRaw;
                    } else {
                        uniform = parseInt(borderRaw, 4);
                    }
                }
                if (m.get("slice-border") != null) uniform = num(m, "slice-border", uniform);
                int fill = YamlMenu.parseColor(str(m, "fill", "#11141C"), 0xFF11141C, true);
                int sheen = YamlMenu.parseColor(str(m, "sheen", "#161A26"), 0xFF161A26, true);
                int borderColor = YamlMenu.parseColor(borderColorStr != null ? borderColorStr : "#1F2534", 0xFF1F2534, true);
                int bl = m.get("border-left") != null ? num(m, "border-left", uniform) : uniform;
                int bt = m.get("border-top") != null ? num(m, "border-top", uniform) : uniform;
                int br = m.get("border-right") != null ? num(m, "border-right", uniform) : uniform;
                int bb = m.get("border-bottom") != null ? num(m, "border-bottom", uniform) : uniform;
                if (bl < 0 || bt < 0 || br < 0 || bb < 0) throw new IllegalArgumentException("Invalid nine-slice borders");
                String source = str(m, "source", null);
                if (source != null && source.isBlank()) source = null;
                if (source == null && ((long) bl + br > 16 || (long) bt + bb > 16)) {
                    throw new IllegalArgumentException("nine-slice borders exceed 16x16 base template: " + bl + "," + bt + "," + br + "," + bb);
                }
                BufferedImage base = PackIO.roundedBox(16, 16, fill, borderColor, sheen);
                PackIO.CachedPng cached = new PackIO.CachedPng(base, PackIO.encodePng(base), SpriteAtlas.computeAdvance(base));
                boolean widthSpecified = m.containsKey("width") && m.get("width") != null;
                boolean heightSpecified = m.containsKey("height") && m.get("height") != null;
                boolean registerSlices = bool(m, "register-slices", false) || !(widthSpecified && heightSpecified);
                int displayHeight = parseInlineDisplayHeight(m, bh);
                sprites.add(new YamlMenu.InlineSprite(spriteId, cached, displayHeight, true, source, bl, bt, br, bb, bw, bh, registerSlices));
            } else {
                int w = num(m, "width", 16), h = num(m, "height", 16), ch = Math.max(8, h);
                if (w < 1 || w > 992 || h < 1 || h > SpriteAtlas.MAX_CANVAS_HEIGHT) {
                    throw new IllegalArgumentException("Invalid sprite size: " + w + "x" + h);
                }
                BufferedImage img = "solid_rect".equalsIgnoreCase(shape)
                    ? PackIO.solidRect(w, h, YamlMenu.parseColor(str(m, "fill", "#11141C"), 0xFF11141C, true))
                    : PackIO.roundedBox(w, h, YamlMenu.parseColor(str(m, "fill", "#11141C"), 0xFF11141C, true),
                        YamlMenu.parseColor(str(m, "border", "#1F2534"), 0xFF1F2534, true),
                        YamlMenu.parseColor(str(m, "sheen", "#161A26"), 0xFF161A26, true));
                if (ch != h) {
                    BufferedImage pad = new BufferedImage(w, ch, BufferedImage.TYPE_INT_ARGB);
                    PackIO.blit(pad, img, 0, 0);
                    img = pad;
                }
                int displayHeight = parseInlineDisplayHeight(m, ch);
                sprites.add(new YamlMenu.InlineSprite(spriteId, new PackIO.CachedPng(img, PackIO.encodePng(img), SpriteAtlas.computeAdvance(img)), displayHeight));
            }
        }
        return sprites;
    }

    private static int parseInlineDisplayHeight(Map<?, ?> m, int baseHeight) {
        if (m.get("display-height") != null) {
            int dh = num(m, "display-height", 0);
            if (dh < 1 || dh > SpriteAtlas.MAX_CANVAS_HEIGHT) {
                throw new IllegalArgumentException("Invalid sprite display-height: " + dh);
            }
            return dh;
        }
        if (m.get("scale") != null) {
            Object v = m.get("scale");
            double scale;
            if (v instanceof Number n) scale = n.doubleValue();
            else {
                try { scale = Double.parseDouble(String.valueOf(v).trim()); }
                catch (NumberFormatException ex) { throw new IllegalArgumentException("Invalid sprite scale: " + v); }
            }
            if (!Double.isFinite(scale) || scale <= 0.0d) {
                throw new IllegalArgumentException("Invalid sprite scale: " + scale);
            }
            int dh = Math.max(1, (int) Math.round(baseHeight * scale));
            if (dh > SpriteAtlas.MAX_CANVAS_HEIGHT) {
                throw new IllegalArgumentException("Scaled sprite display height exceeds max: " + dh);
            }
            return dh;
        }
        return 0;
    }

    private static String str(Map<?, ?> m, String k, String d) {
        Object v = m.get(k);
        return v == null ? d : String.valueOf(v);
    }

    private static int num(Map<?, ?> m, String k, int d) {
        Object v = m.get(k);
        return v instanceof Number n ? n.intValue() : (v == null ? d : parseInt(String.valueOf(v), d));
    }

    private static int parseInt(String s, int d) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return d; }
    }

    private static boolean bool(Map<?, ?> m, String k, boolean d) {
        Object v = m.get(k);
        return v instanceof Boolean b ? b : (v == null ? d : Boolean.parseBoolean(String.valueOf(v)));
    }
}
