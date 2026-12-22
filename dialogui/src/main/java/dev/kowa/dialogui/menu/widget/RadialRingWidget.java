package dev.kowa.dialogui.menu.widget;

import dev.kowa.dialogui.api.ThemePalette;
import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.menu.YamlMenu;
import dev.kowa.dialogui.pack.DialogFonts;
import dev.kowa.dialogui.pack.SpriteAtlas;
import org.bukkit.entity.Player;

import java.util.Map;

/**
 * Circular radial progress / cooldown / XP gauge widget ({@code type: radial_ring}).
 * Uses pure deduplicated pixel icons snapped to an even-Y grid so arbitrary circular rings
 * require zero extra standalone texture files in the unified resource pack.
 */
public final class RadialRingWidget implements Widget {

    private final int x;
    private final int y;
    private final int size;
    private final YamlMenu.Val value;
    private final YamlMenu.Val max;
    private final int thickness;
    private final int segments;
    private final double startAngleDeg;
    private final String colorSpec;
    private final String trackSpec;
    private final YamlMenu.Val label;
    private final YamlMenu.Val sublabel;
    private final boolean showValue;
    private final YamlMenu.Condition when;

    private RadialRingWidget(int x, int y, int size, YamlMenu.Val value, YamlMenu.Val max,
                             int thickness, int segments, double startAngleDeg,
                             String colorSpec, String trackSpec, YamlMenu.Val label,
                             YamlMenu.Val sublabel, boolean showValue, YamlMenu.Condition when) {
        this.x = x;
        this.y = y;
        this.size = size;
        this.value = value;
        this.max = max;
        this.thickness = thickness;
        this.segments = segments;
        this.startAngleDeg = startAngleDeg;
        this.colorSpec = colorSpec;
        this.trackSpec = trackSpec;
        this.label = label;
        this.sublabel = sublabel;
        this.showValue = showValue;
        this.when = when;
    }

    public static RadialRingWidget parse(Map<?, ?> m, int canvasHeight) {
        if (m == null) throw new IllegalArgumentException("radial_ring widget requires a mapping");
        int x = WidgetSupport.num(m, "x", 0);
        int y = WidgetSupport.num(m, "y", 0);
        int size = WidgetSupport.num(m, "size", 0);
        if (size <= 0) {
            int w = WidgetSupport.num(m, "width", 48);
            int h = WidgetSupport.num(m, "height", w);
            size = Math.min(w, h);
        }
        size = Math.clamp(size, 24, 160);
        YamlMenu.Val value = WidgetSupport.valStr(WidgetSupport.str(m, "value", "0"));
        String maxRaw = WidgetSupport.str(m, "max", WidgetSupport.str(m, "total", "100"));
        YamlMenu.Val max = WidgetSupport.valStr(maxRaw);
        int thickness = Math.clamp(WidgetSupport.num(m, "thickness", 4), 1, 6);
        int segments = Math.clamp(WidgetSupport.num(m, "segments", 36), 16, 72);
        double startAngle = WidgetSupport.dbl(m, "start-angle", WidgetSupport.dbl(m, "start_angle", -90.0d));
        String colorSpec = optColor(m, "color", "fill");
        String trackSpec = optColor(m, "track-color", "bg");
        YamlMenu.Val label = m.get("label") == null ? null : WidgetSupport.valStr(String.valueOf(m.get("label")));
        YamlMenu.Val sublabel = m.get("sublabel") == null ? null : WidgetSupport.valStr(String.valueOf(m.get("sublabel")));
        boolean showValue = WidgetSupport.bool(m, "show-value", true);
        YamlMenu.Condition when = YamlMenu.Condition.parse(WidgetSupport.str(m, "when", null));
        return new RadialRingWidget(x, y, size, value, max, thickness, segments, startAngle,
            colorSpec, trackSpec, label, sublabel, showValue, when);
    }

    private static String optColor(Map<?, ?> m, String k1, String k2) {
        Object v = m.get(k1);
        if (v == null) v = m.get(k2);
        if (v == null) return null;
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s;
    }

