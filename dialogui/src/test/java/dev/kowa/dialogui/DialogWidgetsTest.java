package dev.kowa.dialogui;

import com.google.gson.JsonParser;
import dev.kowa.dialogui.api.ActionHandler;
import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.menu.YamlMenu;
import dev.kowa.dialogui.menu.widget.DropdownWidget;
import dev.kowa.dialogui.menu.widget.ModalWidget;
import dev.kowa.dialogui.menu.widget.WidgetSupport;
import dev.kowa.dialogui.pack.DialogFonts;
import dev.kowa.dialogui.pack.ResourcePackBuilder;
import dev.kowa.dialogui.pack.SpriteAtlas;
import dev.kowa.dialogui.platform.DialogPlatform;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.logging.Logger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.*;

/** Comprehensive unit/integration tests for all 12 declarative DialogUI widgets. */
class DialogWidgetsTest {

    // ---------- Dropdown ----------

    @Test
    void dropdownClosedOpenOcclusionHitboxesAndAutoUpwardPlacement() {
        YamlMenu menu = YamlMenu.load(new StringReader("""
            id: dd_render
            width: 240
            height: 120
            elements:
              - type: dropdown
                key: fruit
                label: Choose
                x: 20
                y: 20
                width: 140
                height: 28
                options:
                  - { id: apple, label: Apple }
                  - { id: banana, label: Banana, icon: ico_dot }
                  - { id: pear, label: Pear, color: "#FFAA00" }
                on-change: "set_state:onchanged=fired"
              - { type: text, text: "UNDERNEATH", x: 40, y: 70 }
              - { type: text, text: "BASE-FOOTER", x: 20, y: 110 }
              - { type: hitbox, x: 200, y: 10, width: 20, height: 16, action: "base_click" }
            """), "dd_render");
        ResourcePackBuilder.BuiltPack built = ResourcePackBuilder.build(
            ResourcePackBuilder.Options.defaults(), null, List.of(menu::contributeToAtlas), Map.of());
        assertCanvasInvariants(menu.render(built.atlas(), Map.of()));

        String triggerAction = "set_state:__dd_fruit=true";
        PixelCanvas closed = menu.render(built.atlas(), Map.of());
        assertCanvasInvariants(closed);
        assertEquals(triggerAction, closed.hitTest(20, 28), "Dropdown closed trigger top-left");
        assertEquals(triggerAction, closed.hitTest(159, 47), "Dropdown closed trigger bottom-right");
        assertEquals("base_click", closed.hitTest(205, 15), "Base hitbox visible while dropdown is closed");
        assertTrue(texts(closed).contains("UNDERNEATH"), "Base text underneath panel is visible while closed");
        assertTrue(texts(closed).contains("BASE-FOOTER"));

        Map<String, Object> openState = new LinkedHashMap<>();
        openState.put("fruit", "apple");
        openState.put("__dd_fruit", true);
        PixelCanvas open = menu.render(built.atlas(), openState);
        assertCanvasInvariants(open);
        assertFalse(texts(open).contains("UNDERNEATH"), "Open dropdown panel must occlude base text underneath it");
        assertTrue(texts(open).contains("BASE-FOOTER"), "Base text outside panel remains visible");
        List<String> openTexts = texts(open);
        assertTrue(openTexts.indexOf("BASE-FOOTER") < openTexts.lastIndexOf("Apple"),
            "Floating dropdown overlay must render after all base elements: " + openTexts);

        String row0 = "set_state:fruit=apple;set_state:__dd_fruit=false;set_state:onchanged=fired";
        String row1 = "set_state:fruit=banana;set_state:__dd_fruit=false;set_state:onchanged=fired";
        String row2 = "set_state:fruit=pear;set_state:__dd_fruit=false;set_state:onchanged=fired";
        String backdrop = "set_state:__dd_fruit=false";
        // Panel top is 50, rows are 53/69/85 with 16px height and x=22..158.
        assertEquals(row0, open.hitTest(22, 53), "Option 0 top-left");
        assertEquals(row0, open.hitTest(157, 68), "Option 0 bottom-right");
        assertEquals(row1, open.hitTest(30, 69), "Option 1 top");
        assertEquals(row2, open.hitTest(30, 85), "Option 2 top");
        assertEquals(row2, open.hitTest(30, 100), "Option 2 bottom");
        assertNull(open.hitTest(159, 61), "Option hitbox must not bleed past row right edge");
        // Backdrop hitboxes surround the panel and completely replace underlying hitboxes.
        assertEquals(backdrop, open.hitTest(205, 15), "Top backdrop must override cleared base hitbox");
        assertEquals(backdrop, open.hitTest(100, 110), "Bottom backdrop");
        assertEquals(backdrop, open.hitTest(5, 60), "Left backdrop");
        assertEquals(backdrop, open.hitTest(200, 60), "Right backdrop");

        // Auto-upward placement near the bottom of the canvas.
        YamlMenu upward = YamlMenu.load(new StringReader("""
            id: dd_up
            width: 240
            height: 120
            elements:
              - type: dropdown
                key: pick
                x: 20
                y: 84
                width: 140
                height: 20
                options: [one, two, three]
            """), "dd_up");
        ResourcePackBuilder.BuiltPack upBuilt = ResourcePackBuilder.build(
            ResourcePackBuilder.Options.defaults(), null, List.of(upward::contributeToAtlas), Map.of());
        PixelCanvas upOpen = upward.render(upBuilt.atlas(), Map.of("__dd_pick", true));
        assertCanvasInvariants(upOpen);
        // Canvas height 120 -> auto flips above trigger at y=84: panelY = 84 - 2 - 54 = 28.
        assertEquals("set_state:pick=one;set_state:__dd_pick=false", upOpen.hitTest(30, 32),
            "Auto-upward panel renders its first option row above the trigger (y=31..47)");
        assertEquals("set_state:pick=three;set_state:__dd_pick=false", upOpen.hitTest(30, 70),
            "Auto-upward third option row at y=63..79");
        assertEquals("set_state:__dd_pick=false", upOpen.hitTest(30, 10),
            "Above the upward panel is backdrop");
    }

    @Test
    void dropdownInteractiveFlowThroughEngine(@TempDir Path tmpDir) throws Exception {
        Fixture fx = new Fixture(tmpDir);
        fx.writeMenu("dd_flow.yml", """
            id: dd_flow
            width: 240
            height: 120
            elements:
              - type: dropdown
                key: fruit
                label: Choose
                x: 20
                y: 20
                width: 140
                height: 28
                options:
                  - { id: apple, label: Apple }
                  - { id: banana, label: Banana }
                on-change: "set_state:onchanged=fired"
            """);
        fx.loadMenus();
        fx.engine.markPackLoaded(fx.pid, true);

        fx.engine.open(fx.player, "dd_flow", Map.of());
        PixelCanvas closed = fx.platform.lastCanvas;
        assertNotNull(closed);
        assertCanvasInvariants(closed);
        String trigger = closed.hitTest(25, 35);
        assertEquals("set_state:__dd_fruit=true", trigger);

        fx.engine.handleClickAction(fx.player, trigger);
        PixelCanvas open = fx.platform.lastCanvas;
        assertCanvasInvariants(open);
        assertEquals("true", fx.engine.sessionState(fx.player).get("__dd_fruit"),
            "Clicking trigger must set __dd_fruit=true");
        String option = open.hitTest(30, 61);
        assertEquals("set_state:fruit=apple;set_state:__dd_fruit=false;set_state:onchanged=fired", option);

        fx.engine.handleClickAction(fx.player, option);
        Map<String, Object> state = fx.engine.sessionState(fx.player);
        assertEquals("apple", state.get("fruit"), "Selecting option must set key");
        assertEquals("false", state.get("__dd_fruit"), "Selecting option must close dropdown");
        assertEquals("fired", state.get("onchanged"), "Selecting option must execute on-change");
        PixelCanvas closedAgain = fx.platform.lastCanvas;
        assertCanvasInvariants(closedAgain);
        assertTrue(texts(closedAgain).contains("Apple"), "Closed trigger must show selected option label");
        assertEquals(trigger, closedAgain.hitTest(25, 35), "Closed trigger hitbox restored");

        // Open again, then click outside backdrop: closes without changing selected key.
        fx.engine.handleClickAction(fx.player, trigger);
        PixelCanvas openAgain = fx.platform.lastCanvas;
        assertCanvasInvariants(openAgain);
        String backdrop = openAgain.hitTest(5, 60);
        assertEquals("set_state:__dd_fruit=false", backdrop);
        fx.engine.handleClickAction(fx.player, backdrop);
        Map<String, Object> afterBackdrop = fx.engine.sessionState(fx.player);
        assertEquals("apple", afterBackdrop.get("fruit"), "Backdrop click must not change selected key");
        assertEquals("false", afterBackdrop.get("__dd_fruit"), "Backdrop click must close dropdown");
        PixelCanvas closedFinal = fx.platform.lastCanvas;
        assertCanvasInvariants(closedFinal);
        assertEquals(trigger, closedFinal.hitTest(25, 35));
    }

