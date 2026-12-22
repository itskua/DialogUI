package dev.kowa.dialogui;

import dev.kowa.dialogui.api.DialogEngine;
import dev.kowa.dialogui.api.MapWaypoint;
import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.canvas.ShaderEffect;
import dev.kowa.dialogui.map.WorldMapRenderer;
import dev.kowa.dialogui.menu.DeluxeMenusImporter;
import dev.kowa.dialogui.menu.MenuValidator;
import dev.kowa.dialogui.menu.YamlMenu;
import dev.kowa.dialogui.pack.ResourcePackBuilder;
import dev.kowa.dialogui.pack.SpriteAtlas;
import dev.kowa.dialogui.platform.DialogPlatform;
import io.papermc.paper.dialog.Dialog;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.StringReader;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verification tests for DialogUI v3.2 Phase 5:
 * 5.1 60 FPS GPU core shader effects (v75/v97 GLSL + sentinel encoding + YAML support)
 * 5.2 Live World Map widget (map_view), MapWaypoint API, WorldMapRenderer, and showImage
 * 5.3 Studio server data export (/dialogui data export) and DeluxeMenus YAML importer
 */
class V32Phase5ShowstoppersTest {

    @Test
    void shaderEffectsEncodeDecodeAndBundledShadersContainGameTimeAndEffects() throws Exception {
        // Normal colors must never trigger shader effects
        assertEquals(ShaderEffect.NONE, ShaderEffect.decode(0xFFFFFF));
        assertEquals(ShaderEffect.NONE, ShaderEffect.decode(0x4CC9F0));
        assertEquals(ShaderEffect.NONE, ShaderEffect.decode(0x000000));

        // Round-trip every shader effect
        for (ShaderEffect eff : List.of(ShaderEffect.SHIMMER, ShaderEffect.PULSE, ShaderEffect.RAINBOW, ShaderEffect.WAVE)) {
            int encoded = ShaderEffect.encode(0xF5C451, eff);
            assertEquals(eff, ShaderEffect.decode(encoded), "Failed decoding " + eff);
            assertEquals(0xF5C451, ShaderEffect.decodeBaseRgb(encoded), "Gold palette index should round-trip exactly");
        }

        // Verify YAML menu text, box, button, and card accept effect: cleanly and pass validator
        String yaml = """
            id: shader_fx_demo
            width: 348
            height: 180
            elements:
              - type: text
                x: 12
                y: 10
                text: "Legendary Shimmer"
                color: "#F5C451"
                effect: shimmer
              - type: text
                x: 12
                y: 26
                text: "Wavy Rainbow"
                effect: wave
              - type: box
                x: 12
                y: 44
                width: 140
                height: 36
                border: "#4CC9F0"
                effect: pulse
              - type: button
                x: 164
                y: 44
                width: 120
                height: 20
                label: "Chroma"
                variant: primary
                effect: rainbow
                action: close
            """;

        YamlMenu menu = YamlMenu.load(new StringReader(yaml), "shader_fx_demo");
        ResourcePackBuilder.BuiltPack pack = ResourcePackBuilder.build(
            ResourcePackBuilder.Options.defaults(), null, List.of(), Map.of());
        menu.contributeToAtlas(pack.atlas());
        PixelCanvas canvas = menu.render(pack.atlas(), new LinkedHashMap<>());
        assertNotNull(canvas.compile());

        // Validate zero errors in MenuValidator
        MenuValidator.Report report = MenuValidator.validate(new StringReader(yaml), "shader_fx_demo", pack.atlas(), Set.of("shader_fx_demo"));
        assertFalse(report.hasErrors(), () -> "Unexpected validator errors: " + report.issues());

        // Verify v75 uses #moj_import and v97 (MC 26.3+ RenderPearl) uses #include for minecraft:globals.glsl
        try (var zin = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(pack.zipBytes()))) {
            int checked = 0;
            java.util.zip.ZipEntry ze;
            while ((ze = zin.getNextEntry()) != null) {
                if (ze.getName().endsWith("position_tex_color.vsh") || ze.getName().endsWith("position_tex_color.fsh")) {
                    String glsl = new String(zin.readAllBytes(), StandardCharsets.UTF_8);
                    if (ze.getName().startsWith("oath_v97/")) {
                        assertTrue(glsl.contains("#include <minecraft:globals.glsl>"), ze.getName() + " missing #include <minecraft:globals.glsl>");
                        assertFalse(glsl.contains("#moj_import"), ze.getName() + " must not use #moj_import on MC 26.3+");
                    } else {
                        assertTrue(glsl.contains("#moj_import <minecraft:globals.glsl>"), ze.getName() + " missing #moj_import <minecraft:globals.glsl>");
                    }
                    assertTrue(glsl.contains("GameTime"), ze.getName() + " missing GameTime uniform");
                    assertTrue(glsl.contains("dialogEffect"), ze.getName() + " missing dialogEffect logic");
                    checked++;
                }
            }
            assertEquals(4, checked, "Expected both v75 and v97 vertex+fragment shaders in built pack");
        }
    }

    @Test
    void mapViewWidgetWaypointsAndShowImageWorkEndToEnd(@TempDir Path tmpDir) throws Exception {
        AtomicInteger shownCount = new AtomicInteger();
        DialogEngine engine = createHeadlessEngine(tmpDir, shownCount);
        Player player = mockPlayer("Explorer", UUID.randomUUID());

        // Register MapWaypoint API
        MapWaypoint spawnWp = MapWaypoint.builder("spawn", "world", 12, -8)
            .icon("ico_pin")
            .color("#F5C451")
            .label("Spawn")
            .hoverText("Server Spawn Hub")
            .action("teleport:world,12,64,-8")
            .build();
        engine.addWaypoint(spawnWp);
        assertEquals(1, engine.waypoints().size());

        String mapYaml = """
            id: world_map
            width: 348
            height: 200
            elements:
              - type: map_view
                x: 14
                y: 14
                width: 180
                height: 140
                mode: surface
                radius: 64
                shape: round
                tile-size: 4
                show-controls: true
                show-player: true
                show-waypoints: true
                action: "chat:Clicked {map_world} at {map_x},{map_z}"
            """;

        YamlMenu menu = YamlMenu.load(new StringReader(mapYaml), "world_map");
        engine.registerYamlMenu(null, menu);
        SpriteAtlas atlas = engine.atlas();
        menu.contributeToAtlas(atlas);
        MenuValidator.Report report = MenuValidator.validate(new StringReader(mapYaml), "world_map", atlas, Set.of("world_map"));
        assertFalse(report.hasErrors(), () -> "map_view validator errors: " + report.issues());

        Map<String, Object> state = new LinkedHashMap<>();
        state.put("world", "world");
        state.put("x", 0);
        state.put("z", 0);
        state.put(WorldMapRenderer.STATE_KEY, engine.mapRenderer());
        state.put(WorldMapRenderer.WAYPOINTS_STATE_KEY, engine.waypoints());

        PixelCanvas canvas = menu.render(engine.atlas(), state, player);
        assertNotNull(canvas.compile());
        // Verify pan/zoom controls & click-on-map coordinate hitboxes are registered
        Set<String> actions = canvas.allowedActions();
        assertTrue(actions.stream().anyMatch(a -> a.contains("map_cam_x=")), "Expected pan control actions");
        assertTrue(actions.stream().anyMatch(a -> a.contains("map_zoom=")), "Expected zoom control actions");
        assertTrue(actions.stream().anyMatch(a -> a.startsWith("chat:Clicked world at ")), "Expected map click coordinate actions");
        assertTrue(actions.contains("teleport:world,12,64,-8"), "Expected waypoint click action");

        // Test showImage(Player, String, BufferedImage)
        BufferedImage img = new BufferedImage(32, 24, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(0x4CC9F0));
        g.fillRect(0, 0, 32, 24);
        g.setColor(new Color(0xF5C451));
        g.fillOval(8, 4, 16, 16);
        g.dispose();

        PixelCanvas imgCanvas = engine.showImage(player, "Dynamic Banner", img);
        assertNotNull(imgCanvas);
        assertNotNull(imgCanvas.compile());
        assertEquals(1, shownCount.get(), "showImage should display dialog to player");

        assertTrue(engine.removeWaypoint("spawn"));
        assertTrue(engine.waypoints().isEmpty());
        engine.shutdown();
    }

    @Test
    void deluxeMenusImporterAndStudioDataExportProduceValidOutput(@TempDir Path tmpDir) throws Exception {
        String deluxeYaml = """
            menu_title: "&b&lServer Warps"
            open_command:
              - warps
              - warp
            size: 27
            items:
              spawn:
                material: COMPASS
                slot: 11
                display_name: "&eSpawn Hub"
                lore:
                  - "&7Return to the main city"
                left_click_commands:
                  - "[player] spawn"
                  - "[sound] ENTITY_ENDERMAN_TELEPORT"
                  - "[close]"
              shop:
                material: EMERALD
                slot: 13
                amount: 2
                display_name: "&aItem Shop"
                view_requirement:
                  requirements:
                    vip:
                      type: has permission
                      permission: server.shop
                left_click_commands:
                  - "[openguimenu] shop_menu"
              nether:
                material: nexo-hell_blade
                slots:
                  - 15
                display_name: "&cNether Arena"
                left_click_commands:
                  - "[message] &6Entering Nether!"
                  - "[console] warp nether %player_name%"
            """;

        DeluxeMenusImporter.ImportResult res = DeluxeMenusImporter.convert(deluxeYaml, "warps_imported");
        assertEquals("warps_imported", res.menuId());
        assertEquals(3, res.importedItems());
        assertEquals(0, res.skippedItems());
        assertTrue(res.yaml().contains("command: warps"));
        assertTrue(res.yaml().contains("command:spawn;sound:entity.enderman.teleport;close"));
        assertTrue(res.yaml().contains("open_menu:shop_menu"));
        assertTrue(res.yaml().contains("when: \"has_permission:server.shop\"") || res.yaml().contains("has_permission:server.shop"));
        assertTrue(res.yaml().contains("nexo:hell_blade"));

        // Ensure imported YAML parses cleanly as a real DialogUI YamlMenu & passes MenuValidator!
        YamlMenu parsed = YamlMenu.load(new StringReader(res.yaml()), "warps_imported");
        assertEquals("warps", parsed.command());
        ResourcePackBuilder.BuiltPack pack = ResourcePackBuilder.build(
            ResourcePackBuilder.Options.defaults(), null, List.of(), Map.of());
        parsed.contributeToAtlas(pack.atlas());
        assertNotNull(parsed.render(pack.atlas(), new LinkedHashMap<>()).compile());

        MenuValidator.Report report = MenuValidator.validate(
            new StringReader(res.yaml()), "warps_imported", pack.atlas(), Set.of("warps_imported", "shop_menu"));
        assertFalse(report.hasErrors(), () -> "Imported DeluxeMenus YAML had validator errors: " + report.issues());

        // Test /dialogui data export snapshot
        DialogEngine engine = createHeadlessEngine(tmpDir, new AtomicInteger());
        engine.registerYamlMenu(null, parsed);
        Path exported = engine.exportStudioSnapshot(tmpDir.resolve("studio-export.json"));
        assertTrue(Files.isRegularFile(exported));
        String json = Files.readString(exported, StandardCharsets.UTF_8);
        assertTrue(json.contains("\"version\":\"3.2\""));
        assertTrue(json.contains("obsidian_cyan"));
        assertTrue(json.contains("warps_imported"));
        assertTrue(json.contains("online_players"));
        engine.shutdown();
    }

    private static DialogEngine createHeadlessEngine(Path dataDir, AtomicInteger shownCounter) {
        Plugin fakePlugin = (Plugin) Proxy.newProxyInstance(
            Plugin.class.getClassLoader(),
            new Class<?>[]{Plugin.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getDataFolder" -> dataDir.toFile();
                case "getLogger" -> Logger.getLogger("DialogUIPhase5Test");
                case "getName" -> "DialogUIPhase5Test";
                case "isEnabled" -> true;
                case "getConfig" -> new org.bukkit.configuration.file.YamlConfiguration();
                default -> null;
            });
        DialogPlatform fakePlatform = new DialogPlatform() {
            @Override
            public Dialog compileCanvas(PixelCanvas canvas, boolean hideFooter) {
                return null;
            }
            @Override
            public void showDialog(Player player, Dialog dialog) {
                shownCounter.incrementAndGet();
            }
            @Override
            public void closeDialog(Player player) {}
            @Override
            public void setResourcePack(Player player, UUID packId, String url, byte[] sha1, net.kyori.adventure.text.Component prompt, boolean required) {}
            @Override
            public String extractClickAction(io.papermc.paper.event.player.PlayerCustomClickEvent event) {
                return null;
            }
        };
        return new DialogEngine(fakePlugin, fakePlatform, System::nanoTime);
    }

    private static Player mockPlayer(String name, UUID uid) {
        return (Player) Proxy.newProxyInstance(
            Player.class.getClassLoader(),
            new Class<?>[]{Player.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getName" -> name;
                case "getUniqueId" -> uid;
                case "isOnline" -> true;
                case "hasPermission" -> true;
                default -> null;
            });
    }
}
