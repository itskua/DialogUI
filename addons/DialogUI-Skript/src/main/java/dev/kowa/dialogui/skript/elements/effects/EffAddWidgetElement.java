package dev.kowa.dialogui.skript.elements.effects;

import ch.njol.skript.doc.Description;
import ch.njol.skript.doc.Name;
import ch.njol.skript.doc.Since;
import ch.njol.skript.lang.Effect;
import ch.njol.skript.lang.Expression;
import ch.njol.skript.lang.SkriptParser.ParseResult;
import ch.njol.skript.util.LiteralUtils;
import ch.njol.util.Kleenean;
import dev.kowa.dialogui.skript.model.ScriptMenu;
import org.bukkit.event.Event;
import org.jetbrains.annotations.Nullable;
import org.skriptlang.skript.registration.SyntaxInfo;
import org.skriptlang.skript.registration.SyntaxRegistry;

import java.util.LinkedHashMap;
import java.util.Map;

@Name("Add DialogUI Widget Element")
@Description("Adds high-level themed DialogUI widgets (button, toggle, slider, item_slot, scroll_list, radial_ring) to a Skript dialoguimenu builder.")
@Since("3.2.0")
public class EffAddWidgetElement extends Effect {

    public static void register(SyntaxRegistry registry) {
        registry.register(SyntaxRegistry.EFFECT, SyntaxInfo.builder(EffAddWidgetElement.class)
            .supplier(EffAddWidgetElement::new)
            .addPatterns(
                "add [a] dialogui button %string% to %dialoguimenu% at x %object% and y %object% with width %number% and height %number% [with variant %-string%] [with action %-string%] [with id %-string%] [when %-string%]",
                "add [a] dialogui toggle %string% to %dialoguimenu% at x %object% and y %object% [with label %-string%] [with width %-number%] [on change %-string%] [when %-string%]",
                "add [a] dialogui slider %string% from %number% to %number% to %dialoguimenu% at x %object% and y %object% [with width %-number%] [with step %-number%] [with label %-string%] [on change %-string%] [when %-string%]",
                "add [a] dialogui item[ ]slot %string% to %dialoguimenu% at x %object% and y %object% [with rarity %-string%] [with badge %-string%] [with action %-string%] [when %-string%]",
                "add [a] dialogui scroll[ ]list from %string% to %dialoguimenu% at x %object% and y %object% with width %number% and height %number% [with key %-string%] [with action %-string%] [when %-string%]",
                "add [a] dialogui radial[ ]ring %string% of %number% to %dialoguimenu% at x %object% and y %object% [with size %-number%] [with label %-string%] [when %-string%]"
            )
            .build());
    }

    private int pattern;
    private Expression<ScriptMenu> menuExpr;
    private Expression<?> xExpr, yExpr;
    private Expression<String> str0, str1, str2, str3, str4;
    private Expression<Number> num0, num1, num2, num3;

    @Override
    @SuppressWarnings("unchecked")
    public boolean init(Expression<?>[] e, int matchedPattern, Kleenean isDelayed, ParseResult parseResult) {
        pattern = matchedPattern;
        switch (matchedPattern) {
            case 0 -> { // button
                str0 = (Expression<String>) e[0]; // label
                menuExpr = (Expression<ScriptMenu>) e[1];
                xExpr = LiteralUtils.defendExpression(e[2]);
                yExpr = LiteralUtils.defendExpression(e[3]);
                num0 = (Expression<Number>) e[4]; // width
                num1 = (Expression<Number>) e[5]; // height
                str1 = (Expression<String>) e[6]; // variant
                str2 = (Expression<String>) e[7]; // action
                str3 = (Expression<String>) e[8]; // id
                str4 = (Expression<String>) e[9]; // when
            }
            case 1 -> { // toggle
                str0 = (Expression<String>) e[0]; // state-key
                menuExpr = (Expression<ScriptMenu>) e[1];
                xExpr = LiteralUtils.defendExpression(e[2]);
                yExpr = LiteralUtils.defendExpression(e[3]);
                str1 = (Expression<String>) e[4]; // label
                num0 = (Expression<Number>) e[5]; // width
                str2 = (Expression<String>) e[6]; // on-change
                str3 = (Expression<String>) e[7]; // when
            }
            case 2 -> { // slider
                str0 = (Expression<String>) e[0]; // state-key
                num0 = (Expression<Number>) e[1]; // min
                num1 = (Expression<Number>) e[2]; // max
                menuExpr = (Expression<ScriptMenu>) e[3];
                xExpr = LiteralUtils.defendExpression(e[4]);
                yExpr = LiteralUtils.defendExpression(e[5]);
                num2 = (Expression<Number>) e[6]; // width
                num3 = (Expression<Number>) e[7]; // step
                str1 = (Expression<String>) e[8]; // label
                str2 = (Expression<String>) e[9]; // on-change
                str3 = (Expression<String>) e[10]; // when
            }
            case 3 -> { // item_slot
                str0 = (Expression<String>) e[0]; // material / custom item spec
                menuExpr = (Expression<ScriptMenu>) e[1];
                xExpr = LiteralUtils.defendExpression(e[2]);
                yExpr = LiteralUtils.defendExpression(e[3]);
                str1 = (Expression<String>) e[4]; // rarity
                str2 = (Expression<String>) e[5]; // badge
                str3 = (Expression<String>) e[6]; // action
                str4 = (Expression<String>) e[7]; // when
            }
            case 4 -> { // scroll_list
                str0 = (Expression<String>) e[0]; // source
                menuExpr = (Expression<ScriptMenu>) e[1];
                xExpr = LiteralUtils.defendExpression(e[2]);
                yExpr = LiteralUtils.defendExpression(e[3]);
                num0 = (Expression<Number>) e[4]; // width
                num1 = (Expression<Number>) e[5]; // height
                str1 = (Expression<String>) e[6]; // key
                str2 = (Expression<String>) e[7]; // action
                str3 = (Expression<String>) e[8]; // when
            }
            case 5 -> { // radial_ring
                str0 = (Expression<String>) e[0]; // value
                num0 = (Expression<Number>) e[1]; // max
                menuExpr = (Expression<ScriptMenu>) e[2];
                xExpr = LiteralUtils.defendExpression(e[3]);
                yExpr = LiteralUtils.defendExpression(e[4]);
                num1 = (Expression<Number>) e[5]; // size
                str1 = (Expression<String>) e[6]; // label
                str2 = (Expression<String>) e[7]; // when
            }
            default -> { return false; }
        }
        return LiteralUtils.canInitSafely(xExpr, yExpr);
    }

