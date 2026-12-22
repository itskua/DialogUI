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

@Name("Pop DialogUI Menu")
@Description("Navigates back to the previous DialogUI menu on the player's history stack (or closes if empty).")
@Since("3.2.0")
public class EffPopDialogMenu extends Effect {

    public static void register(SyntaxRegistry registry) {
        registry.register(SyntaxRegistry.EFFECT, SyntaxInfo.builder(EffPopDialogMenu.class)
            .supplier(EffPopDialogMenu::new)
            .addPatterns(
                "go back in dialogui for %players%",
                "pop [the] dialogui menu for %players%"
            )
            .build());
    }

    private Expression<Player> playersExpr;

    @Override
    @SuppressWarnings("unchecked")
    public boolean init(Expression<?>[] expressions, int matchedPattern, Kleenean isDelayed, ParseResult parseResult) {
        playersExpr = (Expression<Player>) expressions[0];
        return true;
    }

    @Override
    protected void execute(Event event) {
        if (!DialogUI.isAvailable()) return;
        DialogSkriptService service = DialogSkriptService.get();
        for (Player player : playersExpr.getArray(event)) {
            if (service != null) service.popMenu(player);
            else DialogUI.engine().popMenu(player);
        }
    }

    @Override
    public String toString(@Nullable Event event, boolean debug) {
        return "go back in dialogui for " + playersExpr.toString(event, debug);
    }
}