    private static int snapEven(int y) {
        return (y + 1) & ~1;
    }

    @Override public YamlMenu.Condition when() { return when; }

    @Override
    public void contributeToAtlas(SpriteAtlas atlas, int baseOffsetY, int canvasWidth, int canvasHeight, ChildHost host) {
        atlas.registerSmoothBarIcons();
        int minY = Math.max(0, (baseOffsetY + y) & ~1);
        int maxY = Math.min(SpriteAtlas.MAX_CANVAS_HEIGHT - 1, baseOffsetY + y + size + 2);
        for (int yy = minY; yy <= maxY; yy += 2) {
            atlas.registerIconYs(yy);
        }
    }

    @Override
    public void renderBase(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                           Map<String, Object> state, Player player, long tick, ChildHost host) {
        if (when != null && !when.test(state, player)) return;
        ThemePalette theme = WidgetSupport.resolveTheme(state);
        boolean shadow = theme.textShadow();
        int fillCol = colorSpec != null ? WidgetSupport.resolveColor(colorSpec, theme, theme.primary()) : theme.primary();
        int trackCol = trackSpec != null ? WidgetSupport.resolveColor(trackSpec, theme, theme.border()) : theme.border();

        double curVal = parseDouble(WidgetSupport.resolveText(value, state, player), 0.0d);
        double maxVal = Math.max(1e-6d, parseDouble(WidgetSupport.resolveText(max, state, player), 100.0d));
        double frac = Math.clamp(curVal / maxVal, 0.0d, 1.0d);
        int filledSegs = (int) Math.round(segments * frac);

        int dotSize = thickness <= 2 ? 2 : 4;
        String dotId = dotSize <= 2 ? "px_2" : "px_4";
        int cx = x + size / 2;
        int cy = y + size / 2;
        double radius = Math.max(6.0d, (size - dotSize - 2) / 2.0d);

        for (int i = 0; i < segments; i++) {
            double rad = Math.toRadians(startAngleDeg + (360.0d * i) / segments);
            int px = cx + (int) Math.round(Math.cos(rad) * radius) - dotSize / 2;
            int py = snapEven(cy + (int) Math.round(Math.sin(rad) * radius) - dotSize / 2);
            WidgetSupport.drawIconIfBound(root, target, atlas, dotId, px, py, i < filledSegs ? fillCol : trackCol);
        }

        int pct = (int) Math.round(frac * 100.0d);
        String centerText = null;
        if (label != null) {
            centerText = WidgetSupport.resolveText(label, state, player).replace("{percent}", String.valueOf(pct));
        } else if (showValue) {
            centerText = pct + "%";
        }
        String subText = sublabel == null ? "" : WidgetSupport.resolveText(sublabel, state, player).trim();
        int innerW = Math.max(8, size - dotSize * 2 - 6);

        if (centerText != null && !centerText.isEmpty()) {
            int ty = subText.isEmpty() ? (cy - 4) : (cy - 7);
            if (WidgetSupport.yInBounds(root, target, ty)) {
                String fitted = DialogFonts.truncate(centerText, innerW, true);
                if (!fitted.isEmpty()) {
                    target.drawText(fitted, cx, ty, theme.text(), true, shadow, PixelCanvas.Align.CENTER);
                }
            }
        }
        if (!subText.isEmpty()) {
            int sy = cy + 3;
            if (WidgetSupport.yInBounds(root, target, sy)) {
                String fitted = DialogFonts.truncateMicro(subText, innerW);
                if (!fitted.isEmpty()) {
                    target.drawMicro(fitted, cx, sy, theme.textMuted(), shadow, PixelCanvas.Align.CENTER);
                }
            }
        }
    }

    private static double parseDouble(String raw, double def) {
        if (raw == null || raw.isBlank()) return def;
        try {
            double d = Double.parseDouble(raw.trim());
            return Double.isFinite(d) ? d : def;
        } catch (NumberFormatException ignored) {
            return def;
        }
    }
}
