package dev.kowa.dialogui;

import dev.kowa.dialogui.api.dialog.DialogAfterAction;
import dev.kowa.dialogui.api.dialog.DialogButtonSpec;
import dev.kowa.dialogui.api.dialog.DialogTypeSpec;
import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.menu.YamlMenu;
import dev.kowa.dialogui.pack.ResourcePackBuilder;
import dev.kowa.dialogui.pack.SpriteAtlas;
import dev.kowa.dialogui.platform.DialogPlatform;
import dev.kowa.dialogui.platform.PaperDialogPlatform;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.command.CommandSender;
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
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

/** Comprehensive tests for native DialogTypeSpec/YAML dialog types, engine built-ins, dialog_list resolution, debug wireframe, and /dialogui debug. */
class NativeDialogTypesTest {

    // ---------- 1. DialogTypeSpec records & validation ----------

    @Test
    void dialogTypeSpecValidationRecordsAndClamping() {
        DialogTypeSpec.Notice notice = new DialogTypeSpec.Notice();
        assertEquals(DialogTypeSpec.Notice.INSTANCE, notice);
        assertInstanceOf(DialogTypeSpec.Notice.class, notice);

        // MultiAction: columns 0 remains 0 (auto), negatives clamp to 1, exitWidth defaults 90 and clamps [1,1024].
        DialogTypeSpec.MultiAction maAuto = new DialogTypeSpec.MultiAction(0, null, 0);
        assertEquals(0, maAuto.columns());
        assertNull(maAuto.exitLabel());
        assertEquals(90, maAuto.exitWidth());
        assertEquals(1, new DialogTypeSpec.MultiAction(-5, null, -10).columns());
        assertEquals(90, new DialogTypeSpec.MultiAction(-5, null, -10).exitWidth());
        assertEquals(5, new DialogTypeSpec.MultiAction(5, Component.text("Exit"), 200).columns());
        assertEquals(200, new DialogTypeSpec.MultiAction(5, Component.text("Exit"), 200).exitWidth());
        assertEquals(1024, new DialogTypeSpec.MultiAction(1, null, 5000).exitWidth());
        assertEquals(1, new DialogTypeSpec.MultiAction(1, null, 1).exitWidth());
        DialogTypeSpec.MultiAction maOf = DialogTypeSpec.MultiAction.of(2);
        assertEquals(2, maOf.columns());
        assertNull(maOf.exitLabel());
        assertEquals(90, maOf.exitWidth());
        DialogTypeSpec.MultiAction maOfFull = DialogTypeSpec.MultiAction.of(3, Component.text("Back"), 140);
        assertEquals(3, maOfFull.columns());
        assertEquals("Back", plain(maOfFull.exitLabel()));
        assertEquals(140, maOfFull.exitWidth());

        // Confirmation: non-null yes/no enforced.
        DialogButtonSpec yes = DialogButtonSpec.of("Yes", "yes_action");
        DialogButtonSpec no = DialogButtonSpec.of("No", "no_action");
        DialogTypeSpec.Confirmation conf = new DialogTypeSpec.Confirmation(yes, no);
        assertSame(yes, conf.yes());
        assertSame(no, conf.no());
        assertThrows(IllegalArgumentException.class, () -> new DialogTypeSpec.Confirmation(null, no));
        assertThrows(IllegalArgumentException.class, () -> new DialogTypeSpec.Confirmation(yes, null));
        assertThrows(IllegalArgumentException.class, () -> new DialogTypeSpec.Confirmation(null, null));

        // DialogList: menu id normalization (trim/lowercase/dedupe/skip null+blank), null filtering, clamping.
        DialogTypeSpec.DialogList list = new DialogTypeSpec.DialogList(
            java.util.Arrays.asList(" Child_One ", null, "  ", "child_one", "CHILD_TWO", "child_two"),
            java.util.Arrays.asList((Dialog) null), 0, 0, Component.text("Exit"), 0);
        assertEquals(List.of("child_one", "child_two"), list.menuIds());
        assertTrue(list.externalDialogs().isEmpty());
        assertEquals(2, list.columns());
        assertEquals(150, list.buttonWidth());
        assertEquals("Exit", plain(list.exitLabel()));
        assertEquals(90, list.exitWidth());
        assertEquals(1, new DialogTypeSpec.DialogList(List.of(), List.of(), 1, 1, null, 1).columns());
        assertEquals(8, new DialogTypeSpec.DialogList(List.of(), List.of(), 20, 5000, null, 5000).columns());
        assertEquals(8, new DialogTypeSpec.DialogList(List.of(), List.of(), 8, 1024, null, 1024).columns());
        assertEquals(1024, new DialogTypeSpec.DialogList(List.of(), List.of(), 8, 5000, null, 5000).buttonWidth());
        assertEquals(1, new DialogTypeSpec.DialogList(List.of(), List.of(), 1, 1, null, 1).buttonWidth());
        DialogTypeSpec.DialogList listOfMenus = DialogTypeSpec.DialogList.ofMenus(List.of(" A ", "b"), 3, 170, Component.text("Close"));
        assertEquals(List.of("a", "b"), listOfMenus.menuIds());
        assertTrue(listOfMenus.externalDialogs().isEmpty());
        assertEquals(3, listOfMenus.columns());
        assertEquals(170, listOfMenus.buttonWidth());
        assertEquals(90, listOfMenus.exitWidth());

        // ServerLinks: columns/buttonWidth/exitWidth defaults and clamps.
        DialogTypeSpec.ServerLinks links = new DialogTypeSpec.ServerLinks(0, 0, null, 0);
        assertEquals(2, links.columns());
        assertEquals(150, links.buttonWidth());
        assertNull(links.exitLabel());
        assertEquals(90, links.exitWidth());
        assertEquals(2, new DialogTypeSpec.ServerLinks(-4, -4, null, -4).columns());
        assertEquals(150, new DialogTypeSpec.ServerLinks(-4, -4, null, -4).buttonWidth());
        assertEquals(90, new DialogTypeSpec.ServerLinks(-4, -4, null, -4).exitWidth());
        assertEquals(1, new DialogTypeSpec.ServerLinks(1, 1, Component.text("Exit"), 1).columns());
        assertEquals(1, new DialogTypeSpec.ServerLinks(1, 1, Component.text("Exit"), 1).buttonWidth());
        assertEquals(1, new DialogTypeSpec.ServerLinks(1, 1, Component.text("Exit"), 1).exitWidth());
        assertEquals(8, new DialogTypeSpec.ServerLinks(99, 9999, null, 9999).columns());
        assertEquals(1024, new DialogTypeSpec.ServerLinks(99, 9999, null, 9999).buttonWidth());
        assertEquals(1024, new DialogTypeSpec.ServerLinks(99, 9999, null, 9999).exitWidth());
        DialogTypeSpec.ServerLinks linksOf = DialogTypeSpec.ServerLinks.of(4, 210, Component.text("Done"));
        assertEquals(4, linksOf.columns());
        assertEquals(210, linksOf.buttonWidth());
        assertEquals("Done", plain(linksOf.exitLabel()));
        assertEquals(90, linksOf.exitWidth());
    }

