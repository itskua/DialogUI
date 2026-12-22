package dev.kowa.dialogui.api;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * 3-tier scoped state manager backing DialogUI v3.2:
 * <ul>
 *   <li><b>session</b> (default) — per-open-menu ephemeral state</li>
 *   <li><b>{@code player.<key>}</b> — cross-menu persistent per-player state in Bukkit PDC ({@code dialogui:player_vars})</li>
 *   <li><b>{@code global.<key>}</b> — server-wide persistent state saved atomically to {@code global-state.json}</li>
 * </ul>
 * Also honors optional {@code variables.yml} bounds ({@code default}, {@code min}, {@code max}).
 */
public final class StateScopeManager {

    public static final String PLAYER_PREFIX = "player.";
    public static final String GLOBAL_PREFIX = "global.";

    public record VarSpec(String fullKey, Object defaultValue, Double min, Double max) {
        public Object clamp(Object raw) {
            if (raw == null) return defaultValue;
            if (min == null && max == null) return raw;
            Double num = toFiniteDouble(raw);
            if (num == null) return raw;
            double v = num;
            if (min != null && v < min) v = min;
            if (max != null && v > max) v = max;
            if (Math.abs(v - Math.rint(v)) < 1e-9 && Math.abs(v) < Integer.MAX_VALUE) return (int) Math.rint(v);
            return v;
        }
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final NamespacedKey PLAYER_VARS_KEY = createPdcKey("player_vars");

    private final Path globalFile;
    private final Path variablesFile;
    private final Logger logger;

    private final Map<String, Object> globalVars = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, Object>> playerVarsFallback = new ConcurrentHashMap<>();
    private volatile Map<String, VarSpec> specs = Map.of();

    public StateScopeManager(Path dataFolder, Logger logger) {
        this.globalFile = dataFolder == null ? null : dataFolder.resolve("global-state.json");
        this.variablesFile = dataFolder == null ? null : dataFolder.resolve("variables.yml");
        this.logger = logger != null ? logger : Logger.getLogger("DialogUI");
        reloadSpecs();
        loadGlobalState();
    }

    private static NamespacedKey createPdcKey(String key) {
        try { return new NamespacedKey("dialogui", key); }
        catch (Throwable ignored) { return null; }
    }

    public static boolean isPlayerScoped(String key) {
        return key != null && key.length() > PLAYER_PREFIX.length() && key.startsWith(PLAYER_PREFIX);
    }

    public static boolean isGlobalScoped(String key) {
        return key != null && key.length() > GLOBAL_PREFIX.length() && key.startsWith(GLOBAL_PREFIX);
    }

    /** Loads optional {@code plugins/DialogUI/variables.yml} default/min/max bounds. */
    public void reloadSpecs() {
        Map<String, VarSpec> loaded = new LinkedHashMap<>();
        if (variablesFile != null && Files.isRegularFile(variablesFile)) {
            try {
                YamlConfiguration cfg = YamlConfiguration.loadConfiguration(variablesFile.toFile());
                loadSpecSection(cfg.getConfigurationSection("global"), GLOBAL_PREFIX, loaded);
                loadSpecSection(cfg.getConfigurationSection("player"), PLAYER_PREFIX, loaded);
                // Also support flat "global.foo" / "player.bar" top-level keys.
                for (String top : cfg.getKeys(false)) {
                    if ("global".equals(top) || "player".equals(top)) continue;
                    ConfigurationSection sub = cfg.getConfigurationSection(top);
                    if (sub != null) {
                        loaded.put(top, parseSpec(top, sub));
                    }
                }
            } catch (Exception ex) {
                logger.warning("[DialogUI] Failed reading variables.yml: " + ex.getMessage());
            }
        }
        this.specs = Map.copyOf(loaded);
        // Apply global defaults if not already set.
        for (VarSpec spec : loaded.values()) {
            if (isGlobalScoped(spec.fullKey()) && spec.defaultValue() != null) {
                globalVars.putIfAbsent(spec.fullKey().substring(GLOBAL_PREFIX.length()), spec.clamp(spec.defaultValue()));
            }
        }
    }

