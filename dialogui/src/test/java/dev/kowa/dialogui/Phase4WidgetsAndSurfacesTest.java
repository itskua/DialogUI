package dev.kowa.dialogui;

import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.menu.MenuValidator;
import dev.kowa.dialogui.menu.YamlMenu;
import dev.kowa.dialogui.pack.SpriteAtlas;
import dev.kowa.dialogui.platform.JoinGateManager;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.StringReader;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Phase 4 verification: scroll_list, live inventory mirror item_slot, data-viz widgets, JoinGate, Bootstrap & Triggers. */
class Phase4WidgetsAndSurfacesTest {

    @Test
    void scrollListRendersFiltersScrollsAndSubstitutesRowTokens() {
        String yaml = """
            id: list_demo
            width: 340
            height: 160
            state-defaults:
              scroll_pos: 0
              sel_quest: q1
              search_q: ""
            elements:
              - type: scroll_list
                x: 10
                y: 10
                width: 240
                height: 92
                key: scroll_pos
                selected-key: sel_quest
                filter-key: search_q
                row-height: 20
                gap: 2
                on-select: "chat:Selected {item_id} ({item_label}) #{item_index}"
                items:
                  - id: q1
                    label: "Slay the Ender Dragon"
                    badge: "500g"
                  - id: q2
                    label: "Mine 64 Diamonds"
                    badge: "200g"
                  - id: q3
                    label: "Brew Fire Resistance"
                    badge: "75g"
                  - id: q4
                    label: "Defeat the Wither"
                    badge: "1000g"
                  - id: q5
                    label: "Explore Ancient City"
                    badge: "600g"
            """;

        YamlMenu menu = YamlMenu.load(new StringReader(yaml), "list_demo");
        SpriteAtlas atlas = new SpriteAtlas();
        menu.contributeToAtlas(atlas);

        // Initial render at offset 0: visible rows fit 3..4 rows and emit scroll down + track jump hitboxes
        Map<String, Object> state = new LinkedHashMap<>(menu.stateDefaults());
        PixelCanvas c0 = menu.render(atlas, state, null);

        List<String> texts0 = c0.textDraws().stream().map(PixelCanvas.TextDraw::text).toList();
        assertTrue(texts0.stream().anyMatch(t -> t.contains("Slay the Ender")), "First row should be visible: " + texts0);
        assertTrue(c0.hitRegions().stream().anyMatch(h -> h.actionId() != null
            && h.actionId().contains("step_state:scroll_pos:1:0:")), "Scroll down button should emit step_state");
        assertTrue(c0.hitRegions().stream().anyMatch(h -> h.actionId() != null
            && h.actionId().contains("Selected q1 (Slay the Ender Dragon) #0")), "Row hitbox should expand item tokens");

        // Scroll down to offset 2
        state.put("scroll_pos", 2);
        PixelCanvas c1 = menu.render(atlas, state, null);
        List<String> texts1 = c1.textDraws().stream().map(PixelCanvas.TextDraw::text).toList();
        assertTrue(texts1.stream().anyMatch(t -> t.contains("Brew Fire")), "Scrolled row should appear: " + texts1);

        // Live filter-key narrows to matching item only
        state.put("scroll_pos", 0);
        state.put("search_q", "wither");
        PixelCanvas c2 = menu.render(atlas, state, null);
        List<String> texts2 = c2.textDraws().stream().map(PixelCanvas.TextDraw::text).toList();
        assertTrue(texts2.stream().anyMatch(t -> t.contains("Defeat the Wither")), "Filtered item should render: " + texts2);
        assertFalse(texts2.stream().anyMatch(t -> t.contains("Slay the Ender")), "Non-matching item should be filtered out");

        // Non-matching filter renders empty-text
        state.put("search_q", "zzzz_not_found");
        PixelCanvas c3 = menu.render(atlas, state, null);
        assertTrue(c3.textDraws().stream().anyMatch(t -> t.text().contains("NO MATCHING")), "Empty state text should render");
    }

