package dev.kowa.dialogui.pack.host;

import dev.kowa.dialogui.pack.ResourcePackBuilder;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Reflection-only ItemsAdder pack host ({@code pack.hosting: itemsadder} or auto-detected).
 * Syncs DialogUI's unified pack into {@code plugins/ItemsAdder/contents/dialogui/resourcepack/}
 * with zero compile-time dependency on ItemsAdder.
 */
public final class ItemsAdderPackHost implements PackHost {

    private final Plugin plugin;
    private final Path overlayRoot;
    private volatile int lastSyncedFiles;
    private volatile String lastSha1;

    public ItemsAdderPackHost(Plugin plugin, Supplier<Path> ensurePackBuilt) {
        this(plugin, resolveDefaultRoot(plugin));
    }

    public ItemsAdderPackHost(Plugin plugin, Path overlayRoot) {
        this.plugin = plugin;
        this.overlayRoot = overlayRoot;
    }

    private static Path resolveDefaultRoot(Plugin plugin) {
        Path pluginsDir = (plugin != null && plugin.getDataFolder() != null && plugin.getDataFolder().getParentFile() != null)
            ? plugin.getDataFolder().getParentFile().toPath()
            : Path.of("plugins");
        return pluginsDir.resolve("ItemsAdder").resolve("contents").resolve("dialogui").resolve("resourcepack");
    }

    @Override public String id() { return "itemsadder"; }
    @Override public boolean sendsOnJoinExternally() { return true; }
    @Override public boolean defaultAssumedLoaded() { return true; }
    @Override public boolean matchesPackUuid(UUID packId) { return true; }
    public Path overlayRoot() { return overlayRoot; }
    public int lastSyncedFiles() { return lastSyncedFiles; }

    @Override
    public String statusSummary() {
        String sha = (lastSha1 != null && lastSha1.length() >= 8) ? lastSha1.substring(0, 8) : "pending";
        return "ItemsAdder (" + lastSyncedFiles + " synced files, " + sha + ")";
    }

    @Override
    public void start(ResourcePackBuilder.BuiltPack bp, Path zip) {
        syncAndReload(bp, false);
    }

    @Override
    public void onPackRebuilt(ResourcePackBuilder.BuiltPack bp, Path zip) {
        syncAndReload(bp, true);
    }

    private void syncAndReload(ResourcePackBuilder.BuiltPack bp, boolean triggerZip) {
        if (bp == null) return;
        try {
            lastSyncedFiles = PackOverlaySync.syncZip(bp.zipBytes(), overlayRoot, true);
            lastSha1 = bp.sha1Hex();
            if (plugin != null) {
                plugin.getLogger().info("[ItemsAdder] Synced " + lastSyncedFiles + " DialogUI pack files into " + overlayRoot);
            }
            if (triggerZip && shouldAutoZip()) {
                triggerItemsAdderReload();
            }
        } catch (Exception ex) {
            if (plugin != null) plugin.getLogger().warning("[ItemsAdder] Failed to sync pack overlay: " + ex.getMessage());
        }
    }

    private boolean shouldAutoZip() {
        if (plugin == null) return false;
        try { return plugin.getConfig().getBoolean("pack.itemsadder.auto-zip", true); }
        catch (Throwable ignored) { return false; }
    }

    private void triggerItemsAdderReload() {
        try {
            if (Bukkit.getServer() == null) return;
            Bukkit.getScheduler().runTask(plugin, () -> {
                try {
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "iazip");
                } catch (Throwable ignored) {}
            });
        } catch (Throwable ignored) {}
    }

    @Override
    public void sendToPlayer(Player player) {
        if (player == null) return;
        try {
            Class<?> api = Class.forName("dev.lone.itemsadder.api.ItemsAdder");
            Method m = api.getMethod("applyResourcepack", Player.class);
            m.invoke(null, player);
        } catch (Throwable ignored) {
            // ItemsAdder handles join delivery automatically when applyResourcepack is unavailable.
        }
    }
}
