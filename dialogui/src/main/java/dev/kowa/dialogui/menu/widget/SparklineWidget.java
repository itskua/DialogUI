package dev.kowa.dialogui.menu.widget;

import dev.kowa.dialogui.api.ThemePalette;
import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.menu.YamlMenu;
import dev.kowa.dialogui.pack.DialogFonts;
import dev.kowa.dialogui.pack.SpriteAtlas;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Compact multi-point trend sparkline widget ({@code type: sparkline}) for TPS history, economy
 * trends, or player stat curves. Accepts either a static YAML number list or a dynamic comma-separated
 * placeholder string (e.g. {@code "{tps_history}"}).
 */
public final class SparklineWidget implements Widget {

    private final int x;
    private final int y;
    private final int width;
    private final int height;
    private final YamlMenu.Val values;
    private final Double minVal;
    private final Double maxVal;
    private final String colorSpec;
    private final String bgSpec;
    private final String borderSpec;
    private final boolean fillArea;
    private final boolean showDots;
    private final boolean showFrame;
    private final boolean showLatest;
    private final YamlMenu.Val label;
    private final YamlMenu.Condition when;

    private SparklineWidget(int x, int y, int width, int height, YamlMenu.Val values,
                            Double minVal, Double maxVal, String colorSpec, String bgSpec, String borderSpec,
                            boolean fillArea, boolean showDots, boolean showFrame, boolean showLatest,
                            YamlMenu.Val label, YamlMenu.Condition when) {
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
        this.values = values;
        this.minVal = minVal;
        this.maxVal = maxVal;
        this.colorSpec = colorSpec;
        this.bgSpec = bgSpec;
        this.borderSpec = borderSpec;
        this.fillArea = fillArea;
        this.showDots = showDots;
        this.showFrame = showFrame;
        this.showLatest = showLatest;
        this.label = label;
        this.when = when;
    }

