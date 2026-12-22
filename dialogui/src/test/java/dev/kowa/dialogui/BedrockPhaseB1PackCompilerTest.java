package dev.kowa.dialogui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.kowa.dialogui.api.ThemePalette;
import dev.kowa.dialogui.api.ThemeRegistry;
import dev.kowa.dialogui.bedrock.BedrockMenuJsonGenerator;
import dev.kowa.dialogui.bedrock.BedrockPackCompiler;
import dev.kowa.dialogui.menu.YamlMenu;
import dev.kowa.dialogui.pack.ResourcePackBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verification tests for Phase B1 — Companion Bedrock .mcpack Compiler & JSON UI Generator.
 */
class BedrockPhaseB1PackCompilerTest {

    @Test
    void compilesDeterministicMcpackWithValidManifestServerFormRouterAndPixelExactMenuJson(@TempDir Path tmpDir) throws Exception {
        String shopYaml = """
            id: bedrock_shop
            title: "Server Shop"
            theme: obsidian_cyan
            width: 348
            height: 180
            elements:
              - type: box
                x: 8
                y: 8
                width: 332
                height: 26
                tone: elevated
                effect: shimmer
              - type: text
                x: 16
                y: 16
                text: "Welcome to Shop"
                color: "#4CC9F0"
                effect: wave
              - type: button
                x: 16
                y: 48
                width: 120
                height: 22
                label: "Buy Sword"
                variant: primary
                action: "chat:Bought Sword"
              - type: button
                x: 148
                y: 48
                width: 120
                height: 22
                label: "Close"
                variant: danger
                action: "close"
            """;

        String formYaml = """
            id: bedrock_form
            title: "Feedback"
            width: 300
            height: 120
            inputs:
              - type: text
                key: msg
                label: "Message"
            submit:
              - label: "Send"
                action: "chat:Sent {input:msg}"
            """;

        String disabledYaml = """
            id: java_only
            bedrock: none
            width: 200
            height: 80
            elements:
              - { type: text, x: 10, y: 10, text: "Java Only" }
            """;

        YamlMenu shopMenu = YamlMenu.load(new StringReader(shopYaml), "bedrock_shop");
        YamlMenu formMenu = YamlMenu.load(new StringReader(formYaml), "bedrock_form");
        YamlMenu disabledMenu = YamlMenu.load(new StringReader(disabledYaml), "java_only");

        ResourcePackBuilder.BuiltPack javaPack = ResourcePackBuilder.build(
            ResourcePackBuilder.Options.defaults(), null,
            List.of(shopMenu::contributeToAtlas, formMenu::contributeToAtlas, disabledMenu::contributeToAtlas),
            Map.of());

        ThemeRegistry themes = new ThemeRegistry();
        BedrockPackCompiler.BuiltBedrockPack packA = BedrockPackCompiler.build(
            javaPack.atlas(), List.of(shopMenu, formMenu, disabledMenu), themes);
        BedrockPackCompiler.BuiltBedrockPack packB = BedrockPackCompiler.build(
            javaPack.atlas(), List.of(disabledMenu, formMenu, shopMenu), themes);

        // 1. Deterministic SHA-1 regardless of input menu ordering
        assertEquals(packA.sha1Hex(), packB.sha1Hex(), "Bedrock .mcpack build must be 100% deterministic");
        assertArrayEquals(packA.zipBytes(), packB.zipBytes());
        assertEquals(1, packA.jsonUiMenuCount(), "Only bedrock_shop should emit a long_form JSON UI panel");
        assertNull(packA.blueprint("java_only"), "bedrock: none menus must be excluded");
        assertNotNull(packA.blueprint("bedrock_form"));
        assertFalse(packA.blueprint("bedrock_form").jsonUiEligible(), "Menus with inputs: should route to CustomForm");

        // 2. Verify blueprint button slot mapping
        BedrockMenuJsonGenerator.MenuBlueprint shopBp = packA.blueprint("bedrock_shop");
        assertNotNull(shopBp);
        assertTrue(shopBp.jsonUiEligible());
        assertEquals(348, shopBp.width());
        assertEquals(180, shopBp.height());
        assertEquals(2, shopBp.buttonSlots().size());
        assertEquals("Buy Sword", shopBp.buttonSlots().get(0).defaultLabel());
        assertEquals(16, shopBp.buttonSlots().get(0).x());
        assertEquals(48, shopBp.buttonSlots().get(0).y());
        assertEquals(120, shopBp.buttonSlots().get(0).w());
        assertEquals(22, shopBp.buttonSlots().get(0).h());
        assertEquals("chat:Bought Sword", shopBp.buttonSlots().get(0).actionId());
        assertEquals("Close", shopBp.buttonSlots().get(1).defaultLabel());

        // 3. Unzip and validate every JSON file in the .mcpack
        Map<String, byte[]> entries = unzip(packA.zipBytes());
        assertTrue(entries.containsKey("manifest.json"));
        assertTrue(entries.containsKey("pack_icon.png"));
        assertTrue(entries.containsKey("textures/dialogui/panel_9slice.png"));
        assertTrue(entries.containsKey("textures/dialogui/solid_white.png"));
        assertTrue(entries.containsKey("ui/_ui_defs.json"));
        assertTrue(entries.containsKey("ui/server_form.json"));
        assertTrue(entries.containsKey("ui/dialogui/_animations.json"));
        assertTrue(entries.containsKey("ui/dialogui/bedrock_shop.json"));
        assertFalse(entries.containsKey("ui/dialogui/bedrock_form.json"));

        // Validate manifest.json structure
        JsonObject manifest = JsonParser.parseString(str(entries.get("manifest.json"))).getAsJsonObject();
        assertEquals(2, manifest.get("format_version").getAsInt());
        assertEquals(3, manifest.getAsJsonObject("header").getAsJsonArray("version").size());
        assertEquals("resources", manifest.getAsJsonArray("modules").get(0).getAsJsonObject().get("type").getAsString());

        // Validate _ui_defs.json lists animations + bedrock_shop
        JsonObject uiDefs = JsonParser.parseString(str(entries.get("ui/_ui_defs.json"))).getAsJsonObject();
        String uiDefsStr = uiDefs.toString();
        assertTrue(uiDefsStr.contains("ui/dialogui/_animations.json"));
        assertTrue(uiDefsStr.contains("ui/dialogui/bedrock_shop.json"));

        // Validate server_form.json has non-invasive vanilla binding AND bedrock_shop route
        String serverFormStr = str(entries.get("ui/server_form.json"));
        JsonObject serverForm = JsonParser.parseString(serverFormStr).getAsJsonObject();
        assertEquals("server_form", serverForm.get("namespace").getAsString());
        assertTrue(serverFormStr.contains("default_long_form@common_dialogs.main_panel_no_buttons"));
        assertTrue(serverFormStr.contains(BedrockMenuJsonGenerator.TITLE_MARKER_PREFIX));
        assertTrue(serverFormStr.contains("dialogui_bedrock_shop.root_panel"));

        // Validate bedrock_shop.json has exact dimensions, form_buttons collection, and 60 FPS animations
        String shopJsonStr = str(entries.get("ui/dialogui/bedrock_shop.json"));
        JsonElement shopEl = JsonParser.parseString(shopJsonStr);
        assertTrue(shopEl.isJsonObject());
        assertTrue(shopJsonStr.contains("\"namespace\": \"dialogui_bedrock_shop\""));
        assertTrue(shopJsonStr.contains("\"collection_name\": \"form_buttons\""));
        assertTrue(shopJsonStr.contains("\"collection_index\": 0"));
        assertTrue(shopJsonStr.contains("\"collection_index\": 1"));
        assertTrue(shopJsonStr.contains("@dialogui_anims.fx_shimmer"));
        assertTrue(shopJsonStr.contains("@dialogui_anims.fx_wave"));
        assertTrue(shopJsonStr.contains("\"focus_enabled\": true"));

        // Validate writeToDirectory
        Path written = BedrockPackCompiler.writeToDirectory(packA, tmpDir);
        assertEquals(tmpDir.resolve(BedrockPackCompiler.PACK_FILENAME), written);
        assertTrue(Files.isRegularFile(written));
        assertArrayEquals(packA.zipBytes(), Files.readAllBytes(written));
    }

    private static String str(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static Map<String, byte[]> unzip(byte[] zipBytes) throws Exception {
        Map<String, byte[]> out = new LinkedHashMap<>();
        try (ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry ze;
            while ((ze = zin.getNextEntry()) != null) {
                out.put(ze.getName(), zin.readAllBytes());
            }
        }
        return out;
    }
}