    // ---------- Toggle, checkbox, radio ----------

    @Test
    void toggleCheckboxAndRadioModesUpdateStateAndSignature(@TempDir Path tmpDir) throws Exception {
        Fixture fx = new Fixture(tmpDir);

        // Dedicated menus keep hitboxes non-overlapping while exercising each control.
        fx.writeMenu("toggle_flow.yml", """
            id: toggle_flow
            width: 220
            height: 50
            elements:
              - type: toggle
                key: flag
                label: Enable
                x: 10
                y: 10
                width: 160
                height: 18
                on-change: "set_state:tg=1"
            """);
        fx.writeMenu("checkbox_flow.yml", """
            id: checkbox_flow
            width: 220
            height: 50
            elements:
              - type: checkbox
                key: agree
                label: Accept
                x: 10
                y: 10
                width: 160
                height: 16
                on-change: "set_state:cb=1"
            """);
        fx.writeMenu("radio_flow.yml", """
            id: radio_flow
            width: 240
            height: 140
            elements:
              - type: radio
                key: pick
                x: 10
                y: 10
                width: 200
                columns: 2
                gap: 4
                item-height: 16
                options:
                  - { id: a, label: A }
                  - { id: b, label: B }
                  - { id: c, label: C }
              - type: radio
                key: solo
                value: soloA
                label: Solo A
                x: 10
                y: 60
                width: 120
                height: 16
            """);
        fx.loadMenus();
        fx.engine.markPackLoaded(fx.pid, true);

        // Toggle
        fx.engine.open(fx.player, "toggle_flow", Map.of("flag", false));
        PixelCanvas tOff = fx.platform.lastCanvas;
        assertCanvasInvariants(tOff);
        String toggleAction = tOff.hitTest(15, 12);
        assertEquals("toggle_state:flag;set_state:tg=1", toggleAction);
        String tOffSig = tOff.fastSignature();
        fx.engine.handleClickAction(fx.player, toggleAction);
        assertEquals(Boolean.TRUE, fx.engine.sessionState(fx.player).get("flag"));
        assertEquals("1", fx.engine.sessionState(fx.player).get("tg"));
        PixelCanvas tOn = fx.platform.lastCanvas;
        assertCanvasInvariants(tOn);
        assertNotEquals(tOffSig, tOn.fastSignature(), "Toggle ON/OFF visuals must change canvas signature");
        fx.engine.handleClickAction(fx.player, toggleAction);
        assertEquals(Boolean.FALSE, fx.engine.sessionState(fx.player).get("flag"));
        assertEquals(tOffSig, fx.platform.lastCanvas.fastSignature(), "Toggling back must restore OFF visual");

        // Checkbox
        fx.engine.open(fx.player, "checkbox_flow", Map.of("agree", false));
        PixelCanvas cOff = fx.platform.lastCanvas;
        assertCanvasInvariants(cOff);
        String cbAction = cOff.hitTest(15, 12);
        assertEquals("toggle_state:agree;set_state:cb=1", cbAction);
        String cOffSig = cOff.fastSignature();
        fx.engine.handleClickAction(fx.player, cbAction);
        assertEquals(Boolean.TRUE, fx.engine.sessionState(fx.player).get("agree"));
        assertEquals("1", fx.engine.sessionState(fx.player).get("cb"));
        PixelCanvas cOn = fx.platform.lastCanvas;
        assertCanvasInvariants(cOn);
        assertNotEquals(cOffSig, cOn.fastSignature(), "Checkbox checked state must update visual canvas");
        fx.engine.handleClickAction(fx.player, cbAction);
        assertEquals(Boolean.FALSE, fx.engine.sessionState(fx.player).get("agree"));
        assertEquals(cOffSig, fx.platform.lastCanvas.fastSignature());

        // Radio group (2 columns) + single-radio mode
        fx.engine.open(fx.player, "radio_flow", Map.of());
        PixelCanvas radio = fx.platform.lastCanvas;
        assertCanvasInvariants(radio);
        assertEquals("set_state:pick=a", radio.hitTest(10, 10), "Radio option a top-left");
        assertEquals("set_state:pick=a", radio.hitTest(107, 25), "Radio option a bottom-right");
        assertEquals("set_state:pick=b", radio.hitTest(112, 10), "Radio option b col 1");
        assertEquals("set_state:pick=b", radio.hitTest(209, 25), "Radio option b col 1 right edge");
        assertEquals("set_state:pick=c", radio.hitTest(10, 30), "Radio option c row 2");
        assertEquals("set_state:pick=c", radio.hitTest(107, 45), "Radio option c row 2 bottom");
        assertEquals("set_state:solo=soloA", radio.hitTest(10, 60), "Single radio top-left");
        assertEquals("set_state:solo=soloA", radio.hitTest(129, 75), "Single radio bottom-right");
        String noSelSig = radio.fastSignature();
        fx.engine.handleClickAction(fx.player, "set_state:pick=a");
        assertEquals("a", fx.engine.sessionState(fx.player).get("pick"));
        String aSig = fx.platform.lastCanvas.fastSignature();
        assertNotEquals(noSelSig, aSig, "Selecting radio option must update visual canvas");
        fx.engine.handleClickAction(fx.player, "set_state:pick=b");
        assertEquals("b", fx.engine.sessionState(fx.player).get("pick"));
        String bSig = fx.platform.lastCanvas.fastSignature();
        assertNotEquals(aSig, bSig, "Switching radio selection must update visual canvas");
        fx.engine.handleClickAction(fx.player, "set_state:pick=c");
        assertEquals("c", fx.engine.sessionState(fx.player).get("pick"));
        fx.engine.handleClickAction(fx.player, "set_state:solo=soloA");
        assertEquals("soloA", fx.engine.sessionState(fx.player).get("solo"));
    }

    // ---------- Stepper ----------

