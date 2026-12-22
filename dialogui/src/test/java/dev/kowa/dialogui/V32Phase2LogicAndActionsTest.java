package dev.kowa.dialogui;

import dev.kowa.dialogui.api.DialogEngine;
import dev.kowa.dialogui.api.StateScopeManager;
import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.menu.ExpressionEngine;
import dev.kowa.dialogui.menu.YamlMenu;
import dev.kowa.dialogui.pack.ResourcePackBuilder;
import dev.kowa.dialogui.platform.DialogPlatform;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.StringReader;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Unit tests for DialogUI v3.2 Phase 2: Expressions, 3-Tier Scoped State, Functions, Actions, Keybinds & Typed Command Args. */
class V32Phase2LogicAndActionsTest {

    @Test
    void expressionEngineMathLogicFunctionsAndAutoSizeTextWidth() {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("hp", 42);
        state.put("max_hp", 100);
        state.put("price", 250);
        state.put("qty", 3);

        assertEquals("42%", ExpressionEngine.resolveTemplate("{= round(hp / max_hp * 100) }%", state));
        assertEquals("750", ExpressionEngine.resolveTemplate("{= price * qty }", state));
        assertEquals("LOW", ExpressionEngine.resolveTemplate("{= if(hp < 50, 'LOW', 'OK') }", state));
        assertEquals("10", ExpressionEngine.resolveTemplate("{= clamp(25, 0, 10) }", state));
        assertEquals("3.14", ExpressionEngine.resolveTemplate("{= format(3.14159, 2) }", state));
        assertTrue(ExpressionEngine.evalToBoolean("hp < 50 && qty >= 3", state));
        assertFalse(ExpressionEngine.evalToBoolean("hp > 50 || qty == 1", state));

        // Verify {= ... }, when:, text_width:<id>, and width: auto inside YamlMenu!
        YamlMenu menu = YamlMenu.load(new StringReader("""
            id: expr_demo
            width: 300
            height: 120
            state-defaults:
              hp: 30
              max_hp: 100
            elements:
              - { type: text, id: title_lbl, x: 10, y: 10, text: "HP {= round(hp * 100 / max_hp) }%" }
              - { type: text, x: "{= 10 + {text_width:title_lbl} + 8 }", y: 10, text: "CRITICAL", when: "{= hp < 50 }" }
              - { type: button, x: 10, y: 36, width: auto, height: 20, label: "Dynamic Pill", action: "noop" }
              - { type: box, x: 10, y: 66, width: auto, height: 18, text: "Badge" }
            """), "expr_demo");

        ResourcePackBuilder.BuiltPack bp = ResourcePackBuilder.build(
            ResourcePackBuilder.Options.defaults(), null, List.of(menu::contributeToAtlas), Map.of());
        Map<String, Object> renderState = new LinkedHashMap<>(menu.stateDefaults());
        PixelCanvas canvas = menu.render(bp.atlas(), renderState);
        assertNotNull(canvas.compile());
        assertTrue(canvas.textDraws().stream().anyMatch(t -> t.text().equals("HP 30%")));
        assertTrue(canvas.textDraws().stream().anyMatch(t -> t.text().equals("CRITICAL") && t.x() > 18),
            "Second text must use dynamic {text_width:title_lbl} expression for X");
        assertTrue(renderState.containsKey("text_width:title_lbl"));
    }

