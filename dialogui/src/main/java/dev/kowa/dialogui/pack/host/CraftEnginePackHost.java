package dev.kowa.dialogui.pack.host;

import dev.kowa.dialogui.pack.ResourcePackBuilder;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.nio.file.Path;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Reflection-only CraftEngine pack host ({@code pack.hosting: craftengine} or auto-detected).
 * Syncs DialogUI's unified pack into {@code plugins/CraftEngine/resources/dialogui/resourcepack/}
 * with zero compile-time dependency.
 */
public final class CraftEnginePackHost implements PackHost {

    private final Plugin plugin;
    private final Path resourceRoot;
    private volatile int lastSyncedFiles;
    private volatile String lastSha1;

    public CraftEnginePackHost(Plugin plugin, Supplier<Path> ensurePackBuilt) {
        this(plugin, resolveDefaultRoot(plugin));
    }

    public CraftEnginePackHost(Plugin plugin, Path resourceRoot) {
        this.plugin = plugin;
        this.resourceRoot = resourceRoot;
    }

    private static Path resolveDefaultRoot(Plugin plugin) {
        Path pluginsDir = (plugin != null && plugin.getDataFolder() != null && plugin.getDataFolder().getParentFile() != null)
            ? plugin.getDataFolder().getParentFile().toPath()
            : Path.of("plugins");
        return pluginsDir.resolve("CraftEngine").resolve("resources").resolve("dialogui").resolve("resourcepack");
    }

    @Override public String id() { return "craftengine"; }
    @Override public boolean sendsOnJoinExternally() { return true; }
    @Override public boolean defaultAssumedLoaded() { return true; }
    @Override public boolean matchesPackUuid(UUID packId) { return true; }
    public Path resourceRoot() { return resourceRoot; }
    public int lastSyncedFiles() { return lastSyncedFiles; }

    @Override
    public String statusSummary() {
        String sha = (lastSha1 != null && lastSha1.length() >= 8) ? lastSha1.substring(0, 8) : "pending";
        return "CraftEngine (" + lastSyncedFiles + " synced files, " + sha + ")";
    }

    @Override
    public void start(ResourcePackBuilder.BuiltPack bp, Path zip) {
        syncAndReload(bp, false);
    }

    @Override
    public void onPackRebuilt(ResourcePackBuilder.BuiltPack bp, Path zip) {
        syncAndReload(bp, true);
    }

    private void syncAndReload(ResourcePackBuilder.BuiltPack bp, boolean triggerReload) {
        if (bp == null) return;
        try {
            lastSyncedFiles = PackOverlaySync.syncZip(bp.zipBytes(), resourceRoot, true);
            lastSha1 = bp.sha1Hex();
            if (plugin != null) {
                plugin.getLogger().info("[CraftEngine] Synced " + lastSyncedFiles + " DialogUI pack files into " + resourceRoot);
            }
            if (triggerReload) {
                triggerCraftEngineReload();
            }
        } catch (Exception ex) {
            if (plugin != null) plugin.getLogger().warning("[CraftEngine] Failed to sync pack overlay: " + ex.getMessage());
        }
    }

    private void triggerCraftEngineReload() {
        try {
            if (Bukkit.getServer() != null && plugin != null) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    try { Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "ce reload pack"); } catch (Throwable ignored) {}
                });
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public void sendToPlayer(Player player) {
        if (player == null) return;
        try {
            Class<?> api = Class.forName("net.momirelms.craftengine.bukkit.api.CraftEngineBukkit");
            Object inst = api.getMethod("instance").invoke(null);
            if (inst != null) {
                Object packMgr = inst.getClass().getMethod("packManager").invoke(inst);
                if (packMgr != null) {
                    packMgr.getClass().getMethod("sendResourcePack", Player.class).invoke(packMgr, player);
                }
            }
        } catch (Throwable ignored) {}
    }
}
