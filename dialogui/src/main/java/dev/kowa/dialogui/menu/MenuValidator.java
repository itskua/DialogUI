package dev.kowa.dialogui.menu;

import dev.kowa.dialogui.pack.SpriteAtlas;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Static YAML menu linter and budget analyzer for DialogUI.
 * <p>
 * Checks unknown top-level and element keys (with Levenshtein "did you mean?" suggestions),
 * missing sprite references, broken navigation targets ({@code open_menu:}, {@code push_menu:},
 * {@code dialogs:}), out-of-bounds static coordinates, invalid dialog lifecycle combinations,
 * and per-menu element/glyph budgets.
 */
public final class MenuValidator {

    public enum Severity { ERROR, WARNING, INFO }

    public record Issue(Severity severity, String path, String message, String suggestion) {
        public String format() {
            String base = "[" + severity.name() + "] " + (path == null || path.isEmpty() ? "" : path + ": ") + message;
            return (suggestion != null && !suggestion.isBlank()) ? base + " (Did you mean '" + suggestion + "'?)" : base;
        }
    }

    public record Metrics(int elementCount, int spriteCount, int estimatedGlyphs, int canvasWidth, int canvasHeight) {}

    public record Report(String menuId, List<Issue> issues, Metrics metrics) {
        public boolean hasErrors() {
            for (Issue i : issues) if (i.severity() == Severity.ERROR) return true;
            return false;
        }
        public boolean hasWarnings() {
            for (Issue i : issues) if (i.severity() == Severity.WARNING) return true;
            return false;
        }
        public int errorCount() {
            int c = 0; for (Issue i : issues) if (i.severity() == Severity.ERROR) c++; return c;
        }
        public int warningCount() {
            int c = 0; for (Issue i : issues) if (i.severity() == Severity.WARNING) c++; return c;
        }
    }

    private static final Set<String> KNOWN_TOP_LEVEL_KEYS = Set.of(
        "id", "width", "height", "hide-footer", "hide_footer", "responsive", "auto-height",
        "compact-height", "wide-height", "theme", "theme-locked", "refresh-ticks", "enter-ticks",
        "enter-duration", "permission", "command-openable", "public", "command", "aliases",
        "command-description", "default-click-sound", "click-sound", "default-open-sound", "open-sound",
        "persist-keys", "triggers", "pause-menu", "quick-action",
        "functions", "close-on-damage", "close_on_damage", "close-on-death", "close_on_death",
        "reopen-previous", "reopen_previous", "bedrock",
        "dialog-type", "dialog_type", "title", "external-title", "external_title",
        "can-close-with-escape", "can_close_with_escape", "pause", "after-action", "after_action",
        "submit-columns", "submit_columns", "columns", "exit-label", "exit_label",
        "exit-width", "exit_width", "button-width", "button_width",
        "yes", "no", "true", "false", "confirm", "cancel", "dialogs",
        "state-defaults", "templates", "sprites", "elements", "breakpoints",
        "inputs", "items", "submit", "buttons"
    );

    private static final Set<String> KNOWN_ELEMENT_TYPES = Set.of(
        "sprite", "text", "bar", "smooth_bar", "nine_slice", "nineslice", "hitbox",
        "player_head", "atlas_sprite", "repeat",
        "box", "button", "divider", "dropdown", "toggle", "stepper", "slider",
        "graph", "skill_tree", "segmented", "checkbox", "radio", "tabs", "accordion",
        "pager", "modal", "toast", "item_slot", "item_grid",
        "scroll_list", "radial_ring", "sparkline", "radar_chart", "map_view",
        "column", "vstack", "stack", "row", "hstack", "grid", "card", "spacer", "use"
    );

    private static final Set<String> COMMON_ELEMENT_KEYS = Set.of(
        "id", "type", "x", "y", "width", "height", "when", "enter-delay", "effect",
        "margin", "margin-top", "margin-bottom", "margin-left", "margin-right",
        "flex", "weight", "align-self", "span", "visible"
    );

    private static final Map<String, Set<String>> TYPE_SPECIFIC_KEYS = buildTypeKeys();