    // ---------- 2. YAML dialog-type parsing & rendering ----------

    @Test
    void yamlDialogTypesParseRenderAndValidate() {
        YamlMenu noticeDefault = YamlMenu.load(new StringReader("""
            id: dt_notice_default
            width: 200
            height: 80
            """), "dt_notice_default");
        YamlMenu noticeSpec = YamlMenu.load(new StringReader("""
            id: dt_notice_spec
            width: 200
            height: 80
            dialog-type: notice
            title: "Notice Title"
            external-title: "External Notice"
            """), "dt_notice_spec");
        YamlMenu multi = YamlMenu.load(new StringReader("""
            id: dt_multi
            width: 200
            height: 80
            dialog-type: multi_action
            submit-columns: 3
            title: "Multi Title"
            external-title: "External Multi"
            exit-label: "Leave"
            exit-width: 130
            submit:
              - { label: "One", action: "submit_one", width: 120 }
              - { label: "Two", action: "submit_two" }
            """), "dt_multi");
        YamlMenu confirm = YamlMenu.load(new StringReader("""
            id: dt_confirm
            width: 200
            height: 80
            dialog-type: confirmation
            title: "Confirm Title"
            "yes":
              label: "Accept"
              action: "confirm_yes"
              width: 130
              tooltip: "Yes tip"
            "no":
              label: "Decline"
              action: "confirm_no"
              width: 110
            """), "dt_confirm");
        YamlMenu confirmDefaults = YamlMenu.load(new StringReader("""
            id: dt_confirm_defaults
            width: 200
            height: 80
            dialog-type: confirmation
            """), "dt_confirm_defaults");
        YamlMenu list = YamlMenu.load(new StringReader("""
            id: dt_list
            width: 200
            height: 80
            dialog-type: dialog_list
            columns: 3
            button-width: 180
            exit-label: "Back"
            exit-width: 120
            dialogs:
              - "Child_One"
              - " child_two "
              - "child_one"
            """), "dt_list");
        YamlMenu links = YamlMenu.load(new StringReader("""
            id: dt_links
            width: 200
            height: 80
            dialog-type: server_links
            columns: 4
            button-width: 200
            exit-label: "Done"
            exit-width: 110
            """), "dt_links");
        YamlMenu linksDefaults = YamlMenu.load(new StringReader("""
            id: dt_links_defaults
            width: 200
            height: 80
            dialog-type: server_links
            """), "dt_links_defaults");

        assertEquals("notice", noticeDefault.dialogType());
        assertEquals("multi_action", multi.dialogType());
        assertEquals("confirmation", confirm.dialogType());
        assertEquals("dialog_list", list.dialogType());
        assertEquals("server_links", links.dialogType());
        assertEquals("confirmation", YamlMenu.load(new StringReader(
            "id: dt_confirm_alias\nwidth: 120\nheight: 60\ndialog-type: confirm\n"), "dt_confirm_alias").dialogType());

        List<YamlMenu> menus = List.of(noticeDefault, noticeSpec, multi, confirm, confirmDefaults, list, links, linksDefaults);
        List<Consumer<SpriteAtlas>> contributors = new ArrayList<>();
        for (YamlMenu m : menus) contributors.add(m::contributeToAtlas);
        ResourcePackBuilder.BuiltPack built = ResourcePackBuilder.build(
            ResourcePackBuilder.Options.defaults(), null, contributors, Map.of());
        SpriteAtlas atlas = built.atlas();

        PixelCanvas defaultCanvas = noticeDefault.render(atlas, Map.of());
        assertInstanceOf(DialogTypeSpec.Notice.class, defaultCanvas.dialogType());
        assertEquals(Component.empty(), defaultCanvas.title());
        assertNull(defaultCanvas.externalTitle());
        assertEquals(Set.of("close"), defaultCanvas.allowedActions());

        PixelCanvas noticeCanvas = noticeSpec.render(atlas, Map.of());
        assertInstanceOf(DialogTypeSpec.Notice.class, noticeCanvas.dialogType());
        assertEquals("Notice Title", plain(noticeCanvas.title()));
        assertEquals("External Notice", plain(noticeCanvas.externalTitle()));

        PixelCanvas multiCanvas = multi.render(atlas, Map.of());
        assertEquals(3, multiCanvas.submitColumns());
        DialogTypeSpec.MultiAction ma = assertInstanceOf(DialogTypeSpec.MultiAction.class, multiCanvas.dialogType());
        assertEquals(3, ma.columns());
        assertEquals("Leave", plain(ma.exitLabel()));
        assertEquals(130, ma.exitWidth());
        assertEquals("Multi Title", plain(multiCanvas.title()));
        assertEquals("External Multi", plain(multiCanvas.externalTitle()));
        assertEquals(2, multiCanvas.submitButtons().size());
        assertEquals("One", plain(multiCanvas.submitButtons().get(0).label()));
        assertEquals("submit_one", multiCanvas.submitButtons().get(0).actionId());
        assertEquals(120, multiCanvas.submitButtons().get(0).width());
        assertEquals("Two", plain(multiCanvas.submitButtons().get(1).label()));
        assertEquals("submit_two", multiCanvas.submitButtons().get(1).actionId());
        assertTrue(multiCanvas.allowedActions().containsAll(Set.of("close", "submit_one", "submit_two")));

        PixelCanvas confirmCanvas = confirm.render(atlas, Map.of());
        DialogTypeSpec.Confirmation conf = assertInstanceOf(DialogTypeSpec.Confirmation.class, confirmCanvas.dialogType());
        assertEquals("Accept", plain(conf.yes().label()));
        assertEquals("confirm_yes", conf.yes().actionId());
        assertEquals(130, conf.yes().width());
        assertEquals("Yes tip", plain(conf.yes().tooltip()));
        assertEquals("Decline", plain(conf.no().label()));
        assertEquals("confirm_no", conf.no().actionId());
        assertEquals(110, conf.no().width());
        assertNull(conf.no().tooltip());
        assertEquals("Confirm Title", plain(confirmCanvas.title()));
        assertTrue(confirmCanvas.allowedActions().containsAll(Set.of("close", "confirm_yes", "confirm_no")),
            "Confirmation allowedActions must include yes/no action IDs: " + confirmCanvas.allowedActions());

        PixelCanvas confirmDefaultsCanvas = confirmDefaults.render(atlas, Map.of());
        DialogTypeSpec.Confirmation confDefaults = assertInstanceOf(DialogTypeSpec.Confirmation.class, confirmDefaultsCanvas.dialogType());
        assertEquals("Yes", plain(confDefaults.yes().label()));
        assertEquals("close", confDefaults.yes().actionId());
        assertEquals(120, confDefaults.yes().width());
        assertEquals("No", plain(confDefaults.no().label()));
        assertEquals("close", confDefaults.no().actionId());
        assertEquals(120, confDefaults.no().width());

        PixelCanvas listCanvas = list.render(atlas, Map.of());
        DialogTypeSpec.DialogList dl = assertInstanceOf(DialogTypeSpec.DialogList.class, listCanvas.dialogType());
        assertEquals(List.of("child_one", "child_two"), dl.menuIds());
        assertTrue(dl.externalDialogs().isEmpty());
        assertEquals(3, dl.columns());
        assertEquals(180, dl.buttonWidth());
        assertEquals("Back", plain(dl.exitLabel()));
        assertEquals(120, dl.exitWidth());

        PixelCanvas linksCanvas = links.render(atlas, Map.of());
        DialogTypeSpec.ServerLinks sl = assertInstanceOf(DialogTypeSpec.ServerLinks.class, linksCanvas.dialogType());
        assertEquals(4, sl.columns());
        assertEquals(200, sl.buttonWidth());
        assertEquals("Done", plain(sl.exitLabel()));
        assertEquals(110, sl.exitWidth());

        PixelCanvas linksDefaultsCanvas = linksDefaults.render(atlas, Map.of());
        DialogTypeSpec.ServerLinks slDefaults = assertInstanceOf(DialogTypeSpec.ServerLinks.class, linksDefaultsCanvas.dialogType());
        assertEquals(2, slDefaults.columns());
        assertEquals(150, slDefaults.buttonWidth());
        assertNull(slDefaults.exitLabel());
        assertEquals(90, slDefaults.exitWidth());

        // Invalid dialog-type / numeric fields rejected at load time.
        assertThrows(IllegalArgumentException.class, () -> YamlMenu.load(new StringReader(
            "id: bad_dt\nwidth: 120\nheight: 60\ndialog-type: bogus\n"), "bad_dt"));
        assertThrows(IllegalArgumentException.class, () -> YamlMenu.load(new StringReader(
            "id: bad_cols\nwidth: 120\nheight: 60\ndialog-type: multi_action\nsubmit-columns: -1\n"), "bad_cols"));
        assertThrows(IllegalArgumentException.class, () -> YamlMenu.load(new StringReader(
            "id: bad_cols2\nwidth: 120\nheight: 60\ndialog-type: multi_action\nsubmit-columns: nope\n"), "bad_cols2"));
    }