    @Test
    void stepperIntegerDecimalClampingDisabledBoundsAndMalformedState(@TempDir Path tmpDir) throws Exception {
        Fixture fx = new Fixture(tmpDir);
        fx.writeMenu("stepper_flow.yml", """
            id: stepper_flow
            width: 200
            height: 80
            elements:
              - type: stepper
                key: lvl
                x: 10
                y: 10
                width: 160
                height: 20
                min: 1
                max: 3
                step: 1
              - type: stepper
                key: dec
                x: 10
                y: 40
                width: 160
                height: 20
                min: 0.5
                max: 1.5
                step: 0.25
            """);
        fx.loadMenus();
        fx.engine.markPackLoaded(fx.pid, true);

        fx.engine.open(fx.player, "stepper_flow", Map.of("lvl", 1, "dec", 0.5));
        PixelCanvas minCanvas = fx.platform.lastCanvas;
        assertCanvasInvariants(minCanvas);
        String sigMin = minCanvas.fastSignature();
        assertEquals("noop", minCanvas.hitTest(11, 11), "Integer stepper at min disables decrement");
        assertEquals("step_state:lvl:1:1:3", minCanvas.hitTest(151, 11), "Integer stepper increment action");
        assertEquals("noop", minCanvas.hitTest(11, 41), "Decimal stepper at min disables decrement");
        assertEquals("step_state:dec:0.25:0.5:1.5", minCanvas.hitTest(151, 41), "Decimal stepper increment action");
        assertTrue(texts(minCanvas).contains("1") && texts(minCanvas).contains("0.5"));

        fx.engine.setSessionState(fx.player, "lvl", 2);
        PixelCanvas midCanvas = fx.platform.lastCanvas;
        assertCanvasInvariants(midCanvas);
        assertEquals("step_state:lvl:-1:1:3", midCanvas.hitTest(11, 11));
        assertEquals("step_state:lvl:1:1:3", midCanvas.hitTest(151, 11));
        assertNotEquals(sigMin, midCanvas.fastSignature(), "Stepper enabled/disabled visuals must differ at bounds");

        fx.engine.setSessionState(fx.player, "lvl", 3);
        fx.engine.setSessionState(fx.player, "dec", 1.5);
        PixelCanvas maxCanvas = fx.platform.lastCanvas;
        assertCanvasInvariants(maxCanvas);
        assertEquals("step_state:lvl:-1:1:3", maxCanvas.hitTest(11, 11));
        assertEquals("noop", maxCanvas.hitTest(151, 11), "Integer stepper at max disables increment");
        assertEquals("step_state:dec:-0.25:0.5:1.5", maxCanvas.hitTest(11, 41));
        assertEquals("noop", maxCanvas.hitTest(151, 41), "Decimal stepper at max disables increment");
        assertTrue(texts(maxCanvas).contains("3") && texts(maxCanvas).contains("1.5"));

        fx.engine.setSessionState(fx.player, "dec", 0.75);
        PixelCanvas decimalMid = fx.platform.lastCanvas;
        assertCanvasInvariants(decimalMid);
        assertEquals("step_state:dec:-0.25:0.5:1.5", decimalMid.hitTest(11, 41));
        assertEquals("step_state:dec:0.25:0.5:1.5", decimalMid.hitTest(151, 41));

        // Malformed state values must never throw NumberFormatException and clamp to min.
        fx.engine.setSessionState(fx.player, "dec", 0.5);
        for (String malformed : List.of("abc", "not-a-number", "NaN", "Infinity", "-Infinity", "  ")) {
            fx.engine.setSessionState(fx.player, "lvl", malformed);
            PixelCanvas badCanvas = fx.platform.lastCanvas;
            assertNotNull(badCanvas);
            assertCanvasInvariants(badCanvas);
            assertEquals(sigMin, badCanvas.fastSignature(),
                "Malformed stepper state '" + malformed + "' must safely fall back to min visual");
            assertEquals("noop", badCanvas.hitTest(11, 11));
            assertEquals("step_state:lvl:1:1:3", badCanvas.hitTest(151, 11));
        }

        // Interactive clamping through DialogEngine.
        fx.engine.setSessionState(fx.player, "lvl", 1);
        String inc = fx.platform.lastCanvas.hitTest(151, 11);
        fx.engine.handleClickAction(fx.player, inc);
        assertEquals(2, ((Number) fx.engine.sessionState(fx.player).get("lvl")).intValue());
        fx.engine.handleClickAction(fx.player, inc);
        assertEquals(3, ((Number) fx.engine.sessionState(fx.player).get("lvl")).intValue());
        assertEquals("noop", fx.platform.lastCanvas.hitTest(151, 11), "At max the rendered increment hitbox is noop");
        fx.engine.handleClickAction(fx.player, "noop");
        assertEquals(3, ((Number) fx.engine.sessionState(fx.player).get("lvl")).intValue());
        String decAction = fx.platform.lastCanvas.hitTest(11, 11);
        assertEquals("step_state:lvl:-1:1:3", decAction);
        fx.engine.handleClickAction(fx.player, decAction);
        assertEquals(2, ((Number) fx.engine.sessionState(fx.player).get("lvl")).intValue());
        // Out-of-range state clamps both visually and when stepping.
        fx.engine.setSessionState(fx.player, "lvl", 99);
        assertEquals("step_state:lvl:-1:1:3", fx.platform.lastCanvas.hitTest(11, 11));
        fx.engine.handleClickAction(fx.player, "step_state:lvl:-1:1:3");
        assertEquals(3, ((Number) fx.engine.sessionState(fx.player).get("lvl")).intValue());
        fx.engine.setSessionState(fx.player, "lvl", -5);
        assertEquals("step_state:lvl:1:1:3", fx.platform.lastCanvas.hitTest(151, 11));
        fx.engine.handleClickAction(fx.player, "step_state:lvl:1:1:3");
        assertEquals(1, ((Number) fx.engine.sessionState(fx.player).get("lvl")).intValue());
    }

    // ---------- Segmented, tabs, accordion ----------

    @Test
    void segmentedEqualWidthPillsAndInteractiveSelection(@TempDir Path tmpDir) throws Exception {
        Fixture fx = new Fixture(tmpDir);
        fx.writeMenu("segmented_flow.yml", """
            id: segmented_flow
            width: 240
            height: 50
            elements:
              - type: segmented
                key: mode
                x: 10
                y: 10
                width: 180
                height: 20
                gap: 3
                options:
                  - { id: low, label: Low }
                  - { id: mid, label: Mid }
                  - { id: high, label: High }
            """);
        fx.loadMenus();
        fx.engine.markPackLoaded(fx.pid, true);

        fx.engine.open(fx.player, "segmented_flow", Map.of());
        PixelCanvas canvas = fx.platform.lastCanvas;
        assertCanvasInvariants(canvas);
        // Equal widths: (180 - 2*3) / 3 = 58 each, gap 3.
        assertEquals("set_state:mode=low", canvas.hitTest(10, 10));
        assertEquals("set_state:mode=low", canvas.hitTest(67, 29));
        assertNull(canvas.hitTest(68, 15), "Gap between pill 0 and 1");
        assertEquals("set_state:mode=mid", canvas.hitTest(71, 10));
        assertEquals("set_state:mode=mid", canvas.hitTest(128, 29));
        assertNull(canvas.hitTest(129, 15), "Gap between pill 1 and 2");
        assertEquals("set_state:mode=high", canvas.hitTest(132, 10));
        assertEquals("set_state:mode=high", canvas.hitTest(189, 29));
        assertNull(canvas.hitTest(190, 15), "No hitbox beyond total width");

        String noSel = canvas.fastSignature();
        fx.engine.handleClickAction(fx.player, canvas.hitTest(15, 15));
        assertEquals("low", fx.engine.sessionState(fx.player).get("mode"));
        String lowSig = fx.platform.lastCanvas.fastSignature();
        assertNotEquals(noSel, lowSig);
        assertEquals("set_state:mode=mid", fx.platform.lastCanvas.hitTest(75, 15));
        fx.engine.handleClickAction(fx.player, "set_state:mode=mid");
        assertEquals("mid", fx.engine.sessionState(fx.player).get("mode"));
        String midSig = fx.platform.lastCanvas.fastSignature();
        assertNotEquals(lowSig, midSig);
        assertTrue(fx.platform.lastCanvas.textDraws().stream()
            .anyMatch(td -> td.text().equals("Mid") && td.bold()), "Active pill label must render bold");
        assertTrue(fx.platform.lastCanvas.textDraws().stream()
            .anyMatch(td -> td.text().equals("Low") && !td.bold()), "Inactive pill label must not be bold");
        fx.engine.handleClickAction(fx.player, "set_state:mode=high");
        assertEquals("high", fx.engine.sessionState(fx.player).get("mode"));
        assertNotEquals(midSig, fx.platform.lastCanvas.fastSignature());
    }

    @Test
    void tabsEqualWidthSwitchStateAndConditionalContent(@TempDir Path tmpDir) throws Exception {
        Fixture fx = new Fixture(tmpDir);
        fx.writeMenu("tabs_flow.yml", """
            id: tabs_flow
            width: 240
            height: 100
            elements:
              - type: tabs
                key: tab
                x: 10
                y: 10
                width: 200
                height: 20
                gap: 4
                tabs:
                  - { id: one, label: One }
                  - { id: two, label: Two }
                  - { id: three, label: Three }
              - { type: text, text: "TAB-ONE-CONTENT", x: 10, y: 50, when: "tab == 'one'" }
              - { type: text, text: "TAB-TWO-CONTENT", x: 10, y: 50, when: "tab == 'two'" }
              - { type: text, text: "TAB-THREE-CONTENT", x: 10, y: 50, when: "tab == 'three'" }
            """);
        fx.loadMenus();
        fx.engine.markPackLoaded(fx.pid, true);

        fx.engine.open(fx.player, "tabs_flow", Map.of("tab", "one"));
        PixelCanvas canvas = fx.platform.lastCanvas;
        assertCanvasInvariants(canvas);
        // Equal widths: (200 - 2*4) / 3 = 64 each, gap 4.
        assertEquals("set_state:tab=one", canvas.hitTest(10, 10));
        assertEquals("set_state:tab=one", canvas.hitTest(73, 29));
        assertNull(canvas.hitTest(74, 15), "Gap between tab 0 and 1");
        assertEquals("set_state:tab=two", canvas.hitTest(78, 10));
        assertEquals("set_state:tab=two", canvas.hitTest(141, 29));
        assertNull(canvas.hitTest(142, 15), "Gap between tab 1 and 2");
        assertEquals("set_state:tab=three", canvas.hitTest(146, 10));
        assertEquals("set_state:tab=three", canvas.hitTest(209, 29));
        assertNull(canvas.hitTest(210, 15));
        assertTrue(texts(canvas).contains("TAB-ONE-CONTENT"));
        assertFalse(texts(canvas).contains("TAB-TWO-CONTENT"));
        String oneSig = canvas.fastSignature();

        fx.engine.handleClickAction(fx.player, canvas.hitTest(80, 15));
        assertEquals("two", fx.engine.sessionState(fx.player).get("tab"));
        PixelCanvas twoCanvas = fx.platform.lastCanvas;
        assertCanvasInvariants(twoCanvas);
        assertNotEquals(oneSig, twoCanvas.fastSignature());
        assertTrue(texts(twoCanvas).contains("TAB-TWO-CONTENT"));
        assertFalse(texts(twoCanvas).contains("TAB-ONE-CONTENT"));

        fx.engine.handleClickAction(fx.player, twoCanvas.hitTest(150, 15));
        assertEquals("three", fx.engine.sessionState(fx.player).get("tab"));
        PixelCanvas threeCanvas = fx.platform.lastCanvas;
        assertCanvasInvariants(threeCanvas);
        assertTrue(texts(threeCanvas).contains("TAB-THREE-CONTENT"));
        assertFalse(texts(threeCanvas).contains("TAB-TWO-CONTENT"));
    }

