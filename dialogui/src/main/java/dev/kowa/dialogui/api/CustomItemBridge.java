package dev.kowa.dialogui.api;

import dev.kowa.dialogui.menu.widget.WidgetSupport;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.lang.reflect.Method;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Optional, zero-compile-dependency reflection bridge for custom item plugins
 * ({@code nexo:}, {@code ia:} / {@code itemsadder:}, {@code oraxen:}, {@code craftengine:}).
 * <p>
 * Resolves custom item specs into real {@link ItemStack}s (preserving CustomModelData, item model keys,
 * enchants, and lore) and identifies/matches inventory stacks cleanly without requiring any external SDK
 * at compile or runtime.
 */
public final class CustomItemBridge {

    /** Custom item provider SPI (usable by third-party plugins and deterministic unit tests). */
    public interface CustomItemProvider {
        /** Builds an {@link ItemStack} for the given canonical prefix and item id, or {@code null} if unknown. */
        ItemStack resolve(String prefix, String id);

        /** Identifies a custom {@link ItemStack} as {@code "<prefix>:<id>"} (e.g. {@code "nexo:ruby_sword"}), or {@code null}. */
        String identify(ItemStack stack);
    }

    private static volatile CustomItemProvider testProvider;
    private static final Map<String, CustomItemProvider> customResolvers = new ConcurrentHashMap<>();

    private CustomItemBridge() {}

    /** Installs (or clears, when {@code null}) a deterministic custom item provider for unit tests. */
    public static void setTestProvider(CustomItemProvider provider) {
        testProvider = provider;
    }

    /** Registers a custom item prefix resolver (e.g. {@code "mmoitems"}). */
    public static void registerResolver(String prefix, CustomItemProvider provider) {
        if (prefix == null || prefix.isBlank() || provider == null) return;
        customResolvers.put(normalizePrefix(prefix), provider);
    }

    /** Unregisters a previously registered custom item prefix resolver. */
    public static boolean unregisterResolver(String prefix) {
        if (prefix == null || prefix.isBlank()) return false;
        return customResolvers.remove(normalizePrefix(prefix)) != null;
    }

    private static String normalizePrefix(String prefix) {
        String p = prefix.trim().toLowerCase(Locale.ROOT);
        if (p.endsWith(":")) p = p.substring(0, p.length() - 1);
        return "itemsadder".equals(p) ? "ia" : p;
    }

    /** Returns {@code true} if {@code raw} uses a custom item plugin prefix ({@code nexo:}, {@code ia:}, {@code itemsadder:}, {@code oraxen:}, {@code craftengine:}, or a registered prefix). */
    public static boolean isCustomSpec(String raw) {
        if (raw == null || raw.isBlank()) return false;
        int colon = raw.indexOf(':');
        if (colon <= 0 || colon >= raw.length() - 1) return false;
        String pfx = raw.substring(0, colon).trim().toLowerCase(Locale.ROOT);
        if ("nexo".equals(pfx) || "ia".equals(pfx) || "itemsadder".equals(pfx)
            || "oraxen".equals(pfx) || "craftengine".equals(pfx)) {
            return true;
        }
        return customResolvers.containsKey(normalizePrefix(pfx));
    }

    /** Normalizes a custom item spec to canonical {@code "<prefix>:<id>"} form (mapping {@code itemsadder:} to {@code ia:}). */
    public static String normalizeSpec(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        int colon = s.indexOf(':');
        if (colon <= 0 || colon >= s.length() - 1) return s.toLowerCase(Locale.ROOT);
        String pfx = normalizePrefix(s.substring(0, colon));
        String id = s.substring(colon + 1).trim();
        return pfx + ":" + id;
    }

    /** Resolves a custom item spec ({@code nexo:<id>}, {@code ia:<ns:id>}, {@code oraxen:<id>}, {@code craftengine:<id>}) into an {@link ItemStack}, or {@code null}. */
    public static ItemStack resolveCustomItem(String spec, int amount) {
        if (!isCustomSpec(spec)) return null;
        int colon = spec.indexOf(':');
        String prefix = normalizePrefix(spec.substring(0, colon));
        String id = spec.substring(colon + 1).trim();
        if (id.isEmpty()) return null;

        ItemStack stack = null;
        CustomItemProvider test = testProvider;
        if (test != null) {
            try { stack = test.resolve(prefix, id); } catch (Throwable ignored) {}
        }
        if (stack == null) {
            CustomItemProvider reg = customResolvers.get(prefix);
            if (reg != null) {
                try { stack = reg.resolve(prefix, id); } catch (Throwable ignored) {}
            }
        }
        if (stack == null) {
            stack = switch (prefix) {
                case "nexo" -> resolveNexo(id);
                case "ia" -> resolveItemsAdder(id);
                case "oraxen" -> resolveOraxen(id);
                case "craftengine" -> resolveCraftEngine(id);
                default -> null;
            };
        }
        if (stack == null) return null;
        ItemStack copy = safeClone(stack);
        if (amount > 0) {
            try { copy.setAmount(amount); } catch (Throwable ignored) {}
        }
        return copy;
    }

