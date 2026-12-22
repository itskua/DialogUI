package dev.kowa.dialogui.api;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import java.util.stream.Stream;

/**
 * Thread-safe registry of built-in and user-defined {@link ThemePalette} presets.
 * Built-in IDs are always protected from removal and can be overridden by user YAML files.
 */
public final class ThemeRegistry {

    public record ThemeSounds(String defaultClickSound, String defaultOpenSound) {}

    private final ConcurrentHashMap<String, ThemePalette> themes = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ThemeSounds> themeSounds = new ConcurrentHashMap<>();
    private volatile String defaultThemeId = ThemePalette.defaultTheme().id();

    public ThemeRegistry() {
        seedBuiltIns();
    }

    public ThemePalette defaultTheme() {
        ThemePalette palette = themes.get(defaultThemeId);
        return palette != null ? palette : ThemePalette.defaultTheme();
    }

    public String defaultThemeId() { return defaultThemeId; }

    public synchronized void setDefaultTheme(String id) {
        String normalized = ThemePalette.normalizeId(id);
        if (!normalized.isEmpty() && themes.containsKey(normalized)) {
            defaultThemeId = normalized;
        } else {
            defaultThemeId = ThemePalette.defaultTheme().id();
        }
    }

    public ThemePalette getOrNull(String id) {
        String normalized = ThemePalette.normalizeId(id);
        if (normalized.isEmpty()) return null;
        return themes.get(normalized);
    }

    public ThemePalette getOrDefault(String id) {
        ThemePalette palette = getOrNull(id);
        return palette != null ? palette : defaultTheme();
    }

    /** Returns the optional default click sound configured by theme {@code id}, or {@code null}. */
    public String defaultClickSound(String id) {
        String normalized = ThemePalette.normalizeId(id);
        ThemeSounds s = normalized.isEmpty() ? null : themeSounds.get(normalized);
        return s == null ? null : s.defaultClickSound();
    }

    /** Returns the optional default open sound configured by theme {@code id}, or {@code null}. */
    public String defaultOpenSound(String id) {
        String normalized = ThemePalette.normalizeId(id);
        ThemeSounds s = normalized.isEmpty() ? null : themeSounds.get(normalized);
        return s == null ? null : s.defaultOpenSound();
    }

    public boolean contains(String id) {
        String normalized = ThemePalette.normalizeId(id);
        return !normalized.isEmpty() && themes.containsKey(normalized);
    }

    /** Returns an unmodifiable ordered snapshot: built-ins first in canonical order, then custom IDs alphabetically. */
    public Set<String> ids() {
        LinkedHashSet<String> ordered = new LinkedHashSet<>();
        for (ThemePalette builtIn : ThemePalette.BUILT_INS) {
            String id = builtIn.id();
            if (themes.containsKey(id)) ordered.add(id);
        }
        TreeSet<String> custom = new TreeSet<>();
        for (String id : themes.keySet()) {
            if (ThemePalette.builtInOrNull(id) == null) custom.add(id);
        }
        ordered.addAll(custom);
        return Collections.unmodifiableSet(ordered);
    }

    public Collection<ThemePalette> all() {
        List<ThemePalette> out = new ArrayList<>();
        for (String id : ids()) {
            ThemePalette palette = themes.get(id);
            if (palette != null) out.add(palette);
        }
        return Collections.unmodifiableList(out);
    }

    public synchronized void register(ThemePalette palette) {
        if (palette == null) throw new IllegalArgumentException("Theme palette must not be null");
        themes.put(palette.id(), palette);
    }

    public synchronized boolean unregister(String id) {
        String normalized = ThemePalette.normalizeId(id);
        if (normalized.isEmpty() || ThemePalette.builtInOrNull(normalized) != null) return false;
        boolean removed = themes.remove(normalized) != null;
        if (removed && normalized.equals(defaultThemeId)) defaultThemeId = ThemePalette.defaultTheme().id();
        return removed;
    }

    public synchronized void resetToBuiltIns() {
        seedBuiltIns();
        if (!themes.containsKey(defaultThemeId)) defaultThemeId = ThemePalette.defaultTheme().id();
    }