    @Test
    void accordionCollapsedExpandedSubCanvasChildrenAndClickActions(@TempDir Path tmpDir) throws Exception {
        Fixture fx = new Fixture(tmpDir);
        fx.writeMenu("accordion_flow.yml", """
            id: accordion_flow
            width: 260
            height: 140
            elements:
              - type: accordion
                key: open
                title: Details
                subtitle: click
                x: 10
                y: 10
                width: 220
                header-height: 20
                body-height: 56
                elements:
                  - { type: text, text: "INSIDE-ACCORDION", x: 10, y: 6 }
                  - { type: hitbox, x: 10, y: 24, width: 80, height: 16, action: "set_state:child_clicked=1" }
            """);
        fx.loadMenus();
        fx.engine.markPackLoaded(fx.pid, true);

        fx.engine.open(fx.player, "accordion_flow", Map.of());
        PixelCanvas collapsed = fx.platform.lastCanvas;
        assertCanvasInvariants(collapsed);
        assertEquals("toggle_state:open", collapsed.hitTest(10, 10), "Accordion header top-left");
        assertEquals("toggle_state:open", collapsed.hitTest(229, 29), "Accordion header bottom-right");
        assertNull(collapsed.hitTest(25, 55), "Collapsed accordion must hide child hitboxes");
        assertFalse(texts(collapsed).contains("INSIDE-ACCORDION"), "Collapsed accordion must hide child elements");
        String collapsedSig = collapsed.fastSignature();

        fx.engine.handleClickAction(fx.player, collapsed.hitTest(15, 15));
        assertEquals(Boolean.TRUE, fx.engine.sessionState(fx.player).get("open"));
        PixelCanvas expanded = fx.platform.lastCanvas;
        assertCanvasInvariants(expanded);
        assertNotEquals(collapsedSig, expanded.fastSignature());
        assertEquals("toggle_state:open", expanded.hitTest(15, 15), "Expanded header remains toggle hitbox");
        // Child text is translated by SubCanvas(x=10, y=10+20=30): (10,6) -> (20,36).
        assertTrue(expanded.textDraws().stream()
                .anyMatch(td -> td.text().equals("INSIDE-ACCORDION") && td.x() == 20 && td.y() == 36),
            "Child text must render through translated SubCanvas at (20,36)");
        // Child hitbox is translated to x=10+10, y=10+20+24 = (20,54), 80x16.
        assertEquals("set_state:child_clicked=1", expanded.hitTest(20, 54), "Child hitbox top-left");
        assertEquals("set_state:child_clicked=1", expanded.hitTest(99, 69), "Child hitbox bottom-right");
        assertNull(expanded.hitTest(100, 60), "Child hitbox right outside");
        fx.engine.handleClickAction(fx.player, expanded.hitTest(25, 55));
        assertEquals("1", fx.engine.sessionState(fx.player).get("child_clicked"));
    }

    // ---------- Pager ----------

    @Test
    void pagerBoundariesClampingAndInteractiveStepping(@TempDir Path tmpDir) throws Exception {
        Fixture fx = new Fixture(tmpDir);
        fx.writeMenu("pager_flow.yml", """
            id: pager_flow
            width: 240
            height: 50
            state-defaults:
              page: 1
            elements:
              - type: pager
                key: page
                x: 10
                y: 10
                width: 220
                height: 20
                total-pages: 3
            """);
        fx.loadMenus();
        fx.engine.markPackLoaded(fx.pid, true);

        fx.engine.open(fx.player, "pager_flow", Map.of());
        PixelCanvas page1 = fx.platform.lastCanvas;
        assertCanvasInvariants(page1);
        String sigPage1 = page1.fastSignature();
        // buttonWidth = min(64, max(46, 220/4)) = 55; left x=10, right x=175.
        assertEquals("noop", page1.hitTest(10, 10), "Page 1 disables PREV");
        assertEquals("noop", page1.hitTest(64, 29), "Page 1 PREV bottom-right");
        assertEquals("step_state:page:1:1:3", page1.hitTest(175, 10), "Page 1 NEXT top-left");
        assertEquals("step_state:page:1:1:3", page1.hitTest(229, 29), "Page 1 NEXT bottom-right");

        fx.engine.handleClickAction(fx.player, page1.hitTest(180, 15));
        assertEquals(2, ((Number) fx.engine.sessionState(fx.player).get("page")).intValue());
        PixelCanvas page2 = fx.platform.lastCanvas;
        assertCanvasInvariants(page2);
        assertNotEquals(sigPage1, page2.fastSignature());
        assertEquals("step_state:page:-1:1:3", page2.hitTest(15, 15));
        assertEquals("step_state:page:1:1:3", page2.hitTest(180, 15));

        fx.engine.handleClickAction(fx.player, page2.hitTest(180, 15));
        assertEquals(3, ((Number) fx.engine.sessionState(fx.player).get("page")).intValue());
        PixelCanvas page3 = fx.platform.lastCanvas;
        assertCanvasInvariants(page3);
        String sigPage3 = page3.fastSignature();
        assertEquals("step_state:page:-1:1:3", page3.hitTest(15, 15), "Last page PREV decrements");
        assertEquals("noop", page3.hitTest(180, 15), "Last page disables NEXT");
        fx.engine.handleClickAction(fx.player, "noop");
        assertEquals(3, ((Number) fx.engine.sessionState(fx.player).get("page")).intValue());

        fx.engine.handleClickAction(fx.player, page3.hitTest(15, 15));
        assertEquals(2, ((Number) fx.engine.sessionState(fx.player).get("page")).intValue());

        // Out-of-range stored pages clamp cleanly at render time.
        fx.engine.setSessionState(fx.player, "page", -5);
        assertEquals(sigPage1, fx.platform.lastCanvas.fastSignature(), "page=-5 must clamp visually to page 1");
        fx.engine.setSessionState(fx.player, "page", 99);
        assertEquals(sigPage3, fx.platform.lastCanvas.fastSignature(), "page=99 must clamp visually to page 3");
        assertEquals("step_state:page:-1:1:3", fx.platform.lastCanvas.hitTest(15, 15));
        fx.engine.handleClickAction(fx.player, "step_state:page:-1:1:3");
        assertEquals(3, ((Number) fx.engine.sessionState(fx.player).get("page")).intValue(),
            "Stepping from an oversized page clamps to the max page");
    }

    // ---------- Modal ----------

