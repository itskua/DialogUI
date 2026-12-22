package dev.kowa.dialogui.api;

import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;

/**
 * Dynamic data source SPI for declarative YAML widgets ({@code scroll_list}, {@code repeat},
 * and {@code item_grid}) using {@code source: <id>[:<arg>]}.
 * <p>
 * Built-in sources include {@code online_players}, {@code player_inventory}, {@code ender_chest},
 * {@code worlds}, and {@code storage:<vault_id>} (or {@code storage:global:<vault_id>}).
 */
@FunctionalInterface
public interface DataSourceProvider {

    /** Reserved internal state key storing the active {@link Resolver} during menu rendering. */
    String STATE_KEY = "__dialogui_datasources";

    /**
     * Queries rows for the given viewer and optional source argument (the part after {@code :}, or {@code ""}).
     * Each returned map represents one row/slot whose fields are exposed to widgets and {@code repeat} templates.
     */
    List<Map<String, Object>> query(Player player, String argument, Map<String, Object> state);

    /** Functional lookup interface injected into render state by {@link DialogEngine}. */
    @FunctionalInterface
    interface Resolver {
        List<Map<String, Object>> resolve(Player player, String sourceSpec, Map<String, Object> state);
    }

    /** Resolves {@code sourceSpec} using the {@link Resolver} attached to {@code state}, returning an empty list if unavailable. */
    static List<Map<String, Object>> resolveFromState(Map<String, Object> state, Player player, String sourceSpec) {
        if (state == null || sourceSpec == null || sourceSpec.isBlank()) return List.of();
        Object raw = state.get(STATE_KEY);
        if (raw instanceof Resolver resolver) {
            try {
                List<Map<String, Object>> rows = resolver.resolve(player, sourceSpec.trim(), state);
                return rows == null ? List.of() : rows;
            } catch (Throwable ignored) {
                return List.of();
            }
        }
        return List.of();
    }
}