    /**
     * Resets custom themes to built-ins, then loads sorted {@code *.yml} themes from {@code themesDir}.
     * User files may override a built-in by ID and resolve custom {@code extends:} chains against
     * built-ins plus earlier files. Returns the number of successfully loaded files.
     */
    public synchronized int loadDirectory(Path themesDir, Logger logger) {
        String previousDefault = defaultThemeId;
        seedBuiltIns();
        int loaded = 0;
        if (themesDir == null || !Files.isDirectory(themesDir)) {
            restoreDefault(previousDefault);
            return 0;
        }
        List<Path> files;
        try (Stream<Path> stream = Files.list(themesDir)) {
            files = stream
                .filter(Files::isRegularFile)
                .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".yml"))
                .sorted(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)))
                .toList();
        } catch (IOException ex) {
            warn(logger, "Failed scanning themes directory " + themesDir + ": " + ex.getMessage());
            restoreDefault(previousDefault);
            return 0;
        }
        for (Path file : files) {
            String fileName = file.getFileName() == null ? String.valueOf(file) : file.getFileName().toString();
            try {
                YamlConfiguration cfg = new YamlConfiguration();
                cfg.load(file.toFile());
                String fallbackId = ThemePalette.normalizeId(fileName.toLowerCase(Locale.ROOT).endsWith(".yml")
                    ? fileName.substring(0, fileName.length() - 4) : fileName);
                Object declaredRaw = cfg.get("id");
                String declaredId = ThemePalette.normalizeId(declaredRaw == null ? null : String.valueOf(declaredRaw));
                String id = declaredId.isEmpty() ? fallbackId : declaredId;
                Object extendsValue = cfg.get("extends");
                String extendsRaw = extendsValue == null ? null : String.valueOf(extendsValue).trim();
                ThemePalette base;
                if (extendsRaw != null && !extendsRaw.isBlank()) {
                    ThemePalette extended = getOrNull(extendsRaw);
                    if (extended != null) {
                        base = extended;
                    } else {
                        warn(logger, "Theme '" + fileName + "' extends unknown theme '" + extendsRaw + "'; falling back to default");
                        ThemePalette existing = id.isEmpty() ? null : themes.get(id);
                        base = existing != null ? existing : defaultTheme();
                    }
                } else {
                    ThemePalette existing = id.isEmpty() ? null : themes.get(id);
                    base = existing != null ? existing : defaultTheme();
                }
                ThemePalette palette = ThemePalette.fromConfig(cfg, id, base);
                if (palette == null) continue;
                themes.put(palette.id(), palette);
                String clickSnd = firstNonBlank(cfg.getString("default-click-sound"), cfg.getString("click-sound"), cfg.getString("sounds.default-click"));
                String openSnd = firstNonBlank(cfg.getString("default-open-sound"), cfg.getString("open-sound"), cfg.getString("sounds.default-open"));
                if (clickSnd != null || openSnd != null) {
                    themeSounds.put(palette.id(), new ThemeSounds(clickSnd, openSnd));
                }
                loaded++;
            } catch (Exception ex) {
                warn(logger, "Failed loading theme " + fileName + ": " + ex.getMessage());
            }
        }
        restoreDefault(previousDefault);
        return loaded;
    }

    public ThemePalette resolve(String playerThemeId, String menuThemeId, boolean themeLocked) {
        if (!themeLocked && playerThemeId != null && !playerThemeId.isBlank()) {
            ThemePalette playerTheme = getOrNull(playerThemeId);
            if (playerTheme != null) return playerTheme;
        }
        if (menuThemeId != null && !menuThemeId.isBlank()) {
            ThemePalette menuTheme = getOrNull(menuThemeId);
            if (menuTheme != null) return menuTheme;
        }
        return defaultTheme();
    }

    private void seedBuiltIns() {
        themes.clear();
        themeSounds.clear();
        for (ThemePalette palette : ThemePalette.BUILT_INS) themes.put(palette.id(), palette);
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v.trim();
        }
        return null;
    }

    private void restoreDefault(String previousDefault) {
        if (previousDefault != null && themes.containsKey(previousDefault)) defaultThemeId = previousDefault;
        else defaultThemeId = ThemePalette.defaultTheme().id();
    }

    private static void warn(Logger logger, String message) {
        if (logger == null) return;
        try { logger.warning(message); } catch (Throwable ignored) {}
    }
}
