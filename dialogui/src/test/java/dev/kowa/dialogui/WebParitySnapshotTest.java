package dev.kowa.dialogui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.kowa.dialogui.api.DialogViewport;
import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.menu.YamlMenu;
import dev.kowa.dialogui.pack.ResourcePackBuilder;
import dev.kowa.dialogui.pack.SpriteAtlas;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Generates deterministic Java PixelCanvas geometry snapshots for representative official examples
 * so the web/ TypeScript renderer parity test can assert exact 1:1 canvas dimensions, text coordinates,
 * and hitbox regions against the real Java engine.
 */
class WebParitySnapshotTest {

    private static final List<String> PARITY_MENUS = List.of(
        "welcome",
        "demo_layout",
        "demo_themes",
        "demo_widgets",
        "demo_overlays",
        "demo_skill_tree",
        "demo_rpg_quest",
        "demo_form"
    );

    @Test
    void exportAndValidateWebParitySnapshots() throws Exception {
        Path repoRoot = Path.of("").toAbsolutePath();
        if (repoRoot.getFileName() != null && "dialogui".equals(repoRoot.getFileName().toString())) {
            repoRoot = repoRoot.getParent();
        }
        Path examplesDir = repoRoot.resolve("dialogui/examples");
        Path welcomeFile = repoRoot.resolve("dialogui/src/main/resources/menus/welcome.yml");
        Path webSnapshotPath = repoRoot.resolve("web/src/engine/java-parity-snapshots.json");

        Map<String, Object> root = new LinkedHashMap<>();

        for (String id : PARITY_MENUS) {
            Path file = "welcome".equals(id) ? welcomeFile : examplesDir.resolve(id + ".yml");
            assertTrue(Files.exists(file), "Missing parity menu file: " + file);

            YamlMenu menu = YamlMenu.load(file);
            ResourcePackBuilder.BuiltPack built = ResourcePackBuilder.build(
                ResourcePackBuilder.Options.defaults(),
                null,
                List.of(menu::contributeToAtlas),
                Map.of()
            );
            SpriteAtlas atlas = built.atlas();

            Map<String, Object> perViewport = new LinkedHashMap<>();
            for (DialogViewport vp : List.of(DialogViewport.COMPACT, DialogViewport.WIDE)) {
                Map<String, Object> state = new LinkedHashMap<>(menu.stateDefaults());
                state.put("player", "ParityBot");
                state.put("tick", 20L);
                state.put("viewport", vp.id());
                String activeThemeId = menu.themeId() != null ? menu.themeId() : "obsidian_cyan";
                state.put("theme", activeThemeId);
                dev.kowa.dialogui.api.ThemePalette pal = dev.kowa.dialogui.api.ThemePalette.builtInOrNull(activeThemeId);
                if (pal != null) state.put(dev.kowa.dialogui.api.ThemePalette.STATE_KEY, pal);

                PixelCanvas canvas = menu.render(atlas, state);

                List<Map<String, Object>> texts = new ArrayList<>();
                for (PixelCanvas.TextDraw td : canvas.textDraws()) {
                    Map<String, Object> t = new LinkedHashMap<>();
                    t.put("text", td.text());
                    t.put("x", td.x());
                    t.put("y", td.y());
                    t.put("colorRgb", td.colorRgb());
                    t.put("micro", td.micro());
                    t.put("bold", td.bold());
                    t.put("shadow", td.shadow());
                    t.put("large", td.large());
                    texts.add(t);
                }

                List<Map<String, Object>> hitboxes = new ArrayList<>();
                for (PixelCanvas.HitRegion hr : canvas.hitRegions()) {
                    Map<String, Object> h = new LinkedHashMap<>();
                    h.put("x", hr.x());
                    h.put("y", hr.y());
                    h.put("w", hr.w());
                    h.put("h", hr.h());
                    h.put("actionId", hr.actionId());
                    hitboxes.add(h);
                }

                Map<String, Object> snap = new LinkedHashMap<>();
                snap.put("width", canvas.width());
                snap.put("height", canvas.height());
                snap.put("hideFooter", menu.hideFooterFor(vp));
                snap.put("spriteCount", canvas.spriteDraws().size());
                snap.put("texts", texts);
                snap.put("hitboxes", hitboxes);
                snap.put("inputCount", canvas.inputs().size());
                snap.put("itemBodyCount", canvas.itemBodies().size());
                snap.put("submitButtonCount", canvas.submitButtons().size());
                perViewport.put(vp.id(), snap);
            }
            root.put(id, perViewport);
        }

        assertEquals(PARITY_MENUS.size(), root.size());

        if (Files.isDirectory(webSnapshotPath.getParent())) {
            Gson gson = new GsonBuilder().setPrettyPrinting().create();
            Files.writeString(webSnapshotPath, gson.toJson(root) + "\n", StandardCharsets.UTF_8);
        }
    }
}
