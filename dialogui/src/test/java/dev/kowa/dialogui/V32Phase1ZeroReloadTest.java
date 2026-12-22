package dev.kowa.dialogui;

import dev.kowa.dialogui.api.DialogEngine;
import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.dev.MenuFileWatcher;
import dev.kowa.dialogui.menu.YamlMenu;
import dev.kowa.dialogui.menu.widget.WidgetSupport;
import dev.kowa.dialogui.pack.PackIO;
import dev.kowa.dialogui.pack.ResourcePackBuilder;
import dev.kowa.dialogui.pack.SpriteAtlas;
import dev.kowa.dialogui.pack.host.HttpPackHost;
import dev.kowa.dialogui.pack.host.PackHost;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.resource.ResourcePackStatus;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** Unit tests for DialogUI v3.2 Phase 1: Universal 9-slice boxes, before_world pack delivery, and file watcher. */
class V32Phase1ZeroReloadTest {

    @Test
    void universalNineSliceBoxesEmitZeroStandalonePngsAndSupportZeroPackReloadResize() {
        YamlMenu initial = YamlMenu.load(new StringReader("""
            id: resize_demo
            width: 300
            height: 160
            elements:
              - { type: box, x: 10, y: 10, width: 100, height: 40 }
              - { type: button, x: 10, y: 60, width: 90, height: 20, label: "Click", action: "noop" }
              - { type: divider, x: 10, y: 90, width: 180 }
            """), "resize_demo");

        // Build pack with initial menu + icon Y-bands (as in live dev / dynamic sizing)
        ResourcePackBuilder.BuiltPack built = ResourcePackBuilder.build(
            ResourcePackBuilder.Options.defaults(), null,
            List.of(initial::contributeToAtlas, a -> a.registerIconYRange(0, 159)), Map.of());
        SpriteAtlas atlas = built.atlas();

        // All 9 named pieces must be registered as packed icons (not standalone PNGs).
        for (String id : List.of(
                WidgetSupport.WT9_TL, WidgetSupport.WT9_T, WidgetSupport.WT9_TR,
                WidgetSupport.WT9_L, WidgetSupport.WT9_C, WidgetSupport.WT9_R,
                WidgetSupport.WT9_BL, WidgetSupport.WT9_B, WidgetSupport.WT9_BR)) {
            SpriteAtlas.Sprite sp = atlas.getOrNull(id);
            assertNotNull(sp, "Universal 9-slice icon missing: " + id);
            assertFalse(sp.standalone(), "Universal 9-slice icon must live in packed icon sheet: " + id);
        }

        // Now resize the box to a completely different width (100x40 -> 220x40) WITHOUT rebuilding the pack!
        YamlMenu resized = YamlMenu.load(new StringReader("""
            id: resize_demo
            width: 300
            height: 160
            elements:
              - { type: box, x: 10, y: 10, width: 220, height: 40 }
              - { type: button, x: 10, y: 60, width: 150, height: 20, label: "Click Wide", action: "noop" }
              - { type: divider, x: 10, y: 90, width: 250 }
            """), "resize_demo");

        PixelCanvas canvas = resized.render(atlas, Map.of());
        assertNotNull(canvas.compile());
        // Verify right-edge corner of resized 220px box rendered via universal 9-slice fallback at x = 10 + 220 - 2 = 228!
        assertTrue(canvas.spriteDraws().stream().anyMatch(d ->
            d.sprite().id().equals(WidgetSupport.WT9_TR) && d.x() == 228 && d.y() == 10),
            "Resized 220px box must render its right border corner at x=228 via universal 9-slice fallback");
    }

