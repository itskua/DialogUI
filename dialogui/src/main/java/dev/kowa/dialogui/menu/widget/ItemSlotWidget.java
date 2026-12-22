package dev.kowa.dialogui.menu.widget;

import dev.kowa.dialogui.api.CustomItemBridge;
import dev.kowa.dialogui.api.DataSourceProvider;
import dev.kowa.dialogui.api.ThemePalette;
import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.menu.ActionRules;
import dev.kowa.dialogui.menu.YamlMenu;
import dev.kowa.dialogui.pack.DialogFonts;
import dev.kowa.dialogui.pack.SpriteAtlas;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * RPG-styled item slot/card widget ({@code type: item_slot} and {@code type: item_grid}).
 * <p>
 * Supports vanilla materials, custom item plugins ({@code nexo:}, {@code ia:}/{@code itemsadder:},
 * {@code oraxen:}, {@code craftengine:}), live player/vault slot bindings, dynamic {@code source:}
 * grids ({@code player_inventory}, {@code ender_chest}, {@code storage:<vault>}, {@code online_players}),
 * and interactive slot modes ({@code display}, {@code take}, {@code put}, {@code swap}) with
 * {@code accept:}/{@code deny:} filters and {@code quick-move: true}.
 */
public final class ItemSlotWidget implements Widget {

    private final int x;
    private final int y;
    private final int width;
    private final int height;
    private final Material material;
    private final String customItemSpec;
    private final YamlMenu.Val amount;
    private final YamlMenu.Val name;
    private final List<YamlMenu.Val> lore;
    private final String rarity;
    private final YamlMenu.Val badge;
    private final Key atlasKey;
    private final Key spriteKey;
    private final YamlMenu.Val action;
    private final YamlMenu.Condition when;
    private final String slotSpec;
    private final YamlMenu.Val vaultSpec;
    private final String mode;
    private final String acceptFilter;
    private final String denyFilter;
    private final boolean quickMove;
    private final boolean hasExplicitMaterial;
    private final boolean hasExplicitName;
    private final boolean hasExplicitLore;
    private final YamlMenu.Val emptyName;
    private final boolean showDurability;

    private ItemSlotWidget(int x, int y, int width, int height, Material material, String customItemSpec,
                           YamlMenu.Val amount, YamlMenu.Val name, List<YamlMenu.Val> lore, String rarity,
                           YamlMenu.Val badge, Key atlasKey, Key spriteKey, YamlMenu.Val action,
                           YamlMenu.Condition when, String slotSpec, YamlMenu.Val vaultSpec, String mode,
                           String acceptFilter, String denyFilter, boolean quickMove,
                           boolean hasExplicitMaterial, boolean hasExplicitName, boolean hasExplicitLore,
                           YamlMenu.Val emptyName, boolean showDurability) {
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
        this.material = material;
        this.customItemSpec = customItemSpec;
        this.amount = amount;
        this.name = name;
        this.lore = lore == null ? List.of() : List.copyOf(lore);
        this.rarity = rarity;
        this.badge = badge;
        this.atlasKey = atlasKey;
        this.spriteKey = spriteKey;
        this.action = action;
        this.when = when;
        this.slotSpec = slotSpec;
        this.vaultSpec = vaultSpec;
        this.mode = mode;
        this.acceptFilter = acceptFilter;
        this.denyFilter = denyFilter;
        this.quickMove = quickMove;
        this.hasExplicitMaterial = hasExplicitMaterial;
        this.hasExplicitName = hasExplicitName;
        this.hasExplicitLore = hasExplicitLore;
        this.emptyName = emptyName;
        this.showDurability = showDurability;
    }

    public static String normalizeSlotSpec(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String s = raw.trim().toLowerCase(Locale.ROOT);
        return switch (s) {
            case "mainhand", "main_hand", "main-hand", "hand" -> "mainhand";
            case "offhand", "off_hand", "off-hand" -> "offhand";
            case "helmet", "head" -> "helmet";
            case "chestplate", "chest" -> "chestplate";
            case "leggings", "legs" -> "leggings";
            case "boots", "feet" -> "boots";
            default -> {
                try {
                    int idx = Integer.parseInt(s);
                    if (idx >= 0 && idx <= 107) yield String.valueOf(idx);
                } catch (NumberFormatException ignored) {}
                throw new IllegalArgumentException(
                    "Invalid item_slot 'slot': " + raw + " (expected mainhand, offhand, helmet, chestplate, leggings, boots, or 0..107)");
            }
        };
    }

    public static String normalizeMode(String raw) {
        if (raw == null || raw.isBlank()) return "display";
        String m = raw.trim().toLowerCase(Locale.ROOT);
        return switch (m) {
            case "display", "take", "put", "swap" -> m;
            default -> throw new IllegalArgumentException("Unknown item_slot mode: " + raw + " (expected display, take, put, or swap)");
        };
    }

    public static String parseFilterSpec(Object raw) {
        if (raw == null) return "";
        if (raw instanceof Collection<?> col) {
            List<String> parts = new ArrayList<>();
            for (Object o : col) {
                if (o != null && !String.valueOf(o).isBlank()) parts.add(String.valueOf(o).trim());
            }
            return String.join(",", parts);
        }
        return String.valueOf(raw).trim();
    }

