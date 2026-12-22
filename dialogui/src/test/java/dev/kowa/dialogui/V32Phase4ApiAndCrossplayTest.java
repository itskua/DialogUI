package dev.kowa.dialogui;

import dev.kowa.dialogui.api.DialogEngine;
import dev.kowa.dialogui.api.DialogMenuBuilder;
import dev.kowa.dialogui.api.DialogViewport;
import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.menu.MenuValidator;
import dev.kowa.dialogui.menu.YamlMenu;
import dev.kowa.dialogui.platform.BedrockFormBridge;
import dev.kowa.dialogui.platform.DialogPlatform;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;

import static org.junit.jupiter.api.Assertions.*;

/** Unit tests for DialogUI v3.2 Phase 4: Fluent Java DSL, Element Overrides, Async Safety, Sessions & Bedrock Forms. */
class V32Phase4ApiAndCrossplayTest {

    @AfterEach
    void tearDown() {
        BedrockFormBridge.clearTestBridge();
        DialogUI.bind(null);
    }

    @Test
    void fluentDialogMenuBuilderAndInlineLambdasWorkEndToEnd(@TempDir Path tmpDir) {
        AtomicReference<PixelCanvas> lastCanvas = new AtomicReference<>();
        DialogEngine engine = createEngine(tmpDir, lastCanvas);
        DialogUI.bind(engine);
        Player alice = fakePlayer("Alice", UUID.randomUUID());

        AtomicBoolean claimed = new AtomicBoolean(false);

        DialogUI.menu("daily_reward")
            .theme("gilded_aether")
            .title("Daily Rewards")
            .state("streak", 5)
            .card("Daily Streak", c -> c
                .text("Streak: {streak} days", t -> t.id("streak_lbl").color("$gold"))
                .itemSlot(Material.DIAMOND, s -> s.rarity("legendary").badge("+5"))
                .button("Claim", b -> b.id("claim_btn").variant("gold").onClick(ctx -> {
                    claimed.set(true);
                    assertEquals("daily_reward", ctx.menuId());
                    assertEquals(alice, ctx.player());
                    ctx.close();
                })))
            .open(alice);

        assertEquals("daily_reward", DialogUI.activeMenuId(alice));
        DialogEngine.DialogSession snap = DialogUI.session(alice);
        assertNotNull(snap);
        assertEquals("daily_reward", snap.menuId());
        assertEquals("gilded_aether", snap.themeId());
        assertEquals(DialogViewport.COMPACT, snap.viewport());
        assertEquals(0, snap.historyDepth());
        assertEquals(5, snap.state().get("streak"));
        assertTrue(snap.openedAtMs() > 0L);

        PixelCanvas canvas = lastCanvas.get();
        assertNotNull(canvas);
        assertTrue(canvas.textDraws().stream().anyMatch(td -> td.text().contains("Streak: 5 days")));
        assertTrue(canvas.textDraws().stream().anyMatch(td -> td.text().contains("Claim")));

        String claimAction = canvas.hitRegions().stream()
            .map(PixelCanvas.HitRegion::actionId)
            .filter(a -> a != null && a.startsWith("callback:__dsl_daily_reward_"))
            .findFirst().orElse(null);
        assertNotNull(claimAction, "Inline click lambda must emit callback:__dsl_* action");

        engine.handleClickAction(alice, claimAction);
        assertTrue(claimed.get(), "Inline lambda must execute on click");
        assertNull(DialogUI.activeMenuId(alice), "ctx.close() must close the active menu");
    }