    @Test
    void fastSignatureDiffersAcrossDialogTypesTitlesColumnsAndDebug() {
        SpriteAtlas atlas = new SpriteAtlas();
        String base = sig(atlas, c -> {});
        assertEquals(base, sig(atlas, c -> c.setDialogType(null)), "null dialog type must normalize to Notice");
        assertEquals(base, sig(atlas, c -> c.setSubmitColumns(0)));
        assertEquals(base, sig(atlas, c -> c.setDebugWireframe(false)));

        LinkedHashSet<String> typeSigs = new LinkedHashSet<>();
        typeSigs.add(base);
        assertTrue(typeSigs.add(sig(atlas, c -> c.setDialogType(DialogTypeSpec.MultiAction.of(2)))));
        assertTrue(typeSigs.add(sig(atlas, c -> c.setDialogType(new DialogTypeSpec.Confirmation(
            DialogButtonSpec.of("Y", "y"), DialogButtonSpec.of("N", "n"))))));
        assertTrue(typeSigs.add(sig(atlas, c -> c.setDialogType(DialogTypeSpec.DialogList.ofMenus(
            List.of("child"), 2, 150, null)))));
        assertTrue(typeSigs.add(sig(atlas, c -> c.setDialogType(DialogTypeSpec.ServerLinks.of(2, 150, null)))));
        assertEquals(5, typeSigs.size(), "Every native dialog type must produce a distinct fastSignature");

        assertNotEquals(base, sig(atlas, c -> c.setTitle(Component.text("Title A"))));
        assertNotEquals(sig(atlas, c -> c.setTitle(Component.text("Title A"))),
            sig(atlas, c -> c.setTitle(Component.text("Title B"))));
        assertNotEquals(base, sig(atlas, c -> c.setExternalTitle(Component.text("Ext"))));
        assertNotEquals(sig(atlas, c -> c.setExternalTitle(Component.text("Ext A"))),
            sig(atlas, c -> c.setExternalTitle(Component.text("Ext B"))));
        assertNotEquals(sig(atlas, c -> c.setSubmitColumns(2)), sig(atlas, c -> c.setSubmitColumns(3)));
        assertNotEquals(base, sig(atlas, c -> c.setSubmitColumns(2)));
        assertNotEquals(base, sig(atlas, c -> c.setDebugWireframe(true)));
        assertEquals(base, sig(atlas, c -> {}), "fastSignature must remain deterministic");

        PixelCanvas canvas = new PixelCanvas(atlas, 100, 30);
        assertThrows(IllegalArgumentException.class, () -> canvas.setSubmitColumns(-1));
    }

    // ---------- 3. DialogEngine built-in state actions ----------

