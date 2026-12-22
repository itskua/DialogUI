package dev.kowa.dialogui;

import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.menu.YamlMenu;
import dev.kowa.dialogui.pack.CustomFontCompiler;
import dev.kowa.dialogui.pack.DialogFonts;
import dev.kowa.dialogui.pack.ExtendedGlyphSheet;
import dev.kowa.dialogui.pack.ResourcePackBuilder;
import dev.kowa.dialogui.pack.SpriteAtlas;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.awt.*;
import java.io.StringReader;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class Phase3FontsTest {

    @AfterEach
    void resetCustomFonts() {
        DialogFonts.setCustomFonts(Map.of());
    }

    @Test
    void extendedSymbolsAndLatin1PassThroughWithExactMetricsAndPackSheet() {
        String sample = "★ Café ♥ ⚡ ✓ ✗ → ← ▲ ▼ ♦ ⚔ ⚙ € ™ naïve 🛡";
        String norm = DialogFonts.normalizeText(sample);
        assertFalse(norm.contains("?"), "Extended glyphs should not collapse to '?': " + norm);
        assertTrue(norm.contains("★"));
        assertTrue(norm.contains("Café"));
        assertTrue(norm.contains("⛨"));
        assertTrue(DialogFonts.measure(sample, false) > 40);
        assertTrue(ExtendedGlyphSheet.sheetPng().length > 100);
        assertTrue(DialogFonts.textFontJson(0).contains("ext_glyphs.png"));
    }

    @Test
    void customFontCompilerBuildsBitmapSheetAndWiresIntoPixelCanvas() {
        CustomFontCompiler.CompiledFont cf = CustomFontCompiler.compileAwtFont(
            "pixel_mono", new Font(Font.MONOSPACED, Font.PLAIN, 8), 8, "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789! ");
        assertEquals("pixel_mono", cf.id());
        assertTrue(cf.sheetPng().length > 50);
        assertEquals(DialogFonts.LINE_HEIGHT, cf.shiftedFontJsons().length);
        assertTrue(cf.shiftedFontJsons()[0].contains("cf_pixel_mono.png"));
        assertTrue(cf.measure("HELLO", false) > 0);

        DialogFonts.setCustomFonts(Map.of(cf.id(), cf));
        String yaml = """
            id: font_demo
            width: 240
            height: 60
            elements:
              - type: text
                x: 12
                y: 12
                font: pixel_mono
                text: "HELLO 123!"
            """;
        YamlMenu menu = YamlMenu.load(new StringReader(yaml), "font_demo");
        SpriteAtlas atlas = ResourcePackBuilder.build(ResourcePackBuilder.Options.defaults(), null,
            List.of(menu::contributeToAtlas), Map.of()).atlas();
        PixelCanvas canvas = menu.render(atlas, Map.of());
        assertEquals(1, canvas.textDraws().size());
        assertEquals("pixel_mono", canvas.textDraws().get(0).customFont());
        assertNotNull(canvas.compile());
    }
}
