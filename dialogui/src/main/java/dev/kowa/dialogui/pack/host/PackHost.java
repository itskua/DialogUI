package dev.kowa.dialogui.pack.host;

import dev.kowa.dialogui.pack.ResourcePackBuilder;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.nio.file.Path;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;

/** Pluggable resource-pack hosting strategy ({@code auto}, {@code nexo}, {@code embedded}, {@code external}, {@code none}). */
public interface PackHost {

    /** Self-contained pack delivery metadata used for both post-join and pre-world configuration delivery. */
    record PackDelivery(UUID packUuid, String url, String sha1Hex, byte[] sha1Bytes, Component prompt, boolean required) {}

    String id();
    String statusSummary();
    default boolean sendsOnJoinExternally() { return false; }
    default boolean defaultAssumedLoaded() { return false; }
    default void start(ResourcePackBuilder.BuiltPack bp, Path zip) {}
    default void onPackRebuilt(ResourcePackBuilder.BuiltPack bp, Path zip) { start(bp, zip); }
    default void stop() {}
    default void sendToPlayer(Player player) {}
    /** Returns the current pack delivery metadata if this host pushes packs directly, or {@code null}. */
    default PackDelivery packDelivery() { return null; }
    default boolean matchesPackUuid(UUID packId) { return true; }

    static String resolveId(String configuredMode) {
        String mode = configuredMode == null ? "auto" : configuredMode.trim().toLowerCase(Locale.ROOT);
        boolean hasNexo = isPluginEnabled("Nexo");
        boolean hasItemsAdder = isPluginEnabled("ItemsAdder");
        boolean hasOraxen = isPluginEnabled("Oraxen");
        boolean hasCraftEngine = isPluginEnabled("CraftEngine");
        return switch (mode) {
            case "embedded", "external", "none" -> mode;
            case "s3", "r2", "cloudflare", "b2" -> "s3";
            case "nexo" -> hasNexo ? "nexo" : "embedded";
            case "itemsadder" -> hasItemsAdder ? "itemsadder" : "embedded";
            case "oraxen" -> hasOraxen ? "oraxen" : "embedded";
            case "craftengine" -> hasCraftEngine ? "craftengine" : "embedded";
            default -> {
                if (hasNexo) yield "nexo";
                if (hasItemsAdder) yield "itemsadder";
                if (hasOraxen) yield "oraxen";
                if (hasCraftEngine) yield "craftengine";
                yield "embedded";
            }
        };
    }

    private static boolean isPluginEnabled(String name) {
        try { return Bukkit.getServer() != null && Bukkit.getPluginManager().isPluginEnabled(name); }
        catch (Throwable ignored) { return false; }
    }

    static PackHost resolve(Plugin plugin, String configuredMode, Supplier<Path> ensurePackBuilt) {
        String mode = configuredMode == null ? "auto" : configuredMode.trim().toLowerCase(Locale.ROOT);
        String id = resolveId(mode);
        if (plugin != null && "auto".equals(mode) && !"embedded".equals(id)) {
            plugin.getLogger().info("Detected " + id + "! Using " + id + " as DialogUI's pack host (embedded HTTP disabled).");
        } else if (plugin != null && !"auto".equals(mode) && !"s3".equals(id) && !mode.equals(id)
                && !("r2".equals(mode) || "cloudflare".equals(mode) || "b2".equals(mode))) {
            plugin.getLogger().warning("pack.hosting='" + mode + "' but plugin is absent; falling back to " + id + ".");
        }
        return switch (id) {
            case "nexo" -> new NexoPackHost(plugin, ensurePackBuilt);
            case "itemsadder" -> new ItemsAdderPackHost(plugin, ensurePackBuilt);
            case "oraxen" -> new OraxenPackHost(plugin, ensurePackBuilt);
            case "craftengine" -> new CraftEnginePackHost(plugin, ensurePackBuilt);
            case "s3" -> new S3PackHost(plugin);
            case "external" -> new HttpPackHost(plugin, false);
            case "none" -> DisabledPackHost.INSTANCE;
            default -> new HttpPackHost(plugin, true);
        };
    }

    enum DisabledPackHost implements PackHost {
        INSTANCE;
        @Override public String id() { return "none"; }
        @Override public boolean sendsOnJoinExternally() { return true; }
        @Override public boolean defaultAssumedLoaded() { return true; }
        @Override public boolean matchesPackUuid(UUID packId) { return false; }
        @Override public String statusSummary() { return "Manual (pack.hosting=none)"; }
    }
}