    /** Resolves either a custom item spec or a vanilla {@link Material} spec into an {@link ItemStack}, or {@code null}. */
    public static ItemStack resolveItem(String spec, int amount) {
        if (spec == null || spec.isBlank()) return null;
        int qty = Math.max(1, amount);
        if (isCustomSpec(spec)) {
            return resolveCustomItem(spec, qty);
        }
        String matName = spec.trim();
        if (matName.regionMatches(true, 0, "minecraft:", 0, 10)) {
            matName = matName.substring(10);
        }
        Material mat = Material.matchMaterial(matName);
        if (mat == null) return null;
        return WidgetSupport.buildItemStack(mat, qty, null, null);
    }

    /** Identifies a custom {@link ItemStack} as canonical {@code "<prefix>:<id>"}, or {@code null} for vanilla items. */
    public static String identify(ItemStack stack) {
        if (stack == null || stack.getType() == Material.AIR) return null;
        CustomItemProvider test = testProvider;
        if (test != null) {
            try {
                String id = test.identify(stack);
                if (id != null && !id.isBlank()) return normalizeSpec(id);
            } catch (Throwable ignored) {}
        }
        for (CustomItemProvider resolver : customResolvers.values()) {
            try {
                String id = resolver.identify(stack);
                if (id != null && !id.isBlank()) return normalizeSpec(id);
            } catch (Throwable ignored) {}
        }
        String nexo = identifyNexo(stack);
        if (nexo != null) return "nexo:" + nexo;
        String ia = identifyItemsAdder(stack);
        if (ia != null) return "ia:" + ia;
        String oraxen = identifyOraxen(stack);
        if (oraxen != null) return "oraxen:" + oraxen;
        String ce = identifyCraftEngine(stack);
        if (ce != null) return "craftengine:" + ce;
        return null;
    }

    /** Returns {@code true} if {@code stack} matches {@code spec} (supporting custom item specs, {@code *}, and vanilla materials). */
    public static boolean matchesItemSpec(ItemStack stack, String spec) {
        if (stack == null || stack.getType() == Material.AIR || spec == null || spec.isBlank()) return false;
        String trimmed = spec.trim();
        if ("*".equals(trimmed) || "any".equalsIgnoreCase(trimmed)) return true;
        if (isCustomSpec(trimmed)) {
            String wanted = normalizeSpec(trimmed);
            String actual = identify(stack);
            return actual != null && actual.equalsIgnoreCase(wanted);
        }
        // Vanilla material check (do not match if user explicitly asked for a vanilla item? Wait: vanilla material matches by type)
        String matPart = trimmed.regionMatches(true, 0, "minecraft:", 0, 10) ? trimmed.substring(10) : trimmed;
        Material mat = Material.matchMaterial(matPart);
        return mat != null && stack.getType() == mat;
    }

    /**
     * Checks whether {@code stack} satisfies optional comma-separated {@code acceptSpec} and {@code denySpec} filters.
     */
    public static boolean matchesFilter(ItemStack stack, String acceptSpec, String denySpec) {
        if (stack == null || stack.getType() == Material.AIR) return false;
        if (denySpec != null && !denySpec.isBlank()) {
            for (String token : denySpec.split(",")) {
                if (!token.isBlank() && matchesItemSpec(stack, token.trim())) return false;
            }
        }
        if (acceptSpec != null && !acceptSpec.isBlank()) {
            boolean anyMatched = false;
            for (String token : acceptSpec.split(",")) {
                if (!token.isBlank() && matchesItemSpec(stack, token.trim())) {
                    anyMatched = true;
                    break;
                }
            }
            return anyMatched;
        }
        return true;
    }

    /** Formats a human-friendly display name for a custom item spec (e.g. {@code nexo:ruby_sword} -> {@code Ruby Sword}). */
    public static String prettyCustomName(String spec) {
        if (spec == null || spec.isBlank()) return "Custom Item";
        String tail = spec.trim();
        int lastColon = tail.lastIndexOf(':');
        if (lastColon >= 0 && lastColon < tail.length() - 1) tail = tail.substring(lastColon + 1);
        int lastSlash = tail.lastIndexOf('/');
        if (lastSlash >= 0 && lastSlash < tail.length() - 1) tail = tail.substring(lastSlash + 1);
        StringBuilder sb = new StringBuilder(tail.length());
        boolean cap = true;
        for (int i = 0; i < tail.length(); i++) {
            char c = tail.charAt(i);
            if (c == '_' || c == '-') {
                sb.append(' ');
                cap = true;
            } else {
                sb.append(cap ? Character.toUpperCase(c) : c);
                cap = false;
            }
        }
        String res = sb.toString().trim();
        return res.isEmpty() ? "Custom Item" : res;
    }

    private static ItemStack safeClone(ItemStack stack) {
        try {
            ItemStack cloned = stack.clone();
            return cloned != null ? cloned : stack;
        } catch (Throwable ignored) {
            return stack;
        }
    }