    @Test
    void elementOverridesRunActionBulkOpsAndAsyncMarshalling(@TempDir Path tmpDir) throws Exception {
        Files.createDirectories(tmpDir.resolve("menus"));
        Files.writeString(tmpDir.resolve("menus").resolve("hud.yml"), """
            id: hud
            width: 300
            height: 140
            bedrock: auto
            state-defaults:
              count: 1
            elements:
              - type: text
                id: status_txt
                x: 12
                y: 12
                text: "Initial Status"
                color: "#AAAAAA"
              - type: button
                id: action_btn
                x: 12
                y: 40
                width: 120
                height: 20
                label: "Original Label"
                action: "step_state:count:1"
            """, StandardCharsets.UTF_8);

        AtomicReference<PixelCanvas> lastCanvas = new AtomicReference<>();
        DialogEngine engine = createEngine(tmpDir, lastCanvas);
        DialogUI.bind(engine);

        // Verify MenuValidator accepts id: and bedrock: with zero issues
        MenuValidator.Report report = engine.validateMenu("hud");
        assertNotNull(report);
        assertTrue(report.issues().isEmpty(), () -> "Unexpected validator issues: " + report.issues());

        Player alice = fakePlayer("Alice", UUID.randomUUID());
        Player bob = fakePlayer("Bob", UUID.randomUUID());

        // Bulk open
        DialogUI.open(List.of(alice, bob), "hud");
        assertEquals("hud", engine.activeMenuId(alice));
        assertEquals("hud", engine.activeMenuId(bob));

        // Imperative element text + color overrides
        assertTrue(DialogUI.setElementText(alice, "status_txt", "Updated Live!"));
        assertTrue(DialogUI.setElementColor(alice, "status_txt", "#00FF88"));
        assertTrue(DialogUI.setElementText(alice, "action_btn", "Ready Now"));

        PixelCanvas c1 = lastCanvas.get();
        assertTrue(c1.textDraws().stream().anyMatch(td -> td.text().equals("Updated Live!") && td.colorRgb() == 0x00FF88));
        assertTrue(c1.textDraws().stream().anyMatch(td -> td.text().equals("Ready Now")));

        // Imperative visibility override hides element completely
        assertTrue(DialogUI.setElementVisible(alice, "action_btn", false));
        PixelCanvas c2 = lastCanvas.get();
        assertFalse(c2.textDraws().stream().anyMatch(td -> td.text().equals("Ready Now")));

        // Clear overrides restores originals
        assertTrue(DialogUI.clearElementOverride(alice, "status_txt"));
        assertTrue(DialogUI.clearElementOverride(alice, "action_btn"));
        PixelCanvas c3 = lastCanvas.get();
        assertTrue(c3.textDraws().stream().anyMatch(td -> td.text().equals("Initial Status")));
        assertTrue(c3.textDraws().stream().anyMatch(td -> td.text().equals("Original Label")));

        // Programmatic runAction executes action chain and refreshes
        assertTrue(DialogUI.runAction(alice, "step_state:count:4;set_state:tier=gold"));
        assertEquals(5, engine.session(alice).state().get("count"));
        assertEquals("gold", engine.session(alice).state().get("tier"));

        // closeIfOpen only closes matching menu
        assertFalse(DialogUI.closeIfOpen(alice, "other_menu"));
        assertEquals("hud", engine.activeMenuId(alice));
        assertTrue(DialogUI.closeIfOpen(alice, "hud"));
        assertNull(engine.activeMenuId(alice));
        assertEquals("hud", engine.activeMenuId(bob));

        // Async marshalling test seam
        List<Runnable> queued = new ArrayList<>();
        AtomicBoolean offMain = new AtomicBoolean(true);
        engine.setAsyncDispatchTestHook(offMain::get, queued::add);

        engine.open(alice, "hud");
        engine.setSessionState(bob, "tier", "async_queued");
        engine.runAction(bob, "step_state:count:10");
        engine.close(bob);
        assertEquals(4, queued.size(), "All 4 mutators called off-main-thread must marshal to dispatcher");
        assertNull(engine.activeMenuId(alice), "Queued open should not mutate before main-thread drain");

        offMain.set(false);
        for (Runnable r : queued) r.run();
        assertEquals("hud", engine.activeMenuId(alice));
        assertNull(engine.activeMenuId(bob));
    }