    @Test
    void modalOverlayPriorityOrderingOcclusionAndActions(@TempDir Path tmpDir) throws Exception {
        // Direct priority assertions: modal (20) renders above dropdown (10).
        Map<String, Object> ddCfg = new LinkedHashMap<>();
        ddCfg.put("key", "fruit");
        ddCfg.put("options", List.of("apple"));
        ddCfg.put("x", 20);
        ddCfg.put("y", 10);
        ddCfg.put("width", 140);
        ddCfg.put("height", 20);
        DropdownWidget dropdown = DropdownWidget.parse(ddCfg, 224);
        assertEquals(10, dropdown.overlayPriority());
        assertTrue(dropdown.hasOverlay());
        Map<String, Object> modalCfg = new LinkedHashMap<>();
        modalCfg.put("when", "show_modal == true");
        ModalWidget modal = ModalWidget.parse(modalCfg, 224);
        assertEquals(20, modal.overlayPriority());
        assertTrue(modal.hasOverlay());

        Fixture fx = new Fixture(tmpDir);
        fx.writeMenu("modal_flow.yml", """
            id: modal_flow
            width: 348
            height: 224
            elements:
              - { type: text, text: "MODAL-BACKDROP-TEXT", x: 50, y: 70 }
              - { type: hitbox, x: 0, y: 0, width: 30, height: 18, action: "set_state:base_top=1" }
              - { type: hitbox, x: 100, y: 90, width: 40, height: 10, action: "set_state:base_inner=1" }
              - type: modal
                when: "show_modal == true"
                title: "ARE YOU SURE"
                message: "MODAL-MESSAGE"
                tone: danger
                confirm-label: "CONFIRM"
                confirm-action: "callback:modal_confirm"
                cancel-label: "CANCEL"
                cancel-action: "callback:modal_cancel"
            """);
        fx.writeMenu("modal_order.yml", """
            id: modal_order
            width: 348
            height: 224
            elements:
              - type: dropdown
                key: fruit
                x: 20
                y: 10
                width: 140
                height: 20
                options: [apple, banana]
              - type: modal
                when: "show_modal == true"
                title: "TOP-TITLE"
                message: "TOP-MESSAGE"
                confirm-action: "set_state:mconfirm=1"
                cancel-action: "set_state:mcancel=1"
            """);
        fx.loadMenus();
        fx.engine.markPackLoaded(fx.pid, true);
        // Register callbacks via engine to count invocations.
        int[] confirmCount = {0};
        int[] cancelCount = {0};
        fx.engine.registerCallback("modal_confirm", ctx -> confirmCount[0]++);
        fx.engine.registerCallback("modal_cancel", ctx -> cancelCount[0]++);

        // Hidden modal (when=false): base content and hitboxes remain untouched.
        fx.engine.open(fx.player, "modal_flow", Map.of("show_modal", false));
        PixelCanvas hidden = fx.platform.lastCanvas;
        assertCanvasInvariants(hidden);
        assertTrue(texts(hidden).contains("MODAL-BACKDROP-TEXT"));
        assertEquals("set_state:base_top=1", hidden.hitTest(5, 5));
        assertEquals("set_state:base_inner=1", hidden.hitTest(105, 95));
        assertFalse(hidden.allowedActions().contains("callback:modal_confirm"));
        assertFalse(hidden.allowedActions().contains("callback:modal_cancel"));

        // Open modal: 348x224 -> mw=284, mh=112, mx=32, my=56, buttons y=138, cancel x=44..169, confirm x=179..304.
        fx.engine.open(fx.player, "modal_flow", Map.of("show_modal", true));
        PixelCanvas open = fx.platform.lastCanvas;
        assertCanvasInvariants(open);
        assertFalse(texts(open).contains("MODAL-BACKDROP-TEXT"), "Modal must occlude underlying text");
        assertTrue(texts(open).contains("ARE YOU SURE"));
        assertTrue(texts(open).contains("MODAL-MESSAGE"));
        assertEquals("callback:modal_cancel", open.hitTest(50, 140), "Cancel button hitbox");
        assertEquals("callback:modal_confirm", open.hitTest(200, 140), "Confirm button hitbox");
        assertEquals("callback:modal_cancel", open.hitTest(5, 5), "Top backdrop uses cancel action");
        assertEquals("callback:modal_cancel", open.hitTest(10, 200), "Bottom backdrop uses cancel action");
        assertEquals("callback:modal_cancel", open.hitTest(10, 100), "Left backdrop uses cancel action");
        assertEquals("callback:modal_cancel", open.hitTest(330, 100), "Right backdrop uses cancel action");
        assertNull(open.hitTest(105, 95), "Underlying hitbox inside modal body must be cleared");
        assertTrue(open.allowedActions().containsAll(Set.of("close", "callback:modal_confirm", "callback:modal_cancel")));

        fx.engine.handleClickAction(fx.player, open.hitTest(200, 140));
        assertEquals(1, confirmCount[0], "Confirm button fires confirm-action");
        assertEquals(0, cancelCount[0]);
        fx.engine.handleClickAction(fx.player, open.hitTest(50, 140));
        assertEquals(1, cancelCount[0], "Cancel button fires cancel-action");
        fx.engine.handleClickAction(fx.player, open.hitTest(10, 200));
        assertEquals(2, cancelCount[0], "Backdrop click fires cancel-action");

        // Modal renders after dropdown overlay and clears dropdown hitboxes.
        Map<String, Object> bothOpen = new LinkedHashMap<>();
        bothOpen.put("__dd_fruit", true);
        bothOpen.put("show_modal", true);
        fx.engine.open(fx.player, "modal_order", bothOpen);
        PixelCanvas layered = fx.platform.lastCanvas;
        assertCanvasInvariants(layered);
        List<String> layeredTexts = texts(layered);
        assertTrue(layeredTexts.indexOf("apple") < layeredTexts.indexOf("TOP-TITLE"),
            "Modal (priority 20) must render above dropdown (priority 10): " + layeredTexts);
        // Dropdown option hitbox at y=36 is replaced by the modal's top backdrop.
        assertEquals("set_state:mcancel=1", layered.hitTest(30, 36));
        assertTrue(layered.allowedActions().contains("set_state:mcancel=1"));
    }

    @Test
    void modalCentersAutomaticallyInCompactAndWide() {
        YamlMenu menu = YamlMenu.load(new StringReader("""
            id: modal_resp
            breakpoints:
              compact:
                width: 348
                height: 224
                elements:
                  - type: modal
                    when: "show_modal == true"
                    title: "RESP"
                    message: "CENTERED"
                    confirm-action: "set_state:mconfirm=1"
                    cancel-action: "set_state:mcancel=1"
              wide:
                width: 552
                height: 288
                elements:
                  - type: modal
                    when: "show_modal == true"
                    title: "RESP"
                    message: "CENTERED"
                    confirm-action: "set_state:mconfirm=1"
                    cancel-action: "set_state:mcancel=1"
            """), "modal_resp");
        ResourcePackBuilder.BuiltPack built = ResourcePackBuilder.build(
            ResourcePackBuilder.Options.defaults(), null, List.of(menu::contributeToAtlas), Map.of());

        Map<String, Object> compactState = new HashMap<>();
        compactState.put("viewport", "compact");
        compactState.put("show_modal", true);
        PixelCanvas compact = menu.render(built.atlas(), compactState);
        assertCanvasInvariants(compact);
        assertEquals(348, compact.width());
        assertEquals(224, compact.height());
        // mw=284, mh=112, mx=32, my=56, btnW=125, btnY=138, cancelX=44, confirmX=179.
        assertEquals("set_state:mcancel=1", compact.hitTest(50, 140), "Compact cancel button");
        assertEquals("set_state:mconfirm=1", compact.hitTest(200, 140), "Compact confirm button");
        assertNull(compact.hitTest(40, 100), "Compact modal interior outside buttons has no hitbox");
        assertEquals("set_state:mcancel=1", compact.hitTest(10, 10), "Compact backdrop");

        Map<String, Object> wideState = new HashMap<>();
        wideState.put("viewport", "wide");
        wideState.put("show_modal", true);
        PixelCanvas wide = menu.render(built.atlas(), wideState);
        assertCanvasInvariants(wide);
        assertEquals(552, wide.width());
        assertEquals(288, wide.height());
        // mw=336, mh=112, mx=108, my=88, btnW=151, btnY=170, cancelX=120, confirmX=281.
        assertEquals("set_state:mcancel=1", wide.hitTest(130, 175), "Wide cancel button");
        assertEquals("set_state:mconfirm=1", wide.hitTest(290, 175), "Wide confirm button");
        assertNull(wide.hitTest(120, 130), "Wide modal interior outside buttons has no hitbox");
        assertEquals("set_state:mcancel=1", wide.hitTest(10, 10), "Wide backdrop");
        assertNotEquals(compact.fastSignature(), wide.fastSignature());
    }

    // ---------- Toast ----------