    @Override
    protected void execute(Event event) {
        ScriptMenu menu = menuExpr.getSingle(event);
        String x = EffectSupport.text(xExpr, event);
        String y = EffectSupport.text(yExpr, event);
        if (menu == null || x == null || y == null) return;
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("x", x);
        props.put("y", y);
        try {
            switch (pattern) {
                case 0 -> {
                    String label = str0.getSingle(event);
                    Number w = num0.getSingle(event);
                    Number h = num1.getSingle(event);
                    if (label == null || w == null || h == null) return;
                    props.put("label", label);
                    props.put("width", w.intValue());
                    props.put("height", h.intValue());
                    putStr(props, "variant", str1, event);
                    putStr(props, "action", str2, event);
                    putStr(props, "id", str3, event);
                    putStr(props, "when", str4, event);
                    menu.addWidgetElement("button", props);
                }
                case 1 -> {
                    String key = str0.getSingle(event);
                    if (key == null) return;
                    props.put("key", key);
                    putStr(props, "label", str1, event);
                    if (num0 != null && num0.getSingle(event) != null) props.put("width", num0.getSingle(event).intValue());
                    putStr(props, "on-change", str2, event);
                    putStr(props, "when", str3, event);
                    menu.addWidgetElement("toggle", props);
                }
                case 2 -> {
                    String key = str0.getSingle(event);
                    Number min = num0.getSingle(event);
                    Number max = num1.getSingle(event);
                    if (key == null || min == null || max == null) return;
                    props.put("key", key);
                    props.put("min", min.intValue());
                    props.put("max", max.intValue());
                    if (num2 != null && num2.getSingle(event) != null) props.put("width", num2.getSingle(event).intValue());
                    if (num3 != null && num3.getSingle(event) != null) props.put("step", num3.getSingle(event).intValue());
                    putStr(props, "label", str1, event);
                    putStr(props, "on-change", str2, event);
                    putStr(props, "when", str3, event);
                    menu.addWidgetElement("slider", props);
                }
                case 3 -> {
                    String mat = str0.getSingle(event);
                    if (mat == null) return;
                    props.put("material", mat);
                    putStr(props, "rarity", str1, event);
                    putStr(props, "badge", str2, event);
                    putStr(props, "action", str3, event);
                    putStr(props, "when", str4, event);
                    menu.addWidgetElement("item_slot", props);
                }
                case 4 -> {
                    String source = str0.getSingle(event);
                    Number w = num0.getSingle(event);
                    Number h = num1.getSingle(event);
                    if (source == null || w == null || h == null) return;
                    props.put("source", source);
                    props.put("width", w.intValue());
                    props.put("height", h.intValue());
                    putStr(props, "key", str1, event);
                    putStr(props, "action", str2, event);
                    putStr(props, "when", str3, event);
                    menu.addWidgetElement("scroll_list", props);
                }
                case 5 -> {
                    String value = str0.getSingle(event);
                    Number max = num0.getSingle(event);
                    if (value == null || max == null) return;
                    props.put("value", value);
                    props.put("max", max.intValue());
                    if (num1 != null && num1.getSingle(event) != null) props.put("size", num1.getSingle(event).intValue());
                    putStr(props, "label", str1, event);
                    putStr(props, "when", str2, event);
                    menu.addWidgetElement("radial_ring", props);
                }
            }
        } catch (IllegalArgumentException ex) {
            error(ex.getMessage());
        }
    }

    private static void putStr(Map<String, Object> props, String key, @Nullable Expression<String> expr, Event event) {
        if (expr == null) return;
        String val = expr.getSingle(event);
        if (val != null && !val.isBlank()) props.put(key, val);
    }

    @Override
    public String toString(@Nullable Event event, boolean debug) {
        return "add dialogui widget to " + menuExpr.toString(event, debug);
    }
}
