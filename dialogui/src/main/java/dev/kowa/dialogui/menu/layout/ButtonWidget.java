package dev.kowa.dialogui.menu.layout;

import dev.kowa.dialogui.api.ThemePalette;
import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.canvas.ShaderEffect;
import dev.kowa.dialogui.menu.ActionRules;
import dev.kowa.dialogui.menu.YamlMenu;
import dev.kowa.dialogui.menu.widget.Widget;
import dev.kowa.dialogui.menu.widget.WidgetSupport;
import dev.kowa.dialogui.pack.DialogFonts;
import dev.kowa.dialogui.pack.SpriteAtlas;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.Map;

/**
 * Declarative one-line themed clickable button ({@code type: button}).
 * Supports {@code primary}, {@code secondary} (default), {@code gold}, {@code success}, and
 * {@code danger} variants derived live from the active {@link ThemePalette}, plus an optional
 * {@code active:} condition expression that promotes secondary buttons to the active border style.
 */
public final class ButtonWidget implements Widget {

    private final String id;
    private final YamlMenu.Val xVal;
    private final YamlMenu.Val yVal;
    private final YamlMenu.Val widthVal;
    private final int height;
    private final boolean autoWidth;
    private final int padX;
    private final int minWidth;
    private final int maxWidth;
    private final YamlMenu.Val label;
    private final YamlMenu.Val action;
    private final String variant;
    private final YamlMenu.Condition activeCondition;
    private final String icon;
    private final boolean micro;
    private final ShaderEffect effect;
    private final YamlMenu.Val tooltip;
    private final YamlMenu.Condition when;

    private ButtonWidget(String id, YamlMenu.Val xVal, YamlMenu.Val yVal, YamlMenu.Val widthVal, int height,
                         boolean autoWidth, int padX, int minWidth, int maxWidth,
                         YamlMenu.Val label, YamlMenu.Val action,
                         String variant, YamlMenu.Condition activeCondition, String icon, boolean micro,
                         ShaderEffect effect, YamlMenu.Val tooltip, YamlMenu.Condition when) {
        this.id = (id == null || id.isBlank()) ? null : id.trim();
        this.xVal = xVal;
        this.yVal = yVal;
        this.widthVal = widthVal;
        this.height = height;
        this.autoWidth = autoWidth;
        this.padX = padX;
        this.minWidth = minWidth;
        this.maxWidth = maxWidth;
        this.label = label;
        this.action = action;
        this.variant = variant;
        this.activeCondition = activeCondition;
        this.icon = icon;
        this.micro = micro;
        this.effect = effect == null ? ShaderEffect.NONE : effect;
        this.tooltip = tooltip;
        this.when = when;
    }

    /** Parses a {@code type: button} YAML element map. */
    public static ButtonWidget parse(Map<?, ?> m, int canvasHeight) {
        if (m == null) throw new IllegalArgumentException("button widget requires a mapping");
        YamlMenu.Val xVal = WidgetSupport.valInt(WidgetSupport.str(m, "x", "0"), 0);
        YamlMenu.Val yVal = WidgetSupport.valInt(WidgetSupport.str(m, "y", "0"), 0);
        String rawW = WidgetSupport.str(m, "width", "100").trim();
        boolean autoWidth = "auto".equalsIgnoreCase(rawW);
        YamlMenu.Val widthVal = autoWidth ? WidgetSupport.valInt("100", 100) : WidgetSupport.valInt(rawW, 100);
        int padX = Math.max(2, WidgetSupport.num(m, "pad-x", WidgetSupport.num(m, "padding", 8)));
        int minWidth = Math.max(8, WidgetSupport.num(m, "min-width", 24));
        int maxWidth = Math.max(minWidth, WidgetSupport.num(m, "max-width", 400));
        int height = Math.max(1, WidgetSupport.num(m, "height", 20));

        Object labelRaw = m.get("label");
        if (labelRaw == null) labelRaw = m.get("text");
        YamlMenu.Val label = WidgetSupport.valStr(labelRaw == null ? "" : String.valueOf(labelRaw));
        String actionRaw = ActionRules.compileOnClick(m.get("on-click"), WidgetSupport.str(m, "action", "noop"),
            "btn_" + xVal.intVal() + "_" + yVal.intVal());
        YamlMenu.Val action = WidgetSupport.valStr(actionRaw == null ? "noop" : actionRaw);
        String variantRaw = WidgetSupport.str(m, "variant", null);
        if (variantRaw == null || variantRaw.isBlank()) variantRaw = WidgetSupport.str(m, "tone", "secondary");
        String variant = normalizeVariant(variantRaw);

        String activeRaw = WidgetSupport.str(m, "active", null);
        YamlMenu.Condition activeCondition = activeRaw == null || activeRaw.isBlank()
            ? null : YamlMenu.Condition.parse(activeRaw);

        String iconRaw = WidgetSupport.str(m, "icon", null);
        String icon = iconRaw == null || iconRaw.isBlank() ? null : iconRaw.trim();

        Object microRaw = m.get("micro");
        boolean micro = microRaw != null ? WidgetSupport.bool(m, "micro", height <= 18) : height <= 18;

        YamlMenu.Val tooltip = m.get("tooltip") == null
            ? null : WidgetSupport.valStr(WidgetSupport.str(m, "tooltip", ""));
        YamlMenu.Condition when = YamlMenu.Condition.parse(WidgetSupport.str(m, "when", null));
        String elId = WidgetSupport.str(m, "id", null);
        ShaderEffect effect = ShaderEffect.parse(WidgetSupport.str(m, "effect", null));
        return new ButtonWidget(elId, xVal, yVal, widthVal, height, autoWidth, padX, minWidth, maxWidth,
            label, action, variant, activeCondition, icon, micro, effect, tooltip, when);
    }