    public static SparklineWidget parse(Map<?, ?> m, int canvasHeight) {
        if (m == null) throw new IllegalArgumentException("sparkline widget requires a mapping");
        int x = WidgetSupport.num(m, "x", 0);
        int y = WidgetSupport.num(m, "y", 0);
        int width = Math.clamp(WidgetSupport.num(m, "width", 140), 32, 640);
        int height = Math.clamp(WidgetSupport.num(m, "height", 36), 16, 180);

        Object rawVals = m.get("values");
        if (rawVals == null) rawVals = m.get("points");
        String valsStr;
        if (rawVals instanceof List<?> list) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i) == null) continue;
                if (sb.length() > 0) sb.append(',');
                sb.append(list.get(i));
            }
            valsStr = sb.toString();
        } else {
            valsStr = rawVals == null ? "" : String.valueOf(rawVals);
        }
        YamlMenu.Val values = WidgetSupport.valStr(valsStr);

        Double minVal = optDouble(m.get("min"));
        Double maxVal = optDouble(m.get("max"));
        String colorSpec = optColor(m, "color", "line-color");
        String bgSpec = optColor(m, "bg", null);
        String borderSpec = optColor(m, "border", null);
        boolean fillArea = WidgetSupport.bool(m, "fill-area", true);
        boolean showDots = WidgetSupport.bool(m, "show-dots", true);
        boolean showFrame = WidgetSupport.bool(m, "show-frame", true);
        boolean showLatest = WidgetSupport.bool(m, "show-latest", true);
        YamlMenu.Val label = m.get("label") == null ? null : WidgetSupport.valStr(String.valueOf(m.get("label")));
        YamlMenu.Condition when = YamlMenu.Condition.parse(WidgetSupport.str(m, "when", null));
        return new SparklineWidget(x, y, width, height, values, minVal, maxVal, colorSpec, bgSpec, borderSpec,
            fillArea, showDots, showFrame, showLatest, label, when);
    }

    private static Double optDouble(Object raw) {
        if (raw == null) return null;
        if (raw instanceof Number n) {
            double d = n.doubleValue();
            return Double.isFinite(d) ? d : null;
        }
        try {
            double d = Double.parseDouble(String.valueOf(raw).trim());
            return Double.isFinite(d) ? d : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static String optColor(Map<?, ?> m, String k1, String k2) {
        Object v = m.get(k1);
        if (v == null && k2 != null) v = m.get(k2);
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
        int absY = baseOffsetY + y;
        if (showFrame) {
            WidgetSupport.registerThemedBox(atlas, width, height, absY);
        }
        atlas.registerSmoothBarIcons();
        int minY = Math.max(0, absY & ~1);
        int maxY = Math.min(SpriteAtlas.MAX_CANVAS_HEIGHT - 1, absY + height);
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
        int bg = bgSpec != null ? WidgetSupport.resolveColor(bgSpec, theme, theme.recess()) : theme.recess();
        int border = borderSpec != null ? WidgetSupport.resolveColor(borderSpec, theme, theme.borderStrong()) : theme.borderStrong();
        int lineColor = colorSpec != null ? WidgetSupport.resolveColor(colorSpec, theme, theme.primary()) : theme.primary();

        if (showFrame) {
            WidgetSupport.drawThemedBox(root, target, atlas, x, y, width, height, bg, border, theme.surface());
        }

        double[] pts = parsePoints(WidgetSupport.resolveText(values, state, player));
        String labelText = label == null ? "" : WidgetSupport.resolveText(label, state, player).trim();
        boolean hasHeader = height >= 26 && (!labelText.isEmpty() || (showLatest && pts.length > 0));
        if (hasHeader) {
            int hy = y + 3;
            if (WidgetSupport.yInBounds(root, target, hy)) {
                int latestReserve = 0;
                if (showLatest && pts.length > 0) {
                    String latest = WidgetSupport.formatNumber(pts[pts.length - 1], false);
                    target.drawMicro(latest, x + width - 5, hy, lineColor, shadow, PixelCanvas.Align.RIGHT);
                    latestReserve = DialogFonts.measureMicro(latest) + 6;
                }
                if (!labelText.isEmpty()) {
                    int maxW = Math.max(0, width - 10 - latestReserve);
                    String fitted = DialogFonts.truncateMicro(labelText, maxW);
                    if (!fitted.isEmpty()) {
                        target.drawMicro(fitted, x + 5, hy, theme.textSecondary(), shadow, PixelCanvas.Align.LEFT);
                    }
                }
            }
        }

        int px0 = x + 4;
        int py0 = y + (hasHeader ? 12 : 4);
        int pw = Math.max(8, width - 8);
        int ph = Math.max(6, height - (hasHeader ? 16 : 8));
        int baseY = snapEven(py0 + ph - 2);

        if (pts.length == 0) {
            int cy = py0 + Math.max(0, (ph - 8) / 2);
            if (WidgetSupport.yInBounds(root, target, cy)) {
                target.drawMicro("NO DATA", px0 + pw / 2, cy, theme.textDim(), shadow, PixelCanvas.Align.CENTER);
            }
            return;
        }

        double lo = minVal != null ? minVal : Double.POSITIVE_INFINITY;
        double hi = maxVal != null ? maxVal : Double.NEGATIVE_INFINITY;
        if (minVal == null || maxVal == null) {
            for (double v : pts) {
                if (minVal == null && v < lo) lo = v;
                if (maxVal == null && v > hi) hi = v;
            }
        }
        if (hi - lo < 1e-6d) {
            lo -= 0.5d;
            hi += 0.5d;
        }

        int[] sx = new int[pts.length];
        int[] sy = new int[pts.length];
        for (int i = 0; i < pts.length; i++) {
            double tx = pts.length == 1 ? 0.5d : (double) i / (double) (pts.length - 1);
            double ty = Math.clamp((pts[i] - lo) / (hi - lo), 0.0d, 1.0d);
            sx[i] = px0 + (int) Math.round(tx * (pw - 2));
            sy[i] = Math.clamp(snapEven(py0 + (int) Math.round((1.0d - ty) * (ph - 2))), py0 & ~1, baseY);
        }

        int areaColor = ThemePalette.blend(bg, lineColor, 0.25d);
        if (pts.length == 1) {
            WidgetSupport.drawIconIfBound(root, target, atlas, "px_2", sx[0], sy[0], lineColor);
            return;
        }

        for (int i = 0; i < pts.length - 1; i++) {
            int x0 = sx[i], y0 = sy[i], x1 = sx[i + 1], y1 = sy[i + 1];
            double dist = Math.hypot(x1 - x0, y1 - y0);
            int steps = Math.max(1, (int) Math.round(dist / 2.0d));
            for (int s = 0; s <= steps; s++) {
                double t = (double) s / (double) steps;
                int px = (int) Math.round(x0 + (x1 - x0) * t);
                int py = snapEven((int) Math.round(y0 + (y1 - y0) * t));
                if (fillArea && s % 2 == 0) {
                    for (int fy = py + 2; fy <= baseY; fy += 2) {
                        WidgetSupport.drawIconIfBound(root, target, atlas, "px_2", px, fy, areaColor);
                    }
                }
                WidgetSupport.drawIconIfBound(root, target, atlas, "px_2", px, py, lineColor);
            }
        }

        if (showDots) {
            for (int i = 0; i < pts.length; i++) {
                boolean last = i == pts.length - 1;
                WidgetSupport.drawIconIfBound(root, target, atlas, "px_2", sx[i], sy[i],
                    last ? theme.text() : lineColor);
            }
        }
    }

    private static double[] parsePoints(String raw) {
        if (raw == null || raw.isBlank()) return new double[0];
        String[] parts = raw.split("[,\\s]+");
        List<Double> list = new ArrayList<>(parts.length);
        for (String p : parts) {
            if (p.isBlank()) continue;
            try {
                double d = Double.parseDouble(p.trim());
                if (Double.isFinite(d)) list.add(d);
            } catch (NumberFormatException ignored) {}
        }
        double[] out = new double[list.size()];
        for (int i = 0; i < list.size(); i++) out[i] = list.get(i);
        return out;
    }
}
