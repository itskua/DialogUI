package dev.kowa.dialogui.skript.elements.expressions;

import ch.njol.skript.doc.Description;
import ch.njol.skript.doc.Name;
import ch.njol.skript.doc.Since;
import ch.njol.skript.lang.Expression;
import ch.njol.skript.lang.SkriptParser.ParseResult;
import ch.njol.skript.lang.util.SimpleExpression;
import ch.njol.util.Kleenean;
import dev.kowa.dialogui.DialogUI;
import dev.kowa.dialogui.api.DialogEngine;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.jetbrains.annotations.Nullable;
import org.skriptlang.skript.registration.SyntaxInfo;
import org.skriptlang.skript.registration.SyntaxRegistry;

import java.util.ArrayList;
import java.util.List;

@Name("DialogUI Session")
@Description("Returns the active DialogUI session menu id (or session theme/viewport/history depth) of one or more players.")
@Since("3.2.0")
public class ExprDialogSession extends SimpleExpression<String> {

    public static void register(SyntaxRegistry registry) {
        registry.register(SyntaxRegistry.EXPRESSION, SyntaxInfo.Expression.builder(ExprDialogSession.class, String.class)
            .supplier(ExprDialogSession::new)
            .addPatterns(
                "[the] dialogui session [menu] of %players%",
                "%players%'s dialogui session [menu]"
            )
            .build());
    }

    private Expression<Player> players;

    @Override
    @SuppressWarnings("unchecked")
    public boolean init(Expression<?>[] expressions, int matchedPattern, Kleenean isDelayed, ParseResult parseResult) {
        players = (Expression<Player>) expressions[0];
        return true;
    }

    @Override
    protected String[] get(Event event) {
        if (!DialogUI.isAvailable()) return new String[0];
        List<String> out = new ArrayList<>();
        for (Player player : players.getArray(event)) {
            DialogEngine.DialogSession session = DialogUI.engine().session(player);
            if (session != null) out.add(session.menuId());
        }
        return out.toArray(String[]::new);
    }

    @Override
    public boolean isSingle() { return players == null || players.isSingle(); }

    @Override
    public Class<? extends String> getReturnType() { return String.class; }

    @Override
    public String toString(@Nullable Event event, boolean debug) {
        return "dialogui session of " + players.toString(event, debug);
    }
}
