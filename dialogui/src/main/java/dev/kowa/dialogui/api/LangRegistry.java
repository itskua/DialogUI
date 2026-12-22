package dev.kowa.dialogui.api;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import java.util.stream.Stream;

/**
 * Per-player localization registry loaded from {@code plugins/DialogUI/lang/<locale>.yml}.
 * <p>
 * Resolves {@code {lang.<key>}} placeholders dynamically using the player's locale with an automatic
 * fallback chain ({@code es_mx -> es -> en_us}), paired seamlessly with DialogUI's Latin-1 and custom
 * TTF font compilers.
 */
public final class LangRegistry {

    /** Reserved internal render-state key holding the active {@link LangRegistry}. */
    public static final String STATE_KEY = "__dialogui_lang";
    /** Public state key exposing the player's active normalized locale (e.g. {@code "en_us"}, {@code "es_es"}). */
    public static final String LOCALE_STATE_KEY = "locale";
    public static final String DEFAULT_LOCALE = "en_us";

    private final Map<String, Map<String, String>> bundles = new ConcurrentHashMap<>();
    private final Map<UUID, String> playerOverrides = new ConcurrentHashMap<>();
    private volatile String defaultLocale = DEFAULT_LOCALE;

    public LangRegistry() {}

    /** Normalizes any locale string ({@code "es-MX"}, {@code "EN_US"}, {@code "fr"}) to lowercase underscore form. */
    public static String normalizeLocale(String raw) {
        if (raw == null || raw.isBlank()) return DEFAULT_LOCALE;
        return raw.trim().toLowerCase(Locale.ROOT).replace('-', '_');
    }

    /** Sets the server fallback locale (defaults to {@code en_us}). */
    public void setDefaultLocale(String locale) {
        this.defaultLocale = normalizeLocale(locale);
    }

    public String defaultLocale() {
        return defaultLocale;
    }

    /** Registers or merges a flat translation map for {@code locale}. */
    public void registerBundle(String locale, Map<String, String> entries) {
        if (locale == null || locale.isBlank() || entries == null) return;
        String norm = normalizeLocale(locale);
        Map<String, String> target = bundles.computeIfAbsent(norm, k -> new ConcurrentHashMap<>());
        for (Map.Entry<String, String> e : entries.entrySet()) {
            if (e.getKey() != null && !e.getKey().isBlank() && e.getValue() != null) {
                target.put(e.getKey().trim(), e.getValue());
            }
        }
    }

    /** Loads all {@code *.yml} locale bundles from {@code langDir}, replacing previously loaded bundles. */
    public void loadDirectory(Path langDir, Logger logger) {
        Map<String, Map<String, String>> loaded = new ConcurrentHashMap<>();
        if (langDir != null && Files.isDirectory(langDir)) {
            try (Stream<Path> walk = Files.list(langDir)) {
                walk.filter(Files::isRegularFile)
                    .filter(p -> {
                        String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
                        return n.endsWith(".yml") || n.endsWith(".yaml");
                    })
                    .sorted()
                    .forEach(p -> {
                        String fileLocale = normalizeLocale(
                            p.getFileName().toString().replaceFirst("\\.ya?ml$", ""));
                        try {
                            YamlConfiguration cfg = YamlConfiguration.loadConfiguration(p.toFile());
                            Map<String, String> flat = new ConcurrentHashMap<>();
                            flattenSection(cfg, "", flat);
                            loaded.put(fileLocale, flat);
                        } catch (Exception ex) {
                            if (logger != null) {
                                logger.warning("[DialogUI] Failed loading lang file " + p.getFileName() + ": " + ex.getMessage());
                            }
                        }
                    });
            } catch (IOException ex) {
                if (logger != null) logger.warning("[DialogUI] Failed scanning lang directory: " + ex.getMessage());
            }
        }
        bundles.clear();
        bundles.putAll(loaded);
    }

    private static void flattenSection(ConfigurationSection sec, String prefix, Map<String, String> out) {
        if (sec == null) return;
        for (String key : sec.getKeys(false)) {
            Object val = sec.get(key);
            String fullKey = prefix.isEmpty() ? key : (prefix + "." + key);
            if (val instanceof ConfigurationSection nested) {
                flattenSection(nested, fullKey, out);
            } else if (val != null) {
                out.put(fullKey, String.valueOf(val));
            }
        }
    }

