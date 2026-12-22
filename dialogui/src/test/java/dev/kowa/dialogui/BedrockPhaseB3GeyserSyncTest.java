package dev.kowa.dialogui;

import dev.kowa.dialogui.api.DialogEngine;
import dev.kowa.dialogui.bedrock.BedrockPackCompiler;
import dev.kowa.dialogui.bedrock.GeyserPackSync;
import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.platform.DialogPlatform;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verification tests for Phase B3 — GeyserPackSync auto-detection/custom export,
 * DialogEngine forceSyncBedrockPack, and {@code /dialogui pack bedrock} command + tab completion.
 */
class BedrockPhaseB3GeyserSyncTest {

    @AfterEach
    void tearDown() {
        DialogUI.bind(null);
    }

    @Test
    void resolveTargetDirectoriesHandlesAutoBlankAndCustomPaths(@TempDir Path tmpDir) throws Exception {
        Path pluginsDir = tmpDir.resolve("plugins");
        Path dataFolder = pluginsDir.resolve("DialogUI");
        Path geyserSpigot = pluginsDir.resolve("Geyser-Spigot");
        Path geyserPaper = pluginsDir.resolve("Geyser-Paper");
        Files.createDirectories(dataFolder);
        Files.createDirectories(geyserSpigot);
        Files.createDirectories(geyserPaper);

        List<Path> autoDirs = GeyserPackSync.resolveTargetDirectories(dataFolder, "auto");
        assertEquals(2, autoDirs.size(), "auto mode should detect both Geyser-Spigot and Geyser-Paper");
        assertTrue(autoDirs.contains(geyserSpigot.resolve("packs").toAbsolutePath().normalize()));
        assertTrue(autoDirs.contains(geyserPaper.resolve("packs").toAbsolutePath().normalize()));

        assertTrue(GeyserPackSync.resolveTargetDirectories(dataFolder, "").isEmpty());
        assertTrue(GeyserPackSync.resolveTargetDirectories(dataFolder, "   ").isEmpty());
        assertTrue(GeyserPackSync.resolveTargetDirectories(dataFolder, "none").isEmpty());

        List<Path> relDirs = GeyserPackSync.resolveTargetDirectories(dataFolder, "../CustomGeyser/packs");
        assertEquals(1, relDirs.size());
        assertEquals(pluginsDir.resolve("CustomGeyser").resolve("packs").toAbsolutePath().normalize(), relDirs.get(0));

        Path absDir = tmpDir.resolve("external-packs").toAbsolutePath().normalize();
        List<Path> absDirs = GeyserPackSync.resolveTargetDirectories(dataFolder, absDir.toString());
        assertEquals(List.of(absDir), absDirs);
    }

    @Test
    void rebuildPackAutoSyncsMcpackToGeyserSpigotPacksFolder(@TempDir Path tmpDir) throws Exception {
        Path pluginsDir = tmpDir.resolve("plugins");
        Path dataFolder = pluginsDir.resolve("DialogUI");
        Path geyserSpigot = pluginsDir.resolve("Geyser-Spigot");
        Files.createDirectories(dataFolder.resolve("menus"));
        Files.createDirectories(geyserSpigot);

        Files.writeString(dataFolder.resolve("menus").resolve("b3_hub.yml"), """
            id: b3_hub
            title: "Server Hub"
            width: 348
            height: 160
            elements:
              - type: button
                x: 16
                y: 40
                width: 120
                height: 22
                label: "Play"
                action: "close"
            """, StandardCharsets.UTF_8);

        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("pack.hosting", "none");
        cfg.set("bedrock.enable-json-ui-pack", true);
        cfg.set("bedrock.geyser-packs-dir", "auto");

        DialogEngine engine = new DialogEngine(fakePlugin(dataFolder, cfg), noopPlatform());
        engine.rebuildPack();

        GeyserPackSync.SyncResult sync = engine.bedrockPackSyncResult();
        assertNotNull(sync);
        assertTrue(sync.enabled());
        assertEquals(40, sync.sha1Hex().length());
        assertTrue(sync.jsonUiMenus() >= 1);
        assertTrue(sync.fileCount() >= 5);
        assertNotNull(sync.stagedPath());
        assertTrue(Files.isRegularFile(sync.stagedPath()));

        Path expectedGeyserPack = geyserSpigot.resolve("packs").resolve(BedrockPackCompiler.PACK_FILENAME);
        assertTrue(Files.isRegularFile(expectedGeyserPack), "DialogUI-bedrock.mcpack should auto-export to Geyser-Spigot/packs");
        assertEquals(1, sync.syncedPaths().size());
        assertEquals(expectedGeyserPack.toAbsolutePath().normalize(), sync.syncedPaths().get(0).toAbsolutePath().normalize());
        assertArrayEquals(Files.readAllBytes(sync.stagedPath()), Files.readAllBytes(expectedGeyserPack));
        assertFalse(GeyserPackSync.isGeyserApiPresent(), "Test JVM has no Geyser SDK dependency");
    }