    private static boolean pluginEnabled(String name) {
        try { return Bukkit.getServer() != null && Bukkit.getPluginManager().isPluginEnabled(name); }
        catch (Throwable ignored) { return false; }
    }

    // ---- Reflection adapters (zero compile-time dependency) ----

    private static ItemStack resolveNexo(String id) {
        if (!pluginEnabled("Nexo")) return null;
        try {
            Class<?> cls = Class.forName("com.nexomc.nexo.api.NexoItems");
            Method m = cls.getMethod("itemFromId", String.class);
            Object builder = m.invoke(null, id);
            if (builder == null) return null;
            if (builder instanceof ItemStack is) return is;
            Method build = builder.getClass().getMethod("build");
            Object built = build.invoke(builder);
            return built instanceof ItemStack is ? is : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String identifyNexo(ItemStack stack) {
        if (!pluginEnabled("Nexo")) return null;
        try {
            Class<?> cls = Class.forName("com.nexomc.nexo.api.NexoItems");
            Method m = cls.getMethod("idFromItem", ItemStack.class);
            Object res = m.invoke(null, stack);
            return res instanceof String s && !s.isBlank() ? s : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static ItemStack resolveItemsAdder(String nsId) {
        if (!pluginEnabled("ItemsAdder")) return null;
        try {
            Class<?> cls = Class.forName("dev.lone.itemsadder.api.CustomStack");
            Method getInst = cls.getMethod("getInstance", String.class);
            Object custom = getInst.invoke(null, nsId);
            if (custom == null) return null;
            Method getStack = custom.getClass().getMethod("getItemStack");
            Object res = getStack.invoke(custom);
            return res instanceof ItemStack is ? is : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String identifyItemsAdder(ItemStack stack) {
        if (!pluginEnabled("ItemsAdder")) return null;
        try {
            Class<?> cls = Class.forName("dev.lone.itemsadder.api.CustomStack");
            Method byItem = cls.getMethod("byItemStack", ItemStack.class);
            Object custom = byItem.invoke(null, stack);
            if (custom == null) return null;
            Method getId = custom.getClass().getMethod("getNamespacedID");
            Object res = getId.invoke(custom);
            return res instanceof String s && !s.isBlank() ? s : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static ItemStack resolveOraxen(String id) {
        if (!pluginEnabled("Oraxen")) return null;
        try {
            Class<?> cls = Class.forName("io.th0rgal.oraxen.api.OraxenItems");
            Method m = cls.getMethod("getItemById", String.class);
            Object builder = m.invoke(null, id);
            if (builder == null) return null;
            if (builder instanceof ItemStack is) return is;
            Method build = builder.getClass().getMethod("build");
            Object built = build.invoke(builder);
            return built instanceof ItemStack is ? is : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String identifyOraxen(ItemStack stack) {
        if (!pluginEnabled("Oraxen")) return null;
        try {
            Class<?> cls = Class.forName("io.th0rgal.oraxen.api.OraxenItems");
            Method m = cls.getMethod("getIdByItem", ItemStack.class);
            Object res = m.invoke(null, stack);
            return res instanceof String s && !s.isBlank() ? s : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static ItemStack resolveCraftEngine(String id) {
        if (!pluginEnabled("CraftEngine")) return null;
        try {
            Class<?> keyCls = Class.forName("net.momirealms.craftengine.core.util.Key");
            Object key;
            try { key = keyCls.getMethod("of", String.class).invoke(null, id); }
            catch (NoSuchMethodException ex) { key = keyCls.getMethod("from", String.class).invoke(null, id); }
            Class<?> apiCls = Class.forName("net.momirealms.craftengine.bukkit.api.CraftEngineItems");
            Object customItem = apiCls.getMethod("byId", keyCls).invoke(null, key);
            if (customItem == null) return null;
            try {
                Object built = customItem.getClass().getMethod("buildItemStack").invoke(customItem);
                if (built instanceof ItemStack is) return is;
            } catch (NoSuchMethodException ignored) {
                for (Method m : customItem.getClass().getMethods()) {
                    if ("buildItemStack".equals(m.getName()) && m.getParameterCount() == 1) {
                        Object built = m.invoke(customItem, new Object[]{null});
                        if (built instanceof ItemStack is) return is;
                    }
                }
            }
            return null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String identifyCraftEngine(ItemStack stack) {
        if (!pluginEnabled("CraftEngine")) return null;
        try {
            Class<?> apiCls = Class.forName("net.momirealms.craftengine.bukkit.api.CraftEngineItems");
            Object key = apiCls.getMethod("getCustomItemId", ItemStack.class).invoke(null, stack);
            if (key == null) return null;
            try {
                Object str = key.getClass().getMethod("asString").invoke(key);
                if (str instanceof String s && !s.isBlank()) return s;
            } catch (NoSuchMethodException ignored) {
                String s = key.toString();
                if (!s.isBlank()) return s;
            }
            return null;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