    @Test
    void itemSlotMirrorsLivePlayerEquipmentAndEmptyFallback() {
        String yaml = """
            id: equip_demo
            width: 320
            height: 120
            elements:
              - type: item_slot
                x: 10
                y: 10
                width: 140
                height: 36
                slot: mainhand
                rarity: legendary
              - type: item_slot
                x: 160
                y: 10
                width: 140
                height: 36
                slot: helmet
                empty-name: "No Helmet Equipped"
            """;

        YamlMenu menu = YamlMenu.load(new StringReader(yaml), "equip_demo");
        SpriteAtlas atlas = new SpriteAtlas();
        menu.contributeToAtlas(atlas);

        ItemStack sword = dev.kowa.dialogui.menu.widget.WidgetSupport.buildItemStack(Material.DIAMOND_SWORD, 1, null, null);
        PlayerInventory fakeInv = (PlayerInventory) Proxy.newProxyInstance(
            PlayerInventory.class.getClassLoader(),
            new Class<?>[]{PlayerInventory.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getItemInMainHand" -> sword;
                case "getHelmet" -> null;
                default -> null;
            }
        );
        Player fakePlayer = (Player) Proxy.newProxyInstance(
            Player.class.getClassLoader(),
            new Class<?>[]{Player.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getInventory" -> fakeInv;
                case "getName" -> "Alex";
                case "getUniqueId" -> UUID.randomUUID();
                default -> null;
            }
        );

        PixelCanvas canvas = menu.render(atlas, Map.of(), fakePlayer);

        String compiledStr = String.valueOf(canvas.compile());
        assertTrue(compiledStr.contains("diamond_sword"),
            "Mainhand slot should mirror player's diamond sword sprite: " + compiledStr);
        assertTrue(canvas.textDraws().stream().anyMatch(t -> t.text().equals("Diamond Sword")),
            "Mainhand slot should render mirrored item name");
        assertTrue(canvas.textDraws().stream().anyMatch(t -> t.text().equals("NO HELMET EQUIPPED") || t.text().equals("No Helmet Equipped")),
            "Empty helmet slot should show empty-name label: " + canvas.textDraws().stream().map(PixelCanvas.TextDraw::text).toList());
    }

    @Test
    void dataVizWidgetsRenderRadialRingSparklineAndRadarChart() {
        String yaml = """
            id: viz_demo
            width: 348
            height: 220
            state-defaults:
              xp: 75
              tps_hist: "19.2,19.8,20.0,18.9,19.9"
              st_str: 88
              st_agi: 64
              st_int: 95
              st_vit: 72
              st_lck: 50
            elements:
              - type: radial_ring
                x: 12
                y: 12
                size: 56
                value: "{xp}"
                max: 100
                sublabel: "XP"
              - type: sparkline
                x: 84
                y: 12
                width: 150
                height: 44
                label: "SERVER TPS"
                values: "{tps_hist}"
                min: 15
                max: 20
              - type: radar_chart
                x: 120
                y: 72
                size: 120
                show-frame: true
                axes:
                  - label: STR
                    value: "{st_str}"
                    max: 100
                  - label: AGI
                    value: "{st_agi}"
                    max: 100
                  - label: INT
                    value: "{st_int}"
                    max: 100
                  - label: VIT
                    value: "{st_vit}"
                    max: 100
                  - label: LCK
                    value: "{st_lck}"
                    max: 100
            """;

        YamlMenu menu = YamlMenu.load(new StringReader(yaml), "viz_demo");
        SpriteAtlas atlas = new SpriteAtlas();
        menu.contributeToAtlas(atlas);

        PixelCanvas canvas = menu.render(atlas, new LinkedHashMap<>(menu.stateDefaults()), null);

        List<String> texts = canvas.textDraws().stream().map(PixelCanvas.TextDraw::text).toList();
        assertTrue(texts.contains("75%"), "radial_ring should draw 75% center label: " + texts);
        assertTrue(texts.contains("XP"), "radial_ring should draw sublabel: " + texts);
        assertTrue(texts.contains("SERVER TPS"), "sparkline should draw header label: " + texts);
        assertTrue(texts.contains("19.9"), "sparkline should draw latest value: " + texts);
        assertTrue(texts.contains("STR") && texts.contains("INT") && texts.contains("LCK"),
            "radar_chart should draw axis labels: " + texts);
        assertTrue(canvas.spriteDraws().size() > 60,
            "data-viz widgets should emit pixel-art dots/segments via deduplicated sprites");

        // Validator accepts all Phase 4 widgets with zero errors and zero warnings
        MenuValidator.Report report = MenuValidator.validate(new StringReader(yaml), "viz_demo", atlas, Set.of("viz_demo"));
        assertEquals(0, report.errorCount(), () -> "Unexpected errors: " + report.issues());
        assertEquals(0, report.warningCount(), () -> "Unexpected warnings: " + report.issues());
    }