    private static final Set<String> BUILT_IN_SPRITES = Set.of(
        "px_1", "px_2", "px_4", "px_6", "px_8", "px_16",
        "px_2x1", "px_4x1", "px_8x1", "px_16x1",
        "bar_1", "bar_2", "bar_3", "bar_4", "bar_5", "bar_6", "bar_7", "bar_8", "bar_9", "bar_10",
        "ico_check", "ico_close", "ico_info", "ico_warn", "ico_lock", "ico_star", "ico_diamond",
        "ico_heart", "ico_shield", "ico_sword", "ico_gear", "ico_coin", "ico_clock", "ico_target",
        "ico_chev_up", "ico_chev_down", "ico_chev_left", "ico_chev_right", "ico_plus", "ico_minus"
    );

    private static Map<String, Set<String>> buildTypeKeys() {
        Map<String, Set<String>> map = new HashMap<>();
        map.put("sprite", Set.of("sprite", "tint", "frames", "tint-frames", "color-frames", "frame-ticks", "loop"));
        map.put("text", Set.of("id", "text", "color", "align", "micro", "bold", "shadow", "max-width", "tint-frames",
            "color-frames", "frame-ticks", "loop", "wrap", "line-height", "max-lines", "large", "size", "scale",
            "typewriter", "font"));
        map.put("bar", Set.of("value", "total", "tint", "fill", "bg", "background"));
        map.put("smooth_bar", Set.of("value", "total", "fill", "tint", "bg", "background"));
        map.put("nine_slice", Set.of("sprite", "nine-slice", "nine_slice", "id", "tint"));
        map.put("nineslice", map.get("nine_slice"));
        map.put("hitbox", Set.of("sprite", "action", "tooltip", "on-click", "sound"));
        map.put("player_head", Set.of("player", "uuid", "hat"));
        map.put("atlas_sprite", Set.of("atlas", "sprite"));
        map.put("repeat", Set.of("items", "source", "count", "as", "index-as", "columns", "dx", "dy",
            "offset-x", "offset-y", "offset", "limit", "elements"));
        map.put("box", Set.of("tone", "fill", "border", "sheen", "action", "tooltip", "on-click"));
        map.put("button", Set.of("label", "text", "action", "variant", "tone", "active", "icon", "micro", "tooltip", "on-click"));
        map.put("divider", Set.of("color"));
        map.put("dropdown", Set.of("state-key", "key", "options", "placeholder", "on-change", "max-visible"));
        map.put("toggle", Set.of("state-key", "key", "label", "on-change", "on-label", "off-label"));
        map.put("stepper", Set.of("state-key", "key", "min", "max", "step", "label", "prefix", "suffix", "on-change"));
        map.put("slider", Set.of("state-key", "key", "min", "max", "step", "label", "format", "fill", "on-change"));
        map.put("graph", Set.of("node-size", "cam-x-key", "cam-y-key", "zoom-key", "selected-key",
            "zoom-levels", "zoom-labels", "default-zoom", "pan-step", "show-controls", "starfield",
            "focus-on-click", "rings", "bg", "border", "on-select", "nodes", "edges", "max-pan-x", "max-pan-y"));
        map.put("skill_tree", map.get("graph"));
        map.put("segmented", Set.of("state-key", "key", "options", "on-change"));
        map.put("checkbox", Set.of("state-key", "key", "label", "on-change"));
        map.put("radio", Set.of("state-key", "key", "options", "orientation", "gap", "on-change"));
        map.put("tabs", Set.of("state-key", "key", "tabs", "options", "on-change"));
        map.put("accordion", Set.of("state-key", "key", "title", "label", "elements", "content-height", "on-toggle"));
        map.put("pager", Set.of("state-key", "key", "total-pages", "total", "per-page", "on-change"));
        map.put("modal", Set.of("open-when", "title", "body", "text", "tone", "confirm-label", "cancel-label",
            "confirm-action", "cancel-action", "dismiss-action", "elements"));
        map.put("toast", Set.of("text", "tone", "dismiss-action"));
        map.put("item_slot", Set.of("material", "item", "fallback-material", "slot", "vault", "storage",
            "mode", "accept", "deny", "quick-move", "quick_move", "empty-name", "empty_name", "show-durability",
            "amount", "name", "lore", "rarity", "badge", "atlas", "sprite", "action", "on-click"));
        map.put("item_grid", Set.of("columns", "rows", "limit", "size", "offset", "slot-width", "slot-height",
            "gap-x", "gap-y", "slots", "source", "vault", "storage", "mode", "accept", "deny",
            "quick-move", "quick_move", "rarity", "empty-name", "empty_name", "show-durability",
            "action", "item-action", "on-select", "on-click"));
        map.put("scroll_list", Set.of("items", "source", "item-label", "item_label", "item-subtitle", "item_subtitle",
            "item-badge", "item_badge", "item-icon", "item_icon", "item-action", "item_action",
            "item-tooltip", "item_tooltip", "key", "state-key", "scroll-key", "selected-key", "selected_key",
            "filter-key", "filter_key", "row-height", "row_height", "gap", "step", "show-scrollbar",
            "visible-rows", "action", "on-select", "on_select", "empty-text", "bg", "border", "accent"));
        map.put("radial_ring", Set.of("size", "value", "max", "total", "radius", "thickness", "segments",
            "start-angle", "start_angle", "color", "fill", "track-color", "bg", "label", "sublabel", "show-value", "micro"));
        map.put("sparkline", Set.of("values", "points", "data", "color", "line-color", "fill", "fill-area",
            "show-dots", "show-frame", "show-latest", "label", "bg", "border", "min", "max", "show-baseline"));
        map.put("radar_chart", Set.of("size", "axes", "values", "max", "rings", "color", "fill", "grid-color",
            "grid_color", "bg", "border", "labels", "show-labels", "show-frame"));
        map.put("map_view", Set.of("mode", "radius", "shape", "tile-size", "tile_size", "cam-x-key", "cam-z-key",
            "zoom-key", "show-controls", "show-player", "show-waypoints", "pan-step", "zoom-levels",
            "bg", "border", "action", "on-click", "world", "center-x", "center-z"));
        map.put("column", Set.of("padding", "gap", "align", "children", "elements", "bg", "fill", "border", "tone"));
        map.put("vstack", map.get("column"));
        map.put("stack", map.get("column"));
        map.put("row", Set.of("padding", "gap", "align", "justify", "children", "elements", "bg", "fill", "border", "tone"));
        map.put("hstack", map.get("row"));
        map.put("grid", Set.of("columns", "padding", "gap", "gap-x", "gap-y", "row-height", "children", "elements"));
        map.put("card", Set.of("title", "subtitle", "padding", "gap", "tone", "fill", "border", "sheen", "children", "elements", "icon"));
        map.put("spacer", Set.of("size"));
        map.put("use", Set.of("partial", "template", "with", "params", "args"));
        return Collections.unmodifiableMap(map);
    }

