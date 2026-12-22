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
 * Multi-axis RPG stat radar/spider polygon chart widget ({@code type: radar_chart}) supporting 3–8 axes,
 * concentric guide polygons, dynamic placeholder values, and micro axis labels.
 */
public final class RadarChartWidget implements Widget {

    public record AxisDef(
        YamlMenu.Val label,
        YamlMenu.Val value,
        double max
    ) {}

    private final int x;
    private final int y;
    private final int size;
    private final List<AxisDef> axes;
    private final int rings;
    private final String colorSpec;
    private final String gridSpec;
    private final String bgSpec;
    private final String borderSpec;
    private final boolean showLabels;
    private final boolean showFrame;
    private final YamlMenu.Condition when;

    private RadarChartWidget(int x, int y, int size, List<AxisDef> axes, int rings,
                             String colorSpec, String gridSpec, String bgSpec, String borderSpec,
                             boolean showLabels, boolean showFrame, YamlMenu.Condition when) {
        this.x = x;
        this.y = y;
        this.size = size;
        this.axes = List.copyOf(axes);
        this.rings = rings;
        this.colorSpec = colorSpec;
        this.gridSpec = gridSpec;
        this.bgSpec = bgSpec;
        this.borderSpec = borderSpec;
        this.showLabels = showLabels;
        this.showFrame = showFrame;
        this.when = when;
    }

    public static RadarChartWidget parse(Map<?, ?> m, int canvasHeight) {
        if (m == null) throw new IllegalArgumentException("radar_chart widget requires a mapping");
        int x = WidgetSupport.num(m, "x", 0);
        int y = WidgetSupport.num(m, "y", 0);
        int size = WidgetSupport.num(m, "size", 0);
        if (size <= 0) {
            int w = WidgetSupport.num(m, "width", 110);
            int h = WidgetSupport.num(m, "height", w);
            size = Math.min(w, h);
        }
        size = Math.clamp(size, 64, 220);

        Object rawAxes = m.get("axes");
        if (!(rawAxes instanceof List<?> list) || list.size() < 3) {
            throw new IllegalArgumentException("radar_chart widget requires at least 3 entries in 'axes'");
        }
        List<AxisDef> axes = new ArrayList<>(Math.min(8, list.size()));
        for (int i = 0; i < list.size() && axes.size() < 8; i++) {
            Object entry = list.get(i);
            if (!(entry instanceof Map<?, ?> am)) {
                throw new IllegalArgumentException("radar_chart axes entries must be mappings");
            }
            YamlMenu.Val label = WidgetSupport.valStr(WidgetSupport.str(am, "label", "S" + (i + 1)));
            YamlMenu.Val val = WidgetSupport.valStr(WidgetSupport.str(am, "value", "0"));
            double max = Math.max(1e-6d, WidgetSupport.dbl(am, "max", WidgetSupport.dbl(am, "total", 100.0d)));
            axes.add(new AxisDef(label, val, max));
        }

        int rings = Math.clamp(WidgetSupport.num(m, "rings", 3), 1, 5);
        String colorSpec = optColor(m, "color", "fill");
        String gridSpec = optColor(m, "grid-color", "grid_color");
        String bgSpec = optColor(m, "bg", null);
        String borderSpec = optColor(m, "border", null);
        boolean showLabels = WidgetSupport.bool(m, "show-labels", true);
        boolean showFrame = WidgetSupport.bool(m, "show-frame", false);
        YamlMenu.Condition when = YamlMenu.Condition.parse(WidgetSupport.str(m, "when", null));
        return new RadarChartWidget(x, y, size, axes, rings, colorSpec, gridSpec, bgSpec, borderSpec,
            showLabels, showFrame, when);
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
    public List<AxisDef> axes() { return axes; }

    @Override
    public void contributeToAtlas(SpriteAtlas atlas, int baseOffsetY, int canvasWidth, int canvasHeight, ChildHost host) {
        int absY = baseOffsetY + y;
        if (showFrame) {
            WidgetSupport.registerThemedBox(atlas, width(), height(), absY);
        }
        atlas.registerSmoothBarIcons();
        int minY = Math.max(0, absY & ~1);
        int maxY = Math.min(SpriteAtlas.MAX_CANVAS_HEIGHT - 1, absY + size + 2);
        for (int yy = minY; yy <= maxY; yy += 2) {
            atlas.registerIconYs(yy);
        }
    }

    private int width() { return size; }
    private int height() { return size; }

    @Override
    public void renderBase(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                           Map<String, Object> state, Player player, long tick, ChildHost host) {
        if (when != null && !when.test(state, player)) return;
        ThemePalette theme = WidgetSupport.resolveTheme(state);
        boolean shadow = theme.textShadow();
        int bg = bgSpec != null ? WidgetSupport.resolveColor(bgSpec, theme, theme.recess()) : theme.recess();
        int border = borderSpec != null ? WidgetSupport.resolveColor(borderSpec, theme, theme.borderStrong()) : theme.borderStrong();
        int polyCol = colorSpec != null ? WidgetSupport.resolveColor(colorSpec, theme, theme.primary()) : theme.primary();
        int gridCol = gridSpec != null ? WidgetSupport.resolveColor(gridSpec, theme, theme.borderStrong()) : theme.borderStrong();
        int spokeCol = ThemePalette.blend(bg, gridCol, 0.55d);
        int innerCol = ThemePalette.blend(bg, polyCol, 0.38d);

        if (showFrame) {
            WidgetSupport.drawThemedBox(root, target, atlas, x, y, size, size, bg, border, theme.surface());
        }

        int n = axes.size();
        int cx = x + size / 2;
        int cy = y + size / 2;
        double maxR = Math.max(12.0d, (size / 2.0d) - (showLabels ? 14.0d : 6.0d));

        double[] cos = new double[n];
        double[] sin = new double[n];
        for (int i = 0; i < n; i++) {
            double angle = -Math.PI / 2.0d + (2.0d * Math.PI * i) / n;
            cos[i] = Math.cos(angle);
            sin[i] = Math.sin(angle);
        }

        // Spokes
        for (int i = 0; i < n; i++) {
            int ox = cx + (int) Math.round(cos[i] * maxR);
            int oy = snapEven(cy + (int) Math.round(sin[i] * maxR));
            drawLine(root, target, atlas, cx, snapEven(cy), ox, oy, "px_1", 3, spokeCol);
        }

        // Concentric guide rings
        for (int r = 1; r <= rings; r++) {
            double rr = maxR * ((double) r / (double) rings);
            for (int i = 0; i < n; i++) {
                int j = (i + 1) % n;
                int x0 = cx + (int) Math.round(cos[i] * rr);
                int y0 = snapEven(cy + (int) Math.round(sin[i] * rr));
                int x1 = cx + (int) Math.round(cos[j] * rr);
                int y1 = snapEven(cy + (int) Math.round(sin[j] * rr));
                drawLine(root, target, atlas, x0, y0, x1, y1, "px_1", 3, gridCol);
            }
        }

        // Data vertices
        int[] vx = new int[n];
        int[] vy = new int[n];
        for (int i = 0; i < n; i++) {
            AxisDef ax = axes.get(i);
            double v = parseDouble(WidgetSupport.resolveText(ax.value(), state, player), 0.0d);
            double frac = Math.clamp(v / ax.max(), 0.0d, 1.0d);
            vx[i] = cx + (int) Math.round(cos[i] * maxR * frac);
            vy[i] = snapEven(cy + (int) Math.round(sin[i] * maxR * frac));
        }

        // Subtle inner mid-ring + spokes for polygon volume
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            int mx0 = (cx + vx[i]) / 2;
            int my0 = snapEven((cy + vy[i]) / 2);
            int mx1 = (cx + vx[j]) / 2;
            int my1 = snapEven((cy + vy[j]) / 2);
            drawLine(root, target, atlas, mx0, my0, mx1, my1, "px_2", 3, innerCol);
        }

        // Outer data polygon edges
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            drawLine(root, target, atlas, vx[i], vy[i], vx[j], vy[j], "px_2", 2, polyCol);
        }

