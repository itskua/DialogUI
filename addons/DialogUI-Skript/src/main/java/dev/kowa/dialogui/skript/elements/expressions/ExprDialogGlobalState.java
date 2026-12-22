package dev.kowa.dialogui.skript.elements.expressions;

import ch.njol.skript.classes.Changer;
import ch.njol.skript.doc.Description;
import ch.njol.skript.doc.Name;
import ch.njol.skript.doc.Since;
import ch.njol.skript.lang.Expression;
import ch.njol.skript.lang.SkriptParser.ParseResult;
import ch.njol.skript.lang.util.SimpleExpression;
import ch.njol.util.Kleenean;
import ch.njol.util.coll.CollectionUtils;
import dev.kowa.dialogui.DialogUI;
import org.bukkit.event.Event;
import org.jetbrains.annotations.Nullable;
import org.skriptlang.skript.registration.SyntaxInfo;
import org.skriptlang.skript.registration.SyntaxRegistry;

@Name("DialogUI Global State")
@Description("Reads, modifies, or clears a persistent server-wide DialogUI global state variable (auto-broadcasting live refreshes to viewers).")
@Since("3.2.0")
public class ExprDialogGlobalState extends SimpleExpression<Object> {

    public static void register(SyntaxRegistry registry) {
        registry.register(SyntaxRegistry.EXPRESSION, SyntaxInfo.Expression.builder(ExprDialogGlobalState.class, Object.class)
            .supplier(ExprDialogGlobalState::new)
            .addPattern("[the] dialogui global state %string%")
            .build());
    }

    private Expression<String> keyExpr;

    @Override
    @SuppressWarnings("unchecked")
    public boolean init(Expression<?>[] expressions, int matchedPattern, Kleenean isDelayed, ParseResult parseResult) {
        keyExpr = (Expression<String>) expressions[0];
        return true;
    }

    @Override
    protected Object @Nullable [] get(Event event) {
        if (!DialogUI.isAvailable()) return null;
        String key = keyExpr.getSingle(event);
        if (key == null || key.isBlank()) return null;
        Object val = DialogUI.engine().getGlobalState(key);
        return val == null ? null : new Object[]{val};
    }

    @Override
    public Class<?> @Nullable [] acceptChange(Changer.ChangeMode mode) {
        if (mode == Changer.ChangeMode.SET || mode == Changer.ChangeMode.DELETE || mode == Changer.ChangeMode.RESET) {
            return CollectionUtils.array(Object.class);
        }
        return null;
    }

    @Override
    public void change(Event event, Object @Nullable [] delta, Changer.ChangeMode mode) {
        if (!DialogUI.isAvailable()) return;
        String key = keyExpr.getSingle(event);
        if (key == null || key.isBlank()) return;
        switch (mode) {
            case SET -> {
                Object val = delta != null && delta.length > 0 ? delta[0] : null;
                if (val == null) DialogUI.engine().clearGlobalState(key);
                else DialogUI.engine().setGlobalState(key, val);
            }
            case DELETE, RESET -> DialogUI.engine().clearGlobalState(key);
            default -> {}
        }
    }

    @Override
    public boolean isSingle() { return true; }

    @Override
    public Class<?> getReturnType() { return Object.class; }

    @Override
    public String toString(@Nullable Event event, boolean debug) {
        return "dialogui global state " + keyExpr.toString(event, debug);
    }
}