    @Test
    void engineStateActionsToggleStepClearAndMalformedSafety(@TempDir Path tmpDir) throws Exception {
        Fixture fx = new Fixture(tmpDir);
        fx.engine.registerAssets("probe", reg -> reg.hitbox("probe_hit", 32, 16, 0));
        fx.engine.rebuildPack();
        fx.engine.markPackLoaded(fx.pid, true);

        List<String> actions = List.of(
            "toggle_state:flag", "toggle_state:sTrue", "toggle_state:sFalse", "toggle_state:missing",
            "step_state:count:2:1:10", "step_state:count:-3:1:10", "step_state:count:-100:1:10",
            "step_state:count:100:1:10", "step_state:count:1:1:10", "step_state:count:abc:1:10",
            "step_state:count::", "step_state:count", "step_state:count:NaN", "step_state:count:1e999",
            "step_state:count:1:bad:also", "step_state:count:1:10:20:30", "step_state::1:1:10",
            "step_state:decimal:0.25:0:1", "step_state:decimal:-0.5:0:1",
            "step_state:decimal:-5:0:1", "step_state:decimal:5:0:1",
            "step_state:swapped:1:10:5",
            "clear_state:temp", "clear_state:missing"
        );
        fx.engine.registerMenu("act_probe", ctx -> {
            PixelCanvas c = new PixelCanvas(ctx.atlas(), 80, 20);
            for (String action : actions) c.addHitbox(ctx.atlas().get("probe_hit"), 0, 0, action, null);
            return c;
        }, null, null, null);
        Map<String, Object> initial = new LinkedHashMap<>();
        initial.put("flag", false);
        initial.put("sTrue", "true");
        initial.put("sFalse", "false");
        initial.put("count", 5);
        initial.put("decimal", 0.5);
        initial.put("temp", "x");
        fx.engine.open(fx.player, "act_probe", initial);
        assertTrue(fx.platform.lastCanvas.allowedActions().containsAll(actions));

        // toggle_state: boolean, string "true"/"false", missing key.
        int showsBefore = fx.platform.shows;
        fx.engine.handleClickAction(fx.player, "toggle_state:flag");
        assertEquals(Boolean.TRUE, fx.engine.sessionState(fx.player).get("flag"));
        assertEquals(showsBefore + 1, fx.platform.shows, "toggle_state must trigger a rerender");
        fx.engine.handleClickAction(fx.player, "toggle_state:flag");
        assertEquals(Boolean.FALSE, fx.engine.sessionState(fx.player).get("flag"));
        fx.engine.handleClickAction(fx.player, "toggle_state:sTrue");
        assertEquals(Boolean.FALSE, fx.engine.sessionState(fx.player).get("sTrue"));
        fx.engine.handleClickAction(fx.player, "toggle_state:sFalse");
        assertEquals(Boolean.TRUE, fx.engine.sessionState(fx.player).get("sFalse"));
        fx.engine.handleClickAction(fx.player, "toggle_state:missing");
        assertEquals(Boolean.TRUE, fx.engine.sessionState(fx.player).get("missing"));

        // step_state integer: positive, negative, min/max clamping, Integer storage.
        fx.engine.handleClickAction(fx.player, "step_state:count:2:1:10");
        Object countVal = fx.engine.sessionState(fx.player).get("count");
        assertInstanceOf(Integer.class, countVal);
        assertEquals(7, countVal);
        fx.engine.handleClickAction(fx.player, "step_state:count:-3:1:10");
        assertEquals(4, fx.engine.sessionState(fx.player).get("count"));
        fx.engine.handleClickAction(fx.player, "step_state:count:-100:1:10");
        assertEquals(1, fx.engine.sessionState(fx.player).get("count"), "Integer step clamps at min");
        fx.engine.handleClickAction(fx.player, "step_state:count:100:1:10");
        assertEquals(10, fx.engine.sessionState(fx.player).get("count"), "Integer step clamps at max");

        // step_state decimal: positive, negative, clamping, Double storage.
        fx.engine.handleClickAction(fx.player, "step_state:decimal:0.25:0:1");
        Object decVal = fx.engine.sessionState(fx.player).get("decimal");
        assertInstanceOf(Double.class, decVal);
        assertEquals(0.75, ((Number) decVal).doubleValue(), 1e-9);
        fx.engine.handleClickAction(fx.player, "step_state:decimal:-0.5:0:1");
        assertEquals(0.25, ((Number) fx.engine.sessionState(fx.player).get("decimal")).doubleValue(), 1e-9);
        fx.engine.handleClickAction(fx.player, "step_state:decimal:-5:0:1");
        assertEquals(0.0, ((Number) fx.engine.sessionState(fx.player).get("decimal")).doubleValue(), 1e-9,
            "Decimal step clamps at min");
        fx.engine.handleClickAction(fx.player, "step_state:decimal:5:0:1");
        assertEquals(1.0, ((Number) fx.engine.sessionState(fx.player).get("decimal")).doubleValue(), 1e-9,
            "Decimal step clamps at max");

        // min > max is swapped before clamping.
        fx.engine.handleClickAction(fx.player, "step_state:swapped:1:10:5");
        assertEquals(5, fx.engine.sessionState(fx.player).get("swapped"));

        // Malformed inputs never throw NumberFormatException.
        fx.engine.setSessionState(fx.player, "count", 10);
        for (String bad : List.of(
            "step_state:count:abc:1:10",
            "step_state:count::",
            "step_state:count",
            "step_state:count:NaN",
            "step_state:count:1e999",
            "step_state::1:1:10")) {
            assertDoesNotThrow(() -> fx.engine.handleClickAction(fx.player, bad), "Malformed action threw: " + bad);
            assertEquals(10, ((Number) fx.engine.sessionState(fx.player).get("count")).intValue(),
                "Invalid delta/key must leave state unchanged: " + bad);
        }
        assertDoesNotThrow(() -> fx.engine.handleClickAction(fx.player, "step_state:count:1:bad:also"),
            "Malformed bounds must not throw NumberFormatException");
        assertEquals(11, ((Number) fx.engine.sessionState(fx.player).get("count")).intValue(),
            "Valid delta with malformed optional bounds applies unbounded");
        assertDoesNotThrow(() -> fx.engine.handleClickAction(fx.player, "step_state:count:1:10:20:30"),
            "Extra segments must not throw");
        assertEquals(12, ((Number) fx.engine.sessionState(fx.player).get("count")).intValue());
        fx.engine.setSessionState(fx.player, "count", "not-a-number");
        assertDoesNotThrow(() -> fx.engine.handleClickAction(fx.player, "step_state:count:1:1:10"),
            "Malformed current state value must not throw NumberFormatException");
        assertEquals(1, ((Number) fx.engine.sessionState(fx.player).get("count")).intValue());

        // clear_state removes key and triggers a rerender.
        assertTrue(fx.engine.sessionState(fx.player).containsKey("temp"));
        int beforeClear = fx.platform.shows;
        fx.engine.handleClickAction(fx.player, "clear_state:temp");
        assertFalse(fx.engine.sessionState(fx.player).containsKey("temp"),
            "clear_state must remove the state key");
        assertEquals(beforeClear + 1, fx.platform.shows, "clear_state must trigger a rerender");
        fx.engine.setSessionState(fx.player, "temp", "again");
        int beforeMissingClear = fx.platform.shows;
        fx.engine.handleClickAction(fx.player, "clear_state:missing");
        assertTrue(fx.engine.sessionState(fx.player).containsKey("temp"));
        assertEquals(beforeMissingClear + 1, fx.platform.shows);
    }

