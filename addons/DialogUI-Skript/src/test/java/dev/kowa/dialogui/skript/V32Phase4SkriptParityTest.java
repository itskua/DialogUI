package dev.kowa.dialogui.skript;

import ch.njol.skript.doc.Description;
import ch.njol.skript.doc.Name;
import ch.njol.skript.doc.Since;
import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.menu.YamlMenu;
import dev.kowa.dialogui.pack.ResourcePackBuilder;
import dev.kowa.dialogui.pack.SpriteAtlas;
import dev.kowa.dialogui.skript.elements.effects.*;
import dev.kowa.dialogui.skript.elements.expressions.*;
import dev.kowa.dialogui.skript.model.ScriptMenu;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Unit tests for DialogUI-Skript v3.2 Phase 4 parity elements and widget builders. */
class V32Phase4SkriptParityTest {

    @Test
    void newV32ElementsDeclareDocumentationAndAreRegisteredInModule() throws IOException {
        List<Class<?>> newElements = List.of(
            EffRunDialogAction.class,
            EffPushDialogMenu.class,
            EffPopDialogMenu.class,
            EffSetDialogElement.class,
            EffAddWidgetElement.class,
            ExprDialogInput.class,
            ExprDialogSession.class,
            ExprDialogGlobalState.class
        );
        String moduleStrings = classConstantStrings(DialogSkriptModule.class);
        for (Class<?> cls : newElements) {
            assertNotNull(cls.getAnnotation(Name.class), cls.getSimpleName() + " missing @Name");
            assertNotNull(cls.getAnnotation(Description.class), cls.getSimpleName() + " missing @Description");
            assertNotNull(cls.getAnnotation(Since.class), cls.getSimpleName() + " missing @Since");
            assertTrue(moduleStrings.contains(cls.getSimpleName()),
                "DialogSkriptModule must register " + cls.getSimpleName());
        }
    }

    @Test
    void scriptMenuCompilesAndRendersV32Widgets() {
        ScriptMenu menu = new ScriptMenu("skript_widgets", 360, 240);
        menu.setTheme("gilded_aether");
        menu.setStateDefault("enabled", true);
        menu.setStateDefault("volume", 50);

        menu.addWidgetElement("button", Map.of(
            "x", "12", "y", "12", "width", 110, "height", 20,
            "label", "Confirm", "variant", "gold", "action", "close", "id", "ok_btn"
        ));
        menu.addWidgetElement("toggle", Map.of(
            "x", "12", "y", "40", "width", 140, "key", "enabled", "label", "Alerts"
        ));
        menu.addWidgetElement("slider", Map.of(
            "x", "12", "y", "66", "width", 150, "key", "volume", "min", 0, "max", 100, "step", 10, "label", "Vol"
        ));
        menu.addWidgetElement("item_slot", Map.of(
            "x", "180", "y", "12", "material", "diamond", "rarity", "legendary", "badge", "+5"
        ));
        menu.addWidgetElement("radial_ring", Map.of(
            "x", "180", "y", "64", "value", "75", "max", 100, "size", 48, "label", "XP"
        ));
        menu.addWidgetElement("scroll_list", Map.of(
            "x", "12", "y", "120", "width", 200, "height", 96,
            "items", List.of(Map.of("label", "Alpha"), Map.of("label", "Beta"), Map.of("label", "Gamma"))
        ));

        YamlMenu compiled = menu.build();
        assertEquals("skript_widgets", compiled.id());
        assertEquals("gilded_aether", compiled.themeId());

        SpriteAtlas atlas = ResourcePackBuilder.build(
            new ResourcePackBuilder.Options(false, false, false),
            null,
            List.of(compiled::contributeToAtlas),
            Map.of()
        ).atlas();

        Map<String, Object> state = new LinkedHashMap<>(compiled.stateDefaults());
        PixelCanvas canvas = compiled.render(atlas, state);
        assertNotNull(canvas);
        assertTrue(canvas.textDraws().stream().anyMatch(td -> td.text().contains("Confirm")));
        assertTrue(canvas.textDraws().stream().anyMatch(td -> td.text().contains("Alpha")));
        assertFalse(canvas.hitRegions().isEmpty());
    }

    private static String classConstantStrings(Class<?> type) throws IOException {
        String resource = "/" + type.getName().replace('.', '/') + ".class";
        try (InputStream in = type.getResourceAsStream(resource)) {
            assertNotNull(in, "Missing compiled class resource " + resource);
            return new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
        }
    }
}