    private MenuValidator() {}

    /** Validates a YAML menu file against the provided atlas and known menu IDs. */
    public static Report validateFile(Path file, SpriteAtlas atlas, Set<String> knownMenuIds) throws IOException {
        String fallbackId = file.getFileName().toString().replaceFirst("\\.ya?ml$", "").toLowerCase(Locale.ROOT);
        try (Reader r = Files.newBufferedReader(file)) {
            return validate(r, fallbackId, atlas, knownMenuIds);
        }
    }

    /** Validates a YAML menu from a {@link Reader}. */
    public static Report validate(Reader reader, String fallbackId, SpriteAtlas atlas, Set<String> knownMenuIds) {
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(reader);
        return validateConfig(cfg, fallbackId, atlas, knownMenuIds);
    }

    /** Validates a parsed {@link YamlConfiguration} menu definition. */
    public static Report validateConfig(YamlConfiguration cfg, String fallbackId, SpriteAtlas atlas, Set<String> knownMenuIds) {
        List<Issue> issues = new ArrayList<>();
        String rawId = cfg.getString("id", fallbackId);
        String menuId = (rawId == null || rawId.isBlank() ? fallbackId : rawId).trim().toLowerCase(Locale.ROOT);

        // 1. Unknown top-level keys
        for (String key : cfg.getKeys(false)) {
            if (!KNOWN_TOP_LEVEL_KEYS.contains(key)) {
                issues.add(new Issue(Severity.WARNING, key, "Unknown top-level YAML key '" + key + "'",
                    closestMatch(key, KNOWN_TOP_LEVEL_KEYS)));
            }
        }

        // 2. Canvas dimensions & lifecycle safety
        int w = cfg.getInt("width", 680);
        int h = cfg.getInt("height", 340);
        if (w < 1 || w > 992) {
            issues.add(new Issue(Severity.ERROR, "width", "Canvas width " + w + " out of allowed range [1, 992]", null));
        }
        if (h < 1 || h > SpriteAtlas.MAX_CANVAS_HEIGHT) {
            issues.add(new Issue(Severity.ERROR, "height", "Canvas height " + h + " out of allowed range [1, " + SpriteAtlas.MAX_CANVAS_HEIGHT + "]", null));
        }

        boolean pause = cfg.getBoolean("pause", false);
        Object afterRaw = cfg.contains("after-action") ? cfg.get("after-action") : cfg.get("after_action");
        if (pause && afterRaw != null && "none".equalsIgnoreCase(String.valueOf(afterRaw).trim())) {
            issues.add(new Issue(Severity.ERROR, "after-action",
                "Cannot combine 'pause: true' with 'after-action: none' (Minecraft client forbids it)", "close"));
        }

        // 3. Collect inline sprite IDs & check sprite definitions
        Set<String> availableSprites = new HashSet<>(BUILT_IN_SPRITES);
        if (atlas != null) {
            availableSprites.addAll(atlas.allSprites().keySet());
        }
        List<Map<?, ?>> sprites = cfg.getMapList("sprites");
        for (int i = 0; i < sprites.size(); i++) {
            Map<?, ?> sm = sprites.get(i);
            Object sid = sm.get("id");
            if (sid == null || String.valueOf(sid).isBlank()) {
                issues.add(new Issue(Severity.ERROR, "sprites[" + i + "].id", "Inline sprite is missing a non-blank 'id'", null));
            } else {
                availableSprites.add(String.valueOf(sid).trim());
            }
        }

        // 4. Validate dialog_list references
        Set<String> menus = new HashSet<>();
        if (knownMenuIds != null) {
            for (String m : knownMenuIds) if (m != null) menus.add(m.trim().toLowerCase(Locale.ROOT));
        }
        menus.add(menuId);
        Object dialogsRaw = cfg.get("dialogs");
        if (dialogsRaw instanceof List<?> list) {
            for (int i = 0; i < list.size(); i++) {
                String target = list.get(i) == null ? "" : String.valueOf(list.get(i)).trim().toLowerCase(Locale.ROOT);
                if (!target.isEmpty() && knownMenuIds != null && !knownMenuIds.isEmpty() && !menus.contains(target)) {
                    issues.add(new Issue(Severity.WARNING, "dialogs[" + i + "]",
                        "References unknown menu '" + target + "'", closestMatch(target, menus)));
                }
            }
        }

        // 5. Walk elements & breakpoints
        int[] counters = new int[2]; // [elementCount, estimatedGlyphs]
        validateElementList(cfg.getMapList("elements"), "elements", w, h, availableSprites, menus, knownMenuIds != null && !knownMenuIds.isEmpty(), issues, counters);

        ConfigurationSection bpRoot = cfg.getConfigurationSection("breakpoints");
        if (bpRoot != null) {
            for (String bpKey : bpRoot.getKeys(false)) {
                ConfigurationSection bp = bpRoot.getConfigurationSection(bpKey);
                if (bp == null) continue;
                int bw = bp.getInt("width", "compact".equalsIgnoreCase(bpKey) ? 348 : 552);
                int bh = bp.getInt("height", "compact".equalsIgnoreCase(bpKey) ? 224 : 288);
                validateElementList(bp.getMapList("elements"), "breakpoints." + bpKey + ".elements",
                    bw, bh, availableSprites, menus, knownMenuIds != null && !knownMenuIds.isEmpty(), issues, counters);
            }
        }

        // 6. Validate submit / buttons actions
        validateActionButtons(cfg.getMapList("submit"), "submit", menus, knownMenuIds != null && !knownMenuIds.isEmpty(), issues);
        validateActionButtons(cfg.getMapList("buttons"), "buttons", menus, knownMenuIds != null && !knownMenuIds.isEmpty(), issues);

        // 7. Budget advisories
        if (counters[0] > 120) {
            issues.add(new Issue(Severity.WARNING, "elements",
                "High element count (" + counters[0] + " elements); consider splitting tabs or using repeat/partials", null));
        }
        if (counters[1] > 500) {
            issues.add(new Issue(Severity.INFO, "pack",
                "High estimated glyph bindings (~" + counters[1] + "); large menus increase pack compile size", null));
        }

        return new Report(menuId, List.copyOf(issues), new Metrics(counters[0], sprites.size(), counters[1], w, h));
    }

