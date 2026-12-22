package dev.kowa.dialogui.skript.elements.expressions;

import ch.njol.skript.Skript;
import ch.njol.skript.doc.Description;
import ch.njol.skript.doc.Name;
import ch.njol.skript.doc.Since;
import ch.njol.skript.lang.Expression;
import ch.njol.skript.lang.SkriptParser.ParseResult;
import ch.njol.skript.lang.util.SimpleExpression;
import ch.njol.util.Kleenean;
import dev.kowa.dialogui.api.DialogClickEvent;
import org.bukkit.event.Event;
import org.jetbrains.annotations.Nullable;
import org.skriptlang.skript.registration.SyntaxInfo;
import org.skriptlang.skript.registration.SyntaxRegistry;

@Name("DialogUI Submitted Input")
@Description("Reads a submitted native dialog input value by key inside a 'dialogui click' event.")
@Since("3.2.0")
public class ExprDialogInput extends SimpleExpression<Object> {

    public static void register(SyntaxRegistry registry) {
        registry.register(SyntaxRegistry.EXPRESSION, SyntaxInfo.Expression.builder(ExprDialogInput.class, Object.class)
            .supplier(ExprDialogInput::new)
            .addPattern("[the] dialogui input %string%")
            .build());
    }

    private Expression<String> keyExpr;

    @Override
    @SuppressWarnings("unchecked")
    public boolean init(Expression<?>[] expressions, int matchedPattern, Kleenean isDelayed, ParseResult parseResult) {
        if (!getParser().isCurrentEvent(DialogClickEvent.class)) {
            Skript.error("'dialogui input' can only be used inside a 'dialogui click' event.");
            return false;
        }
        keyExpr = (Expression<String>) expressions[0];
        return true;
    }

    @Override
    protected Object @Nullable [] get(Event event) {
        if (!(event instanceof DialogClickEvent click)) return null;
        String key = keyExpr.getSingle(event);
        if (key == null || key.isBlank()) return null;
        Object val = click.getInputs().get(key);
        return val == null ? null : new Object[]{val};
    }

    @Override
    public boolean isSingle() { return true; }

    @Override
    public Class<?> getReturnType() { return Object.class; }

    @Override
    public String toString(@Nullable Event event, boolean debug) {
        return "dialogui input " + keyExpr.toString(event, debug);
    }
}