    @Test
    void threeTierScopedStatePersistsAndBroadcastsGlobalRefreshToAllViewers(@TempDir Path tmpDir) throws Exception {
        // Seed variables.yml with min/max bounds for global.pool
        Files.writeString(tmpDir.resolve("variables.yml"), """
            global:
              pool:
                default: 10
                min: 0
                max: 500
            player:
              rank:
                default: novice
            """, StandardCharsets.UTF_8);

        Files.createDirectories(tmpDir.resolve("menus"));
        Files.writeString(tmpDir.resolve("menus").resolve("coop.yml"), """
            id: coop
            width: 240
            height: 90
            elements:
              - { type: text, x: 10, y: 10, text: "Pool: {global.pool} | Rank: {player.rank}" }
              - { type: button, x: 10, y: 30, width: 100, height: 20, label: "Donate +100", action: "step_state:global.pool:100;set_state:player.rank=hero" }
              - { type: button, x: 120, y: 30, width: 100, height: 20, label: "Overflow", action: "set_state:global.pool=9999" }
            """, StandardCharsets.UTF_8);

        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("pack.hosting", "none");
        cfg.set("clicks.min-interval-ms", 0);
        Plugin stub = mockPlugin(tmpDir, cfg);

        AtomicInteger showCalls = new AtomicInteger();
        Map<UUID, PixelCanvas> lastCanvasByPlayer = new LinkedHashMap<>();
        DialogPlatform mockPlatform = new DialogPlatform() {
            private PixelCanvas last;
            @Override public Dialog compileCanvas(PixelCanvas c, boolean hideFooter) { this.last = c; return null; }
            @Override public void showDialog(Player p, Dialog d) { showCalls.incrementAndGet(); lastCanvasByPlayer.put(p.getUniqueId(), last); }
            @Override public void closeDialog(Player p) {}
            @Override public void setResourcePack(Player p, UUID id, String u, byte[] sha, Component pr, boolean req) {}
            @Override public String extractClickAction(PlayerCustomClickEvent e) { return null; }
        };

        DialogEngine engine = new DialogEngine(stub, mockPlatform);
        engine.initAndAttachHost();
        engine.finalizeStartup();

        Player p1 = mockPlayer(UUID.randomUUID(), "Alice");
        Player p2 = mockPlayer(UUID.randomUUID(), "Bob");

        engine.open(p1, "coop");
        engine.open(p2, "coop");
        assertTrue(lastCanvasByPlayer.get(p1.getUniqueId()).textDraws().stream().anyMatch(t -> t.text().equals("Pool: 10 | Rank: novice")));
        assertTrue(lastCanvasByPlayer.get(p2.getUniqueId()).textDraws().stream().anyMatch(t -> t.text().equals("Pool: 10 | Rank: novice")));

        // Alice clicks Donate +100 -> global.pool becomes 110 AND Bob's screen auto-refreshes!
        engine.handleClickAction(p1, "step_state:global.pool:100;set_state:player.rank=hero");
        assertEquals(110, engine.getGlobalState("pool"));
        assertEquals("hero", engine.getPlayerVar(p1, "rank"));
        assertEquals("novice", engine.getPlayerVar(p2, "rank"));
        assertTrue(lastCanvasByPlayer.get(p1.getUniqueId()).textDraws().stream().anyMatch(t -> t.text().equals("Pool: 110 | Rank: hero")));
        assertTrue(lastCanvasByPlayer.get(p2.getUniqueId()).textDraws().stream().anyMatch(t -> t.text().equals("Pool: 110 | Rank: novice")),
            "Bob's open menu must reactively refresh when Alice updates global.pool");

        // Bounds enforcement from variables.yml (max: 500) + atomic persistence to global-state.json!
        engine.handleClickAction(p1, "set_state:global.pool=9999");
        assertEquals(500, engine.getGlobalState("pool"));
        assertTrue(Files.isRegularFile(tmpDir.resolve("global-state.json")));

        // Reloading StateScopeManager from disk recovers global.pool = 500!
        StateScopeManager reloaded = new StateScopeManager(tmpDir, java.util.logging.Logger.getLogger("test"));
        assertEquals(500, reloaded.getGlobal("pool"));
    }