    /** Returns an unmodifiable set of all currently loaded locale IDs. */
    public Set<String> locales() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(bundles.keySet()));
    }

    /** Returns an immutable snapshot of all loaded locale translation maps. */
    public Map<String, Map<String, String>> snapshotBundles() {
        Map<String, Map<String, String>> out = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, String>> e : bundles.entrySet()) {
            out.put(e.getKey(), Collections.unmodifiableMap(new LinkedHashMap<>(e.getValue())));
        }
        return Collections.unmodifiableMap(out);
    }

    /** Sets an explicit per-player locale override (pass {@code null} or blank to revert to client locale). */
    public void setPlayerLocale(Player player, String locale) {
        if (player == null) return;
        UUID uid;
        try { uid = player.getUniqueId(); } catch (Throwable ignored) { return; }
        if (uid == null) return;
        if (locale == null || locale.isBlank()) playerOverrides.remove(uid);
        else playerOverrides.put(uid, normalizeLocale(locale));
    }

    /** Clears any stored per-player locale override on disconnect. */
    public void clearPlayerOverride(UUID uid) {
        if (uid != null) playerOverrides.remove(uid);
    }

    /** Resolves the normalized active locale for {@code player} (override -> client locale -> default). */
    public String resolveLocale(Player player) {
        if (player != null) {
            try {
                UUID uid = player.getUniqueId();
                if (uid != null) {
                    String ov = playerOverrides.get(uid);
                    if (ov != null && !ov.isBlank()) return ov;
                }
            } catch (Throwable ignored) {}
            try {
                Locale loc = player.locale();
                if (loc != null) {
                    String lang = loc.getLanguage();
                    String country = loc.getCountry();
                    if (lang != null && !lang.isBlank()) {
                        String combined = (country != null && !country.isBlank())
                            ? (lang + "_" + country) : lang;
                        return normalizeLocale(combined);
                    }
                }
            } catch (Throwable ignored) {}
        }
        return defaultLocale;
    }

    /** Looks up {@code key} for {@code locale} using the fallback chain {@code <lang>_<country> -> <lang> -> <defaultLocale>}. */
    public String get(String locale, String key) {
        if (key == null || key.isBlank()) return null;
        String norm = normalizeLocale(locale);
        Map<String, String> exact = bundles.get(norm);
        if (exact != null && exact.containsKey(key)) return exact.get(key);
        int under = norm.indexOf('_');
        if (under > 0) {
            String baseLang = norm.substring(0, under);
            Map<String, String> base = bundles.get(baseLang);
            if (base != null && base.containsKey(key)) return base.get(key);
            // Also check any regional bundle sharing the same base language if no bare base exists
            for (Map.Entry<String, Map<String, String>> e : bundles.entrySet()) {
                if (e.getKey().startsWith(baseLang + "_") && e.getValue().containsKey(key)) {
                    return e.getValue().get(key);
                }
            }
        }
        Map<String, String> fallback = bundles.get(defaultLocale);
        if (fallback != null && fallback.containsKey(key)) return fallback.get(key);
        return null;
    }

    /** Looks up {@code key} for {@code player}'s active locale. */
    public String get(Player player, String key) {
        return get(resolveLocale(player), key);
    }

    /** Looks up {@code key} for {@code locale}, returning {@code key} if no bundle defines it. */
    public String getOrKey(String locale, String key) {
        String val = get(locale, key);
        return val != null ? val : (key == null ? "" : key);
    }

    /** Resolves a {@code lang.<key>} lookup from render {@code state}, returning {@code null} if not found. */
    public static String resolveFromState(Map<String, Object> state, String fullKey) {
        if (state == null || fullKey == null || !fullKey.startsWith("lang.")) return null;
        Object direct = state.get(fullKey);
        if (direct != null) return String.valueOf(direct);
        String subKey = fullKey.substring(5);
        if (subKey.isEmpty()) return null;
        Object regObj = state.get(STATE_KEY);
        if (regObj instanceof LangRegistry reg) {
            Object locObj = state.get(LOCALE_STATE_KEY);
            String loc = locObj == null ? reg.defaultLocale() : String.valueOf(locObj);
            return reg.get(loc, subKey);
        }
        return null;
    }
}