    @Test
    void bedrockFormBridgeTranslatesSimpleCustomModalAndRoutesClicks(@TempDir Path tmpDir) throws Exception {
        Files.createDirectories(tmpDir.resolve("menus"));
        Files.writeString(tmpDir.resolve("menus").resolve("shop.yml"), """
            id: shop
            title: "Server Shop"
            width: 300
            height: 160
            bedrock: auto
            state-defaults:
              bought: 0
            elements:
              - type: text
                x: 12
                y: 12
                text: "Welcome to the shop"
              - type: button
                x: 12
                y: 40
                width: 120
                height: 20
                label: "Buy Sword"
                action: "step_state:bought:1"
            """, StandardCharsets.UTF_8);
        Files.writeString(tmpDir.resolve("menus").resolve("feedback.yml"), """
            id: feedback
            title: "Feedback Form"
            width: 280
            height: 120
            inputs:
              - type: text
                key: note
                label: "Your Message"
                initial: "Great server!"
              - type: boolean
                key: anonymous
                label: "Post Anonymously"
                initial: true
              - type: range
                key: rating
                label: "Rating"
                start: 1
                end: 5
                step: 1
                initial: 5
            submit:
              - label: "Send"
                action: "set_state:last_note={input.note}"
            elements:
              - type: text
                x: 10
                y: 10
                text: "Tell us what you think"
            """, StandardCharsets.UTF_8);
        Files.writeString(tmpDir.resolve("menus").resolve("cmd_fallback.yml"), """
            id: cmd_fallback
            width: 200
            height: 100
            bedrock: "command:warp hub"
            elements:
              - type: text
                x: 10
                y: 10
                text: "Java Menu"
            """, StandardCharsets.UTF_8);
        Files.writeString(tmpDir.resolve("menus").resolve("confirm_menu.yml"), """
            id: confirm_menu
            dialog-type: confirmation
            title: "Delete Island?"
            yes:
              label: "Yes, Delete"
              action: "set_state:deleted=true"
            no:
              label: "Cancel"
              action: "close"
            elements:
              - type: text
                x: 10
                y: 10
                text: "This cannot be undone"
            """, StandardCharsets.UTF_8);

        AtomicInteger javaDialogsShown = new AtomicInteger();
        AtomicReference<PixelCanvas> lastCanvas = new AtomicReference<>();
        DialogEngine engine = createEngine(tmpDir, lastCanvas, javaDialogsShown);

        List<String> performedCommands = new ArrayList<>();
        UUID bedrockUuid = UUID.randomUUID();
        Player bedrockPlayer = fakePlayer("BE_Alex", bedrockUuid, performedCommands);

        List<BedrockFormBridge.TranslatedForm> sentForms = new ArrayList<>();
        AtomicReference<BiConsumer<String, Map<String, Object>>> lastResponseHandler = new AtomicReference<>();
        BedrockFormBridge.setTestBridge(new BedrockFormBridge.TestBridge() {
            @Override public boolean isBedrockPlayer(Player p) { return p != null && bedrockUuid.equals(p.getUniqueId()); }
            @Override public boolean sendForm(Player p, BedrockFormBridge.TranslatedForm form,
                                              BiConsumer<String, Map<String, Object>> onResponse, Runnable onClosed) {
                sentForms.add(form);
                lastResponseHandler.set(onResponse);
                return true;
            }
        });

        // 1. SimpleForm translation + button click routing + re-render
        engine.open(bedrockPlayer, "shop");
        assertEquals(0, javaDialogsShown.get(), "Bedrock player should receive Cumulus form, not Java Dialog");
        assertEquals(1, sentForms.size());
        BedrockFormBridge.TranslatedForm shopForm = sentForms.get(0);
        assertEquals(BedrockFormBridge.FormKind.SIMPLE, shopForm.kind());
        assertEquals("Server Shop", shopForm.title());
        assertTrue(shopForm.content().contains("Welcome to the shop"));
        assertTrue(shopForm.buttons().stream().anyMatch(b -> b.label().equals("Buy Sword") && b.action().equals("step_state:bought:1")));

        // Simulate Bedrock player tapping "Buy Sword"
        lastResponseHandler.get().accept("step_state:bought:1", Map.of());
        assertEquals(1, engine.session(bedrockPlayer).state().get("bought"));
        assertEquals(2, sentForms.size(), "State update RERENDER should push updated Bedrock form");

        // 2. CustomForm translation for native inputs
        engine.open(bedrockPlayer, "feedback");
        BedrockFormBridge.TranslatedForm fbForm = sentForms.get(sentForms.size() - 1);
        assertEquals(BedrockFormBridge.FormKind.CUSTOM, fbForm.kind());
        assertEquals(3, fbForm.inputs().size());
        assertEquals("note", fbForm.inputs().get(0).key());
        assertEquals("input", fbForm.inputs().get(0).kind());
        assertEquals("toggle", fbForm.inputs().get(1).kind());
        assertEquals("slider", fbForm.inputs().get(2).kind());
        lastResponseHandler.get().accept(fbForm.submitAction(), Map.of("note", "Love DialogUI!"));
        assertEquals("Love DialogUI!", engine.session(bedrockPlayer).state().get("last_note"));

        // 3. ModalForm translation for confirmation dialogs
        engine.open(bedrockPlayer, "confirm_menu");
        BedrockFormBridge.TranslatedForm modalForm = sentForms.get(sentForms.size() - 1);
        assertEquals(BedrockFormBridge.FormKind.MODAL, modalForm.kind());
        assertEquals("Yes, Delete", modalForm.buttons().get(0).label());
        assertEquals("Cancel", modalForm.buttons().get(1).label());

        // 4. bedrock: command:<cmd> override
        engine.open(bedrockPlayer, "cmd_fallback");
        assertEquals(List.of("warp hub"), performedCommands);
    }