    private static String normalizeVariant(String raw) {
        if (raw == null) return "secondary";
        String v = raw.trim().toLowerCase(Locale.ROOT);
        return switch (v) {
            case "primary", "accent", "info" -> "primary";
            case "gold", "warn", "warning" -> "gold";
            case "success", "ok", "green" -> "success";
            case "danger", "error", "red" -> "danger";
            case "secondary", "default" -> "secondary";
            default -> "secondary";
        };
    }

    @Override
    public YamlMenu.Condition when() {
        return when;
    }

    @Override
    public void contributeToAtlas(SpriteAtlas atlas, int baseOffsetY, int canvasWidth, int canvasHeight,
                                  ChildHost host) {
        int absY = baseOffsetY + yVal.intVal();
        if (autoWidth || widthVal.dyn() || yVal.dyn()) {
            WidgetSupport.registerUniversalNineSliceBoxYs(atlas, Math.max(24, widthVal.intVal()), height, absY);
            if (!autoWidth && !widthVal.dyn()) {
                WidgetSupport.registerHitbox(atlas, Math.max(1, widthVal.intVal()), height, absY);
            } else {
                // Pre-register a default hitbox size for static auto-label fallback
                String raw = label != null ? label.raw() : "";
                int estW = measureAutoWidth(raw, false);
                WidgetSupport.registerHitbox(atlas, estW, height, absY);
            }
        } else {
            int w = Math.max(1, widthVal.intVal());
            WidgetSupport.registerThemedBox(atlas, w, height, absY);
            WidgetSupport.registerHitbox(atlas, w, height, absY);
        }
        if (icon != null) {
            WidgetSupport.bindIconYs(atlas, absY + (height - 8) / 2);
        }
    }

    private int measureAutoWidth(String labelText, boolean bold) {
        int textW = (labelText == null || labelText.isEmpty()) ? 0
            : (micro ? DialogFonts.measureMicro(labelText) : DialogFonts.measure(labelText, bold));
        int iconExtra = icon != null ? (textW > 0 ? 12 : 8) : 0;
        return Math.clamp(textW + iconExtra + padX * 2, minWidth, maxWidth);
    }

