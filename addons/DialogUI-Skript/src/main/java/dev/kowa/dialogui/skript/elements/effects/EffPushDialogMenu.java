package dev.kowa.dialogui.skript.elements.effects;

import ch.njol.skript.Skript;
import ch.njol.skript.doc.Description;
import ch.njol.skript.doc.Name;
import ch.njol.skript.doc.Since;
import ch.njol.skript.lang.Effect;
import ch.njol.skript.lang.Expression;
import ch.njol.skript.lang.KeyProviderExpression;
import ch.njol.skript.lang.KeyedValue;
import ch.njol.skript.lang.SkriptParser.ParseResult;
import ch.njol.util.Kleenean;
import dev.kowa.dialogui.DialogUI;
import dev.kowa.dialogui.skript.DialogSkriptService;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.jetbrains.annotations.Nullable;
import org.skriptlang.skript.registration.SyntaxInfo;
import org.skriptlang.skript.registration.SyntaxRegistry;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

@Name("Push DialogUI Menu")
@Description("Pushes a DialogUI menu onto each player's navigation stack so 'go back in dialogui' returns to the previous menu.")
@Since("3.2.0")
public class EffPushDialogMenu extends Effect {

    public static void register(SyntaxRegistry registry) {
        registry.register(SyntaxRegistry.EFFECT, SyntaxInfo.builder(EffPushDialogMenu.class)
            .supplier(EffPushDialogMenu::new)
            .addPattern("push [the] dialogui menu %string% (to|for) %players% [with state %-objects%]")
            .build());
    }

    private Expression<String> menuIdExpr;
    private Expression<Player> playersExpr;
    private Expression<?> stateExpr;

    @Override
    @SuppressWarnings("unchecked")
    public boolean init(Expression<?>[] expressions, int matchedPattern, Kleenean isDelayed, ParseResult parseResult) {
        menuIdExpr = (Expression<String>) expressions[0];
        playersExpr = (Expression<Player>) expressions[1];
        stateExpr = expressions[2];
        if (stateExpr != null && !KeyProviderExpression.canReturnKeys(stateExpr)) {
            Skript.error("The menu state must be a keyed expression such as a list variable {_state::*} or keyed {_list::*}.");
            return false;
        }
        return true;
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    protected void execute(Event event) {
        if (!DialogUI.isAvailable()) return;
        String menuId = menuIdExpr.getSingle(event);
        if (menuId == null) return;
        Map<String, Object> state = null;
        if (stateExpr != null) {
            state = new LinkedHashMap<>();
            Iterator<KeyedValue<?>> iterator = (Iterator) ((KeyProviderExpression<?>) stateExpr).keyedIterator(event);
            while (iterator.hasNext()) {
                KeyedValue<?> value = iterator.next();
                state.put(value.key(), value.value());
            }
        }
        DialogSkriptService service = DialogSkriptService.get();
        for (Player player : playersExpr.getArray(event)) {
            try {
                if (service != null) service.pushMenu(player, menuId, state);
                else DialogUI.engine().pushMenu(player, menuId, state);
            } catch (IllegalArgumentException ex) {
                error(ex.getMessage());
                return;
            }
        }
    }

    @Override
    public String toString(@Nullable Event event, boolean debug) {
        return "push dialogui menu " + menuIdExpr.toString(event, debug) + " for " + playersExpr.toString(event, debug);
    }
}
