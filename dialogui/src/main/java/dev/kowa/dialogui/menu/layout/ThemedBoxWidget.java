package dev.kowa.dialogui.menu.layout;

import dev.kowa.dialogui.api.ThemePalette;
import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.canvas.ShaderEffect;
import dev.kowa.dialogui.menu.ActionRules;
import dev.kowa.dialogui.menu.YamlMenu;
import dev.kowa.dialogui.menu.widget.Widget;
import dev.kowa.dialogui.menu.widget.WidgetSupport;
import dev.kowa.dialogui.pack.SpriteAtlas;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

import java.util.Map;

/**
 * Themed rounded panel/box widget ({@code type: box}) whose fill, border, and sheen resolve from
 * the active {@link ThemePalette} using declarative color specs ({@code $token}, {@code #RRGGBB},
 * or {@code 0xRRGGBB}). Optionally acts as a full-rect clickable hitbox with tooltip.
 */
public final class ThemedBoxWidget implements Widget {

    private final YamlMenu.Val xVal;
    private final YamlMenu.Val yVal;
    private final YamlMenu.Val widthVal;
    private final YamlMenu.Val heightVal;
    private final boolean autoWidth;
    private final YamlMenu.Val textVal;
    private final int padX;
    private final int minWidth;
    private final int maxWidth;
    private final String tone;
    private final String fillSpec;
    private final String borderSpec;
    private final String sheenSpec;
    private final ShaderEffect effect;
    private final YamlMenu.Val action;
    private final YamlMenu.Val tooltip;
    private final YamlMenu.Condition when;

    private ThemedBoxWidget(YamlMenu.Val xVal, YamlMenu.Val yVal, YamlMenu.Val widthVal, YamlMenu.Val heightVal,
                            boolean autoWidth, YamlMenu.Val textVal, int padX, int minWidth, int maxWidth,
                            String tone, String fillSpec, String borderSpec, String sheenSpec, ShaderEffect effect,
                            YamlMenu.Val action, YamlMenu.Val tooltip, YamlMenu.Condition when) {
        this.xVal = xVal;
        this.yVal = yVal;
        this.widthVal = widthVal;
        this.heightVal = heightVal;
        this.autoWidth = autoWidth;
        this.textVal = textVal;
        this.padX = padX;
        this.minWidth = minWidth;
        this.maxWidth = maxWidth;
        this.tone = tone;
        this.fillSpec = fillSpec;
        this.borderSpec = borderSpec;
        this.sheenSpec = sheenSpec;
        this.effect = effect == null ? ShaderEffect.NONE : effect;
        this.action = action;
        this.tooltip = tooltip;
        this.when = when;
    }

    /** Parses a {@code type: box} YAML element map. */
    public static ThemedBoxWidget parse(Map<?, ?> m, int canvasHeight) {
        if (m == null) throw new IllegalArgumentException("box widget requires a mapping");
        YamlMenu.Val xVal = WidgetSupport.valInt(WidgetSupport.str(m, "x", "0"), 0);
        YamlMenu.Val yVal = WidgetSupport.valInt(WidgetSupport.str(m, "y", "0"), 0);
        String rawW = WidgetSupport.str(m, "width", "100").trim();
        boolean autoWidth = "auto".equalsIgnoreCase(rawW);
        YamlMenu.Val widthVal = autoWidth ? WidgetSupport.valInt("100", 100) : WidgetSupport.valInt(rawW, 100);
        YamlMenu.Val heightVal = WidgetSupport.valInt(WidgetSupport.str(m, "height", "20"), 20);
        Object rawText = m.get("text") != null ? m.get("text") : m.get("label");
        YamlMenu.Val textVal = rawText == null ? null : WidgetSupport.valStr(String.valueOf(rawText));
        int padX = Math.max(2, WidgetSupport.num(m, "pad-x", WidgetSupport.num(m, "padding", 6)));
        int minWidth = Math.max(8, WidgetSupport.num(m, "min-width", 20));
        int maxWidth = Math.max(minWidth, WidgetSupport.num(m, "max-width", 400));
        String toneRaw = WidgetSupport.str(m, "tone", null);
        String tone = toneRaw == null || toneRaw.isBlank() ? null : toneRaw.trim().toLowerCase(java.util.Locale.ROOT);
        String fillSpec = optionalColorSpec(m, "fill");
        String borderSpec = optionalColorSpec(m, "border");
        String sheenSpec = optionalColorSpec(m, "sheen");
        ShaderEffect effect = ShaderEffect.parse(WidgetSupport.str(m, "effect", null));
        String compiledBoxAction = ActionRules.compileOnClick(m.get("on-click"),
            m.get("action") == null ? null : WidgetSupport.str(m, "action", ""), "box_" + xVal.intVal() + "_" + yVal.intVal());
        YamlMenu.Val action = compiledBoxAction == null ? null : WidgetSupport.valStr(compiledBoxAction);
        YamlMenu.Val tooltip = m.get("tooltip") == null
            ? null : WidgetSupport.valStr(WidgetSupport.str(m, "tooltip", ""));
        YamlMenu.Condition when = YamlMenu.Condition.parse(WidgetSupport.str(m, "when", null));
        return new ThemedBoxWidget(xVal, yVal, widthVal, heightVal, autoWidth, textVal, padX, minWidth, maxWidth,
            tone, fillSpec, borderSpec, sheenSpec, effect, action, tooltip, when);
    }