    // ---------- 4. dialog_list child resolution ----------

    @Test
    void engineDialogListResolvesChildrenMergesActionsAndIgnoresCycles(@TempDir Path tmpDir) throws Exception {
        Fixture fx = new Fixture(tmpDir);
        fx.writeMenu("parent_list.yml", """
            id: parent_list
            width: 240
            height: 120
            dialog-type: dialog_list
            columns: 2
            button-width: 160
            exit-label: "Back"
            dialogs:
              - Child_One
              - child_two
              - missing_child
              - parent_list
              - child_one
            elements:
              - { type: text, text: "PARENT-LIST", x: 4, y: 40 }
              - { type: hitbox, x: 4, y: 4, width: 80, height: 16, action: "set_state:local_hit=parent" }
            """);
        fx.writeMenu("child_one.yml", """
            id: child_one
            width: 160
            height: 80
            elements:
              - { type: text, text: "CHILD-ONE", x: 4, y: 30 }
              - { type: hitbox, x: 4, y: 4, width: 80, height: 16, action: "set_state:child_hit=one" }
            """);
        fx.writeMenu("child_two.yml", """
            id: child_two
            width: 160
            height: 80
            elements:
              - { type: text, text: "CHILD-TWO", x: 4, y: 30 }
              - { type: hitbox, x: 4, y: 4, width: 80, height: 16, action: "set_state:child_hit=two" }
            """);
        fx.loadMenus();
        fx.engine.markPackLoaded(fx.pid, true);

        fx.engine.open(fx.player, "parent_list", Map.of());
        assertEquals(1, fx.platform.shows);
        PixelCanvas parentCanvas = fx.platform.lastCanvas;
        assertNotNull(parentCanvas);
        assertInstanceOf(DialogTypeSpec.DialogList.class, parentCanvas.dialogType());

        List<CompileCall> calls = List.copyOf(fx.platform.calls);
        assertEquals(3, calls.size(),
            "Resolution must compile child_one, child_two, then the parent; missing/self children are skipped");
        assertSame(parentCanvas, calls.get(calls.size() - 1).canvas());
        List<CompileCall> childCalls = calls.stream().filter(c -> c.canvas() != parentCanvas).toList();
        assertEquals(2, childCalls.size());
        assertTrue(childCalls.stream().anyMatch(c -> plain(c.canvas().compile()).contains("CHILD-ONE")));
        assertTrue(childCalls.stream().anyMatch(c -> plain(c.canvas().compile()).contains("CHILD-TWO")));
        assertEquals(Set.of("Child One", "Child Two"), childCalls.stream()
            .map(c -> plain(c.canvas().externalTitle())).collect(java.util.stream.Collectors.toSet()),
            "Resolved child dialogs must receive fallback external titles");
        assertTrue(plain(parentCanvas.compile()).contains("PARENT-LIST"));

        // Clicking child dialog actions succeeds because child allowedActions were merged into parent session.
        int showsBefore = fx.platform.shows;
        fx.engine.handleClickAction(fx.player, "set_state:child_hit=one");
        assertEquals("one", fx.engine.sessionState(fx.player).get("child_hit"),
            "Child dialog action must be whitelisted in parent session");
        assertEquals(showsBefore + 1, fx.platform.shows, "Child action mutates state and rerenders parent");
        fx.engine.handleClickAction(fx.player, "set_state:child_hit=two");
        assertEquals("two", fx.engine.sessionState(fx.player).get("child_hit"));
        fx.engine.handleClickAction(fx.player, "set_state:local_hit=parent");
        assertEquals("parent", fx.engine.sessionState(fx.player).get("local_hit"));
        assertTrue(fx.platform.calls.size() <= 15,
            "Repeated refreshes with missing/self entries must remain bounded, not recurse indefinitely: " + fx.platform.calls.size());
    }

    // ---------- 5. Debug wireframe ----------

    @Test
    void debugWireframeCompileSafetyAndZeroAsciiSpaces() {
        SpriteAtlas unbound = new SpriteAtlas();
        unbound.registerSmoothBarIcons();
        unbound.registerHitbox("dbg_hit", 32, 16, 5);
        assertFalse(unbound.isBoundAtY(unbound.get("px_1"), 5),
            "Precondition: hitbox row 5 is intentionally not in iconYs");
        Consumer<PixelCanvas> paint = c -> {
            c.drawText("BASE-TEXT", 4, 24, 0xFFFFFF, false, false, PixelCanvas.Align.LEFT);
            c.addHitbox(unbound.get("dbg_hit"), 4, 5, "act_one", null);
        };

        PixelCanvas base = new PixelCanvas(unbound, 120, 40);
        paint.accept(base);
        PixelCanvas explicitOff = new PixelCanvas(unbound, 120, 40);
        paint.accept(explicitOff);
        explicitOff.setDebugWireframe(false);
        assertFalse(explicitOff.isDebugWireframe());
        assertEquals(base.fastSignature(), explicitOff.fastSignature());
        String baseJson = GsonComponentSerializer.gson().serialize(base.compile());
        assertEquals(baseJson, GsonComponentSerializer.gson().serialize(explicitOff.compile()),
            "debugWireframe=false must add zero sprites/text");
        assertEquals(base.textDraws().size(), explicitOff.textDraws().size());
        assertEquals(base.spriteDraws().size(), explicitOff.spriteDraws().size());

        PixelCanvas debug = new PixelCanvas(unbound, 120, 40);
        paint.accept(debug);
        debug.setDebugWireframe(true);
        assertTrue(debug.isDebugWireframe());
        assertNotEquals(base.fastSignature(), debug.fastSignature(),
            "Debug wireframe must alter fastSignature");
        Component debugCompiled = assertDoesNotThrow(debug::compile,
            "Debug compile must not throw when hitbox rows are absent from iconYs");
        String debugJson = GsonComponentSerializer.gson().serialize(debugCompiled);
        assertNotEquals(baseJson, debugJson, "Debug wireframe must change compiled component");
        String debugPlain = plain(debugCompiled);
        assertFalse(debugPlain.contains(" "), "Debug wireframe must emit zero breakable ASCII spaces: " + debugPlain);
        assertFalse(debugPlain.contains("\r") || debugPlain.contains("\t"));
        assertTrue(debugPlain.contains("4,5"), "Debug wireframe should draw hitbox coordinate tag text");
        assertTrue(debugPlain.length() > plain(base.compile()).length(),
            "Debug wireframe must emit extra glyphs (outline/tag) in compiled component");
        debug.setDebugWireframe(false);
        assertFalse(debug.isDebugWireframe());
        assertEquals(baseJson, GsonComponentSerializer.gson().serialize(debug.compile()),
            "Toggling wireframe off must restore exact original compiled output");

        // Also exercise bound icon rows so debug outline strips are emitted.
        SpriteAtlas bound = new SpriteAtlas();
        bound.registerSmoothBarIcons();
        bound.registerHitbox("dbg_hit", 32, 16, 5);
        bound.registerIconYRange(0, 39);
        assertTrue(bound.isBoundAtY(bound.get("px_1"), 5));
        PixelCanvas boundDebug = new PixelCanvas(bound, 120, 40);
        boundDebug.drawText("BOUND", 4, 24, 0xFFFFFF, false, false, PixelCanvas.Align.LEFT);
        boundDebug.addHitbox(bound.get("dbg_hit"), 4, 5, "act", null);
        boundDebug.setDebugWireframe(true);
        Component boundCompiled = assertDoesNotThrow(boundDebug::compile);
        String boundPlain = plain(boundCompiled);
        assertFalse(boundPlain.contains(" "), "Bound-row debug wireframe must emit zero breakable ASCII spaces");
        PixelCanvas boundBaseCanvas = new PixelCanvas(bound, 120, 40);
        boundBaseCanvas.drawText("BOUND", 4, 24, 0xFFFFFF, false, false, PixelCanvas.Align.LEFT);
        boundBaseCanvas.addHitbox(bound.get("dbg_hit"), 4, 5, "act", null);
        String boundBase = GsonComponentSerializer.gson().serialize(boundBaseCanvas.compile());
        assertNotEquals(boundBase, GsonComponentSerializer.gson().serialize(boundCompiled));
    }