    public static String buildSlotInteractAction(String target, int slotIndex, String mode,
                                                 boolean quickMove, String accept, String deny) {
        String safeTarget = target == null ? "" : target.replace("|", "_");
        String safeAccept = accept == null ? "" : accept.replace("|", ",");
        String safeDeny = deny == null ? "" : deny.replace("|", ",");
        return "slot_interact:" + safeTarget + "|" + slotIndex + "|" + mode + "|"
            + (quickMove ? "1" : "0") + "|" + safeAccept + "|" + safeDeny;
    }

    public static ItemSlotWidget parseSlot(Map<?, ?> m, int canvasHeight) {
        if (m == null) throw new IllegalArgumentException("item_slot widget requires a mapping");
        int x = WidgetSupport.num(m, "x", 0);
        int y = WidgetSupport.num(m, "y", 0);
        int width = Math.max(24, WidgetSupport.num(m, "width", 36));
        int height = Math.max(24, WidgetSupport.num(m, "height", 36));

        String slotSpec = normalizeSlotSpec(WidgetSupport.str(m, "slot", null));
        String vaultRaw = WidgetSupport.str(m, "vault", WidgetSupport.str(m, "storage", null));
        YamlMenu.Val vaultSpec = (vaultRaw == null || vaultRaw.isBlank()) ? null : WidgetSupport.valStr(vaultRaw.trim());
        String mode = normalizeMode(WidgetSupport.str(m, "mode", "display"));
        String acceptFilter = parseFilterSpec(m.get("accept"));
        String denyFilter = parseFilterSpec(m.get("deny"));
        boolean quickMove = WidgetSupport.bool(m, "quick-move", WidgetSupport.bool(m, "quick_move", false));

        String rawMat = WidgetSupport.str(m, "material", null);
        if (rawMat == null || rawMat.isBlank()) rawMat = WidgetSupport.str(m, "item", null);
        boolean hasExplicitMaterial = rawMat != null && !rawMat.isBlank();
        String customItemSpec = null;
        Material material;
        if (hasExplicitMaterial) {
            if (CustomItemBridge.isCustomSpec(rawMat)) {
                customItemSpec = rawMat.trim();
                String fallbackRaw = WidgetSupport.str(m, "fallback-material", null);
                material = (fallbackRaw != null && !fallbackRaw.isBlank())
                    ? WidgetSupport.parseMaterial(fallbackRaw)
                    : Material.PAPER;
            } else {
                material = WidgetSupport.parseMaterial(rawMat);
            }
        } else if (slotSpec != null || vaultSpec != null) {
            material = Material.GRAY_STAINED_GLASS_PANE;
        } else {
            throw new IllegalArgumentException("item_slot widget requires a non-blank 'material' (or 'slot')");
        }
        YamlMenu.Val amount = WidgetSupport.valInt(WidgetSupport.str(m, "amount", "1"), 1);
        String prettyName = customItemSpec != null ? CustomItemBridge.prettyCustomName(customItemSpec) : prettifyMaterial(material);
        boolean hasExplicitName = m.get("name") != null;
        YamlMenu.Val name = !hasExplicitName
            ? WidgetSupport.valStr(prettyName)
            : WidgetSupport.valStr(String.valueOf(m.get("name")));

        List<YamlMenu.Val> lore = List.of();
        Object loreRaw = m.get("lore");
        boolean hasExplicitLore = loreRaw != null;
        if (loreRaw != null) {
            List<YamlMenu.Val> lines = new ArrayList<>();
            if (loreRaw instanceof List<?> loreList) {
                for (Object line : loreList) {
                    if (line != null) lines.add(WidgetSupport.valStr(String.valueOf(line)));
                }
            } else {
                lines.add(WidgetSupport.valStr(String.valueOf(loreRaw)));
            }
            lore = List.copyOf(lines);
        }

        String rarity = WidgetSupport.str(m, "rarity", "common").trim().toLowerCase(Locale.ROOT);
        if (rarity.isEmpty()) rarity = "common";
        switch (rarity) {
            case "common", "uncommon", "rare", "epic", "legendary" -> {}
            default -> throw new IllegalArgumentException("Unknown item_slot rarity: " + rarity);
        }

        YamlMenu.Val badge = m.get("badge") == null
            ? null : WidgetSupport.valStr(String.valueOf(m.get("badge")));

        Key atlasKey = resolveAtlasKey(material, WidgetSupport.str(m, "atlas", null));
        Key spriteKey = resolveSpriteKey(material, WidgetSupport.str(m, "sprite", null));

        String compiledSlotAction = ActionRules.compileOnClick(m.get("on-click"), WidgetSupport.str(m, "action", "noop"),
            "slot_" + x + "_" + y);
        YamlMenu.Val action = WidgetSupport.valStr(compiledSlotAction == null ? "noop" : compiledSlotAction);
        YamlMenu.Condition when = YamlMenu.Condition.parse(WidgetSupport.str(m, "when", null));
        String emptyLabel = WidgetSupport.str(m, "empty-name", WidgetSupport.str(m, "empty_name", "Empty"));
        YamlMenu.Val emptyName = WidgetSupport.valStr(emptyLabel == null || emptyLabel.isBlank() ? "Empty" : emptyLabel);
        boolean showDurability = WidgetSupport.bool(m, "show-durability", true);
        return new ItemSlotWidget(x, y, width, height, material, customItemSpec, amount, name, lore, rarity, badge,
            atlasKey, spriteKey, action, when, slotSpec, vaultSpec, mode, acceptFilter, denyFilter, quickMove,
            hasExplicitMaterial, hasExplicitName, hasExplicitLore, emptyName, showDurability);
    }