    // ---- Test Helpers ----

    private static DialogEngine createEngine(Path dataDir, AtomicReference<PixelCanvas> lastCanvas) {
        return createEngine(dataDir, lastCanvas, new AtomicInteger());
    }

    private static DialogEngine createEngine(Path dataDir, AtomicReference<PixelCanvas> lastCanvas, AtomicInteger shownCounter) {
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("pack.hosting", "none");
        cfg.set("clicks.min-interval-ms", 0);
        Plugin plugin = (Plugin) Proxy.newProxyInstance(Plugin.class.getClassLoader(), new Class<?>[]{Plugin.class}, (p, m, a) -> switch (m.getName()) {
            case "getDataFolder" -> dataDir.toFile();
            case "getConfig" -> cfg;
            case "getLogger" -> java.util.logging.Logger.getLogger("DialogUITest");
            case "getName" -> "DialogUI";
            case "isEnabled" -> true;
            default -> null;
        });
        DialogPlatform platform = new DialogPlatform() {
            @Override public Dialog compileCanvas(PixelCanvas canvas, boolean hideFooter) {
                return compileCanvas(canvas, hideFooter, List.of());
            }
            @Override public Dialog compileCanvas(PixelCanvas canvas, boolean hideFooter, List<Dialog> resolvedChildDialogs) {
                lastCanvas.set(canvas);
                return null;
            }
            @Override public void showDialog(Player player, Dialog dialog) { shownCounter.incrementAndGet(); }
            @Override public void closeDialog(Player player) {}
            @Override public void setResourcePack(Player player, UUID packId, String url, byte[] sha1, Component prompt, boolean required) {}
            @Override public String extractClickAction(PlayerCustomClickEvent event) { return null; }
        };
        DialogEngine engine = new DialogEngine(plugin, platform);
        engine.initAndAttachHost();
        engine.finalizeStartup();
        return engine;
    }

    private static Player fakePlayer(String name, UUID uuid) {
        return fakePlayer(name, uuid, new ArrayList<>());
    }

    private static Player fakePlayer(String name, UUID uuid, List<String> commandsOut) {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class}, (p, m, a) -> switch (m.getName()) {
            case "getUniqueId" -> uuid;
            case "getName" -> name;
            case "isOnline" -> true;
            case "hasPermission" -> true;
            case "performCommand" -> { commandsOut.add(String.valueOf(a[0])); yield true; }
            case "equals" -> p == a[0];
            case "hashCode" -> uuid.hashCode();
            case "toString" -> "Player{" + name + "}";
            default -> {
                Class<?> rt = m.getReturnType();
                if (rt == boolean.class) yield false;
                if (rt == int.class) yield 0;
                if (rt == long.class) yield 0L;
                if (rt == double.class) yield 0.0;
                if (rt == float.class) yield 0f;
                yield null;
            }
        });
    }
}
