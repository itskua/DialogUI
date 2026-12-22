package dev.kowa.dialogui.menu;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Converts legacy DeluxeMenus YAML menu definitions ({@code menu_title}, {@code size},
 * {@code open_command}, {@code items.<key>} with {@code material}, {@code slot}/{@code slots},
 * {@code display_name}, {@code lore}, {@code left_click_commands}, {@code view_requirement})
 * into clean, responsive, themed DialogUI YAML menus using {@code item_grid} / {@code item_slot}.
 */
public final class DeluxeMenusImporter {

    private static final Pattern LEGACY_HEX = Pattern.compile("&#([0-9a-fA-F]{6})");
    private static final Pattern LEGACY_CODE = Pattern.compile("[&\u00A7][0-9a-fA-Fk-oK-OrR]");

    public record ImportResult(String menuId, String yaml, int importedItems, int skippedItems, List<String> notes) {}

    private DeluxeMenusImporter() {}

    /** Reads and converts a DeluxeMenus YAML file on disk into a DialogUI YAML menu. */
    public static ImportResult importFile(Path sourceFile, String overrideMenuId) throws IOException {
        Objects.requireNonNull(sourceFile, "sourceFile");
        String fallbackId = sourceFile.getFileName().toString()
            .replaceFirst("\\.ya?ml$", "")
            .replaceAll("[^a-zA-Z0-9_-]", "_")
            .toLowerCase(Locale.ROOT);
        String targetId = (overrideMenuId == null || overrideMenuId.isBlank())
            ? fallbackId
            : overrideMenuId.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "_");
        if (targetId.isEmpty()) targetId = "imported_menu";
        String raw = Files.readString(sourceFile, StandardCharsets.UTF_8);
        return convert(raw, targetId);
    }

    /** Converts raw DeluxeMenus YAML text into a clean DialogUI YAML menu definition. */
    public static ImportResult convert(String deluxeYaml, String menuId) {
        if (deluxeYaml == null || deluxeYaml.isBlank()) {
            throw new IllegalArgumentException("DeluxeMenus YAML content must not be blank");
        }
        String cleanId = (menuId == null || menuId.isBlank())
            ? "imported_menu"
            : menuId.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "_");

        YamlConfiguration cfg = new YamlConfiguration();
        try (Reader r = new StringReader(deluxeYaml)) {
            cfg.load(r);
        } catch (Exception ex) {
            throw new IllegalArgumentException("Failed to parse DeluxeMenus YAML: " + ex.getMessage(), ex);
        }

        String title = stripLegacyFormatting(cfg.getString("menu_title", cleanId));
        if (title.isBlank()) title = cleanId;
        int chestSize = Math.clamp(cfg.getInt("size", 27), 9, 54);
        int rows = Math.max(1, (chestSize + 8) / 9);

        List<String> openCommands = parseCommandList(cfg.get("open_command"));
        String primaryCommand = openCommands.isEmpty() ? null : openCommands.get(0);
        List<String> aliases = openCommands.size() > 1 ? openCommands.subList(1, openCommands.size()) : List.of();
        String openPerm = cfg.getString("open_requirement.requirements.permission.permission", null);

        ConfigurationSection itemsSec = cfg.getConfigurationSection("items");
        List<SlotEntry> slotEntries = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        int imported = 0;
        int skipped = 0;

        if (itemsSec != null) {
            for (String itemKey : itemsSec.getKeys(false)) {
                ConfigurationSection item = itemsSec.getConfigurationSection(itemKey);
                if (item == null) { skipped++; continue; }

                String rawMat = item.getString("material", "STONE");
                String material = normalizeMaterial(rawMat);
                int amount = Math.max(1, item.getInt("amount", 1));
                String displayName = stripLegacyFormatting(item.getString("display_name", itemKey));
                List<String> lore = new ArrayList<>();
                for (String line : item.getStringList("lore")) {
                    String cleaned = stripLegacyFormatting(line);
                    if (!cleaned.isEmpty()) lore.add(cleaned);
                }

                List<String> clickCmds = new ArrayList<>();
                clickCmds.addAll(item.getStringList("left_click_commands"));
                if (clickCmds.isEmpty()) clickCmds.addAll(item.getStringList("click_commands"));
                if (clickCmds.isEmpty()) clickCmds.addAll(item.getStringList("right_click_commands"));
                String action = translateCommands(clickCmds, notes);

                String when = translateViewRequirement(item.getConfigurationSection("view_requirement"));

                List<Integer> slots = parseSlots(item);
                if (slots.isEmpty()) slots = List.of(imported);

                for (int slotIdx : slots) {
                    if (slotIdx < 0 || slotIdx >= 54) { skipped++; continue; }
                    slotEntries.add(new SlotEntry(slotIdx, material, amount, displayName, lore, action, when));
                    imported++;
                }
            }
        }

        // Sort slots by inventory index so grid order is deterministic
        slotEntries.sort(Comparator.comparingInt(SlotEntry::slotIndex));

        int cols = Math.min(6, Math.max(1, Math.min(9, slotEntries.size())));
        int visibleRows = Math.max(1, (slotEntries.size() + cols - 1) / cols);
        int width = 348;
        int slotW = 50;
        int slotH = 34;
        int gapX = 6;
        int gapY = 6;
        int gridW = cols * slotW + Math.max(0, cols - 1) * gapX;
        int gridX = Math.max(8, (width - gridW) / 2);
        int gridY = 34;
        int height = Math.clamp(gridY + visibleRows * (slotH + gapY) + 18, 96, 340);

        StringBuilder sb = new StringBuilder(1024);
        sb.append("# Converted from DeluxeMenus by DialogUI Importer\n");
        sb.append("id: ").append(yamlScalar(cleanId)).append('\n');
        sb.append("title: ").append(yamlScalar(title)).append('\n');
        sb.append("theme: obsidian_cyan\n");
        sb.append("width: ").append(width).append('\n');
        sb.append("height: ").append(height).append('\n');
        sb.append("hide-footer: true\n");
        if (primaryCommand != null && !primaryCommand.isBlank()) {
            sb.append("command: ").append(yamlScalar(primaryCommand)).append('\n');
            if (!aliases.isEmpty()) {
                sb.append("aliases:\n");
                for (String al : aliases) sb.append("  - ").append(yamlScalar(al)).append('\n');
            }
        }
        if (openPerm != null && !openPerm.isBlank()) {
            sb.append("permission: ").append(yamlScalar(openPerm)).append('\n');
        }
        sb.append("elements:\n");
        // Header box + title + close button
        sb.append("  - type: box\n");
        sb.append("    x: 6\n");
        sb.append("    y: 6\n");
        sb.append("    width: ").append(width - 12).append('\n');
        sb.append("    height: 22\n");
        sb.append("    tone: elevated\n");
        sb.append("  - type: text\n");
        sb.append("    x: 14\n");
        sb.append("    y: 13\n");
        sb.append("    text: ").append(yamlScalar(title)).append('\n');
        sb.append("    color: $text\n");
        sb.append("    bold: true\n");
        sb.append("  - type: button\n");
        sb.append("    x: ").append(width - 54).append('\n');
        sb.append("    y: 9\n");
        sb.append("    width: 44\n");
        sb.append("    height: 16\n");
        sb.append("    label: Close\n");
        sb.append("    variant: danger\n");
        sb.append("    action: close\n");

        if (!slotEntries.isEmpty()) {
            sb.append("  - type: item_grid\n");
            sb.append("    x: ").append(gridX).append('\n');
            sb.append("    y: ").append(gridY).append('\n');
            sb.append("    columns: ").append(cols).append('\n');
            sb.append("    slot-width: ").append(slotW).append('\n');
            sb.append("    slot-height: ").append(slotH).append('\n');
            sb.append("    gap-x: ").append(gapX).append('\n');
            sb.append("    gap-y: ").append(gapY).append('\n');
            sb.append("    slots:\n");
            for (SlotEntry entry : slotEntries) {
                sb.append("      - material: ").append(yamlScalar(entry.material())).append('\n');
                if (entry.amount() > 1) {
                    sb.append("        amount: ").append(entry.amount()).append('\n');
                }
                sb.append("        name: ").append(yamlScalar(entry.name())).append('\n');
                if (!entry.lore().isEmpty()) {
                    sb.append("        lore:\n");
                    for (String l : entry.lore()) {
                        sb.append("          - ").append(yamlScalar(l)).append('\n');
                    }
                }
                if (entry.action() != null && !entry.action().isBlank()) {
                    sb.append("        action: ").append(yamlScalar(entry.action())).append('\n');
                }
                if (entry.when() != null && !entry.when().isBlank()) {
                    sb.append("        when: ").append(yamlScalar(entry.when())).append('\n');
                }
            }
        } else {
            sb.append("  - type: text\n");
            sb.append("    x: ").append(width / 2).append('\n');
            sb.append("    y: 52\n");
            sb.append("    text: \"No items found in source DeluxeMenus file.\"\n");
            sb.append("    align: center\n");
            sb.append("    color: $text_muted\n");
        }

        return new ImportResult(cleanId, sb.toString(), imported, skipped, List.copyOf(notes));
    }

    private record SlotEntry(int slotIndex, String material, int amount, String name,
                             List<String> lore, String action, String when) {}

    private static List<String> parseCommandList(Object raw) {
        List<String> out = new ArrayList<>();
        if (raw instanceof Collection<?> col) {
            for (Object o : col) {
                if (o != null) {
                    String s = String.valueOf(o).trim().replaceFirst("^/+", "");
                    if (!s.isEmpty()) out.add(s);
                }
            }
        } else if (raw != null) {
            String s = String.valueOf(raw).trim().replaceFirst("^/+", "");
            if (!s.isEmpty()) out.add(s);
        }
        return out;
    }

    private static List<Integer> parseSlots(ConfigurationSection item) {
        List<Integer> out = new ArrayList<>();
        if (item.contains("slot") && !item.isList("slot")) {
            out.add(item.getInt("slot", 0));
        }
        if (item.contains("slots")) {
            List<?> rawList = item.getList("slots");
            if (rawList != null) {
                for (Object o : rawList) {
                    if (o instanceof Number n) {
                        out.add(n.intValue());
                    } else if (o != null) {
                        String s = String.valueOf(o).trim();
                        if (s.contains("-")) {
                            String[] parts = s.split("-", 2);
                            try {
                                int a = Integer.parseInt(parts[0].trim());
                                int b = Integer.parseInt(parts[1].trim());
                                for (int k = Math.min(a, b); k <= Math.max(a, b) && out.size() < 54; k++) out.add(k);
                            } catch (NumberFormatException ignored) {}
                        } else {
                            try { out.add(Integer.parseInt(s)); }
                            catch (NumberFormatException ignored) {}
                        }
                    }
                }
            }
        }
        return out;
    }

    private static String normalizeMaterial(String raw) {
        if (raw == null || raw.isBlank()) return "stone";
        String trimmed = raw.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("itemsadder-")) return "ia:" + trimmed.substring(11);
        if (lower.startsWith("oraxen-")) return "oraxen:" + trimmed.substring(7);
        if (lower.startsWith("nexo-")) return "nexo:" + trimmed.substring(5);
        if (lower.startsWith("head-")) return "player_head";
        if (lower.startsWith("basehead-")) return "player_head";
        return lower.replace('-', '_');
    }

    /** Translates a list of DeluxeMenus click commands into a semicolon-chained DialogUI action string. */
    public static String translateCommands(List<String> commands, List<String> notes) {
        if (commands == null || commands.isEmpty()) return null;
        List<String> steps = new ArrayList<>();
        for (String raw : commands) {
            if (raw == null || raw.isBlank()) continue;
            String s = raw.trim();
            String lower = s.toLowerCase(Locale.ROOT);
            if (lower.equals("[close]")) {
                steps.add("close");
            } else if (lower.equals("[refresh]")) {
                steps.add("refresh");
            } else if (lower.startsWith("[player]")) {
                String cmd = s.substring(8).trim().replaceFirst("^/+", "");
                if (!cmd.isEmpty()) steps.add("command:" + cmd);
            } else if (lower.startsWith("[console]")) {
                String cmd = s.substring(9).trim().replaceFirst("^/+", "");
                if (!cmd.isEmpty()) steps.add("console:" + cmd);
            } else if (lower.startsWith("[message]")) {
                String msg = stripLegacyFormatting(s.substring(9).trim());
                if (!msg.isEmpty()) steps.add("chat:" + msg);
            } else if (lower.startsWith("[sound]")) {
                String snd = s.substring(7).trim().split("\\s+")[0].toLowerCase(Locale.ROOT).replace('_', '.');
                if (!snd.isEmpty()) steps.add("sound:" + snd);
            } else if (lower.startsWith("[openguimenu]")) {
                String target = s.substring(13).trim().split("\\s+")[0].toLowerCase(Locale.ROOT);
                if (!target.isEmpty()) steps.add("open_menu:" + target);
            } else if (lower.startsWith("[connect]")) {
                String srv = s.substring(9).trim();
                if (!srv.isEmpty()) steps.add("server:" + srv);
            } else if (notes != null) {
                notes.add("Skipped unsupported DeluxeMenus command tag: " + s);
            }
        }
        return steps.isEmpty() ? null : String.join(";", steps);
    }

    private static String translateViewRequirement(ConfigurationSection reqSec) {
        if (reqSec == null) return null;
        ConfigurationSection reqs = reqSec.getConfigurationSection("requirements");
        if (reqs == null) return null;
        List<String> clauses = new ArrayList<>();
        for (String key : reqs.getKeys(false)) {
            ConfigurationSection r = reqs.getConfigurationSection(key);
            if (r == null) continue;
            String type = r.getString("type", "").trim().toLowerCase(Locale.ROOT);
            switch (type) {
                case "has permission" -> {
                    String perm = r.getString("permission", "").trim();
                    if (!perm.isEmpty()) clauses.add("has_permission:" + perm);
                }
                case "!has permission" -> {
                    String perm = r.getString("permission", "").trim();
                    if (!perm.isEmpty()) clauses.add("!has_permission:" + perm);
                }
                case "string equals", "string equals ignorecase" -> {
                    String in = r.getString("input", "").trim();
                    String out = r.getString("output", "").trim();
                    if (!in.isEmpty()) clauses.add(in + " == '" + out.replace("'", "") + "'");
                }
                case ">=", ">", "<=", "<", "==" -> {
                    String in = r.getString("input", "").trim();
                    String out = r.getString("output", "").trim();
                    if (!in.isEmpty() && !out.isEmpty()) clauses.add(in + " " + type + " " + out);
                }
                default -> {}
            }
        }
        return clauses.isEmpty() ? null : String.join(" && ", clauses);
    }

    private static String stripLegacyFormatting(String raw) {
        if (raw == null) return "";
        String s = LEGACY_HEX.matcher(raw).replaceAll("");
        s = LEGACY_CODE.matcher(s).replaceAll("");
        return s.trim();
    }

    private static String yamlScalar(String s) {
        if (s == null) return "\"\"";
        String clean = s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "");
        if (clean.isEmpty() || clean.matches(".*[:#\\[\\]{}&*!|>'\"%@`\\s].*")) {
            return "\"" + clean + "\"";
        }
        return clean;
    }
}