    private static void loadSpecSection(ConfigurationSection sec, String prefix, Map<String, VarSpec> out) {
        if (sec == null) return;
        for (String name : sec.getKeys(false)) {
            ConfigurationSection sub = sec.getConfigurationSection(name);
            String full = prefix + name;
            if (sub != null) {
                out.put(full, parseSpec(full, sub));
            } else {
                out.put(full, new VarSpec(full, sec.get(name), null, null));
            }
        }
    }

    private static VarSpec parseSpec(String fullKey, ConfigurationSection sub) {
        Object def = sub.get("default");
        Double min = sub.contains("min") ? toFiniteDouble(sub.get("min")) : null;
        Double max = sub.contains("max") ? toFiniteDouble(sub.get("max")) : null;
        if (min != null && max != null && min > max) { double t = min; min = max; max = t; }
        return new VarSpec(fullKey, def, min, max);
    }

    public Object applySpecBounds(String fullKey, Object value) {
        VarSpec spec = specs.get(fullKey);
        return spec == null ? value : spec.clamp(value);
    }

    // ---- Global State (Server-Wide Atomic JSON) ----

    public Map<String, Object> globalSnapshot() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(globalVars));
    }

    public Object getGlobal(String key) {
        String clean = stripPrefix(key, GLOBAL_PREFIX);
        if (clean == null) return null;
        Object val = globalVars.get(clean);
        if (val != null) return val;
        VarSpec spec = specs.get(GLOBAL_PREFIX + clean);
        return spec != null ? spec.defaultValue() : null;
    }

    public Object setGlobal(String key, Object value) {
        String clean = stripPrefix(key, GLOBAL_PREFIX);
        if (clean == null) return null;
        if (value == null) {
            globalVars.remove(clean);
            saveGlobalState();
            return null;
        }
        Object normalized = applySpecBounds(GLOBAL_PREFIX + clean, normalizeScalar(value));
        globalVars.put(clean, normalized);
        saveGlobalState();
        return normalized;
    }

    public void clearGlobal(String key) {
        String clean = stripPrefix(key, GLOBAL_PREFIX);
        if (clean == null) return;
        globalVars.remove(clean);
        saveGlobalState();
    }

    public void injectGlobalInto(Map<String, Object> targetState) {
        if (targetState == null) return;
        for (VarSpec spec : specs.values()) {
            if (isGlobalScoped(spec.fullKey()) && spec.defaultValue() != null) {
                targetState.putIfAbsent(spec.fullKey(), spec.defaultValue());
            }
        }
        for (Map.Entry<String, Object> e : globalVars.entrySet()) {
            targetState.put(GLOBAL_PREFIX + e.getKey(), e.getValue());
        }
    }

    public synchronized void loadGlobalState() {
        if (globalFile == null || !Files.isRegularFile(globalFile)) return;
        try {
            String json = Files.readString(globalFile, StandardCharsets.UTF_8);
            if (json.isBlank()) return;
            Map<String, Object> parsed = GSON.fromJson(json, new TypeToken<Map<String, Object>>() {}.getType());
            if (parsed != null) {
                globalVars.clear();
                for (Map.Entry<String, Object> e : parsed.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null) {
                        globalVars.put(e.getKey(), normalizeScalar(e.getValue()));
                    }
                }
            }
        } catch (Exception ex) {
            logger.warning("[DialogUI] Failed loading global-state.json: " + ex.getMessage());
        }
    }

    public synchronized void saveGlobalState() {
        if (globalFile == null) return;
        try {
            Files.createDirectories(globalFile.getParent());
            Path tmp = globalFile.resolveSibling("global-state.json.tmp");
            Files.writeString(tmp, GSON.toJson(new TreeMap<>(globalVars)), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, globalFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp, globalFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            logger.warning("[DialogUI] Failed saving global-state.json: " + ex.getMessage());
        }
    }

    // ---- Cross-Menu Player State (Bukkit PDC + Headless Fallback) ----

    public Map<String, Object> loadPlayerVars(Player player) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (VarSpec spec : specs.values()) {
            if (isPlayerScoped(spec.fullKey()) && spec.defaultValue() != null) {
                out.put(spec.fullKey().substring(PLAYER_PREFIX.length()), spec.defaultValue());
            }
        }
        if (player == null) return out;
        Map<String, Object> stored = readPlayerPdcMap(player);
        if (stored != null) {
            for (Map.Entry<String, Object> e : stored.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    out.put(e.getKey(), normalizeScalar(e.getValue()));
                }
            }
        }
        return out;
    }

    public void injectPlayerInto(Player player, Map<String, Object> targetState) {
        if (targetState == null) return;
        for (Map.Entry<String, Object> e : loadPlayerVars(player).entrySet()) {
            targetState.put(PLAYER_PREFIX + e.getKey(), e.getValue());
        }
    }

    public Object getPlayerVar(Player player, String key) {
        String clean = stripPrefix(key, PLAYER_PREFIX);
        if (clean == null) return null;
        return loadPlayerVars(player).get(clean);
    }

    public Object setPlayerVar(Player player, String key, Object value) {
        String clean = stripPrefix(key, PLAYER_PREFIX);
        if (player == null || clean == null) return null;
        Map<String, Object> stored = readPlayerPdcMap(player);
        Map<String, Object> next = stored == null ? new LinkedHashMap<>() : new LinkedHashMap<>(stored);
        Object result;
        if (value == null) {
            next.remove(clean);
            result = null;
        } else {
            result = applySpecBounds(PLAYER_PREFIX + clean, normalizeScalar(value));
            next.put(clean, result);
        }
        writePlayerPdcMap(player, next);
        return result;
    }

    public void clearPlayerVar(Player player, String key) {
        setPlayerVar(player, key, null);
    }

    private Map<String, Object> readPlayerPdcMap(Player player) {
        if (PLAYER_VARS_KEY != null) {
            try {
                String json = player.getPersistentDataContainer().get(PLAYER_VARS_KEY, PersistentDataType.STRING);
                if (json != null && !json.isBlank()) {
                    return GSON.fromJson(json, new TypeToken<Map<String, Object>>() {}.getType());
                }
            } catch (Throwable ignored) {}
        }
        UUID uid = safeUuid(player);
        return uid == null ? null : playerVarsFallback.get(uid);
    }

    private void writePlayerPdcMap(Player player, Map<String, Object> data) {
        boolean savedPdc = false;
        if (PLAYER_VARS_KEY != null) {
            try {
                if (data.isEmpty()) player.getPersistentDataContainer().remove(PLAYER_VARS_KEY);
                else player.getPersistentDataContainer().set(PLAYER_VARS_KEY, PersistentDataType.STRING, GSON.toJson(data));
                savedPdc = true;
            } catch (Throwable ignored) {}
        }
        if (!savedPdc) {
            UUID uid = safeUuid(player);
            if (uid != null) {
                if (data.isEmpty()) playerVarsFallback.remove(uid);
                else playerVarsFallback.put(uid, new LinkedHashMap<>(data));
            }
        }
    }

    private static UUID safeUuid(Player player) {
        try { return player == null ? null : player.getUniqueId(); }
        catch (Throwable ignored) { return null; }
    }

    private static String stripPrefix(String key, String prefix) {
        if (key == null || key.isBlank()) return null;
        String t = key.trim();
        if (t.startsWith(prefix)) t = t.substring(prefix.length());
        return t.isEmpty() ? null : t;
    }

    private static Object normalizeScalar(Object v) {
        if (v instanceof Double d && Double.isFinite(d) && Math.abs(d - Math.rint(d)) < 1e-9 && Math.abs(d) < Integer.MAX_VALUE) {
            return (int) Math.rint(d);
        }
        return v;
    }

    private static Double toFiniteDouble(Object v) {
        if (v == null) return null;
        if (v instanceof Number n) {
            double d = n.doubleValue();
            return Double.isFinite(d) ? d : null;
        }
        try {
            double d = Double.parseDouble(String.valueOf(v).trim());
            return Double.isFinite(d) ? d : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