    @Test
    void toastToneVariantsConditionalVisibilityAndDismiss(@TempDir Path tmpDir) throws Exception {
        Fixture fx = new Fixture(tmpDir);
        fx.writeMenu("toast_flow.yml", """
            id: toast_flow
            width: 240
            height: 150
            elements:
              - type: toast
                text: "INFO-TONE"
                tone: info
                x: 10
                y: 10
                width: 200
                height: 20
                when: "show_info == true && dismissed != 1"
                dismiss-action: "set_state:dismissed=1"
              - type: toast
                text: "SUCCESS-TONE"
                tone: success
                x: 10
                y: 40
                width: 200
                height: 20
                when: "show_success == true"
              - type: toast
                text: "WARN-TONE"
                tone: warn
                x: 10
                y: 70
                width: 200
                height: 20
                when: "show_warn == true"
              - type: toast
                text: "ERROR-TONE"
                tone: error
                x: 10
                y: 100
                width: 200
                height: 20
                when: "show_error == true"
            """);
        fx.loadMenus();
        fx.engine.markPackLoaded(fx.pid, true);

        // Hidden toasts render nothing at all.
        fx.engine.open(fx.player, "toast_flow", Map.of());
        PixelCanvas none = fx.platform.lastCanvas;
        assertCanvasInvariants(none);
        assertTrue(none.hitRegions().isEmpty(), "All conditional toasts hidden -> zero hitboxes");
        assertTrue(none.textDraws().isEmpty(), "All conditional toasts hidden -> zero text");

        String[] flags = {"show_info", "show_success", "show_warn", "show_error"};
        String[] markers = {"INFO-TONE", "SUCCESS-TONE", "WARN-TONE", "ERROR-TONE"};
        String[] icons = {"ico_info", "ico_check", "ico_warn", "ico_warn"};
        LinkedHashSet<String> signatures = new LinkedHashSet<>();
        LinkedHashSet<String> boxIds = new LinkedHashSet<>();
        for (int i = 0; i < flags.length; i++) {
            fx.engine.open(fx.player, "toast_flow", Map.of(flags[i], true));
            PixelCanvas canvas = fx.platform.lastCanvas;
            assertCanvasInvariants(canvas);
            assertTrue(texts(canvas).contains(markers[i]), "Visible toast text for " + flags[i]);
            for (int j = 0; j < markers.length; j++) {
                if (j != i) assertFalse(texts(canvas).contains(markers[j]), "Hidden toast leaked: " + markers[j]);
            }
            String expectedIcon = icons[i];
            assertTrue(canvas.spriteDraws().stream().anyMatch(d -> d.sprite().id().equals(expectedIcon)),
                "Tone icon " + icons[i] + " for " + flags[i]);
            assertTrue(signatures.add(canvas.fastSignature()), "Each toast tone must produce a distinct visual signature");
            canvas.spriteDraws().stream()
                .filter(d -> d.sprite().id().equals("wt_b_200x20"))
                .forEach(d -> boxIds.add(String.format("%06x", d.tintRgb() & 0xFFFFFF)));
            if (i == 0) {
                // Dismiss hitbox at x=10+200-16=194, y=10+(20-16)/2=12, 16x16.
                assertEquals("set_state:dismissed=1", canvas.hitTest(194, 12), "Dismiss button top-left");
                assertEquals("set_state:dismissed=1", canvas.hitTest(209, 27), "Dismiss button bottom-right");
                assertNull(canvas.hitTest(193, 20), "No dismiss hitbox left of button");
            } else {
                assertTrue(canvas.hitRegions().isEmpty(), "Toasts without dismiss-action emit no hitboxes");
            }
        }
        assertEquals(4, boxIds.size(), "All four tone palettes must render distinct themed border tints: " + boxIds);

        // Dismiss button click fires dismiss-action and condition hides the toast.
        fx.engine.open(fx.player, "toast_flow", Map.of("show_info", true));
        PixelCanvas shown = fx.platform.lastCanvas;
        assertCanvasInvariants(shown);
        String dismiss = shown.hitTest(200, 20);
        assertEquals("set_state:dismissed=1", dismiss);
        fx.engine.handleClickAction(fx.player, dismiss);
        assertEquals("1", fx.engine.sessionState(fx.player).get("dismissed"));
        PixelCanvas dismissed = fx.platform.lastCanvas;
        assertCanvasInvariants(dismissed);
        assertFalse(texts(dismissed).contains("INFO-TONE"), "Dismissed toast must disappear via when condition");
        assertTrue(dismissed.hitRegions().isEmpty());
    }

    // ---------- Item slots & grids ----------

    @Test
    void itemSlotAndGridRaritiesCardsBadgesAndNativeItemHover() {
        YamlMenu slotsMenu = YamlMenu.load(new StringReader("""
            id: item_slots
            width: 320
            height: 120
            elements:
              - { type: item_slot, material: DIAMOND, x: 10, y: 10, width: 36, height: 36, rarity: common, amount: 32, action: "set_state:common=1" }
              - { type: item_slot, material: EMERALD, x: 60, y: 10, width: 36, height: 36, rarity: uncommon, badge: NEW, action: "set_state:uncommon=1" }
              - { type: item_slot, material: IRON_SWORD, x: 110, y: 10, width: 36, height: 36, rarity: rare, action: "set_state:rare=1" }
              - { type: item_slot, material: GOLDEN_APPLE, x: 160, y: 10, width: 36, height: 36, rarity: epic, badge: EPIC, action: "set_state:epic=1" }
              - { type: item_slot, material: NETHERITE_SWORD, x: 210, y: 10, width: 36, height: 36, rarity: legendary, action: "set_state:legendary=1" }
              - type: item_slot
                material: DIAMOND_SWORD
                x: 10
                y: 60
                width: 140
                height: 32
                name: "Blade of Dawn"
                lore: ["Rare blade"]
                rarity: epic
                amount: 3
                badge: SALE
                action: "callback:item_click"
            """), "item_slots");
        YamlMenu gridMenu = YamlMenu.load(new StringReader("""
            id: item_grid_menu
            width: 240
            height: 140
            elements:
              - type: item_grid
                x: 10
                y: 10
                columns: 3
                slot-width: 36
                slot-height: 36
                gap-x: 6
                gap-y: 6
                slots:
                  - { material: DIAMOND, amount: 32 }
                  - { material: EMERALD, rarity: rare }
                  - { material: GOLD_INGOT, rarity: epic, badge: "X" }
                  - { material: IRON_INGOT, rarity: legendary }
            """), "item_grid_menu");
        ResourcePackBuilder.BuiltPack built = ResourcePackBuilder.build(
            ResourcePackBuilder.Options.defaults(), null,
            List.of(slotsMenu::contributeToAtlas, gridMenu::contributeToAtlas), Map.of());
        PixelCanvas canvas = slotsMenu.render(built.atlas(), Map.of());
        assertCanvasInvariants(canvas);

        // All 5 rarity visuals + hitbox/action coverage.
        String[] actions = {"set_state:common=1", "set_state:uncommon=1", "set_state:rare=1", "set_state:epic=1", "set_state:legendary=1"};
        int[] xs = {10, 60, 110, 160, 210};
        Set<String> boxSpriteIds = new LinkedHashSet<>();
        for (int i = 0; i < xs.length; i++) {
            assertEquals(actions[i], canvas.hitTest(xs[i], 10), "Compact slot " + i + " top-left");
            assertEquals(actions[i], canvas.hitTest(xs[i] + 35, 45), "Compact slot " + i + " bottom-right");
        }
        canvas.spriteDraws().stream()
            .filter(d -> d.y() == 10 && d.sprite().id().equals("wt_b_36x36"))
            .forEach(d -> boxSpriteIds.add(String.format("%06x", d.tintRgb() & 0xFFFFFF)));
        assertTrue(boxSpriteIds.containsAll(Set.of(
            "2f3952",
            "52d17b",
            "4cc9f0",
            "b987f5",
            "e8a855")), "All five rarity borders must render distinct themed border tints: " + boxSpriteIds);

        // Compact square overlays + wide RPG card text.
        List<String> texts = texts(canvas);
        assertTrue(texts.contains("X32"), "Stack count badge must render for amount=32: " + texts);
        assertTrue(texts.contains("NEW"), "Custom badge must render on compact square");
        assertTrue(texts.contains("EPIC"), "Custom badge must render on epic slot");
        assertTrue(texts.contains("Blade of Dawn"), "Wide card renders item name: " + texts);
        assertTrue(texts.contains("RARE BLADE"), "Wide card renders lore subtitle: " + texts);
        assertTrue(texts.contains("SALE"), "Wide card renders custom badge");
        assertTrue(texts.contains("X3"), "Wide card renders stack count when amount > 1");
        assertTrue(canvas.textDraws().stream()
            .anyMatch(td -> td.text().equals("Blade of Dawn") && td.bold() && td.x() == 32 && td.y() == 66),
            "Wide card name must be positioned at x=32, y=66");
        assertEquals("callback:item_click", canvas.hitTest(12, 62), "Wide card hitbox top-left");
        assertEquals("callback:item_click", canvas.hitTest(149, 91), "Wide card hitbox bottom-right");

        // Native minecraft:item HoverEvent.SHOW_ITEM on every slot hitbox.
        List<StyledHover> hovers = collectHovers(canvas.compile());
        StyledHover hCommon = findHover(hovers, "set_state:common=1");
        assertShowItem(hCommon, "minecraft:diamond", 32);
        StyledHover hUncommon = findHover(hovers, "set_state:uncommon=1");
        assertShowItem(hUncommon, "minecraft:emerald", 1);
        StyledHover hRare = findHover(hovers, "set_state:rare=1");
        assertShowItem(hRare, "minecraft:iron_sword", 1);
        StyledHover hEpic = findHover(hovers, "set_state:epic=1");
        assertShowItem(hEpic, "minecraft:golden_apple", 1);
        StyledHover hLegendary = findHover(hovers, "set_state:legendary=1");
        assertShowItem(hLegendary, "minecraft:netherite_sword", 1);
        StyledHover hWide = findHover(hovers, "callback:item_click");
        assertShowItem(hWide, "minecraft:diamond_sword", 3);
        String json = GsonComponentSerializer.gson().serialize(canvas.compile());
        assertTrue(json.contains("\"action\":\"show_item\""), "Compiled Adventure JSON must contain show_item hovers");
        assertTrue(json.contains("minecraft:diamond") && json.contains("minecraft:netherite_sword"),
            "Compiled Adventure JSON must serialize minecraft item ids");
        JsonParser.parseString(json);

        // Item grid placement and rarities.
        PixelCanvas grid = gridMenu.render(built.atlas(), Map.of());
        assertCanvasInvariants(grid);
        // slots at (10,10), (52,10), (94,10), (10,52)
        assertEquals("noop", grid.hitTest(10, 10));
        assertEquals("noop", grid.hitTest(52, 10));
        assertEquals("noop", grid.hitTest(94, 10));
        assertEquals("noop", grid.hitTest(10, 52));
        assertEquals("noop", grid.hitTest(45, 45));
        assertEquals("noop", grid.hitTest(129, 45));
        assertNull(grid.hitTest(46, 20), "Grid gap-x between slots has no hitbox");
        assertNull(grid.hitTest(10, 47), "Grid gap-y between rows has no hitbox");
        List<String> gridTexts = texts(grid);
        assertTrue(gridTexts.contains("X32"));
        assertTrue(gridTexts.contains("X"), "Custom grid slot badge");
        List<StyledHover> gridHovers = collectHovers(grid.compile());
        assertTrue(gridHovers.stream().anyMatch(h -> h.hover() != null
            && h.hover().value() instanceof HoverEvent.ShowItem si
            && si.item().asString().equals("minecraft:gold_ingot")), "Grid slots emit native item hovers");
    }