    @Override
    public void renderBase(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                           Map<String, Object> state, Player player, long tick, ChildHost host) {
        if (when != null && !when.test(state, player)) return;

        ThemePalette theme = WidgetSupport.resolveTheme(state);
        boolean active = activeCondition != null && activeCondition.test(state, player);

        int fillRgb;
        int borderRgb;
        int sheenRgb;
        int textRgb;
        boolean bold;
        boolean shadow;
        switch (variant) {
            case "primary" -> {
                fillRgb = theme.primary();
                borderRgb = theme.primary();
                sheenRgb = theme.primarySoft();
                textRgb = theme.onAccent();
                bold = true;
                shadow = false;
            }
            case "gold" -> {
                fillRgb = theme.gold();
                borderRgb = theme.gold();
                sheenRgb = theme.gold();
                textRgb = theme.onAccent();
                bold = true;
                shadow = false;
            }
            case "success" -> {
                fillRgb = theme.success();
                borderRgb = theme.success();
                sheenRgb = theme.success();
                textRgb = theme.onAccent();
                bold = true;
                shadow = false;
            }
            case "danger" -> {
                fillRgb = ThemePalette.blend(theme.recess(), theme.danger(), theme.light() ? 0.14 : 0.22);
                borderRgb = theme.danger();
                sheenRgb = theme.danger();
                textRgb = theme.danger();
                bold = true;
                shadow = theme.textShadow();
            }
            default -> {
                fillRgb = active
                    ? ThemePalette.blend(theme.elevated(), theme.primary(), theme.light() ? 0.14 : 0.20)
                    : theme.elevated();
                borderRgb = active ? theme.borderActive() : theme.borderStrong();
                sheenRgb = theme.sheen();
                textRgb = active ? theme.primary() : theme.text();
                bold = active;
                shadow = theme.textShadow();
            }
        }

        int x = xVal.asInt(state);
        int y = yVal.asInt(state);
        String labelText = WidgetSupport.resolveText(label, state, player);
        if (id != null && state != null) {
            Object textOv = state.get(YamlMenu.ELEMENT_OVERRIDE_PREFIX + id + ".text");
            if (textOv != null) {
                labelText = WidgetSupport.resolveText(WidgetSupport.valStr(String.valueOf(textOv)), state, player);
            }
            Object colorOv = state.get(YamlMenu.ELEMENT_OVERRIDE_PREFIX + id + ".color");
            if (colorOv != null) {
                String rawCol = String.valueOf(colorOv).trim();
                if (!rawCol.isEmpty()) textRgb = WidgetSupport.resolveColor(rawCol, theme, textRgb);
            }
        }
        int width = autoWidth ? measureAutoWidth(labelText, bold) : Math.max(1, widthVal.asInt(state));
        if (effect != ShaderEffect.NONE) {
            borderRgb = ShaderEffect.encode(borderRgb, effect);
            if (effect == ShaderEffect.WAVE || effect == ShaderEffect.RAINBOW) {
                textRgb = ShaderEffect.encode(textRgb, effect);
            }
        }

        WidgetSupport.drawThemedBox(root, target, atlas, x, y, width, height,
            fillRgb, borderRgb, sheenRgb);

        int textY = y + (height - 8) / 2;
        int iconY = y + (height - 8) / 2;

        if (icon == null) {
            if (!labelText.isEmpty()) {
                int maxW = Math.max(0, width - 8);
                String fitted = micro
                    ? DialogFonts.truncateMicro(labelText, maxW)
                    : DialogFonts.truncate(labelText, maxW, bold);
                if (!fitted.isEmpty() && WidgetSupport.yInBounds(root, target, textY)) {
                    if (micro) {
                        target.drawMicro(fitted, x + width / 2, textY, textRgb, shadow,
                            PixelCanvas.Align.CENTER);
                    } else {
                        target.drawText(fitted, x + width / 2, textY, textRgb, bold, shadow,
                            PixelCanvas.Align.CENTER);
                    }
                }
            }
        } else {
            int maxTextWidth = Math.max(0, width - 20);
            String fitted = labelText.isEmpty() ? "" : (micro
                ? DialogFonts.truncateMicro(labelText, maxTextWidth)
                : DialogFonts.truncate(labelText, maxTextWidth, bold));
            int textWidth = fitted.isEmpty() ? 0
                : (micro ? DialogFonts.measureMicro(fitted) : DialogFonts.measure(fitted, bold));
            int iconGap = fitted.isEmpty() ? 0 : 4;
            int contentWidth = 8 + iconGap + textWidth;
            int startX = x + (width - contentWidth) / 2;
            WidgetSupport.drawIconIfBound(root, target, atlas, icon, startX, iconY, textRgb);
            if (!fitted.isEmpty() && WidgetSupport.yInBounds(root, target, textY)) {
                int labelX = startX + 8 + iconGap;
                if (micro) {
                    target.drawMicro(fitted, labelX, textY, textRgb, shadow, PixelCanvas.Align.LEFT);
                } else {
                    target.drawText(fitted, labelX, textY, textRgb, bold, shadow, PixelCanvas.Align.LEFT);
                }
            }
        }

        String actionId = WidgetSupport.resolveText(action, state, player);
        Component tip = resolveTooltip(tooltip, state, player);
        WidgetSupport.addHitbox(root, target, atlas, x, y, width, height, actionId, tip);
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