    @Test
    void beforeWorldPackDeliveryHonorsConfigAndTerminalStatus(@TempDir Path tempDir) throws Exception {
        YamlConfiguration cfgDefault = new YamlConfiguration();
        assertFalse(DialogUiPlugin.isBeforeWorldPackMode(cfgDefault));

        YamlConfiguration cfgBefore = new YamlConfiguration();
        cfgBefore.set("pack.send-when", "before_world");
        assertTrue(DialogUiPlugin.isBeforeWorldPackMode(cfgBefore));

        // Verify PackDelivery on HttpPackHost reflects pack.required
        YamlConfiguration hostCfg = new YamlConfiguration();
        hostCfg.set("pack.url", "http://127.0.0.1:8765/{sha1}.zip");
        hostCfg.set("pack.required", true);
        hostCfg.set("pack.prompt-message", "Custom prompt");

        org.bukkit.plugin.Plugin stubPlugin = (org.bukkit.plugin.Plugin) java.lang.reflect.Proxy.newProxyInstance(
            org.bukkit.plugin.Plugin.class.getClassLoader(),
            new Class<?>[]{org.bukkit.plugin.Plugin.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getConfig" -> hostCfg;
                case "getDataFolder" -> tempDir.toFile();
                case "getLogger" -> java.util.logging.Logger.getLogger("DialogUI-Test");
                case "getName" -> "DialogUI";
                default -> null;
            });

        ResourcePackBuilder.BuiltPack bp = ResourcePackBuilder.build(
            ResourcePackBuilder.Options.defaults(), null, List.of(), Map.of());
        HttpPackHost host = new HttpPackHost(stubPlugin, false);
        host.updatePack(bp);

        PackHost.PackDelivery delivery = host.packDelivery();
        assertNotNull(delivery);
        assertTrue(delivery.required());
        assertEquals(bp.sha1Hex(), delivery.sha1Hex());
        assertTrue(delivery.url().contains(bp.sha1Hex()));

        // Test DialogEngine.sendPackBeforeWorld against an Audience returning SUCCESSFULLY_LOADED vs DECLINED.
        DialogEngine engine = new DialogEngine(stubPlugin);
        java.lang.reflect.Field hostField = DialogEngine.class.getDeclaredField("packHost");
        hostField.setAccessible(true);
        hostField.set(engine, host);

        UUID playerOk = UUID.randomUUID();
        AtomicReference<ResourcePackRequest> capturedReq = new AtomicReference<>();
        Audience okAudience = new Audience() {
            @Override
            public void sendResourcePacks(ResourcePackRequest request) {
                capturedReq.set(request);
                request.callback().packEventReceived(delivery.packUuid(), ResourcePackStatus.ACCEPTED, this);
                request.callback().packEventReceived(delivery.packUuid(), ResourcePackStatus.SUCCESSFULLY_LOADED, this);
            }
        };
        assertTrue(engine.sendPackBeforeWorld(okAudience, playerOk, 5));
        assertNotNull(capturedReq.get());
        assertTrue(capturedReq.get().required());

        UUID playerDeclined = UUID.randomUUID();
        Audience declinedAudience = new Audience() {
            @Override
            public void sendResourcePacks(ResourcePackRequest request) {
                request.callback().packEventReceived(delivery.packUuid(), ResourcePackStatus.DECLINED, this);
            }
        };
        assertFalse(engine.sendPackBeforeWorld(declinedAudience, playerDeclined, 5),
            "Required pack declined must return false");

        // When required=false, declined still allows joining.
        hostCfg.set("pack.required", false);
        assertTrue(engine.sendPackBeforeWorld(declinedAudience, playerDeclined, 5),
            "Optional pack declined must still return true");
    }

    @Test
    void fileWatcherDebouncesYamlEditsAndIgnoresTempFiles(@TempDir Path tempDir) throws Exception {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicInteger batches = new AtomicInteger();
        AtomicReference<Set<Path>> seen = new AtomicReference<>();

        MenuFileWatcher watcher = new MenuFileWatcher(tempDir, 80L, paths -> {
            batches.incrementAndGet();
            seen.set(paths);
            latch.countDown();
        });
        assertTrue(watcher.start());
        assertTrue(watcher.isRunning());
        try {
            Path menus = tempDir.resolve("menus");
            assertTrue(Files.isDirectory(menus));

            // Temp files must be ignored.
            Files.writeString(menus.resolve(".swap.yml.swp"), "ignored", StandardCharsets.UTF_8);
            Files.writeString(menus.resolve("draft.tmp"), "ignored", StandardCharsets.UTF_8);

            // Rapid YAML writes should coalesce into a single debounced callback.
            Path target = menus.resolve("shop.yml");
            Files.writeString(target, "id: shop\nwidth: 240\nheight: 120\n", StandardCharsets.UTF_8);
            Thread.sleep(20);
            Files.writeString(target, "id: shop\nwidth: 260\nheight: 120\n", StandardCharsets.UTF_8);

            assertTrue(latch.await(4, TimeUnit.SECONDS), "File watcher should fire callback for shop.yml");
            assertNotNull(seen.get());
            assertTrue(seen.get().stream().anyMatch(p -> p.getFileName().toString().equals("shop.yml")),
                "Callback should contain shop.yml: " + seen.get());
            assertTrue(seen.get().stream().noneMatch(p -> p.getFileName().toString().endsWith(".tmp")
                || p.getFileName().toString().endsWith(".swp")), "Temp files must not be included");
        } finally {
            watcher.stop();
        }
        assertFalse(watcher.isRunning());
    }
}