        // Data vertex markers
        for (int i = 0; i < n; i++) {
            WidgetSupport.drawIconIfBound(root, target, atlas, "px_2", vx[i], vy[i], theme.text());
        }

        // Axis labels
        if (showLabels) {
            double labelR = maxR + 8.0d;
            for (int i = 0; i < n; i++) {
                String lbl = WidgetSupport.resolveText(axes.get(i).label(), state, player).trim();
                if (lbl.isEmpty()) continue;
                int lx = cx + (int) Math.round(cos[i] * labelR);
                int ly = cy + (int) Math.round(sin[i] * labelR) - 3;
                PixelCanvas.Align align = cos[i] > 0.25d ? PixelCanvas.Align.LEFT
                    : (cos[i] < -0.25d ? PixelCanvas.Align.RIGHT : PixelCanvas.Align.CENTER);
                if (WidgetSupport.yInBounds(root, target, ly)) {
                    String fitted = DialogFonts.truncateMicro(lbl, 36);
                    if (!fitted.isEmpty()) {
                        target.drawMicro(fitted, lx, ly, theme.textSecondary(), shadow, align);
                    }
                }
            }
        }
    }

    private static void drawLine(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                                 int x0, int y0, int x1, int y1, String dotId, int step, int rgb) {
        double dist = Math.hypot(x1 - x0, y1 - y0);
        int segs = dist <= 0.0d ? 0 : Math.max(1, (int) Math.round(dist / Math.max(1, step)));
        for (int i = 0; i <= segs; i++) {
            double t = segs == 0 ? 0.0d : (double) i / (double) segs;
            int px = (int) Math.round(x0 + (x1 - x0) * t);
            int py = snapEven((int) Math.round(y0 + (y1 - y0) * t));
            WidgetSupport.drawIconIfBound(root, target, atlas, dotId, px, py, rgb);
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
