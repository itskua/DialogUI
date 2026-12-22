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
 * Reflection-only Oraxen pack host ({@code pack.hosting: oraxen} or auto-detected).
 * Syncs DialogUI's unified pack into {@code plugins/Oraxen/pack/} with zero compile-time dependency.
 */
public final class OraxenPackHost implements PackHost {

    private final Plugin plugin;
    private final Path packRoot;
    private volatile int lastSyncedFiles;
    private volatile String lastSha1;

    public OraxenPackHost(Plugin plugin, Supplier<Path> ensurePackBuilt) {
        this(plugin, resolveDefaultRoot(plugin));
    }

    public OraxenPackHost(Plugin plugin, Path packRoot) {
        this.plugin = plugin;
        this.packRoot = packRoot;
    }

    private static Path resolveDefaultRoot(Plugin plugin) {
        Path pluginsDir = (plugin != null && plugin.getDataFolder() != null && plugin.getDataFolder().getParentFile() != null)
            ? plugin.getDataFolder().getParentFile().toPath()
            : Path.of("plugins");
        return pluginsDir.resolve("Oraxen").resolve("pack");
    }

    @Override public String id() { return "oraxen"; }
    @Override public boolean sendsOnJoinExternally() { return true; }
    @Override public boolean defaultAssumedLoaded() { return true; }
    @Override public boolean matchesPackUuid(UUID packId) { return true; }
    public Path packRoot() { return packRoot; }
    public int lastSyncedFiles() { return lastSyncedFiles; }

    @Override
    public String statusSummary() {
        String sha = (lastSha1 != null && lastSha1.length() >= 8) ? lastSha1.substring(0, 8) : "pending";
        return "Oraxen (" + lastSyncedFiles + " synced files, " + sha + ")";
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
            lastSyncedFiles = PackOverlaySync.syncZip(bp.zipBytes(), packRoot, true);
            lastSha1 = bp.sha1Hex();
            if (plugin != null) {
                plugin.getLogger().info("[Oraxen] Synced " + lastSyncedFiles + " DialogUI pack files into " + packRoot);
            }
            if (triggerReload) {
                triggerOraxenReload();
            }
        } catch (Exception ex) {
            if (plugin != null) plugin.getLogger().warning("[Oraxen] Failed to sync pack overlay: " + ex.getMessage());
        }
    }

    private void triggerOraxenReload() {
        try {
            Class<?> oraxenPlugin = Class.forName("io.th0rgal.oraxen.OraxenPlugin");
            Object inst = oraxenPlugin.getMethod("get").invoke(null);
            if (inst != null) {
                Method reloadPack = inst.getClass().getMethod("reloadPack");
                reloadPack.invoke(inst);
                return;
            }
        } catch (Throwable ignored) {}
        try {
            if (Bukkit.getServer() != null && plugin != null) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    try { Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "oraxen reload pack"); } catch (Throwable ignored) {}
                });
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public void sendToPlayer(Player player) {
        if (player == null) return;
        try {
            Class<?> oraxenPlugin = Class.forName("io.th0rgal.oraxen.OraxenPlugin");
            Object inst = oraxenPlugin.getMethod("get").invoke(null);
            if (inst != null) {
                Object sender = inst.getClass().getMethod("getPackSender").invoke(inst);
                if (sender != null) {
                    sender.getClass().getMethod("sendPack", Player.class).invoke(sender, player);
                }
            }
        } catch (Throwable ignored) {}
    }
}