    @Test
    void engineDebugWireframeLifecycleAndOpenDebugQuitCleanup(@TempDir Path tmpDir) throws Exception {
        Fixture fx = new Fixture(tmpDir);
        fx.writeMenu("debug_menu.yml", """
            id: debug_menu
            width: 160
            height: 80
            elements:
              - { type: hitbox, x: 4, y: 4, width: 60, height: 16, action: "set_state:probe=1" }
              - { type: text, text: "DEBUG-MENU", x: 4, y: 30 }
            """);
        fx.loadMenus();
        fx.engine.markPackLoaded(fx.pid, true);
        Player other = fx.newPlayer("Other", false, new ArrayList<>());
        fx.engine.markPackLoaded(other.getUniqueId(), true);

        assertFalse(fx.engine.isDebugWireframe(fx.player));
        assertFalse(fx.engine.isDebugWireframe(null));
        assertTrue(fx.engine.toggleDebugWireframe(fx.player));
        assertTrue(fx.engine.isDebugWireframe(fx.player));
        assertFalse(fx.engine.isDebugWireframe(other), "Debug state must be per-player");
        assertFalse(fx.engine.toggleDebugWireframe(fx.player));
        assertFalse(fx.engine.isDebugWireframe(fx.player));
        assertFalse(fx.engine.toggleDebugWireframe(null));
        assertEquals(false, fx.engine.isDebugWireframe(null));

        fx.engine.setDebugWireframe(fx.player, true);
        assertTrue(fx.engine.isDebugWireframe(fx.player));
        fx.engine.open(fx.player, "debug_menu", Map.of());
        PixelCanvas debugCanvas = fx.platform.lastCanvas;
        assertNotNull(debugCanvas);
        assertTrue(debugCanvas.isDebugWireframe(), "open() must apply debug wireframe to canvas for enabled player");
        String debugJson = GsonComponentSerializer.gson().serialize(debugCanvas.compile());
        assertFalse(plain(debugCanvas.compile()).contains(" "));
        int showsAfterOpen = fx.platform.shows;

        fx.engine.setDebugWireframe(fx.player, false);
        assertFalse(fx.engine.isDebugWireframe(fx.player));
        PixelCanvas normalCanvas = fx.platform.lastCanvas;
        assertNotNull(normalCanvas);
        assertFalse(normalCanvas.isDebugWireframe(), "setDebugWireframe(false) must refresh active session without wireframe");
        assertEquals(showsAfterOpen + 1, fx.platform.shows, "Disabling debug refreshes active session once");
        String normalJson = GsonComponentSerializer.gson().serialize(normalCanvas.compile());
        assertNotEquals(debugJson, normalJson);
        assertFalse(plain(normalCanvas.compile()).contains(" "));

        // openDebug enables debug and opens the menu with a single render/show.
        int showsBeforeDebugOpen = fx.platform.shows;
        fx.engine.openDebug(fx.player, "debug_menu");
        assertTrue(fx.engine.isDebugWireframe(fx.player));
        assertEquals("debug_menu", fx.engine.activeMenuId(fx.player));
        assertEquals(showsBeforeDebugOpen + 1, fx.platform.shows, "openDebug must not double-render");
        assertTrue(fx.platform.lastCanvas.isDebugWireframe());
        assertThrows(IllegalArgumentException.class, () -> fx.engine.openDebug(null, "debug_menu"));

        // handlePlayerQuit clears debug flag and active session.
        fx.engine.handlePlayerQuit(fx.player);
        assertFalse(fx.engine.isDebugWireframe(fx.player), "Quit cleanup must remove debug wireframe flag");
        assertEquals(0, fx.engine.activeSessionCount());
        assertFalse(fx.engine.isDebugWireframe(other));
    }

    // ---------- 6. DialogUiPlugin /dialogui debug ----------