    private static String optionalColorSpec(Map<?, ?> m, String key) {
        String raw = WidgetSupport.str(m, key, null);
        return raw == null || raw.isBlank() ? null : raw.trim();
    }

    @Override
    public YamlMenu.Condition when() {
        return when;
    }

    @Override
    public void contributeToAtlas(SpriteAtlas atlas, int baseOffsetY, int canvasWidth, int canvasHeight,
                                  ChildHost host) {
        int absY = baseOffsetY + yVal.intVal();
        int h = Math.max(1, heightVal.intVal());
        if (autoWidth || widthVal.dyn() || heightVal.dyn() || yVal.dyn()) {
            WidgetSupport.registerUniversalNineSliceBoxYs(atlas, Math.max(20, widthVal.intVal()), h, absY);
            if (action != null && !autoWidth && !widthVal.dyn()) {
                WidgetSupport.registerHitbox(atlas, Math.max(1, widthVal.intVal()), h, absY);
            }
        } else {
            int w = Math.max(1, widthVal.intVal());
            WidgetSupport.registerThemedBox(atlas, w, h, absY);
            if (action != null) {
                WidgetSupport.registerHitbox(atlas, w, h, absY);
            }
        }
    }

    @Override
    public void renderBase(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                           Map<String, Object> state, Player player, long tick, ChildHost host) {
        if (when != null && !when.test(state, player)) return;
        ThemePalette theme = WidgetSupport.resolveTheme(state);
        int baseFill = theme.surface();
        int baseBorder = theme.border();
        int baseSheen = theme.sheen();
        if (tone != null) {
            switch (tone) {
                case "surface", "default" -> {}
                case "surface_alt", "alt" -> baseFill = theme.surfaceAlt();
                case "elevated" -> { baseFill = theme.elevated(); baseBorder = theme.borderStrong(); }
                case "recess", "recessed", "inset" -> { baseFill = theme.recess(); baseSheen = theme.surface(); }
                case "epic", "purple" -> {
                    double fillMix = theme.light() ? 0.14d : 0.16d;
                    double sheenMix = theme.light() ? 0.20d : 0.22d;
                    baseFill = ThemePalette.blend(theme.recess(), theme.epic(), fillMix);
                    baseBorder = theme.epic();
                    baseSheen = ThemePalette.blend(theme.recess(), theme.epic(), sheenMix);
                }
                default -> {
                    WidgetSupport.TonePalette tp = WidgetSupport.tonePalette(theme, tone);
                    baseFill = tp.fill();
                    baseBorder = tp.border();
                    baseSheen = tp.sheen();
                }
            }
        }
        int fillRgb = fillSpec != null ? WidgetSupport.resolveColor(fillSpec, theme, baseFill) : baseFill;
        int borderRgb = borderSpec != null ? WidgetSupport.resolveColor(borderSpec, theme, baseBorder) : baseBorder;
        int sheenRgb = sheenSpec != null ? WidgetSupport.resolveColor(sheenSpec, theme, baseSheen) : baseSheen;
        if (effect != ShaderEffect.NONE) {
            borderRgb = ShaderEffect.encode(borderRgb, effect);
            if (effect == ShaderEffect.SHIMMER || effect == ShaderEffect.PULSE) {
                sheenRgb = ShaderEffect.encode(sheenRgb, effect);
            }
        }

        int x = xVal.asInt(state);
        int y = yVal.asInt(state);
        int height = Math.max(1, heightVal.asInt(state));
        String resolvedText = textVal == null ? "" : WidgetSupport.resolveText(textVal, state, player);
        int width;
        if (autoWidth) {
            int tw = resolvedText.isEmpty() ? 0 : dev.kowa.dialogui.pack.DialogFonts.measure(resolvedText, false);
            width = Math.clamp(tw + padX * 2, minWidth, maxWidth);
        } else {
            width = Math.max(1, widthVal.asInt(state));
        }

        WidgetSupport.drawThemedBox(root, target, atlas, x, y, width, height, fillRgb, borderRgb, sheenRgb);

        if (!resolvedText.isEmpty()) {
            int textY = y + Math.max(0, (height - 8) / 2);
            if (WidgetSupport.yInBounds(root, target, textY)) {
                target.drawText(resolvedText, x + width / 2, textY, theme.text(), false, theme.textShadow(), PixelCanvas.Align.CENTER);
            }
        }

        if (action != null) {
            String actionId = WidgetSupport.resolveText(action, state, player);
            Component tip = resolveTooltip(tooltip, state, player);
            WidgetSupport.addHitbox(root, target, atlas, x, y, width, height, actionId, tip);
        }
    }

    private static Component resolveTooltip(YamlMenu.Val val, Map<String, Object> state, Player player) {
        if (val == null) return null;
        String text = WidgetSupport.resolveText(val, state, player);
        if (text == null || text.isEmpty()) return null;
        int len = text.length();
        Component out = null;
        int start = 0;
        for (int i = 0; i <= len; i++) {
            if (i == len || text.charAt(i) == '\n') {
                String line = text.substring(start, i);
                if (line.endsWith("\r")) line = line.substring(0, line.length() - 1);
                Component part = Component.text(line);
                out = out == null ? part : out.append(Component.newline()).append(part);
                start = i + 1;
            }
        }
        return out;
    }
}