    private static void validateActionButtons(List<Map<?, ?>> buttons, String prefix, Set<String> knownMenus,
                                              boolean checkMenus, List<Issue> issues) {
        for (int i = 0; i < buttons.size(); i++) {
            Map<?, ?> m = buttons.get(i);
            Object act = m.get("action");
            if (act != null) {
                validateActionString(String.valueOf(act), prefix + "[" + i + "].action", knownMenus, checkMenus, issues);
            }
        }
    }

    private static void validateElementList(List<?> list, String prefix, int canvasW, int canvasH,
                                            Set<String> availableSprites, Set<String> knownMenus, boolean checkMenus,
                                            List<Issue> issues, int[] counters) {
        if (list == null) return;
        for (int i = 0; i < list.size(); i++) {
            Object raw = list.get(i);
            if (!(raw instanceof Map<?, ?> m)) continue;
            counters[0]++;
            String path = prefix + "[" + i + "]";
            String type = m.get("type") == null ? "sprite" : String.valueOf(m.get("type")).trim().toLowerCase(Locale.ROOT);
            if (!KNOWN_ELEMENT_TYPES.contains(type)) {
                issues.add(new Issue(Severity.WARNING, path + ".type",
                    "Unknown element type '" + type + "'", closestMatch(type, KNOWN_ELEMENT_TYPES)));
            } else {
                Set<String> allowed = TYPE_SPECIFIC_KEYS.getOrDefault(type, Set.of());
                Set<String> combined = new HashSet<>(COMMON_ELEMENT_KEYS);
                combined.addAll(allowed);
                for (Object keyObj : m.keySet()) {
                    if (keyObj == null) continue;
                    String k = String.valueOf(keyObj);
                    if (!combined.contains(k)) {
                        issues.add(new Issue(Severity.WARNING, path + "." + k,
                            "Unknown key '" + k + "' on type '" + type + "'", closestMatch(k, combined)));
                    }
                }
            }

            // Bounds checks for static coordinates
            Integer x = parseStaticInt(m.get("x"));
            Integer y = parseStaticInt(m.get("y"));
            Integer ew = parseStaticInt(m.get("width"));
            Integer eh = parseStaticInt(m.get("height"));
            if (x != null && (x < 0 || x >= canvasW)) {
                issues.add(new Issue(Severity.WARNING, path + ".x",
                    "Static x=" + x + " is outside canvas width [0, " + canvasW + ")", null));
            }
            if (y != null && (y < 0 || y >= canvasH)) {
                issues.add(new Issue(Severity.ERROR, path + ".y",
                    "Static y=" + y + " is outside canvas height [0, " + canvasH + ")", null));
            }
            if (x != null && ew != null && ew > 0 && x + ew > canvasW) {
                issues.add(new Issue(Severity.WARNING, path + ".width",
                    "Element extends past right edge (x=" + x + " + width=" + ew + " > " + canvasW + ")", null));
            }
            if (y != null && eh != null && eh > 0 && y + eh > canvasH) {
                issues.add(new Issue(Severity.WARNING, path + ".height",
                    "Element extends past bottom edge (y=" + y + " + height=" + eh + " > " + canvasH + ")", null));
            }

            // Sprite reference check
            if ("sprite".equals(type) || "nine_slice".equals(type) || "nineslice".equals(type)) {
                counters[1] += "sprite".equals(type) ? 1 : 9;
                Object spRaw = m.get("sprite");
                if (spRaw == null && ("nine_slice".equals(type) || "nineslice".equals(type))) {
                    spRaw = m.get("nine-slice") != null ? m.get("nine-slice") : m.get("id");
                }
                if (spRaw != null) {
                    String spId = String.valueOf(spRaw).trim();
                    if (!spId.isEmpty() && !isDynamic(spId) && !availableSprites.contains(spId)) {
                        issues.add(new Issue(Severity.WARNING, path + ".sprite",
                            "Sprite '" + spId + "' is not defined in inline sprites, built-ins, or atlas",
                            closestMatch(spId, availableSprites)));
                    }
                }
            } else if ("box".equals(type) || "button".equals(type) || "item_slot".equals(type)) {
                counters[1] += 3;
            } else {
                counters[1] += 1;
            }

            // Action target checks
            for (String actKey : new String[]{"action", "on-change", "on-select", "confirm-action", "cancel-action", "dismiss-action"}) {
                Object act = m.get(actKey);
                if (act != null) {
                    validateActionString(String.valueOf(act), path + "." + actKey, knownMenus, checkMenus, issues);
                }
            }

            // Recurse into children / elements / slots
            Object childElems = m.get("elements");
            if (childElems instanceof List<?> cl) {
                validateElementList(cl, path + ".elements", canvasW, canvasH, availableSprites, knownMenus, checkMenus, issues, counters);
            }
            Object children = m.get("children");
            if (children instanceof List<?> cl) {
                validateElementList(cl, path + ".children", canvasW, canvasH, availableSprites, knownMenus, checkMenus, issues, counters);
            }
        }
    }