    // ---------- Dedup + invariants on every widget ----------

    @Test
    void deduplicatedBoxSpritesKeepPackLeanAndAllWidgetInvariantsHold() {
        YamlMenu single = YamlMenu.load(new StringReader("""
            id: lean_single
            width: 100
            height: 100
            elements:
              - { type: item_slot, material: DIAMOND, x: 10, y: 10, width: 36, height: 36 }
            """), "lean_single");
        YamlMenu duplicate = YamlMenu.load(new StringReader("""
            id: lean_dup
            width: 100
            height: 100
            elements:
              - { type: item_slot, material: DIAMOND, x: 10, y: 10, width: 36, height: 36 }
              - { type: item_slot, material: DIAMOND, x: 50, y: 50, width: 36, height: 36 }
            """), "lean_dup");
        ResourcePackBuilder.BuiltPack singleBuilt = ResourcePackBuilder.build(
            ResourcePackBuilder.Options.defaults(), null, List.of(single::contributeToAtlas), Map.of());
        ResourcePackBuilder.BuiltPack dupBuilt = ResourcePackBuilder.build(
            ResourcePackBuilder.Options.defaults(), null, List.of(duplicate::contributeToAtlas), Map.of());
        PixelCanvas dupCanvas = duplicate.render(dupBuilt.atlas(), Map.of());
        assertCanvasInvariants(dupCanvas);
        long wtFillCount = dupBuilt.atlas().allSprites().keySet().stream().filter(k -> k.equals("wt_f_36x36")).count();
        long wtBorderCount = dupBuilt.atlas().allSprites().keySet().stream().filter(k -> k.equals("wt_b_36x36")).count();
        long wt9Count = dupBuilt.atlas().allSprites().keySet().stream().filter(k -> k.startsWith("wt9_")).count();
        long hitCount = dupBuilt.atlas().allSprites().keySet().stream().filter(k -> k.startsWith("hit_36x36")).count();
        assertEquals(1, wtFillCount, "Identical widget boxes must share one tintable fill mask");
        assertEquals(1, wtBorderCount, "Identical widget boxes must share one tintable border mask");
        assertTrue(wt9Count >= 9, "Universal 9-slice icon set (wt9_*) must be registered for zero-reload live edits");
        assertEquals(1, hitCount, "Identical widget hitboxes must share one transparent hitbox sprite");
        List<String> guiPngs = zipEntries(dupBuilt.zipBytes()).keySet().stream()
            .filter(n -> n.startsWith("assets/dialogui/textures/gui/") && n.endsWith(".png")).toList();
        assertTrue(!guiPngs.isEmpty() && guiPngs.size() <= 2,
            "Deduplicated tintable masks + hitbox must auto-pack into at most 2 GUI PNGs (or 1 height-packed sheet): " + guiPngs);
        assertEquals(singleBuilt.fileCount() + 1, dupBuilt.fileCount(),
            "Duplicate widget at a second Y only adds a single Y-font binding JSON, no extra sprite files");
    }

    @Test
    void overlayBackdropNeverBleedsIntoPanelWhenClampedNearTopAndNestedInsideAccordion(@TempDir Path tmpDir) throws Exception {
        // Case 1: Dropdown forced upward near top edge (panelY clamped to 2 < 8px).
        // Minecraft hitboxes have effH = max(8, h), so emitting a 2px top backdrop at y=0 would physically overlap y=2..7.
        YamlMenu clamped = YamlMenu.load(new StringReader("""
            id: dd_top_clamp
            width: 240
            height: 90
            elements:
              - type: dropdown
                key: pick
                x: 20
                y: 66
                width: 140
                height: 20
                direction: up
                options: [alpha, beta, gamma, delta]
            """), "dd_top_clamp");
        ResourcePackBuilder.BuiltPack clampedBuilt = ResourcePackBuilder.build(
            ResourcePackBuilder.Options.defaults(), null, List.of(clamped::contributeToAtlas), Map.of());
        PixelCanvas clampedOpen = clamped.render(clampedBuilt.atlas(), Map.of("__dd_pick", true));
        assertCanvasInvariants(clampedOpen);

        // Verify ZERO physical overlap between EVERY pair of hitboxes using actual Minecraft glyph effH = max(8, h).
        List<PixelCanvas.HitRegion> regions = clampedOpen.hitRegions();
        assertTrue(regions.size() >= 6, "Expected option rows plus disjoint side/bottom backdrop regions: " + regions.size());
        for (int i = 0; i < regions.size(); i++) {
            PixelCanvas.HitRegion a = regions.get(i);
            int ah = Math.max(8, a.h());
            for (int j = i + 1; j < regions.size(); j++) {
                PixelCanvas.HitRegion b = regions.get(j);
                int bh = Math.max(8, b.h());
                boolean overlap = a.x() < b.x() + b.w() && a.x() + a.w() > b.x()
                    && a.y() < b.y() + bh && a.y() + ah > b.y();
                assertFalse(overlap, "Hitbox physical glyph boxes must never overlap: " + a + " vs " + b);
            }
        }
        assertEquals("set_state:pick=alpha;set_state:__dd_pick=false", clampedOpen.hitTest(30, 6),
            "First option row at y=5..20 must be clickable without top-backdrop bleed");
        assertEquals("set_state:__dd_pick=false", clampedOpen.hitTest(5, 20), "Left backdrop still dismisses");
        assertEquals("set_state:__dd_pick=false", clampedOpen.hitTest(200, 20), "Right backdrop still dismisses");
        assertEquals("set_state:__dd_pick=false", clampedOpen.hitTest(100, 80), "Bottom backdrop still dismisses");

        // Case 2: Dropdown nested inside an AccordionWidget with non-zero x offset.
        Fixture fx = new Fixture(tmpDir);
        fx.writeMenu("nested_dd.yml", """
            id: nested_dd
            width: 300
            height: 160
            state-defaults:
              sec_open: true
            elements:
              - type: accordion
                key: sec_open
                title: Settings
                x: 24
                y: 12
                width: 240
                header-height: 20
                body-height: 96
                elements:
                  - type: dropdown
                    key: mode
                    x: 16
                    y: 10
                    width: 120
                    height: 20
                    options: [fast, fancy]
            """);
        fx.loadMenus();
        fx.engine.markPackLoaded(fx.pid, true);
        fx.engine.open(fx.player, "nested_dd", Map.of("sec_open", true, "__dd_mode", true));
        PixelCanvas nested = fx.platform.lastCanvas;
        assertCanvasInvariants(nested);
        // Absolute dropdown panel X = 24 + 16 = 40, width = 120 -> panel X in [40, 160), panel Y = 32 + 10 + 20 + 2 = 64.
        assertEquals("set_state:mode=fast;set_state:__dd_mode=false", nested.hitTest(50, 70),
            "Nested dropdown option 0 clickable at absolute coords");
        assertEquals("set_state:__dd_mode=false", nested.hitTest(10, 75),
            "Left backdrop outside absolute X=40 must be registered and dismiss nested dropdown");
        assertEquals("set_state:__dd_mode=false", nested.hitTest(220, 75),
            "Right backdrop beyond absolute X=160 must be registered and dismiss nested dropdown");

        // Case 3: Modal centering safety on narrow canvas (160x100) + fast formatNumber/boxSpriteId/hex helpers.
        ModalWidget narrowModal = ModalWidget.parse(Map.of("title", "Narrow", "message", "Fits"), 100);
        int[] nb = narrowModal.bounds(160, 100);
        assertTrue(nb[0] >= 0 && nb[1] >= 0 && nb[0] + nb[2] <= 160 && nb[1] + nb[3] <= 100,
            "Modal bounds must stay inside narrow canvas: " + java.util.Arrays.toString(nb));
        assertEquals("wb_36x36_0d1017_4cc9f0", dev.kowa.dialogui.menu.widget.WidgetSupport.boxSpriteId(36, 36, 0x0D1017, 0x4CC9F0));
        assertEquals("#4CC9F0", dev.kowa.dialogui.api.DialogTheme.hex(0x4CC9F0));
        assertEquals("0.25", dev.kowa.dialogui.menu.widget.WidgetSupport.formatNumber(0.25, false));
        assertEquals("-1.5", dev.kowa.dialogui.menu.widget.WidgetSupport.formatNumber(-1.5, false));
        assertEquals("0", dev.kowa.dialogui.menu.widget.WidgetSupport.formatNumber(0.0, false));
    }