    @Test
    void joinGateClassifiesActionsPersistsAcceptanceAndUpdatesPreJoinState(@TempDir Path tempDir) {
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("join-gate.enabled", true);
        cfg.set("join-gate.menu", "rules_gate");
        cfg.set("join-gate.timeout-seconds", 45);
        cfg.set("join-gate.accept-actions", List.of("accept", "agree"));
        cfg.set("join-gate.deny-actions", List.of("decline", "kick"));
        cfg.set("join-gate.once-per-player", true);

        JoinGateManager gate = new JoinGateManager(tempDir, null);
        gate.reload(cfg.getConfigurationSection("join-gate"));

        assertTrue(gate.isEnabled());
        assertEquals("rules_gate", gate.config().menuId());
        assertEquals(JoinGateManager.Decision.ACCEPTED, gate.classifyAction("sound:ui.button.click;accept"));
        assertEquals(JoinGateManager.Decision.DENIED, gate.classifyAction("decline"));
        assertNull(gate.classifyAction("set_state:lang=ja"));

        UUID playerUuid = UUID.randomUUID();
        assertFalse(gate.hasAccepted(playerUuid));
        gate.markAccepted(playerUuid);
        assertTrue(gate.hasAccepted(playerUuid));

        // Reloading a fresh JoinGateManager reads persisted UUID from disk
        JoinGateManager reloaded = new JoinGateManager(tempDir, null);
        assertTrue(reloaded.hasAccepted(playerUuid));
    }

    @Test
    void bootstrapDiscoversPauseMenuAndQuickActionMenus(@TempDir Path tempDir) throws Exception {
        Path menusDir = tempDir.resolve("menus");
        Files.createDirectories(menusDir);
        Files.writeString(menusDir.resolve("hub.yml"), """
            id: server_hub
            title: "Server Hub"
            external-title: "Open Server Hub"
            pause-menu: true
            quick-action: true
            width: 320
            height: 180
            elements: []
            """);
        Files.writeString(menusDir.resolve("normal.yml"), """
            id: normal_menu
            width: 320
            height: 180
            elements: []
            """);

        List<DialogUiBootstrap.BootstrapMenuEntry> entries = DialogUiBootstrap.discoverBootstrapMenus(menusDir);
        assertEquals(1, entries.size());
        DialogUiBootstrap.BootstrapMenuEntry entry = entries.get(0);
        assertEquals("server_hub", entry.id());
        assertEquals("Open Server Hub", entry.displayLabel());
        assertEquals("dialogui:server_hub", entry.dialogKey().asString());
        assertTrue(entry.pauseMenu());
        assertTrue(entry.quickAction());
    }

    @Test
    void yamlMenuTriggersMatchJoinAndRightClickItems() {
        String yaml = """
            id: compass_hub
            width: 300
            height: 160
            pause-menu: true
            quick-action: true
            triggers:
              on-first-join: true
              on-join-delay-ticks: 30
              right-click-item: [compass, clock]
            elements: []
            """;
        YamlMenu menu = YamlMenu.load(new StringReader(yaml), "compass_hub");
        assertTrue(menu.pauseMenu());
        assertTrue(menu.quickAction());
        assertTrue(menu.triggers().onFirstJoin());
        assertFalse(menu.triggers().onJoin());
        assertEquals(30, menu.triggers().onJoinDelayTicks());
        assertTrue(menu.triggers().rightClickItems().contains(Material.COMPASS));
        assertTrue(menu.triggers().rightClickItems().contains(Material.CLOCK));

        assertSame(menu, DialogUiPlugin.findJoinTriggerMenu(List.of(menu), null, true));
        assertNull(DialogUiPlugin.findJoinTriggerMenu(List.of(menu), null, false));

        ItemStack compass = dev.kowa.dialogui.menu.widget.WidgetSupport.buildItemStack(Material.COMPASS, 1, null, null);
        ItemStack stick = dev.kowa.dialogui.menu.widget.WidgetSupport.buildItemStack(Material.STICK, 1, null, null);
        assertSame(menu, DialogUiPlugin.findRightClickMenu(List.of(menu), null, compass));
        assertNull(DialogUiPlugin.findRightClickMenu(List.of(menu), null, stick));
    }
}