    private static void validateActionString(String raw, String path, Set<String> knownMenus, boolean checkMenus, List<Issue> issues) {
        if (raw == null || raw.isBlank()) return;
        for (String part : raw.split(";")) {
            String act = part.trim();
            if (act.isEmpty()) continue;
            String lower = act.toLowerCase(Locale.ROOT);
            if (lower.startsWith("open_url:")) {
                String url = act.substring(9).trim();
                if (!isDynamic(url)) {
                    try { dev.kowa.dialogui.canvas.PixelCanvas.validateHttpUrl(url); }
                    catch (IllegalArgumentException ex) {
                        issues.add(new Issue(Severity.ERROR, path, "Invalid open_url target: " + ex.getMessage(), null));
                    }
                }
            } else if (checkMenus && (lower.startsWith("open_menu:") || lower.startsWith("open:")
                || lower.startsWith("push_menu:") || lower.startsWith("push:"))) {
                int colon = act.indexOf(':');
                String target = act.substring(colon + 1).trim().toLowerCase(Locale.ROOT);
                if (!target.isEmpty() && !isDynamic(target) && !knownMenus.contains(target)) {
                    issues.add(new Issue(Severity.WARNING, path,
                        "Action navigates to unknown menu '" + target + "'", closestMatch(target, knownMenus)));
                }
            }
        }
    }