    // ---------- shared helpers ----------

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    private static void assertCanvasInvariants(PixelCanvas canvas) {
        Component compiled = canvas.compile();
        String plain = plain(compiled);
        assertFalse(plain.contains(" "), "Compiled canvas must contain zero breakable ASCII spaces: " + plain);
        assertFalse(plain.contains("\r") || plain.contains("\t"), "Compiled canvas must not contain CR/TAB");
        String json = GsonComponentSerializer.gson().serialize(compiled);
        int bytes = json.getBytes(StandardCharsets.UTF_8).length;
        assertTrue(bytes <= 12_288, "Compiled canvas JSON (" + bytes + " bytes) exceeds 12 KB compact budget");
    }

    private static List<String> texts(PixelCanvas canvas) {
        List<String> out = new ArrayList<>(canvas.textDraws().size());
        for (PixelCanvas.TextDraw td : canvas.textDraws()) out.add(td.text());
        return out;
    }

    private record StyledHover(TextComponent component, ClickEvent click, HoverEvent<?> hover) {}

    private static List<StyledHover> collectHovers(Component root) {
        List<StyledHover> out = new ArrayList<>();
        walkHovers(root, out);
        return out;
    }

    private static void walkHovers(Component comp, List<StyledHover> out) {
        if (comp instanceof TextComponent tc) {
            ClickEvent click = tc.style().clickEvent();
            HoverEvent<?> hover = tc.style().hoverEvent();
            if ((click != null || hover != null) && !tc.content().isEmpty()) out.add(new StyledHover(tc, click, hover));
        }
        for (Component child : comp.children()) walkHovers(child, out);
    }

    private static StyledHover findHover(List<StyledHover> hovers, String action) {
        for (StyledHover h : hovers) {
            if (h.click() != null && h.click().payload() instanceof ClickEvent.Payload.Custom custom) {
                String decoded = PixelCanvas.decodeSnbtAction(custom.nbt().string());
                if (action.equals(decoded)) return h;
            }
        }
        fail("No hover component found for click action: " + action);
        return null;
    }

    private static void assertShowItem(StyledHover styled, String expectedItem, int expectedCount) {
        assertNotNull(styled.hover(), "Missing hover on item slot hitbox for " + expectedItem);
        assertEquals(HoverEvent.Action.SHOW_ITEM, styled.hover().action());
        HoverEvent.ShowItem showItem = assertInstanceOf(HoverEvent.ShowItem.class, styled.hover().value());
        assertEquals(Key.key(expectedItem), showItem.item());
        assertEquals(expectedCount, showItem.count());
    }

    private static Map<String, byte[]> zipEntries(byte[] zipBytes) {
        Map<String, byte[]> map = new LinkedHashMap<>();
        try (ZipInputStream zis = new ZipInputStream(new java.io.ByteArrayInputStream(zipBytes))) {
            for (ZipEntry e; (e = zis.getNextEntry()) != null; ) map.put(e.getName(), zis.readAllBytes());
        } catch (Exception ex) {
            throw new AssertionError(ex);
        }
        return map;
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) return null;
        if (type == boolean.class) return false;
        if (type == char.class) return '\0';
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        return null;
    }

    private static final class Platform implements DialogPlatform {
        PixelCanvas lastCanvas;
        int compiles, shows, closes;

        @Override public Dialog compileCanvas(PixelCanvas canvas, boolean hideFooter) {
            compiles++;
            lastCanvas = canvas;
            return null;
        }
        @Override public Dialog compileCanvas(PixelCanvas canvas, boolean hideFooter, List<Dialog> resolvedChildDialogs) {
            return compileCanvas(canvas, hideFooter);
        }
        @Override public void showDialog(Player player, Dialog dialog) { shows++; }
        @Override public void closeDialog(Player player) { closes++; }
        @Override public void setResourcePack(Player player, UUID packId, String url, byte[] sha1, Component prompt, boolean required) {}
        @Override public String extractClickAction(PlayerCustomClickEvent event) { return null; }
    }

    private static final class Fixture {
        final Path tmpDir;
        final YamlConfiguration cfg = new YamlConfiguration();
        final AtomicLong clock = new AtomicLong();
        final Plugin plugin;
        final Platform platform = new Platform();
        final dev.kowa.dialogui.api.DialogEngine engine;
        final UUID pid = UUID.randomUUID();
        final Player player;

        Fixture(Path tmpDir) {
            this.tmpDir = tmpDir;
            cfg.set("pack.hosting", "none");
            cfg.set("pack.disable-menu-blur", true);
            cfg.set("pack.transparent-menu-backdrop", true);
            cfg.set("pack.include-chrome-shaders", true);
            cfg.set("cache.prewarm", false);
            cfg.set("clicks.min-interval-ms", 0);
            Logger logger = Logger.getLogger("DialogWidgetsTest");
            plugin = (Plugin) Proxy.newProxyInstance(Plugin.class.getClassLoader(), new Class<?>[]{Plugin.class}, (proxy, method, args) -> switch (method.getName()) {
                case "getDataFolder" -> tmpDir.toFile();
                case "getConfig" -> cfg;
                case "getLogger" -> logger;
                case "getName" -> "DialogWidgetsTestPlugin";
                case "isEnabled" -> true;
                case "reloadConfig" -> null;
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                case "toString" -> "DialogWidgetsTestPlugin";
                default -> defaultValue(method.getReturnType());
            });
            engine = new dev.kowa.dialogui.api.DialogEngine(plugin, platform, clock::get);
            player = fakePlayer(pid, "Tester", true, new ArrayList<>());
        }

        void writeMenu(String file, String yaml) throws Exception {
            Path dir = tmpDir.resolve("menus");
            Files.createDirectories(dir);
            Files.writeString(dir.resolve(file), yaml);
        }

        void loadMenus() {
            engine.rebuildPack();
        }
    }

    private static Player fakePlayer(UUID id, String name, boolean admin, List<Component> messages) {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class}, (proxy, method, args) -> switch (method.getName()) {
            case "getUniqueId" -> id;
            case "getName" -> name;
            case "isOnline" -> true;
            case "hasPermission" -> admin;
            case "sendMessage" -> {
                if (args != null) for (Object a : args) {
                    if (a instanceof Component c) messages.add(c);
                    else if (a instanceof String s) messages.add(Component.text(s));
                }
                yield null;
            }
            case "getPing" -> 0;
            case "getLocation" -> null;
            case "getPlayerProfile" -> null;
            case "performCommand" -> true;
            case "showDialog" -> null;
            case "closeDialog" -> null;
            case "hashCode" -> System.identityHashCode(proxy);
            case "equals" -> proxy == args[0];
            case "toString" -> name;
            default -> defaultValue(method.getReturnType());
        });
    }
}
