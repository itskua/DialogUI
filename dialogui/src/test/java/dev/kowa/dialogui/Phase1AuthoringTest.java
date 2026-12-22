package dev.kowa.dialogui;

import dev.kowa.dialogui.api.ThemePalette;
import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.canvas.RichText;
import dev.kowa.dialogui.menu.MenuValidator;
import dev.kowa.dialogui.menu.YamlMenu;
import dev.kowa.dialogui.pack.DialogFonts;
import dev.kowa.dialogui.pack.ResourcePackBuilder;
import dev.kowa.dialogui.pack.SpriteAtlas;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class Phase1AuthoringTest {

    @Test
    void inlineRichTextSpansAlignmentWrapAndTruncation() {
        String yaml = """
            id: rich_test
            width: 300
            height: 120
            elements:
              - type: text
                x: 10
                y: 10
                color: "$text"
                text: "Cost: <$gold><b>250g</b><$text_muted> (Owned)"
              - type: text
                x: 150
                y: 30
                align: center
                color: "#FFFFFF"
                text: "<#FF0000>A<#00FF00>B"
              - type: text
                x: 10
                y: 50
                max-width: 50
                wrap: true
                line-height: 10
                color: "$text"
                text: "Hello <$primary>world wide</color> wrap"
              - type: text
                x: 10
                y: 90
                max-width: 48
                color: "$text"
                text: "Prefix <$gold>LongSuffixText"
              - type: text
                x: 10
                y: 105
                color: "$text"
                text: "Literal <Player> kept"
            """;

        YamlMenu menu = YamlMenu.load(new StringReader(yaml), "rich_test");
        SpriteAtlas atlas = ResourcePackBuilder.build(ResourcePackBuilder.Options.defaults(), null,
            List.of(menu::contributeToAtlas), Map.of()).atlas();
        Map<String, Object> state = new LinkedHashMap<>();
        state.put(ThemePalette.STATE_KEY, ThemePalette.OBSIDIAN_CYAN);
        PixelCanvas canvas = menu.render(atlas, state);

        List<PixelCanvas.TextDraw> row10 = canvas.textDraws().stream().filter(t -> t.y() == 10).toList();
        assertEquals(3, row10.size());
        assertEquals("Cost: ", row10.get(0).text());
        assertEquals(ThemePalette.OBSIDIAN_CYAN.text(), row10.get(0).colorRgb());
        assertFalse(row10.get(0).bold());
        assertEquals("250g", row10.get(1).text());
        assertEquals(ThemePalette.OBSIDIAN_CYAN.gold(), row10.get(1).colorRgb());
        assertTrue(row10.get(1).bold());
        assertEquals(10 + DialogFonts.measure("Cost: ", false), row10.get(1).x());
        assertEquals(" (Owned)", row10.get(2).text());
        assertEquals(ThemePalette.OBSIDIAN_CYAN.textMuted(), row10.get(2).colorRgb());
        assertFalse(row10.get(2).bold());

        // Centered multi-color spans
        List<PixelCanvas.TextDraw> row30 = canvas.textDraws().stream().filter(t -> t.y() == 30).toList();
        assertEquals(2, row30.size());
        assertEquals(0xFF0000, row30.get(0).colorRgb());
        assertEquals(0x00FF00, row30.get(1).colorRgb());
        int totalAB = DialogFonts.measure("A", false) + DialogFonts.measure("B", false);
        assertEquals(150 - totalAB / 2, row30.get(0).x());
        assertEquals(row30.get(0).x() + DialogFonts.measure("A", false), row30.get(1).x());

        // Wrapped rich spans across multiple lines
        List<PixelCanvas.TextDraw> wrapped = canvas.textDraws().stream().filter(t -> t.y() >= 50 && t.y() < 85).toList();
        assertTrue(wrapped.stream().map(PixelCanvas.TextDraw::y).distinct().count() >= 2);
        assertTrue(wrapped.stream().anyMatch(t -> t.colorRgb() == ThemePalette.OBSIDIAN_CYAN.primary()));

        // Truncated rich spans end with "..."
        List<PixelCanvas.TextDraw> row90 = canvas.textDraws().stream().filter(t -> t.y() == 90).toList();
        String joined90 = row90.stream().map(PixelCanvas.TextDraw::text).reduce("", String::concat);
        assertTrue(joined90.endsWith("..."), "Expected ellipsis, got: " + joined90);

        // Unknown angle tags remain literal
        List<PixelCanvas.TextDraw> row105 = canvas.textDraws().stream().filter(t -> t.y() == 105).toList();
        assertEquals(1, row105.size());
        assertEquals("Literal <Player> kept", row105.get(0).text());
    }

    @Test
    void widgetPropertyHarmonizationToneAndItemAlias() {
        String yaml = """
            id: harmonized_widgets
            width: 348
            height: 160
            default-click-sound: "minecraft:ui.button.click 0.5 1.1"
            default-open-sound: "none"
            elements:
              - type: box
                x: 8
                y: 8
                width: 120
                height: 36
                tone: danger
              - type: button
                x: 136
                y: 8
                width: 96
                height: 22
                label: "Upgrade"
                tone: gold
                action: "set_state:upgraded=true"
              - type: item_slot
                x: 8
                y: 54
                width: 160
                height: 36
                item: diamond_sword
                rarity: legendary
                badge: "+9"
            items:
              - item: golden_apple
                amount: 3
                description: "Restores health"
            """;

        YamlMenu menu = YamlMenu.load(new StringReader(yaml), "harmonized_widgets");
        assertEquals("minecraft:ui.button.click 0.5 1.1", menu.defaultClickSound());
        assertEquals("none", menu.defaultOpenSound());

        SpriteAtlas atlas = ResourcePackBuilder.build(ResourcePackBuilder.Options.defaults(), null,
            List.of(menu::contributeToAtlas), Map.of()).atlas();
        PixelCanvas canvas = menu.render(atlas, Map.of(ThemePalette.STATE_KEY, ThemePalette.OBSIDIAN_CYAN));

        assertTrue(canvas.spriteDraws().stream().anyMatch(sd -> sd.tintRgb() == ThemePalette.OBSIDIAN_CYAN.danger()));
        assertTrue(canvas.spriteDraws().stream().anyMatch(sd -> sd.tintRgb() == ThemePalette.OBSIDIAN_CYAN.gold()));
        assertTrue(canvas.textDraws().stream().anyMatch(td -> td.text().contains("Diamond Sword")));
        assertEquals(1, canvas.itemBodies().size());
    }

    @Test
    void menuValidatorCatchesTyposBoundsMissingSpritesAndBrokenTargets() {
        String yaml = """
            id: lint_demo
            widht: 348
            width: 348
            height: 120
            pause: true
            after-action: none
            elements:
              - type: sprite
                x: 10
                y: 200
                sprite: missing_banner_999
              - type: buttn
                x: 10
                y: 10
                label: "Go"
              - type: button
                x: 10
                y: 30
                width: 80
                height: 20
                label: "Nav"
                action: "open_menu:welcme"
            """;

        MenuValidator.Report report = MenuValidator.validate(
            new StringReader(yaml), "lint_demo", null, Set.of("welcome", "lint_demo"));

        assertTrue(report.hasErrors());
        assertTrue(report.hasWarnings());
        assertTrue(report.issues().stream().anyMatch(i -> "widht".equals(i.path()) && "width".equals(i.suggestion())));
        assertTrue(report.issues().stream().anyMatch(i -> "after-action".equals(i.path()) && i.severity() == MenuValidator.Severity.ERROR));
        assertTrue(report.issues().stream().anyMatch(i -> i.path().endsWith(".y") && i.severity() == MenuValidator.Severity.ERROR));
        assertTrue(report.issues().stream().anyMatch(i -> i.path().endsWith(".sprite")));
        assertTrue(report.issues().stream().anyMatch(i -> i.path().endsWith(".type") && "button".equals(i.suggestion())));
        assertTrue(report.issues().stream().anyMatch(i -> i.path().endsWith(".action") && "welcome".equals(i.suggestion())));
    }

    @Test
    void richTextTypewriterPreservesStyleTags() {
        List<RichText.Span> spans = RichText.parse("Hi <$gold>Hero</color>!", 0xFFFFFF, false, ThemePalette.OBSIDIAN_CYAN);
        List<RichText.Span> sliced = RichText.sliceVisibleChars(spans, 5);
        assertEquals(2, sliced.size());
        assertEquals("Hi ", sliced.get(0).text());
        assertEquals("He", sliced.get(1).text());
        assertEquals(ThemePalette.OBSIDIAN_CYAN.gold(), sliced.get(1).colorRgb());
    }
}
