package dev.kowa.dialogui.bedrock;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.logging.Logger;

/**
 * Synchronizes the compiled companion {@code DialogUI-bedrock.mcpack} with GeyserMC via both:
 * <ol>
 *   <li>Automatic file export into {@code plugins/Geyser-Spigot/packs}, {@code plugins/Geyser-Paper/packs},
 *       or any administrator-configured {@code bedrock.geyser-packs-dir}.</li>
 *   <li>Zero-dependency reflection subscription to Geyser's {@code GeyserDefineResourcePacksEvent} when
 *       Geyser API classes are loaded in the same JVM.</li>
 * </ol>
 */
public final class GeyserPackSync {

    private static final List<String> AUTO_GEYSER_PLUGIN_DIRS = List.of(
        "Geyser-Spigot",
        "Geyser-Paper",
        "Geyser-Velocity",
        "Geyser-BungeeCord"
    );

    private static final AtomicBoolean HOOK_ATTEMPTED = new AtomicBoolean(false);
    private static volatile boolean hookRegistered;
    private static volatile Path latestPackPath;

    public record SyncResult(
        boolean enabled,
        String sha1Hex,
        int jsonUiMenus,
        int totalBlueprints,
        int fileCount,
        int zipBytes,
        Path stagedPath,
        List<Path> syncedPaths,
        boolean geyserEventHooked,
        String statusMessage
    ) {
        public SyncResult {
            sha1Hex = sha1Hex == null ? "" : sha1Hex;
            syncedPaths = syncedPaths == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(syncedPaths));
            statusMessage = statusMessage == null ? "" : statusMessage;
        }
    }

    private GeyserPackSync() {}

    /** Returns a canonical disabled {@link SyncResult} when {@code bedrock.enable-json-ui-pack} is false. */
    public static SyncResult disabledResult() {
        return new SyncResult(
            false, "", 0, 0, 0, 0, null, List.of(), false,
            "Bedrock JSON UI pack disabled in config.yml (bedrock.enable-json-ui-pack: false)."
        );
    }

    /**
     * Stages {@code DialogUI-bedrock.mcpack} into {@code packDir}, copies it to any resolved Geyser
     * {@code packs/} directories, and registers the reflection event hook if Geyser API is loaded.
     */
    public static SyncResult sync(
        BedrockPackCompiler.BuiltBedrockPack pack,
        Path dataFolder,
        Path packDir,
        String configuredDir,
        Logger log
    ) throws IOException {
        if (pack == null) return disabledResult();
        if (packDir == null) throw new IllegalArgumentException("packDir must not be null");

        Path staged = writeAtomically(pack, packDir);
        latestPackPath = staged;

        List<Path> targetDirs = resolveTargetDirectories(dataFolder, configuredDir);
        Path normalizedPackDir = packDir.toAbsolutePath().normalize();
        List<Path> synced = new ArrayList<>();

        for (Path targetDir : targetDirs) {
            Path normTarget = targetDir.toAbsolutePath().normalize();
            if (normTarget.equals(normalizedPackDir)) continue;
            try {
                Path written = writeAtomically(pack, normTarget);
                synced.add(written);
            } catch (IOException ex) {
                if (log != null) {
                    log.warning("[DialogUI Bedrock] Failed exporting " + BedrockPackCompiler.PACK_FILENAME
                        + " to " + normTarget + ": " + ex.getMessage());
                }
            }
        }

        boolean hooked = ensureGeyserEventHook(log);
        String msg;
        if (!synced.isEmpty()) {
            msg = "Synced to " + synced.size() + " Geyser pack folder(s)";
        } else if (hooked) {
            msg = "Registered with Geyser EventBus";
        } else {
            msg = "Staged locally (no Geyser packs directory found)";
        }

        return new SyncResult(
            true,
            pack.sha1Hex(),
            pack.jsonUiMenuCount(),
            pack.blueprints().size(),
            pack.fileCount(),
            pack.zipBytes().length,
            staged,
            synced,
            hooked,
            msg
        );
    }

    /**
     * Resolves external Geyser {@code packs/} target directories based on {@code bedrock.geyser-packs-dir}:
     * <ul>
     *   <li>Blank/null: returns empty list (stage only in {@code plugins/DialogUI/pack/}).</li>
     *   <li>{@code "auto"}: checks sibling Geyser plugin folders under {@code plugins/}.</li>
     *   <li>Any other path: resolves relative to {@code dataFolder} (or directly if absolute).</li>
     * </ul>
     */
    public static List<Path> resolveTargetDirectories(Path dataFolder, String configuredDir) {
        if (configuredDir == null) return List.of();
        String trimmed = configuredDir.trim();
        if (trimmed.isEmpty() || "none".equalsIgnoreCase(trimmed) || "off".equalsIgnoreCase(trimmed)) {
            return List.of();
        }
        Set<Path> out = new LinkedHashSet<>();
        if ("auto".equalsIgnoreCase(trimmed)) {
            Path pluginsDir = dataFolder != null ? dataFolder.toAbsolutePath().normalize().getParent() : null;
            if (pluginsDir != null && Files.isDirectory(pluginsDir)) {
                for (String pluginName : AUTO_GEYSER_PLUGIN_DIRS) {
                    Path candidatePlugin = pluginsDir.resolve(pluginName);
                    if (Files.isDirectory(candidatePlugin)) {
                        out.add(candidatePlugin.resolve("packs").normalize());
                    }
                }
            }
            return List.copyOf(out);
        }
        Path custom = Path.of(trimmed);
        if (!custom.isAbsolute() && dataFolder != null) {
            custom = dataFolder.toAbsolutePath().normalize().resolve(custom);
        }
        out.add(custom.toAbsolutePath().normalize());
        return List.copyOf(out);
    }

    private static Class<?> loadGeyserClass(String name) throws ClassNotFoundException {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException first) {
            try {
                if (Bukkit.getServer() != null) {
                    for (String pluginName : AUTO_GEYSER_PLUGIN_DIRS) {
                        Plugin p = Bukkit.getPluginManager().getPlugin(pluginName);
                        if (p != null) {
                            try {
                                return Class.forName(name, true, p.getClass().getClassLoader());
                            } catch (ClassNotFoundException ignored) {}
                        }
                    }
                }
            } catch (Throwable ignored) {}
            throw first;
        }
    }

    /** Returns {@code true} if {@code org.geysermc.geyser.api.GeyserApi} is present in the JVM. */
    public static boolean isGeyserApiPresent() {
        try {
            loadGeyserClass("org.geysermc.geyser.api.GeyserApi");
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Returns {@code true} if the reflection {@code GeyserDefineResourcePacksEvent} hook is active. */
    public static boolean isGeyserEventHooked() {
        return hookRegistered;
    }

    /**
     * Attempts one-time pure-reflection registration with Geyser's {@code EventBus} for
     * {@code GeyserDefineResourcePacksEvent}. Gracefully returns {@code false} if Geyser is not present.
     */
    public static boolean ensureGeyserEventHook(Logger log) {
        if (hookRegistered) return true;
        if (!HOOK_ATTEMPTED.compareAndSet(false, true)) return hookRegistered;
        try {
            Class<?> apiClass = loadGeyserClass("org.geysermc.geyser.api.GeyserApi");
            Class<?> eventClass = loadGeyserClass("org.geysermc.geyser.api.event.lifecycle.GeyserDefineResourcePacksEvent");
            Method apiMethod = apiClass.getMethod("api");
            Object api = apiMethod.invoke(null);
            if (api == null) return false;
            Method eventBusMethod = api.getClass().getMethod("eventBus");
            Object eventBus = eventBusMethod.invoke(api);
            if (eventBus == null) return false;

            Consumer<Object> listener = GeyserPackSync::handleDefineResourcePacksEvent;
            Method subscribe = findSubscribeMethod(eventBus.getClass());
            if (subscribe == null) return false;

            Class<?>[] params = subscribe.getParameterTypes();
            if (params.length == 3) {
                subscribe.invoke(eventBus, GeyserPackSync.class, eventClass, listener);
            } else if (params.length == 2) {
                subscribe.invoke(eventBus, eventClass, listener);
            } else {
                return false;
            }
            hookRegistered = true;
            if (log != null) {
                log.info("[DialogUI Bedrock] Registered reflection hook for GeyserDefineResourcePacksEvent.");
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Method findSubscribeMethod(Class<?> busClass) {
        for (Method m : busClass.getMethods()) {
            String name = m.getName().toLowerCase(Locale.ROOT);
            if (!name.equals("subscribe") && !name.equals("register")) continue;
            Class<?>[] p = m.getParameterTypes();
            if (p.length == 3 && p[1] == Class.class && Consumer.class.isAssignableFrom(p[2])) {
                return m;
            }
            if (p.length == 2 && p[0] == Class.class && Consumer.class.isAssignableFrom(p[1])) {
                return m;
            }
        }
        return null;
    }

    private static void handleDefineResourcePacksEvent(Object event) {
        Path packPath = latestPackPath;
        if (event == null || packPath == null || !Files.isRegularFile(packPath)) return;
        try {
            Object resourcePack = createGeyserResourcePack(packPath);
            if (resourcePack == null) return;
            for (Method m : event.getClass().getMethods()) {
                if ("register".equals(m.getName()) && m.getParameterCount() == 1
                        && m.getParameterTypes()[0].isInstance(resourcePack)) {
                    m.invoke(event, resourcePack);
                    return;
                }
            }
        } catch (Throwable ignored) {
            // Best-effort Geyser API integration; file-based packs/ sync remains active.
        }
    }

    private static Object createGeyserResourcePack(Path packPath) throws Exception {
        Class<?> rpClass = loadGeyserClass("org.geysermc.geyser.api.pack.ResourcePack");
        // Try Geyser 2.4+ PackCodec.path(Path) -> ResourcePack.create(PackCodec)
        try {
            Class<?> codecClass = loadGeyserClass("org.geysermc.geyser.api.pack.PackCodec");
            Method pathMethod = codecClass.getMethod("path", Path.class);
            Object codec = pathMethod.invoke(null, packPath);
            Method createMethod = rpClass.getMethod("create", codecClass);
            return createMethod.invoke(null, codec);
        } catch (Throwable ignored) {}
        // Fallback: ResourcePack.create(Path)
        try {
            Method createPath = rpClass.getMethod("create", Path.class);
            return createPath.invoke(null, packPath);
        } catch (Throwable ignored) {}
        return null;
    }

    private static Path writeAtomically(BedrockPackCompiler.BuiltBedrockPack pack, Path targetDir) throws IOException {
        Files.createDirectories(targetDir);
        Path target = targetDir.resolve(BedrockPackCompiler.PACK_FILENAME);
        Path tmp = targetDir.resolve(BedrockPackCompiler.PACK_FILENAME + ".tmp");
        Files.write(tmp, pack.zipBytes());
        try {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomicUnsupported) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
        return target;
    }

    /** Package-private test reset helper. */
    static void resetForTests() {
        HOOK_ATTEMPTED.set(false);
        hookRegistered = false;
        latestPackPath = null;
    }
}
