package dev.kowa.dialogui.skript.elements.effects;

import ch.njol.skript.doc.Description;
import ch.njol.skript.doc.Name;
import ch.njol.skript.doc.Since;
import ch.njol.skript.lang.Effect;
import ch.njol.skript.lang.Expression;
import ch.njol.skript.lang.SkriptParser.ParseResult;
import ch.njol.util.Kleenean;
import dev.kowa.dialogui.DialogUI;
import dev.kowa.dialogui.skript.DialogSkriptService;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.jetbrains.annotations.Nullable;
import org.skriptlang.skript.registration.SyntaxInfo;
import org.skriptlang.skript.registration.SyntaxRegistry;

@Name("Run DialogUI Action")
@Description("Executes any DialogUI action chain (such as set_state, toast, confirm, open_menu, or sound) for one or more players.")
@Since("3.2.0")
public class EffRunDialogAction extends Effect {

    public static void register(SyntaxRegistry registry) {
        registry.register(SyntaxRegistry.EFFECT, SyntaxInfo.builder(EffRunDialogAction.class)
            .supplier(EffRunDialogAction::new)
            .addPatterns(
                "(run|execute) dialogui action %string% for %players%",
                "(run|execute) dialogui action %string% on %players%"
            )
            .build());
    }

    private Expression<String> actionExpr;
    private Expression<Player> playersExpr;

    @Override
    @SuppressWarnings("unchecked")
    public boolean init(Expression<?>[] expressions, int matchedPattern, Kleenean isDelayed, ParseResult parseResult) {
        actionExpr = (Expression<String>) expressions[0];
        playersExpr = (Expression<Player>) expressions[1];
        return true;
    }

    @Override
    protected void execute(Event event) {
        if (!DialogUI.isAvailable()) return;
        String action = actionExpr.getSingle(event);
        if (action == null || action.isBlank()) return;
        DialogSkriptService service = DialogSkriptService.get();
        for (Player player : playersExpr.getArray(event)) {
            if (service != null) service.runAction(player, action);
            else DialogUI.engine().runAction(player, action);
        }
    }

    @Override
    public String toString(@Nullable Event event, boolean debug) {
        return "run dialogui action " + actionExpr.toString(event, debug) + " for " + playersExpr.toString(event, debug);
    }
}