    @Test
    void pluginDebugCommandPermissionsToggleOnOffMenuAndTabCompletion(@TempDir Path tmpDir) throws Exception {
        Fixture fx = new Fixture(tmpDir);
        fx.writeMenu("debug_menu.yml", """
            id: debug_menu
            width: 160
            height: 80
            elements:
              - { type: hitbox, x: 4, y: 4, width: 60, height: 16, action: "set_state:probe=1" }
              - { type: text, text: "DEBUG-MENU", x: 4, y: 30 }
            """);
        fx.loadMenus();
        fx.engine.markPackLoaded(fx.pid, true);

        List<Component> adminMessages = new ArrayList<>();
        List<Component> userMessages = new ArrayList<>();
        List<Component> aliceMessages = new ArrayList<>();
        Player admin = fakeSenderPlayer(UUID.randomUUID(), "Admin", true, adminMessages);
        Player user = fakeSenderPlayer(UUID.randomUUID(), "User", false, userMessages);
        Player alice = fakeSenderPlayer(UUID.randomUUID(), "Alice", false, aliceMessages);
        fx.engine.markPackLoaded(admin.getUniqueId(), true);
        fx.engine.markPackLoaded(user.getUniqueId(), true);
        fx.engine.markPackLoaded(alice.getUniqueId(), true);

        DialogUiPlugin plugin = allocatePlugin();
        plugin.setOnlinePlayersSupplier(() -> List.of(admin, alice, user));
        DialogUI.bind(fx.engine);
        try {
            // Permission gate: non-admin denied for toggle, on/off, and menu open.
            assertTrue(plugin.onCommand(user, null, "dialogui", new String[]{"debug"}));
            assertFalse(fx.engine.isDebugWireframe(user));
            assertEquals("No permission (dialogui.admin).", lastPlain(userMessages));
            userMessages.clear();
            assertTrue(plugin.onCommand(user, null, "dialogui", new String[]{"debug", "on"}));
            assertFalse(fx.engine.isDebugWireframe(user));
            assertEquals("No permission (dialogui.admin).", lastPlain(userMessages));
            userMessages.clear();
            assertTrue(plugin.onCommand(user, null, "dialogui", new String[]{"debug", "debug_menu"}));
            assertNull(fx.engine.activeMenuId(user));
            assertEquals("No permission (dialogui.admin).", lastPlain(userMessages));

            // Toggle (args length 1) for an admin player sender.
            adminMessages.clear();
            assertTrue(plugin.onCommand(admin, null, "dialogui", new String[]{"debug"}));
            assertTrue(fx.engine.isDebugWireframe(admin), "Admin /dialogui debug must toggle wireframe on");
            assertTrue(lastPlain(adminMessages).contains("Debug wireframe enabled"));
            adminMessages.clear();
            assertTrue(plugin.onCommand(admin, null, "dialogui", new String[]{"debug"}));
            assertFalse(fx.engine.isDebugWireframe(admin), "Second /dialogui debug must toggle wireframe off");
            assertTrue(lastPlain(adminMessages).contains("Debug wireframe disabled"));

            // on / off with explicit target player name resolved through online supplier.
            adminMessages.clear();
            assertTrue(plugin.onCommand(admin, null, "dialogui", new String[]{"debug", "on", "Alice"}));
            assertTrue(fx.engine.isDebugWireframe(alice));
            assertTrue(lastPlain(adminMessages).contains("enabled for Alice"));
            adminMessages.clear();
            assertTrue(plugin.onCommand(admin, null, "dialogui", new String[]{"debug", "off", "Alice"}));
            assertFalse(fx.engine.isDebugWireframe(alice));
            assertTrue(lastPlain(adminMessages).contains("disabled for Alice"));
            adminMessages.clear();
            assertTrue(plugin.onCommand(admin, null, "dialogui", new String[]{"debug", "on"}));
            assertTrue(fx.engine.isDebugWireframe(admin));
            adminMessages.clear();
            assertTrue(plugin.onCommand(admin, null, "dialogui", new String[]{"debug", "off"}));
            assertFalse(fx.engine.isDebugWireframe(admin));
            adminMessages.clear();
            assertTrue(plugin.onCommand(admin, null, "dialogui", new String[]{"debug", "on", "Nobody"}));
            assertEquals("Player not found.", lastPlain(adminMessages));

            // <menu> target: enables wireframe and opens the menu for the target player.
            adminMessages.clear();
            aliceMessages.clear();
            assertTrue(plugin.onCommand(admin, null, "dialogui", new String[]{"debug", "debug_menu", "Alice"}));
            assertTrue(fx.engine.isDebugWireframe(alice));
            assertEquals("debug_menu", fx.engine.activeMenuId(alice));
            assertNotNull(fx.platform.lastCanvas);
            assertTrue(fx.platform.lastCanvas.isDebugWireframe());
            assertTrue(plain(fx.platform.lastCanvas.compile()).contains("DEBUG-MENU"));
            assertTrue(lastPlain(adminMessages).contains("Debug wireframe enabled and opened menu 'debug_menu' for Alice"),
                "Unexpected menu debug message: " + lastPlain(adminMessages));
            adminMessages.clear();
            assertTrue(plugin.onCommand(admin, null, "dialogui", new String[]{"debug", "no_such_menu", "Alice"}));
            assertTrue(lastPlain(adminMessages).contains("Unknown DialogUI menu: no_such_menu"),
                "Unexpected unknown-menu message: " + lastPlain(adminMessages));

            // Tab completion: admin gate, on/off/menu options, player-name prefix, non-admin hidden.
            assertEquals(List.of("debug", "dev", "data"), plugin.onTabComplete(admin, null, "dialogui", new String[]{"d"}));
            assertTrue(plugin.onTabComplete(user, null, "dialogui", new String[]{"d"}).isEmpty());
            assertEquals(List.of("on", "off", "debug_menu"),
                plugin.onTabComplete(admin, null, "dialogui", new String[]{"debug", ""}));
            assertEquals(List.of("on", "off"),
                plugin.onTabComplete(admin, null, "dialogui", new String[]{"debug", "o"}));
            assertEquals(List.of("debug_menu"),
                plugin.onTabComplete(admin, null, "dialogui", new String[]{"debug", "d"}));
            assertTrue(plugin.onTabComplete(user, null, "dialogui", new String[]{"debug", ""}).isEmpty());
            assertEquals(List.of("Alice"),
                plugin.onTabComplete(admin, null, "dialogui", new String[]{"debug", "debug_menu", "Al"}));
            assertEquals(List.of("Alice"),
                plugin.onTabComplete(admin, null, "dialogui", new String[]{"debug", "debug_menu", "al"}),
                "Player-name tab completion must be case-insensitive");
            assertTrue(plugin.onTabComplete(admin, null, "dialogui", new String[]{"debug", "debug_menu", "zz"}).isEmpty());
            assertTrue(plugin.onTabComplete(user, null, "dialogui", new String[]{"debug", "debug_menu", "Al"}).isEmpty());
            assertTrue(plugin.onTabComplete(admin, null, "dialogui", new String[]{"debug", "missing", "Al"}).contains("Alice"));
        } finally {
            DialogUI.bind(null);
        }
    }

    // ---------- helpers ----------

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    private static String sig(SpriteAtlas atlas, Consumer<PixelCanvas> mutator) {
        PixelCanvas c = new PixelCanvas(atlas, 120, 40);
        mutator.accept(c);
        return c.fastSignature();
    }

