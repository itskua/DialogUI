package dev.kowa.dialogui.api;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Immutable, tintable color contract for a DialogUI theme. Every color field is an opaque-free
 * {@code 0xRRGGBB} RGB integer. Themes can be selected per player/menu via state or loaded from
 * {@code themes/*.yml}, with built-in palettes covering dark, Gilded, parchment-light, ember,
 * emerald, and neutral slate aesthetics.
 */
public record ThemePalette(
    String id,
    String displayName,
    boolean light,
    int bg,
    int surface,
    int surfaceAlt,
    int elevated,
    int recess,
    int sheen,
    int border,
    int borderStrong,
    int borderActive,
    int divider,
    int text,
    int textSecondary,
    int textMuted,
    int textDim,
    int onAccent,
    int primary,
    int primarySoft,
    int success,
    int gold,
    int epic,
    int danger
) {

    public ThemePalette {
        id = normalizeId(id);
        if (id.isEmpty()) throw new IllegalArgumentException("ThemePalette id must not be blank");
        if (displayName == null || displayName.isBlank()) displayName = displayNameFromId(id);
        else displayName = displayName.trim();
        bg &= 0xFFFFFF;
        surface &= 0xFFFFFF;
        surfaceAlt &= 0xFFFFFF;
        elevated &= 0xFFFFFF;
        recess &= 0xFFFFFF;
        sheen &= 0xFFFFFF;
        border &= 0xFFFFFF;
        borderStrong &= 0xFFFFFF;
        borderActive &= 0xFFFFFF;
        divider &= 0xFFFFFF;
        text &= 0xFFFFFF;
        textSecondary &= 0xFFFFFF;
        textMuted &= 0xFFFFFF;
        textDim &= 0xFFFFFF;
        onAccent &= 0xFFFFFF;
        primary &= 0xFFFFFF;
        primarySoft &= 0xFFFFFF;
        success &= 0xFFFFFF;
        gold &= 0xFFFFFF;
        epic &= 0xFFFFFF;
        danger &= 0xFFFFFF;
    }

    public static final String STATE_KEY = "_theme";

    public static final ThemePalette OBSIDIAN_CYAN = new ThemePalette(
        "obsidian_cyan", "Obsidian Cyan", false,
        0x0B0D12, 0x11141C, 0x141822, 0x181D29, 0x0D1017, 0x1E2433,
        0x252C3E, 0x2F3952, 0x4CC9F0, 0x22293B,
        0xF4F6FA, 0xC4CCE0, 0x8C96B2, 0x677290, 0x0B0D12,
        0x4CC9F0, 0x8EE2FB, 0x52D17B, 0xE8A855, 0xB987F5, 0xE06C75
    );

    public static final ThemePalette GILDED_AETHER = new ThemePalette(
        "gilded_aether", "Gilded Aether", false,
        0x120F0C, 0x1B1612, 0x221C16, 0x2A221A, 0x14100C, 0x382D22,
        0x3D3124, 0x584632, 0xE8B454, 0x32271D,
        0xFAF3E3, 0xD8CAB2, 0xA29178, 0x7A6C58, 0x14100B,
        0xE8B454, 0xF7D58A, 0x66C97E, 0xF5C663, 0xC08CFF, 0xE06464
    );

    public static final ThemePalette PARCHMENT_CODEX = new ThemePalette(
        "parchment_codex", "Parchment Codex", true,
        0xDFD2B8, 0xEFE6D2, 0xE6DAC0, 0xF7F1E2, 0xD5C6A7, 0xFAF5E8,
        0xB9A482, 0x8F7754, 0xA8442A, 0xC8B696,
        0x241B12, 0x463726, 0x725E46, 0x8C775C, 0xFAF4E8,
        0xA8442A, 0xC9644A, 0x2E7D4A, 0x9C6510, 0x6D3FB5, 0xB33131
    );

    public static final ThemePalette NETHER_EMBER = new ThemePalette(
        "nether_ember", "Nether Ember", false,
        0x120B0C, 0x1B1113, 0x231518, 0x2C1A1E, 0x140C0E, 0x3B2328,
        0x42252A, 0x5E3339, 0xFF7A3D, 0x351D22,
        0xFCF2EE, 0xDFC5BE, 0xA8847D, 0x7F615B, 0x140A09,
        0xFF7A3D, 0xFFA478, 0x46D3B8, 0xF5C249, 0xD47CFF, 0xF04F5F
    );

    public static final ThemePalette EMERALD_GROVE = new ThemePalette(
        "emerald_grove", "Emerald Grove", false,
        0x0B120F, 0x111C17, 0x15231D, 0x1B2C24, 0x0D1512, 0x243A30,
        0x263E33, 0x355747, 0x4CD98B, 0x1F332A,
        0xEFFAF3, 0xC0DDD0, 0x83A897, 0x5F8171, 0x0A140F,
        0x4CD98B, 0x88EBB4, 0x7FE06B, 0xF0BE5C, 0xB78BFA, 0xE86B6B
    );

    public static final ThemePalette VANILLA_SLATE = new ThemePalette(
        "vanilla_slate", "Vanilla Slate", false,
        0x141416, 0x1E1F22, 0x26272B, 0x2E3036, 0x16171A, 0x3B3E46,
        0x3C3E45, 0x565963, 0x7FA6FF, 0x32343B,
        0xF2F3F5, 0xC9CCD3, 0x8E929C, 0x6A6E78, 0x111216,
        0x7FA6FF, 0xA8C3FF, 0x78D957, 0xF2C94C, 0xC084FC, 0xEB6363
    );

    public static final List<ThemePalette> BUILT_INS = List.of(
        OBSIDIAN_CYAN, GILDED_AETHER, PARCHMENT_CODEX, NETHER_EMBER, EMERALD_GROVE, VANILLA_SLATE);

    public boolean textShadow() { return !light; }

    public static ThemePalette defaultTheme() { return OBSIDIAN_CYAN; }

    public static ThemePalette builtInOrNull(String id) {
        String normalized = normalizeId(id);
        if (normalized.isEmpty()) return null;
        return switch (normalized) {
            case "obsidian_cyan" -> OBSIDIAN_CYAN;
            case "gilded_aether" -> GILDED_AETHER;
            case "parchment_codex" -> PARCHMENT_CODEX;
            case "nether_ember" -> NETHER_EMBER;
            case "emerald_grove" -> EMERALD_GROVE;
            case "vanilla_slate" -> VANILLA_SLATE;
            default -> null;
        };
    }

    /** Lowercases, trims, and maps hyphens/whitespace to underscores without regex overhead. */
    public static String normalizeId(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return "";
        String lower = trimmed.toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(lower.length());
        for (int i = 0, n = lower.length(); i < n; i++) {
            char c = lower.charAt(i);
            if (c == '-' || c == ' ' || Character.isWhitespace(c) || Character.isSpaceChar(c)) sb.append('_');
            else sb.append(c);
        }
        return sb.toString();
    }

    /** Resolves a design token name (optionally prefixed with {@code $} / braced) to its RGB color. */
    public int resolveToken(String tokenName, int fallbackRgb) {
        String canonical = canonicalToken(tokenName);
        if (canonical == null) return fallbackRgb & 0xFFFFFF;
        return tokenValue(this, canonical);
    }

    public static boolean isTokenRef(String spec) {
        if (spec == null) return false;
        String trimmed = spec.trim();
        return !trimmed.isEmpty() && trimmed.charAt(0) == '$';
    }

    /** Returns {@code true} when {@code tokenName} matches a known semantic theme token. */
    public static boolean hasToken(String tokenName) {
        return canonicalToken(tokenName) != null;
    }

    /** Resolves {@code $token}, {@code ${token}}, {@code #RRGGBB}, or {@code 0xRRGGBB} specs to RGB. */
    public int resolveColor(String spec, int fallbackRgb) {
        int fallback = fallbackRgb & 0xFFFFFF;
        if (spec == null) return fallback;
        String trimmed = spec.trim();
        if (trimmed.isEmpty()) return fallback;
        if (trimmed.charAt(0) == '$') {
            String canonical = canonicalFromNormalized(normalizeTokenName(trimmed));
            if (canonical == null) return fallback;
            return tokenValue(this, canonical);
        }
        return parseHexRgb(trimmed, fallback);
    }

    public static ThemePalette fromState(Map<String, Object> state) {
        if (state == null) return OBSIDIAN_CYAN;
        Object direct = state.get(STATE_KEY);
        if (direct instanceof ThemePalette palette) return palette;
        if (direct instanceof String raw) {
            ThemePalette palette = builtInOrNull(raw);
            if (palette != null) return palette;
        }
        Object theme = state.get("theme");
        if (theme instanceof String raw) {
            ThemePalette palette = builtInOrNull(raw);
            if (palette != null) return palette;
        } else if (theme instanceof ThemePalette palette) {
            return palette;
        }
        return OBSIDIAN_CYAN;
    }

    public static ThemePalette fromYaml(Path file) {
        if (file == null) throw new IllegalArgumentException("Theme file must not be null");
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file.toFile());
        String fileName = file.getFileName() == null ? "" : file.getFileName().toString();
        String fallbackId = stripYamlExtension(fileName);
        String declaredId = normalizeId(stringValue(cfg.get("id")));
        String id = declaredId.isEmpty() ? normalizeId(fallbackId) : declaredId;
        if (id.isEmpty()) id = defaultTheme().id();
        return fromConfig(cfg, id, builtInOrNull(id));
    }

    public static ThemePalette fromConfig(ConfigurationSection cfg, String fallbackId, ThemePalette base) {
        if (cfg == null) return base != null ? base : defaultTheme();

        String declaredId = normalizeId(stringValue(cfg.get("id")));
        String id = declaredId.isEmpty() ? normalizeId(fallbackId) : declaredId;
        if (id.isEmpty()) id = base != null ? base.id() : defaultTheme().id();

        ThemePalette byId = builtInOrNull(id);
        String extendsRaw = stringValue(cfg.get("extends"));
        ThemePalette parent;
        if (extendsRaw != null && !extendsRaw.isBlank()) {
            String extendsNorm = normalizeId(extendsRaw);
            ThemePalette extendsBuiltIn = builtInOrNull(extendsRaw);
            if (extendsBuiltIn != null) parent = extendsBuiltIn;
            else if (base != null && base.id().equals(extendsNorm)) parent = base;
            else if (base != null) parent = base;
            else parent = byId != null ? byId : defaultTheme();
        } else if (base != null) {
            parent = base;
        } else {
            parent = byId != null ? byId : defaultTheme();
        }

        Map<String, String> overrides = collectTokenOverrides(cfg);

        int bg = resolveConfigured("bg", overrides, parent);
        int surface = resolveConfigured("surface", overrides, parent);
        int surfaceAlt = resolveConfigured("surface_alt", overrides, parent);
        int elevated = resolveConfigured("elevated", overrides, parent);
        int recess = resolveConfigured("recess", overrides, parent);
        int sheen = resolveConfigured("sheen", overrides, parent);
        int border = resolveConfigured("border", overrides, parent);
        int borderStrong = resolveConfigured("border_strong", overrides, parent);
        int borderActive = resolveConfigured("border_active", overrides, parent);
        int divider = resolveConfigured("divider", overrides, parent);
        int text = resolveConfigured("text", overrides, parent);
        int textSecondary = resolveConfigured("text_secondary", overrides, parent);
        int textMuted = resolveConfigured("text_muted", overrides, parent);
        int textDim = resolveConfigured("text_dim", overrides, parent);
        int onAccent = resolveConfigured("on_accent", overrides, parent);
        int primary = resolveConfigured("primary", overrides, parent);
        int primarySoft = resolveConfigured("primary_soft", overrides, parent);
        int success = resolveConfigured("success", overrides, parent);
        int gold = resolveConfigured("gold", overrides, parent);
        int epic = resolveConfigured("epic", overrides, parent);
        int danger = resolveConfigured("danger", overrides, parent);

        Object lightRaw = cfg.get("light");
        boolean light = lightRaw == null ? luminance(surface) > 0.55d : parseLight(lightRaw, surface);

        String displayName = stringValue(cfg.get("display-name"));
        if (displayName == null || displayName.isBlank()) displayName = stringValue(cfg.get("display_name"));
        if (displayName == null || displayName.isBlank()) {
            if (id.equals(parent.id())) displayName = parent.displayName();
            else if (byId != null) displayName = byId.displayName();
            else displayName = displayNameFromId(id);
        }

        return new ThemePalette(id, displayName, light,
            bg, surface, surfaceAlt, elevated, recess, sheen,
            border, borderStrong, borderActive, divider,
            text, textSecondary, textMuted, textDim, onAccent,
            primary, primarySoft, success, gold, epic, danger);
    }

    /** Linear RGB blend between two {@code 0xRRGGBB} colors; {@code t} is clamped to {@code [0,1]}. */
    public static int blend(int rgbA, int rgbB, double t) {
        int a = rgbA & 0xFFFFFF;
        int b = rgbB & 0xFFFFFF;
        if (Double.isNaN(t) || t <= 0.0d) return a;
        if (t >= 1.0d) return b;
        double k = Math.clamp(t, 0.0d, 1.0d);
        int ar = (a >>> 16) & 0xFF, ag = (a >>> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >>> 16) & 0xFF, bg = (b >>> 8) & 0xFF, bb = b & 0xFF;
        int r = Math.clamp((int) Math.round(ar + (br - ar) * k), 0, 255);
        int g = Math.clamp((int) Math.round(ag + (bg - ag) * k), 0, 255);
        int bl = Math.clamp((int) Math.round(ab + (bb - ab) * k), 0, 255);
        return (r << 16) | (g << 8) | bl;
    }

    private static Map<String, String> collectTokenOverrides(ConfigurationSection cfg) {
        Map<String, String> overrides = new java.util.LinkedHashMap<>();
        for (String key : cfg.getKeys(false)) {
            if (key == null) continue;
            String canonical = canonicalToken(key);
            if (canonical == null) continue;
            Object value = cfg.get(key);
            if (value instanceof ConfigurationSection) continue;
            String spec = colorSpec(value);
            if (spec != null) overrides.put(canonical, spec);
        }
        ConfigurationSection tokens = cfg.getConfigurationSection("tokens");
        if (tokens != null) {
            for (String key : tokens.getKeys(false)) {
                if (key == null) continue;
                String canonical = canonicalToken(key);
                if (canonical == null) continue;
                Object value = tokens.get(key);
                if (value instanceof ConfigurationSection) continue;
                String spec = colorSpec(value);
                if (spec != null) overrides.put(canonical, spec);
            }
        }
        return overrides;
    }

    private static String colorSpec(Object value) {
        if (value == null) return null;
        if (value instanceof Number number) return DialogTheme.hex(number.intValue() & 0xFFFFFF);
        if (value instanceof Boolean) return null;
        String spec = String.valueOf(value).trim();
        return spec.isEmpty() ? null : spec;
    }

    private static int resolveConfigured(String canonical, Map<String, String> overrides, ThemePalette parent) {
        int fallback = tokenValue(parent, canonical);
        String spec = overrides.get(canonical);
        if (spec == null) return fallback;
        return resolveOverrideSpec(spec, overrides, parent, 0, fallback);
    }

    private static int resolveOverrideSpec(String spec, Map<String, String> overrides, ThemePalette parent,
                                           int depth, int fallback) {
        if (spec == null) return fallback;
        String trimmed = spec.trim();
        if (trimmed.isEmpty()) return fallback;
        if (trimmed.charAt(0) == '$') {
            String canonical = canonicalFromNormalized(normalizeTokenName(trimmed));
            if (canonical == null) return fallback;
            String override = overrides.get(canonical);
            if (override == null || depth >= 12) return tokenValue(parent, canonical);
            return resolveOverrideSpec(override, overrides, parent, depth + 1, tokenValue(parent, canonical));
        }
        return parseHexRgb(trimmed, fallback);
    }

    private static String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static String stripYamlExtension(String fileName) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".yml")) return fileName.substring(0, fileName.length() - 4);
        if (lower.endsWith(".yaml")) return fileName.substring(0, fileName.length() - 5);
        return fileName;
    }

    private static boolean parseLight(Object raw, int surface) {
        if (raw instanceof Boolean b) return b;
        String s = String.valueOf(raw).trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty() || s.equals("auto")) return luminance(surface) > 0.55d;
        if (s.equals("true") || s.equals("yes") || s.equals("on") || s.equals("1")) return true;
        if (s.equals("false") || s.equals("no") || s.equals("off") || s.equals("0")) return false;
        return luminance(surface) > 0.55d;
    }

    private static double luminance(int rgb) {
        double r = ((rgb >>> 16) & 0xFF) / 255.0d;
        double g = ((rgb >>> 8) & 0xFF) / 255.0d;
        double b = (rgb & 0xFF) / 255.0d;
        return 0.2126d * r + 0.7152d * g + 0.0722d * b;
    }

    private static String displayNameFromId(String id) {
        if (id == null || id.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(id.length());
        boolean capitalize = true;
        boolean lastSpace = true;
        for (int i = 0, n = id.length(); i < n; i++) {
            char c = id.charAt(i);
            if (c == '_' || c == '-' || c == ' ' || Character.isWhitespace(c)) {
                if (!lastSpace && sb.length() > 0) {
                    sb.append(' ');
                    lastSpace = true;
                }
                capitalize = true;
            } else {
                sb.append(capitalize ? Character.toUpperCase(c) : c);
                capitalize = false;
                lastSpace = false;
            }
        }
        return sb.toString();
    }

    private static String normalizeTokenName(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";
        if (s.charAt(0) == '$') s = s.substring(1).trim();
        if (s.startsWith("{")) s = s.substring(1).trim();
        if (s.endsWith("}")) s = s.substring(0, s.length() - 1).trim();
        if (s.isEmpty()) return "";
        String lower = s.toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(lower.length());
        for (int i = 0, n = lower.length(); i < n; i++) {
            char c = lower.charAt(i);
            if (c == '-' || c == ' ' || Character.isWhitespace(c) || Character.isSpaceChar(c)) sb.append('_');
            else sb.append(c);
        }
        return sb.toString();
    }

    private static String canonicalToken(String raw) {
        return canonicalFromNormalized(normalizeTokenName(raw));
    }

    private static String canonicalFromNormalized(String token) {
        if (token == null || token.isEmpty()) return null;
        return switch (token) {
            case "bg" -> "bg";
            case "surface" -> "surface";
            case "surface_alt" -> "surface_alt";
            case "elevated", "surface_elevated" -> "elevated";
            case "recess", "surface_recess" -> "recess";
            case "sheen" -> "sheen";
            case "border" -> "border";
            case "border_strong" -> "border_strong";
            case "border_active" -> "border_active";
            case "divider" -> "divider";
            case "text", "text_primary" -> "text";
            case "text_secondary", "text_sec" -> "text_secondary";
            case "text_muted", "muted" -> "text_muted";
            case "text_dim", "dim" -> "text_dim";
            case "on_accent", "text_on_accent" -> "on_accent";
            case "primary", "accent", "cyan" -> "primary";
            case "primary_soft", "accent_soft" -> "primary_soft";
            case "success", "green" -> "success";
            case "gold", "special", "warn", "warning" -> "gold";
            case "epic", "purple" -> "epic";
            case "danger", "error", "red" -> "danger";
            default -> null;
        };
    }

    private static int tokenValue(ThemePalette p, String canonical) {
        if (p == null || canonical == null) return 0;
        return switch (canonical) {
            case "bg" -> p.bg();
            case "surface" -> p.surface();
            case "surface_alt" -> p.surfaceAlt();
            case "elevated" -> p.elevated();
            case "recess" -> p.recess();
            case "sheen" -> p.sheen();
            case "border" -> p.border();
            case "border_strong" -> p.borderStrong();
            case "border_active" -> p.borderActive();
            case "divider" -> p.divider();
            case "text" -> p.text();
            case "text_secondary" -> p.textSecondary();
            case "text_muted" -> p.textMuted();
            case "text_dim" -> p.textDim();
            case "on_accent" -> p.onAccent();
            case "primary" -> p.primary();
            case "primary_soft" -> p.primarySoft();
            case "success" -> p.success();
            case "gold" -> p.gold();
            case "epic" -> p.epic();
            case "danger" -> p.danger();
            default -> 0;
        };
    }

    private static int parseHexRgb(String raw, int fallback) {
        if (raw == null) return fallback & 0xFFFFFF;
        String s = raw.trim();
        if (s.isEmpty()) return fallback & 0xFFFFFF;
        int start = 0;
        if (s.charAt(0) == '#') start = 1;
        else if (s.length() >= 2 && s.charAt(0) == '0' && (s.charAt(1) == 'x' || s.charAt(1) == 'X')) start = 2;
        int len = s.length() - start;
        if (len != 6 && len != 8) return fallback & 0xFFFFFF;
        long value = 0L;
        for (int i = start, n = s.length(); i < n; i++) {
            char c = s.charAt(i);
            int digit;
            if (c >= '0' && c <= '9') digit = c - '0';
            else if (c >= 'a' && c <= 'f') digit = c - 'a' + 10;
            else if (c >= 'A' && c <= 'F') digit = c - 'A' + 10;
            else return fallback & 0xFFFFFF;
            value = (value << 4) | digit;
        }
        return (int) (value & 0xFFFFFFL);
    }
}