    @Test
    void yamlFunctionsTypedCommandArgsKeybindsAndLifecycleFlags(@TempDir Path tmpDir) throws Exception {
        YamlMenu menu = YamlMenu.load(new StringReader("""
            id: profile_fn
            width: 240
            height: 100
            command: "profile <target:player> [page:int]"
            close-on-damage: true
            close-on-death: true
            reopen-previous: true
            triggers:
              key: [swap_hands, shift_swap_hands]
            functions:
              grant:
                params: [item, qty]
                actions: "set_state:last_item={item};set_state:last_qty={qty}"
            elements:
              - { type: button, x: 10, y: 10, width: 100, height: 20, label: "Run Fn", action: "call:grant(diamond_sword, 3)" }
            """), "profile_fn");

        assertEquals("profile", menu.command());
        assertEquals(2, menu.commandArgs().size());
        assertEquals("target", menu.commandArgs().get(0).name());
        assertEquals("player", menu.commandArgs().get(0).type());
        assertTrue(menu.commandArgs().get(0).required());
        assertEquals("page", menu.commandArgs().get(1).name());
        assertEquals("int", menu.commandArgs().get(1).type());
        assertFalse(menu.commandArgs().get(1).required());

        assertTrue(menu.closeOnDamage());
        assertTrue(menu.closeOnDeath());
        assertTrue(menu.reopenPrevious());
        assertEquals(Set.of("swap_hands", "shift_swap_hands"), menu.triggers().keybinds());
        assertNotNull(DialogUiPlugin.findKeybindMenu(List.of(menu), null, "swap_hands"));
        assertNull(DialogUiPlugin.findKeybindMenu(List.of(menu), null, "drop"));

        assertEquals("set_state:last_item=diamond_sword;set_state:last_qty=3",
            menu.expandFunctionCall("grant(diamond_sword, 3)"));

        // Typed command arg parsing
        Map<String, Object> parsedArgs = DialogEngine.parseTypedCommandArgs(menu.commandArgs(), new String[]{"Steve", "4"});
        assertEquals("Steve", parsedArgs.get("arg.target"));
        assertEquals(4, parsedArgs.get("arg.page"));
        assertThrows(IllegalArgumentException.class,
            () -> DialogEngine.parseTypedCommandArgs(menu.commandArgs(), new String[]{}));
        assertThrows(IllegalArgumentException.class,
            () -> DialogEngine.parseTypedCommandArgs(menu.commandArgs(), new String[]{"Steve", "notanumber"}));

        // Execute call: function & reopen-previous through DialogEngine!
        Files.createDirectories(tmpDir.resolve("menus"));
        Files.writeString(tmpDir.resolve("menus").resolve("parent.yml"), "id: parent\nwidth: 200\nheight: 60\nelements:\n  - { type: text, x: 10, y: 10, text: 'Parent' }\n");
        Files.writeString(tmpDir.resolve("menus").resolve("child.yml"), """
            id: child
            width: 200
            height: 60
            reopen-previous: true
            functions:
              mark:
                params: [tag]
                actions: "set_state:marked={tag}"
            elements:
              - { type: button, x: 10, y: 10, width: 80, height: 20, label: "Mark", action: "call:mark(ok)" }
              - { type: button, x: 100, y: 10, width: 80, height: 20, label: "Done", action: "close" }
            """);

        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("pack.hosting", "none");
        cfg.set("clicks.min-interval-ms", 0);
        DialogEngine engine = new DialogEngine(mockPlugin(tmpDir, cfg), new DialogPlatform() {
            @Override public Dialog compileCanvas(PixelCanvas c, boolean h) { return null; }
            @Override public void showDialog(Player p, Dialog d) {}
            @Override public void closeDialog(Player p) {}
            @Override public void setResourcePack(Player p, UUID id, String u, byte[] s, Component pr, boolean r) {}
            @Override public String extractClickAction(PlayerCustomClickEvent e) { return null; }
        });
        engine.initAndAttachHost();
        engine.finalizeStartup();

        Player p = mockPlayer(UUID.randomUUID(), "Kowa");
        engine.open(p, "parent");
        engine.pushMenu(p, "child");
        assertEquals("child", engine.activeMenuId(p));
        engine.handleClickAction(p, "call:mark(ok)");
        assertEquals("ok", engine.sessionState(p).get("marked"));
        // Closing a reopen-previous: true menu with history pops back to parent!
        engine.handleClickAction(p, "close");
        assertEquals("parent", engine.activeMenuId(p));
    }

    private static Plugin mockPlugin(Path dataDir, YamlConfiguration cfg) {
        return (Plugin) Proxy.newProxyInstance(Plugin.class.getClassLoader(), new Class<?>[]{Plugin.class},
            (p, m, a) -> switch (m.getName()) {
                case "getConfig" -> cfg;
                case "getDataFolder" -> dataDir.toFile();
                case "getLogger" -> java.util.logging.Logger.getLogger("DialogUI-Test");
                case "getName" -> "DialogUI";
                default -> null;
            });
    }

    private static Player mockPlayer(UUID uid, String name) {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
            (p, m, a) -> switch (m.getName()) {
                case "getUniqueId" -> uid;
                case "getName" -> name;
                case "isOnline" -> true;
                case "hasPermission" -> true;
                case "equals" -> p == a[0];
                case "hashCode" -> uid.hashCode();
                default -> null;
            });
    }
}