    private static boolean isDynamic(String s) {
        return s.indexOf('{') >= 0 || s.indexOf('%') >= 0;
    }

    private static Integer parseStaticInt(Object raw) {
        if (raw == null) return null;
        if (raw instanceof Number n) return n.intValue();
        String s = String.valueOf(raw).trim();
        if (s.isEmpty() || isDynamic(s)) return null;
        try { return Integer.parseInt(s); } catch (NumberFormatException ex) { return null; }
    }

    /** Finds the closest matching candidate within Levenshtein edit distance <= 2 (or <= 3 for long words). */
    public static String closestMatch(String input, Collection<String> candidates) {
        if (input == null || input.isBlank() || candidates == null || candidates.isEmpty()) return null;
        String needle = input.trim().toLowerCase(Locale.ROOT);
        int maxDist = needle.length() >= 7 ? 3 : 2;
        String best = null;
        int bestDist = maxDist + 1;
        for (String cand : candidates) {
            if (cand == null) continue;
            int d = levenshtein(needle, cand.toLowerCase(Locale.ROOT));
            if (d > 0 && d < bestDist) {
                bestDist = d;
                best = cand;
            }
        }
        return best;
    }

    private static int levenshtein(String a, String b) {
        int m = a.length(), n = b.length();
        if (Math.abs(m - n) > 3) return Math.abs(m - n);
        int[] prev = new int[n + 1];
        int[] curr = new int[n + 1];
        for (int j = 0; j <= n; j++) prev[j] = j;
        for (int i = 1; i <= m; i++) {
            curr[0] = i;
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= n; j++) {
                int cost = ca == b.charAt(j - 1) ? 0 : 1;
                curr[j] = Math.min(Math.min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] tmp = prev; prev = curr; curr = tmp;
        }
        return prev[n];
    }
}