    private static Key resolveAtlasKey(Material mat, String atlasRaw) {
        String defaultAtlas = safeIsBlock(mat) ? "minecraft:blocks" : "minecraft:items";
        String atlasStr = (atlasRaw == null || atlasRaw.isBlank()) ? defaultAtlas : normalizeKey(atlasRaw);
        try { return Key.key(atlasStr); }
        catch (Exception ex) { throw new IllegalArgumentException("Invalid item_slot atlas key: " + atlasStr, ex); }
    }

    private static Key resolveSpriteKey(Material mat, String spriteRaw) {
        String materialKey = mat.getKey().getKey();
        String defaultSprite = (safeIsBlock(mat) ? "minecraft:block/" : "minecraft:item/") + materialKey;
        String spriteStr = (spriteRaw == null || spriteRaw.isBlank()) ? defaultSprite : normalizeKey(spriteRaw);
        try { return Key.key(spriteStr); }
        catch (Exception ex) { throw new IllegalArgumentException("Invalid item_slot sprite key: " + spriteStr, ex); }
    }

    /** Parses an {@code item_grid} into either static {@link ItemSlotWidget}s or a dynamic {@code source:} grid widget. */
    public static List<Widget> parseGridWidgets(Map<?, ?> m, int canvasHeight) {
        if (m == null) throw new IllegalArgumentException("item_grid widget requires a mapping");
        String sourceRaw = WidgetSupport.str(m, "source", null);
        if (sourceRaw != null && !sourceRaw.isBlank()) {
            return List.of(DynamicItemGridWidget.parse(m, canvasHeight));
        }
        List<ItemSlotWidget> slots = parseGrid(m, canvasHeight);
        return new ArrayList<>(slots);
    }