    @Test
    void packBedrockCommandAndTabCompletionWorkForAdminsAndDenyNonAdmins(@TempDir Path tmpDir) throws Exception {
        Path pluginsDir = tmpDir.resolve("plugins");
        Path dataFolder = pluginsDir.resolve("DialogUI");
        Path customPacks = pluginsDir.resolve("MyGeyserPacks");
        Files.createDirectories(dataFolder.resolve("menus"));

        Files.writeString(dataFolder.resolve("menus").resolve("b3_menu.yml"), """
            id: b3_menu
            title: "Bedrock Command Test"
            width: 348
            height: 120
            elements:
              - type: button
                x: 12
                y: 28
                width: 110
                height: 22
                label: "Confirm"
                action: "close"
            """, StandardCharsets.UTF_8);

        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("pack.hosting", "none");
        cfg.set("bedrock.enable-json-ui-pack", true);
        cfg.set("bedrock.geyser-packs-dir", customPacks.toAbsolutePath().toString());

        DialogEngine engine = new DialogEngine(fakePlugin(dataFolder, cfg), noopPlatform());
        engine.rebuildPack();
        DialogUI.bind(engine);

        DialogUiPlugin plugin = allocatePlugin();
        List<String> adminMessages = new ArrayList<>();
        List<String> userMessages = new ArrayList<>();
        CommandSender admin = fakeSender(true, adminMessages);
        CommandSender user = fakeSender(false, userMessages);

        // Tab completion
        assertEquals(List.of("bedrock"), plugin.onTabComplete(admin, null, "dialogui", new String[]{"pack", ""}));
        assertEquals(List.of("bedrock"), plugin.onTabComplete(admin, null, "dialogui", new String[]{"pack", "bed"}));
        assertTrue(plugin.onTabComplete(user, null, "dialogui", new String[]{"pack", ""}).isEmpty());

        // Non-admin rejected
        assertTrue(plugin.onCommand(user, null, "dialogui", new String[]{"pack", "bedrock"}));
        assertTrue(userMessages.stream().anyMatch(m -> m.contains("No permission")));

        // Admin triggers forceSyncBedrockPack & receives summary
        assertTrue(plugin.onCommand(admin, null, "dialogui", new String[]{"pack", "bedrock"}));
        String joined = String.join("\n", adminMessages);
        assertTrue(joined.contains("[DialogUI Bedrock]"), "Output should include Bedrock prefix: " + joined);
        assertTrue(joined.contains("Pack ready:"), "Output should confirm pack readiness: " + joined);
        assertTrue(joined.contains("MyGeyserPacks"), "Output should list synced Geyser path: " + joined);
        assertTrue(Files.isRegularFile(customPacks.resolve(BedrockPackCompiler.PACK_FILENAME)));

        // Disabled config path
        cfg.set("bedrock.enable-json-ui-pack", false);
        adminMessages.clear();
        assertTrue(plugin.onCommand(admin, null, "dialogui", new String[]{"pack", "bedrock"}));
        assertTrue(String.join("\n", adminMessages).contains("disabled"));
        assertFalse(engine.bedrockPackSyncResult().enabled());
    }

    private static DialogUiPlugin allocatePlugin() {
        try {
            Field f = Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            Unsafe unsafe = (Unsafe) f.get(null);
            return (DialogUiPlugin) unsafe.allocateInstance(DialogUiPlugin.class);
        } catch (Exception ex) {
            throw new AssertionError("Could not allocate headless DialogUiPlugin", ex);
        }
    }

    private static CommandSender fakeSender(boolean isAdmin, List<String> captured) {
        return (CommandSender) Proxy.newProxyInstance(
            CommandSender.class.getClassLoader(),
            new Class<?>[]{CommandSender.class},
            (proxy, method, args) -> {
                switch (method.getName()) {
                    case "hasPermission" -> {
                        String perm = args != null && args.length > 0 ? String.valueOf(args[0]) : "";
                        if ("dialogui.admin".equals(perm)) return isAdmin;
                        return true;
                    }
                    case "sendMessage" -> {
                        if (args != null && args.length > 0) {
                            if (args[0] instanceof Component comp) {
                                captured.add(PlainTextComponentSerializer.plainText().serialize(comp));
                            } else if (args[0] instanceof String s) {
                                captured.add(s);
                            }
                        }
                        return null;
                    }
                    case "getName" -> { return isAdmin ? "AdminConsole" : "PlayerUser"; }
                    case "toString" -> { return isAdmin ? "AdminSender" : "UserSender"; }
                    case "hashCode" -> { return System.identityHashCode(proxy); }
                    case "equals" -> { return proxy == args[0]; }
                    default -> {
                        Class<?> rt = method.getReturnType();
                        if (rt == boolean.class) return false;
                        if (rt == int.class) return 0;
                        return null;
                    }
                }
            }
        );
    }

    private static Plugin fakePlugin(Path dataDir, YamlConfiguration cfg) {
        Logger log = Logger.getLogger("BedrockPhaseB3Test");
        return (Plugin) Proxy.newProxyInstance(
            Plugin.class.getClassLoader(),
            new Class<?>[]{Plugin.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getDataFolder" -> dataDir.toFile();
                case "getConfig" -> cfg;
                case "getLogger" -> log;
                case "getName" -> "DialogUI";
                case "isEnabled" -> true;
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                case "toString" -> "FakeDialogUIPlugin";
                default -> {
                    Class<?> rt = method.getReturnType();
                    if (rt == boolean.class) yield false;
                    if (rt == int.class) yield 0;
                    yield null;
                }
            }
        );
    }

    private static DialogPlatform noopPlatform() {
        return new DialogPlatform() {
            @Override
            public Dialog compileCanvas(PixelCanvas canvas, boolean hideFooter) {
                return null;
            }
            @Override public void showDialog(Player player, Dialog dialog) {}
            @Override public void closeDialog(Player player) {}
            @Override public void setResourcePack(Player player, UUID packId, String url, byte[] sha1, Component prompt, boolean required) {}
            @Override public String extractClickAction(PlayerCustomClickEvent event) { return null; }
        };
    }
}