    private static String lastPlain(List<Component> messages) {
        assertFalse(messages.isEmpty(), "Expected at least one message");
        return PlainTextComponentSerializer.plainText().serialize(messages.get(messages.size() - 1));
    }

    private static DialogUiPlugin allocatePlugin() {
        try {
            java.lang.reflect.Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            sun.misc.Unsafe unsafe = (sun.misc.Unsafe) f.get(null);
            return (DialogUiPlugin) unsafe.allocateInstance(DialogUiPlugin.class);
        } catch (Exception ex) {
            throw new AssertionError("Could not allocate headless DialogUiPlugin", ex);
        }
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

    private static Player fakeSenderPlayer(UUID id, String name, boolean admin, List<Component> messages) {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class, CommandSender.class}, (proxy, method, args) -> switch (method.getName()) {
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

    private record CompileCall(PixelCanvas canvas, List<Dialog> resolvedChildren) {}

    private static final class Platform implements DialogPlatform {
        PixelCanvas lastCanvas;
        final List<CompileCall> calls = new ArrayList<>();
        int compiles, shows, closes;

        @Override public Dialog compileCanvas(PixelCanvas canvas, boolean hideFooter) {
            return compileCanvas(canvas, hideFooter, List.of());
        }
        @Override public Dialog compileCanvas(PixelCanvas canvas, boolean hideFooter, List<Dialog> resolvedChildDialogs) {
            compiles++;
            lastCanvas = canvas;
            List<Dialog> resolved = resolvedChildDialogs == null ? List.of() : List.copyOf(resolvedChildDialogs);
            calls.add(new CompileCall(canvas, resolved));
            // Dialog has a Paper-server static initializer, so headless captures treat handles as null.
            return null;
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
            Logger logger = Logger.getLogger("NativeDialogTypesTest");
            plugin = (Plugin) Proxy.newProxyInstance(Plugin.class.getClassLoader(), new Class<?>[]{Plugin.class}, (proxy, method, args) -> switch (method.getName()) {
                case "getDataFolder" -> tmpDir.toFile();
                case "getConfig" -> cfg;
                case "getLogger" -> logger;
                case "getName" -> "NativeDialogTypesTestPlugin";
                case "isEnabled" -> true;
                case "reloadConfig" -> null;
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                case "toString" -> "NativeDialogTypesTestPlugin";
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

        Player newPlayer(String name, boolean admin, List<Component> messages) {
            return fakePlayer(UUID.randomUUID(), name, admin, messages);
        }
    }

    @Test
    void dialogBaseLifecycleControlsAndNativeActions() {
        YamlMenu lockedWait = YamlMenu.load(new StringReader("""
            id: locked_rules
            width: 220
            height: 80
            dialog_type: confirmation
            can_close_with_escape: false
            pause: true
            after_action: wait_for_response
            "yes":
              label: "Accept"
              action: "accept_rules"
            "no":
              label: "Leave"
              action: "decline_rules"
            """), "locked_rules");

        YamlMenu pausedDefault = YamlMenu.load(new StringReader("""
            id: paused_default
            width: 200
            height: 60
            pause: true
            """), "paused_default");

        // Minecraft client forbids pause: true combined with after-action: none
        assertThrows(IllegalArgumentException.class, () -> YamlMenu.load(new StringReader("""
            id: illegal_pause
            width: 200
            height: 60
            pause: true
            after-action: none
            """), "illegal_pause"));

        ResourcePackBuilder.BuiltPack built = ResourcePackBuilder.build(
            ResourcePackBuilder.Options.defaults(), null,
            List.of(lockedWait::contributeToAtlas, pausedDefault::contributeToAtlas), Map.of());
        SpriteAtlas atlas = built.atlas();

        PixelCanvas c1 = lockedWait.render(atlas, Map.of());
        assertFalse(c1.canCloseWithEscape());
        assertTrue(c1.pause());
        assertEquals(DialogAfterAction.WAIT_FOR_RESPONSE, c1.afterAction());

        PixelCanvas c2 = pausedDefault.render(atlas, Map.of());
        assertTrue(c2.canCloseWithEscape());
        assertTrue(c2.pause());
        assertEquals(DialogAfterAction.CLOSE, c2.afterAction());

        // Verify PaperDialogPlatform mapping + pause safety clamp
        assertEquals(DialogBase.DialogAfterAction.CLOSE, PaperDialogPlatform.toPaperAfterAction(DialogAfterAction.NONE, true));
        assertEquals(DialogBase.DialogAfterAction.NONE, PaperDialogPlatform.toPaperAfterAction(DialogAfterAction.NONE, false));
        assertEquals(DialogBase.DialogAfterAction.WAIT_FOR_RESPONSE, PaperDialogPlatform.toPaperAfterAction(DialogAfterAction.WAIT_FOR_RESPONSE, true));

        // Verify native static & dynamic button action classification
        PaperDialogPlatform.ClassifiedButtonAction.OpenUrl urlAction = assertInstanceOf(
            PaperDialogPlatform.ClassifiedButtonAction.OpenUrl.class,
            PaperDialogPlatform.classifyButtonAction("open_url:https://example.com/docs"));
        assertEquals("https://example.com/docs", urlAction.url());
        PaperDialogPlatform.ClassifiedButtonAction.CopyToClipboard copyAction = assertInstanceOf(
            PaperDialogPlatform.ClassifiedButtonAction.CopyToClipboard.class,
            PaperDialogPlatform.classifyButtonAction("copy:play.example.com"));
        assertEquals("play.example.com", copyAction.text());
        PaperDialogPlatform.ClassifiedButtonAction.SuggestCommand suggestAction = assertInstanceOf(
            PaperDialogPlatform.ClassifiedButtonAction.SuggestCommand.class,
            PaperDialogPlatform.classifyButtonAction("suggest:/warp spawn"));
        assertEquals("/warp spawn", suggestAction.command());
        PaperDialogPlatform.ClassifiedButtonAction.CommandTemplate tplAction = assertInstanceOf(
            PaperDialogPlatform.ClassifiedButtonAction.CommandTemplate.class,
            PaperDialogPlatform.classifyButtonAction("command_template:/say $(msg)"));
        assertEquals("/say $(msg)", tplAction.template());
        PaperDialogPlatform.ClassifiedButtonAction.CustomClick customAction = assertInstanceOf(
            PaperDialogPlatform.ClassifiedButtonAction.CustomClick.class,
            PaperDialogPlatform.classifyButtonAction("submit_form"));
        assertEquals("submit_form", customAction.actionId());
        assertThrows(IllegalArgumentException.class,
            () -> PaperDialogPlatform.classifyButtonAction("open_url:javascript:alert(1)"));
    }
}
