package dev.kowa.dialogui.skript.elements.effects;

import ch.njol.skript.doc.Description;
import ch.njol.skript.doc.Name;
import ch.njol.skript.doc.Since;
import ch.njol.skript.lang.Effect;
import ch.njol.skript.lang.Expression;
import ch.njol.skript.lang.SkriptParser.ParseResult;
import ch.njol.skript.util.LiteralUtils;
import ch.njol.util.Kleenean;
import dev.kowa.dialogui.DialogUI;
import dev.kowa.dialogui.skript.DialogSkriptService;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.jetbrains.annotations.Nullable;
import org.skriptlang.skript.registration.SyntaxInfo;
import org.skriptlang.skript.registration.SyntaxRegistry;

@Name("Set DialogUI Element Override")
@Description("Imperatively updates the text, visibility, or color of an identified DialogUI element (id:) for one or more players, or clears its overrides.")
@Since("3.2.0")
public class EffSetDialogElement extends Effect {

    public static void register(SyntaxRegistry registry) {
        registry.register(SyntaxRegistry.EFFECT, SyntaxInfo.builder(EffSetDialogElement.class)
            .supplier(EffSetDialogElement::new)
            .addPatterns(
                "set dialogui element %string% (:text|:visible|:color) to %object% for %players%",
                "clear dialogui element %string% override[s] for %players%"
            )
            .build());
    }

    private boolean clear;
    private String property;
    private Expression<String> elementIdExpr;
    private Expression<?> valueExpr;
    private Expression<Player> playersExpr;

    @Override
    @SuppressWarnings("unchecked")
    public boolean init(Expression<?>[] expressions, int matchedPattern, Kleenean isDelayed, ParseResult parseResult) {
        clear = matchedPattern == 1;
        elementIdExpr = (Expression<String>) expressions[0];
        if (clear) {
            playersExpr = (Expression<Player>) expressions[1];
            property = "clear";
            return true;
        }
        valueExpr = LiteralUtils.defendExpression(expressions[1]);
        playersExpr = (Expression<Player>) expressions[2];
        if (!LiteralUtils.canInitSafely(valueExpr)) return false;
        property = parseResult.hasTag("visible") ? "visible"
            : (parseResult.hasTag("color") ? "color" : "text");
        return true;
    }

    @Override
    protected void execute(Event event) {
        if (!DialogUI.isAvailable()) return;
        String elementId = elementIdExpr.getSingle(event);
        if (elementId == null || elementId.isBlank()) return;
        DialogSkriptService service = DialogSkriptService.get();
        if (clear) {
            for (Player player : playersExpr.getArray(event)) {
                if (service != null) service.clearElementOverride(player, elementId);
                else DialogUI.engine().clearElementOverride(player, elementId);
            }
            return;
        }
        Object raw = valueExpr.getSingle(event);
        for (Player player : playersExpr.getArray(event)) {
            switch (property) {
                case "visible" -> {
                    boolean vis = raw instanceof Boolean b ? b : (raw != null && Boolean.parseBoolean(String.valueOf(raw).trim()));
                    if (service != null) service.setElementVisible(player, elementId, vis);
                    else DialogUI.engine().setElementVisible(player, elementId, vis);
                }
                case "color" -> {
                    String col = raw == null ? null : String.valueOf(raw);
                    if (service != null) service.setElementColor(player, elementId, col);
                    else DialogUI.engine().setElementColor(player, elementId, col);
                }
                default -> {
                    String txt = raw == null ? null : String.valueOf(raw);
                    if (service != null) service.setElementText(player, elementId, txt);
                    else DialogUI.engine().setElementText(player, elementId, txt);
                }
            }
        }
    }

    @Override
    public String toString(@Nullable Event event, boolean debug) {
        if (clear) return "clear dialogui element " + elementIdExpr.toString(event, debug) + " overrides for " + playersExpr.toString(event, debug);
        return "set dialogui element " + elementIdExpr.toString(event, debug) + " " + property + " to " + valueExpr.toString(event, debug) + " for " + playersExpr.toString(event, debug);
    }
}