    public static List<ItemSlotWidget> parseGrid(Map<?, ?> m, int canvasHeight) {
        if (m == null) throw new IllegalArgumentException("item_grid widget requires a mapping");
        int gridX = WidgetSupport.num(m, "x", 0);
        int gridY = WidgetSupport.num(m, "y", 0);
        int columns = WidgetSupport.num(m, "columns", 4);
        if (columns < 1) throw new IllegalArgumentException("item_grid columns must be >= 1: " + columns);
        int slotWidth = Math.max(24, WidgetSupport.num(m, "slot-width", 36));
        int slotHeight = Math.max(24, WidgetSupport.num(m, "slot-height", 36));
        int gapX = Math.max(0, WidgetSupport.num(m, "gap-x", 6));
        int gapY = Math.max(0, WidgetSupport.num(m, "gap-y", 6));

        Object slotsRaw = m.get("slots");
        if (!(slotsRaw instanceof List<?> slots) || slots.isEmpty()) {
            throw new IllegalArgumentException("item_grid widget requires a non-empty 'slots' list (or a 'source')");
        }
        String gridWhen = WidgetSupport.str(m, "when", null);
        String gridMode = WidgetSupport.str(m, "mode", null);
        Object gridAccept = m.get("accept");
        Object gridDeny = m.get("deny");
        Object gridQuick = m.get("quick-move") != null ? m.get("quick-move") : m.get("quick_move");
        Object gridVault = m.get("vault") != null ? m.get("vault") : m.get("storage");
        List<ItemSlotWidget> out = new ArrayList<>(slots.size());
        for (int i = 0; i < slots.size(); i++) {
            Object entry = slots.get(i);
            if (!(entry instanceof Map<?, ?> slotMap)) {
                throw new IllegalArgumentException("item_grid slots must be mappings");
            }
            LinkedHashMap<Object, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : slotMap.entrySet()) copy.put(e.getKey(), e.getValue());
            int col = i % columns;
            int row = i / columns;
            copy.put("x", gridX + col * (slotWidth + gapX));
            copy.put("y", gridY + row * (slotHeight + gapY));
            if (copy.get("width") == null) copy.put("width", slotWidth);
            if (copy.get("height") == null) copy.put("height", slotHeight);
            if (copy.get("mode") == null && gridMode != null) copy.put("mode", gridMode);
            if (copy.get("accept") == null && gridAccept != null) copy.put("accept", gridAccept);
            if (copy.get("deny") == null && gridDeny != null) copy.put("deny", gridDeny);
            if (copy.get("quick-move") == null && copy.get("quick_move") == null && gridQuick != null) copy.put("quick-move", gridQuick);
            if (copy.get("vault") == null && copy.get("storage") == null && gridVault != null) copy.put("vault", gridVault);
            String slotWhen = copy.get("when") == null ? null : String.valueOf(copy.get("when"));
            String combined = combineConditions(gridWhen, slotWhen);
            if (combined == null) copy.remove("when");
            else copy.put("when", combined);
            out.add(parseSlot(copy, canvasHeight));
        }
        return List.copyOf(out);
    }

    private static String combineConditions(String outer, String inner) {
        boolean hasOuter = outer != null && !outer.isBlank();
        boolean hasInner = inner != null && !inner.isBlank();
        if (hasOuter && hasInner) return "(" + outer + ") && (" + inner + ")";
        if (hasOuter) return outer;
        if (hasInner) return inner;
        return null;
    }

    private static boolean safeIsBlock(Material material) {
        try {
            return material.isBlock();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String normalizeKey(String raw) {
        String trimmed = raw.trim();
        return trimmed.indexOf(':') < 0 ? "minecraft:" + trimmed : trimmed;
    }

    static String prettifyMaterial(Material material) {
        String raw = material.getKey().getKey();
        if (raw == null || raw.isEmpty()) return material.name();
        StringBuilder sb = new StringBuilder(raw.length());
        boolean capitalize = true;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '_') {
                sb.append(' ');
                capitalize = true;
            } else {
                sb.append(capitalize ? Character.toUpperCase(c) : c);
                capitalize = false;
            }
        }
        return sb.toString();
    }

    @Override
    public YamlMenu.Condition when() {
        return when;
    }

    @Override
    public void contributeToAtlas(SpriteAtlas atlas, int baseOffsetY, int canvasWidth, int canvasHeight, ChildHost host) {
        int absY = baseOffsetY + y;
        WidgetSupport.registerThemedBox(atlas, width, height, absY);
        WidgetSupport.registerHitbox(atlas, width, height, absY);
        if ((slotSpec != null || vaultSpec != null) && showDurability) {
            atlas.registerSmoothBarIcons();
            int barY = absY + height - 4;
            if (barY >= 0 && barY < SpriteAtlas.MAX_CANVAS_HEIGHT) atlas.registerIconYs(barY);
        }
    }

    private static ItemStack resolvePlayerSlot(Player player, String slotSpec) {
        if (player == null || slotSpec == null) return null;
        try {
            PlayerInventory inv = player.getInventory();
            if (inv == null) return null;
            return switch (slotSpec) {
                case "mainhand" -> inv.getItemInMainHand();
                case "offhand" -> inv.getItemInOffHand();
                case "helmet" -> inv.getHelmet();
                case "chestplate" -> inv.getChestplate();
                case "leggings" -> inv.getLeggings();
                case "boots" -> inv.getBoots();
                default -> {
                    int idx = Integer.parseInt(slotSpec);
                    yield inv.getItem(idx);
                }
            };
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static ItemStack resolveVaultSlot(Map<String, Object> state, Player player, String vault, int slotIdx) {
        if (vault == null || vault.isBlank() || slotIdx < 0) return null;
        String sourceSpec = ("ender_chest".equalsIgnoreCase(vault) || "player_inventory".equalsIgnoreCase(vault)
            || vault.toLowerCase(Locale.ROOT).startsWith("storage:"))
            ? vault : ("storage:" + vault);
        List<Map<String, Object>> rows = DataSourceProvider.resolveFromState(state, player, sourceSpec);
        if (slotIdx < rows.size()) {
            Object raw = rows.get(slotIdx).get("itemStack");
            if (raw instanceof ItemStack is) return is;
        }
        return null;
    }

    static Double computeDurabilityFraction(ItemStack item) {
        if (item == null) return null;
        try {
            int maxDur = item.getType().getMaxDurability();
            if (maxDur <= 0) return null;
            ItemMeta meta = item.getItemMeta();
            if (meta instanceof Damageable dmg && dmg.hasDamage() && dmg.getDamage() > 0) {
                return Math.clamp(1.0d - (dmg.getDamage() / (double) maxDur), 0.0d, 1.0d);
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private String resolveInteractiveAction(Map<String, Object> state, Player player, String explicitAction) {
        if ("display".equals(mode)) return explicitAction;
        int idx = -1;
        if (slotSpec != null) {
            try { idx = Integer.parseInt(slotSpec); } catch (NumberFormatException ignored) {}
        }
        if (idx < 0) idx = 0;
        String target;
        if (vaultSpec != null) {
            String v = WidgetSupport.resolveText(vaultSpec, state, player).trim();
            target = ("ender_chest".equalsIgnoreCase(v) || "player_inventory".equalsIgnoreCase(v)
                || v.toLowerCase(Locale.ROOT).startsWith("storage:")) ? v : ("storage:" + v);
        } else if (slotSpec != null) {
            target = "player_inventory";
        } else {
            return explicitAction;
        }
        String interact = buildSlotInteractAction(target, idx, mode, quickMove, acceptFilter, denyFilter);
        if (explicitAction == null || explicitAction.isBlank() || "noop".equalsIgnoreCase(explicitAction)) {
            return interact;
        }
        return WidgetSupport.combineActions(interact, explicitAction);
    }

    @Override
    public void renderBase(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                           Map<String, Object> state, Player player, long tick, ChildHost host) {
        if (when != null && !when.test(state, player)) return;
        ThemePalette theme = WidgetSupport.resolveTheme(state);
        int rarityColor = WidgetSupport.rarityBorder(theme, rarity);
        boolean shadow = theme.textShadow();
        String explicitAct = WidgetSupport.resolveText(action, state, player).trim();
        if (explicitAct.isEmpty()) explicitAct = "noop";
        String actionStr = resolveInteractiveAction(state, player, explicitAct);

        Material effMaterial = material;
        Key effAtlas = atlasKey;
        Key effSprite = spriteKey;
        int resolvedAmount = Math.max(1, amount.asInt(state));
        String resolvedName = WidgetSupport.resolveText(name, state, player);
        List<String> resolvedLore = null;
        if (!lore.isEmpty()) {
            resolvedLore = new ArrayList<>(lore.size());
            for (YamlMenu.Val line : lore) resolvedLore.add(WidgetSupport.resolveText(line, state, player));
        }
        ItemStack liveItem = null;
        Double durabilityFrac = null;

        if (vaultSpec != null || slotSpec != null) {
            if (vaultSpec != null) {
                int slotIdx = 0;
                if (slotSpec != null) {
                    try { slotIdx = Integer.parseInt(slotSpec); } catch (NumberFormatException ignored) {}
                }
                liveItem = resolveVaultSlot(state, player, WidgetSupport.resolveText(vaultSpec, state, player).trim(), slotIdx);
            } else {
                liveItem = resolvePlayerSlot(player, slotSpec);
            }
            if (liveItem == null || liveItem.getType() == Material.AIR || liveItem.getAmount() <= 0) {
                renderEmptySlot(root, target, atlas, theme, shadow, x, y, width, height,
                    hasExplicitMaterial ? atlasKey : null, hasExplicitMaterial ? spriteKey : null,
                    WidgetSupport.resolveText(emptyName, state, player), actionStr);
                return;
            }
            effMaterial = liveItem.getType();
            effAtlas = resolveAtlasKey(effMaterial, null);
            effSprite = resolveSpriteKey(effMaterial, null);
            resolvedAmount = Math.max(1, liveItem.getAmount());
            if (!hasExplicitName) resolvedName = extractItemName(liveItem, effMaterial);
            if (!hasExplicitLore) {
                List<String> liveLore = extractItemLore(liveItem);
                if (liveLore != null) resolvedLore = liveLore;
            }
            if (showDurability) durabilityFrac = computeDurabilityFraction(liveItem);
        } else if (customItemSpec != null) {
            ItemStack resolvedCustom = CustomItemBridge.resolveCustomItem(customItemSpec, resolvedAmount);
            if (resolvedCustom != null && resolvedCustom.getType() != Material.AIR) {
                liveItem = resolvedCustom;
                effMaterial = resolvedCustom.getType();
                effAtlas = resolveAtlasKey(effMaterial, null);
                effSprite = resolveSpriteKey(effMaterial, null);
                if (!hasExplicitName) resolvedName = extractItemName(resolvedCustom, effMaterial);
                if (!hasExplicitLore) {
                    List<String> customLore = extractItemLore(resolvedCustom);
                    if (customLore != null) resolvedLore = customLore;
                }
            }
        }

        if (resolvedName == null || resolvedName.isBlank()) resolvedName = prettifyMaterial(effMaterial);
        String badgeText = badge == null ? "" : WidgetSupport.resolveText(badge, state, player).trim();
        ItemStack itemStack = liveItem != null
            ? liveItem
            : WidgetSupport.buildItemStack(effMaterial, resolvedAmount, resolvedName, resolvedLore);

        renderPopulatedSlot(root, target, atlas, theme, shadow, x, y, width, height,
            rarityColor, rarity, effAtlas, effSprite, resolvedAmount, resolvedName, resolvedLore,
            badgeText, durabilityFrac, actionStr, itemStack);
    }

    static String extractItemName(ItemStack item, Material fallbackMat) {
        try {
            ItemMeta meta = item.getItemMeta();
            if (meta != null && meta.hasDisplayName() && meta.displayName() != null) {
                String plain = PlainTextComponentSerializer.plainText().serialize(meta.displayName());
                if (plain != null && !plain.isBlank()) return plain;
            }
        } catch (Throwable ignored) {}
        String customId = CustomItemBridge.identify(item);
        if (customId != null) return CustomItemBridge.prettyCustomName(customId);
        return prettifyMaterial(fallbackMat);
    }

    static List<String> extractItemLore(ItemStack item) {
        try {
            ItemMeta meta = item.getItemMeta();
            if (meta != null && meta.hasLore() && meta.lore() != null) {
                List<String> lines = new ArrayList<>();
                for (Component c : meta.lore()) {
                    if (c != null) lines.add(PlainTextComponentSerializer.plainText().serialize(c));
                }
                if (!lines.isEmpty()) return lines;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    static void renderEmptySlot(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                                ThemePalette theme, boolean shadow, int x, int y, int width, int height,
                                Key placeholderAtlas, Key placeholderSprite, String emptyLabel, String actionStr) {
        WidgetSupport.drawThemedBox(root, target, atlas, x, y, width, height,
            theme.recess(), theme.border(), theme.recess());
        int spriteY = y + (height - 8) / 2;
        if (placeholderAtlas != null && placeholderSprite != null && WidgetSupport.yInBounds(root, target, spriteY)) {
            int spriteX = width < 72 ? x + (width - 8) / 2 : x + 8;
            target.drawAtlasSprite(placeholderAtlas, placeholderSprite, spriteX, spriteY);
        }
        String emptyTxt = (emptyLabel == null || emptyLabel.isBlank()) ? "Empty" : emptyLabel.trim();
        if (width >= 72) {
            int nameY = y + (height - 8) / 2;
            if (WidgetSupport.yInBounds(root, target, nameY)) {
                int tx = placeholderSprite != null ? x + 22 : x + 8;
                String fitted = DialogFonts.truncateMicro(emptyTxt, Math.max(0, width - (tx - x) - 8));
                if (!fitted.isEmpty()) {
                    target.drawMicro(fitted, tx, nameY, theme.textDim(), shadow, PixelCanvas.Align.LEFT);
                }
            }
        }
        WidgetSupport.addHitbox(root, target, atlas, x, y, width, height, actionStr, Component.text(emptyTxt));
    }

    static void renderPopulatedSlot(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                                    ThemePalette theme, boolean shadow, int x, int y, int width, int height,
                                    int rarityColor, String rarity, Key effAtlas, Key effSprite,
                                    int resolvedAmount, String resolvedName, List<String> resolvedLore,
                                    String badgeText, Double durabilityFrac, String actionStr, ItemStack itemStack) {
        WidgetSupport.drawThemedBox(root, target, atlas, x, y, width, height,
            theme.recess(), rarityColor, theme.sheen());

        int spriteY = y + (height - 8) / 2;
        if (width < 72) {
            int spriteX = x + (width - 8) / 2;
            if (WidgetSupport.yInBounds(root, target, spriteY)) {
                target.drawAtlasSprite(effAtlas, effSprite, spriteX, spriteY);
            }
            if (badgeText != null && !badgeText.isEmpty()) {
                int badgeY = y + 3;
                if (WidgetSupport.yInBounds(root, target, badgeY)) {
                    String fittedBadge = DialogFonts.truncateMicro(badgeText, Math.max(0, width - 6));
                    if (!fittedBadge.isEmpty()) {
                        target.drawMicro(fittedBadge, x + width - 3, badgeY, rarityColor, shadow, PixelCanvas.Align.RIGHT);
                    }
                }
            }
            if (resolvedAmount > 1) {
                int amountY = y + height - 8;
                if (WidgetSupport.yInBounds(root, target, amountY)) {
                    String amountText = DialogFonts.truncateMicro("x" + resolvedAmount, Math.max(0, width - 6));
                    if (!amountText.isEmpty()) {
                        target.drawMicro(amountText, x + width - 3, amountY,
                            theme.textMuted(), shadow, PixelCanvas.Align.RIGHT);
                    }
                }
            }
        } else {
            int spriteX = x + 8;
            if (WidgetSupport.yInBounds(root, target, spriteY)) {
                target.drawAtlasSprite(effAtlas, effSprite, spriteX, spriteY);
            }

            int badgeReserve = 0;
            int nameY = y + 6;
            if (badgeText != null && !badgeText.isEmpty()) {
                String fittedBadge = DialogFonts.truncateMicro(badgeText, Math.max(0, width - 30));
                int badgeW = DialogFonts.measureMicro(fittedBadge);
                if (badgeW > 0 && WidgetSupport.yInBounds(root, target, nameY)) {
                    target.drawMicro(fittedBadge, x + width - 8, nameY, rarityColor, shadow, PixelCanvas.Align.RIGHT);
                    badgeReserve = badgeW + 6;
                }
            }

            int nameMaxW = width - 22 - 8 - badgeReserve;
            if (nameMaxW > 0 && WidgetSupport.yInBounds(root, target, nameY)) {
                String fittedName = DialogFonts.truncate(resolvedName, nameMaxW, true);
                if (!fittedName.isEmpty()) {
                    target.drawText(fittedName, x + 22, nameY, theme.text(), true, shadow, PixelCanvas.Align.LEFT);
                }
            }

            String subtitle = "";
            if (resolvedLore != null) {
                for (String line : resolvedLore) {
                    if (line != null && !line.isBlank()) {
                        subtitle = line.trim();
                        break;
                    }
                }
            }
            if (subtitle.isEmpty()) subtitle = rarity;
            String stackText = resolvedAmount > 1 ? "x" + resolvedAmount : "";
            int stackW = 0;
            if (!stackText.isEmpty()) {
                String fittedStack = DialogFonts.truncateMicro(stackText, Math.max(0, width - 30));
                stackW = DialogFonts.measureMicro(fittedStack) + 4;
            }
            int subY = y + 18;
            if (WidgetSupport.yInBounds(root, target, subY)) {
                int subMaxW = width - 22 - 8 - stackW;
                if (subMaxW > 0) {
                    String fittedSub = DialogFonts.truncateMicro(subtitle, subMaxW);
                    if (!fittedSub.isEmpty()) {
                        target.drawMicro(fittedSub, x + 22, subY, theme.textMuted(), shadow, PixelCanvas.Align.LEFT);
                    }
                }
                if (!stackText.isEmpty()) {
                    String fittedStack = DialogFonts.truncateMicro(stackText, Math.max(0, width - 30));
                    if (!fittedStack.isEmpty()) {
                        target.drawMicro(fittedStack, x + width - 8, subY,
                            theme.textMuted(), shadow, PixelCanvas.Align.RIGHT);
                    }
                }
            }
        }

        if (durabilityFrac != null && width >= 20) {
            int barX = x + 4;
            int barY = y + height - 4;
            int barW = width - 8;
            int fillW = Math.max(2, (int) Math.round(barW * durabilityFrac));
            int durCol = durabilityFrac > 0.5d ? theme.success() : (durabilityFrac > 0.2d ? theme.gold() : theme.danger());
            for (int dx = 0; dx < barW; dx += 2) {
                WidgetSupport.drawIconIfBound(root, target, atlas, "px_2", barX + dx, barY,
                    dx < fillW ? durCol : theme.border());
            }
        }

        WidgetSupport.addItemHitbox(root, target, atlas, x, y, width, height, actionStr, itemStack);
    }

    /**
     * Dynamic {@code type: item_grid} backed by a {@link DataSourceProvider} ({@code source: player_inventory},
     * {@code source: ender_chest}, {@code source: storage:<vault>}, {@code source: online_players}, etc.).
     */
    public static final class DynamicItemGridWidget implements Widget {
        private final int x;
        private final int y;
        private final int columns;
        private final int maxSlots;
        private final int slotWidth;
        private final int slotHeight;
        private final int gapX;
        private final int gapY;
        private final YamlMenu.Val source;
        private final YamlMenu.Val offset;
        private final String rarity;
        private final String mode;
        private final String acceptFilter;
        private final String denyFilter;
        private final boolean quickMove;
        private final YamlMenu.Val actionTemplate;
        private final YamlMenu.Val emptyName;
        private final boolean showDurability;
        private final YamlMenu.Condition when;

        private DynamicItemGridWidget(int x, int y, int columns, int maxSlots, int slotWidth, int slotHeight,
                                      int gapX, int gapY, YamlMenu.Val source, YamlMenu.Val offset, String rarity,
                                      String mode, String acceptFilter, String denyFilter, boolean quickMove,
                                      YamlMenu.Val actionTemplate, YamlMenu.Val emptyName, boolean showDurability,
                                      YamlMenu.Condition when) {
            this.x = x;
            this.y = y;
            this.columns = columns;
            this.maxSlots = maxSlots;
            this.slotWidth = slotWidth;
            this.slotHeight = slotHeight;
            this.gapX = gapX;
            this.gapY = gapY;
            this.source = source;
            this.offset = offset;
            this.rarity = rarity;
            this.mode = mode;
            this.acceptFilter = acceptFilter;
            this.denyFilter = denyFilter;
            this.quickMove = quickMove;
            this.actionTemplate = actionTemplate;
            this.emptyName = emptyName;
            this.showDurability = showDurability;
            this.when = when;
        }

        public static DynamicItemGridWidget parse(Map<?, ?> m, int canvasHeight) {
            int x = WidgetSupport.num(m, "x", 0);
            int y = WidgetSupport.num(m, "y", 0);
            int columns = Math.max(1, WidgetSupport.num(m, "columns", 9));
            int slotWidth = Math.max(24, WidgetSupport.num(m, "slot-width", 32));
            int slotHeight = Math.max(24, WidgetSupport.num(m, "slot-height", 32));
            int gapX = Math.max(0, WidgetSupport.num(m, "gap-x", 4));
            int gapY = Math.max(0, WidgetSupport.num(m, "gap-y", 4));
            String srcRaw = WidgetSupport.str(m, "source", "").trim();
            YamlMenu.Val source = WidgetSupport.valStr(srcRaw);
            int defaultSlots = srcRaw.toLowerCase(Locale.ROOT).startsWith("player_inventory") ? 36 : 27;
            int rows = WidgetSupport.num(m, "rows", 0);
            int limit = WidgetSupport.num(m, "limit", WidgetSupport.num(m, "size", rows > 0 ? rows * columns : defaultSlots));
            int maxSlots = Math.clamp(limit, 1, 108);
            YamlMenu.Val offset = WidgetSupport.valInt(WidgetSupport.str(m, "offset", "0"), 0);
            String rarity = WidgetSupport.str(m, "rarity", "common").trim().toLowerCase(Locale.ROOT);
            if (rarity.isEmpty()) rarity = "common";
            String mode = normalizeMode(WidgetSupport.str(m, "mode", "display"));
            String accept = parseFilterSpec(m.get("accept"));
            String deny = parseFilterSpec(m.get("deny"));
            boolean quickMove = WidgetSupport.bool(m, "quick-move", WidgetSupport.bool(m, "quick_move", false));
            String compiledAct = ActionRules.compileOnClick(m.get("on-click"),
                WidgetSupport.str(m, "action", WidgetSupport.str(m, "item-action", WidgetSupport.str(m, "on-select", ""))),
                "grid_" + x + "_" + y);
            YamlMenu.Val actionTpl = (compiledAct == null || compiledAct.isBlank()) ? null : WidgetSupport.valStr(compiledAct);
            String emptyLbl = WidgetSupport.str(m, "empty-name", WidgetSupport.str(m, "empty_name", "Empty"));
            YamlMenu.Val emptyName = WidgetSupport.valStr(emptyLbl == null || emptyLbl.isBlank() ? "Empty" : emptyLbl);
            boolean showDurability = WidgetSupport.bool(m, "show-durability", true);
            YamlMenu.Condition when = YamlMenu.Condition.parse(WidgetSupport.str(m, "when", null));
            return new DynamicItemGridWidget(x, y, columns, maxSlots, slotWidth, slotHeight, gapX, gapY,
                source, offset, rarity, mode, accept, deny, quickMove, actionTpl, emptyName, showDurability, when);
        }

        @Override public YamlMenu.Condition when() { return when; }

        @Override
        public void contributeToAtlas(SpriteAtlas atlas, int baseOffsetY, int canvasWidth, int canvasHeight, ChildHost host) {
            int rows = Math.max(1, (maxSlots + columns - 1) / columns);
            for (int r = 0; r < rows; r++) {
                int absY = baseOffsetY + y + r * (slotHeight + gapY);
                if (absY < 0 || absY >= SpriteAtlas.MAX_CANVAS_HEIGHT) continue;
                WidgetSupport.registerThemedBox(atlas, slotWidth, slotHeight, absY);
                WidgetSupport.registerHitbox(atlas, slotWidth, slotHeight, absY);
                if (showDurability) {
                    atlas.registerSmoothBarIcons();
                    int barY = absY + slotHeight - 4;
                    if (barY >= 0 && barY < SpriteAtlas.MAX_CANVAS_HEIGHT) atlas.registerIconYs(barY);
                }
            }
        }

        @Override
        public void renderBase(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                               Map<String, Object> state, Player player, long tick, ChildHost host) {
            if (when != null && !when.test(state, player)) return;
            ThemePalette theme = WidgetSupport.resolveTheme(state);
            boolean shadow = theme.textShadow();
            int rarityColor = WidgetSupport.rarityBorder(theme, rarity);
            String srcSpec = WidgetSupport.resolveText(source, state, player).trim();
            List<Map<String, Object>> rows = DataSourceProvider.resolveFromState(state, player, srcSpec);
            int start = Math.max(0, offset.asInt(state));
            boolean isVaultLike = srcSpec.toLowerCase(Locale.ROOT).startsWith("storage:")
                || "player_inventory".equalsIgnoreCase(srcSpec)
                || "ender_chest".equalsIgnoreCase(srcSpec);
            int renderCount = isVaultLike ? maxSlots : Math.min(maxSlots, Math.max(0, rows.size() - start));
            String emptyTxt = WidgetSupport.resolveText(emptyName, state, player);

            for (int cell = 0; cell < renderCount; cell++) {
                int dataIdx = start + cell;
                int col = cell % columns;
                int row = cell / columns;
                int sx = x + col * (slotWidth + gapX);
                int sy = y + row * (slotHeight + gapY);
                if (!WidgetSupport.yInBounds(root, target, sy)) continue;

                Map<String, Object> entry = dataIdx < rows.size() ? rows.get(dataIdx) : Map.of();
                int slotNum = entry.get("slot") instanceof Number n ? n.intValue() : dataIdx;
                String explicitAct = "";
                if (actionTemplate != null) {
                    String pre = substituteGridTokens(actionTemplate.raw(), entry, slotNum, dataIdx);
                    explicitAct = WidgetSupport.resolveText(WidgetSupport.valStr(pre), state, player).trim();
                }
                String act = !"display".equals(mode) && isVaultLike
                    ? WidgetSupport.combineActions(buildSlotInteractAction(srcSpec, slotNum, mode, quickMove, acceptFilter, denyFilter), explicitAct)
                    : (explicitAct.isEmpty() ? "noop" : explicitAct);

                ItemStack stack = entry.get("itemStack") instanceof ItemStack is ? is : null;
                boolean isEmpty = stack == null || stack.getType() == Material.AIR || stack.getAmount() <= 0;
                if (isEmpty && entry.get("material") != null && !Boolean.TRUE.equals(entry.get("empty"))) {
                    String matSpec = String.valueOf(entry.get("material")).trim();
                    int amt = entry.get("amount") instanceof Number n ? Math.max(1, n.intValue()) : 1;
                    stack = CustomItemBridge.resolveItem(matSpec, amt);
                    isEmpty = stack == null || stack.getType() == Material.AIR;
                }
                if (isEmpty) {
                    renderEmptySlot(root, target, atlas, theme, shadow, sx, sy, slotWidth, slotHeight,
                        null, null, emptyTxt, act);
                    continue;
                }

                Material effMat = stack.getType();
                Key effAtlas = resolveAtlasKey(effMat, null);
                Key effSprite = resolveSpriteKey(effMat, null);
                int amt = Math.max(1, stack.getAmount());
                String itemName = entry.get("name") != null && !String.valueOf(entry.get("name")).isBlank()
                    ? String.valueOf(entry.get("name"))
                    : extractItemName(stack, effMat);
                List<String> itemLore = extractItemLore(stack);
                if (itemLore == null && entry.get("subtitle") != null) {
                    itemLore = List.of(String.valueOf(entry.get("subtitle")));
                }
                String bdg = entry.get("badge") != null ? String.valueOf(entry.get("badge")) : "";
                Double dur = showDurability ? computeDurabilityFraction(stack) : null;
                renderPopulatedSlot(root, target, atlas, theme, shadow, sx, sy, slotWidth, slotHeight,
                    rarityColor, rarity, effAtlas, effSprite, amt, itemName, itemLore, bdg, dur, act, stack);
            }
        }

        private static String substituteGridTokens(String raw, Map<String, Object> entry, int slotNum, int index) {
            if (raw == null || raw.isEmpty() || raw.indexOf('{') < 0) return raw == null ? "" : raw;
            String out = raw.replace("{slot}", String.valueOf(slotNum))
                .replace("{item_slot}", String.valueOf(slotNum))
                .replace("{item_index}", String.valueOf(index))
                .replace("{item_id}", entry.get("id") == null ? String.valueOf(slotNum) : String.valueOf(entry.get("id")))
                .replace("{item_label}", entry.get("label") == null ? "" : String.valueOf(entry.get("label")));
            for (Map.Entry<String, Object> e : entry.entrySet()) {
                if (e.getKey() != null && e.getValue() != null && !(e.getValue() instanceof ItemStack)) {
                    out = out.replace("{item." + e.getKey() + "}", String.valueOf(e.getValue()));
                }
            }
            return out;
        }
    }
}
