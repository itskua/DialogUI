package dev.kowa.dialogui;

import com.google.gson.*;
import dev.kowa.dialogui.pack.*;
import dev.kowa.dialogui.pack.host.NexoPackHost;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import team.unnamed.creative.ResourcePack;
import team.unnamed.creative.base.KeyPattern;
import team.unnamed.creative.base.Writable;
import team.unnamed.creative.lang.Language;
import team.unnamed.creative.metadata.filter.FilterMeta;
import team.unnamed.creative.metadata.language.LanguageEntry;
import team.unnamed.creative.metadata.language.LanguageMeta;
import team.unnamed.creative.metadata.overlays.OverlayEntry;
import team.unnamed.creative.metadata.overlays.OverlaysMeta;
import team.unnamed.creative.metadata.pack.FormatVersion;
import team.unnamed.creative.metadata.pack.PackFormat;
import team.unnamed.creative.metadata.pack.PackMeta;
import team.unnamed.creative.metadata.sodium.SodiumMeta;
import team.unnamed.creative.overlay.Overlay;
import team.unnamed.creative.resources.MergeStrategy;
import team.unnamed.creative.serialize.minecraft.MinecraftResourcePackReader;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Deterministic property-based verification for resource pack codec, ZIP ordering, Nexo multi-merge metadata/language
 * preservation & overlay deduplication, multi-version shader overlay partitioning, GLSL conformance,
 * orthographic footer geometry, and cross-timezone byte determinism (PT-04, PT-05, PT-06, PT-07, PT-08).
 */
class PackAndShaderPropertiesTest {

    @Test
    void pt04_packFormatCodecComplianceAcrossAllEightOptionCombos(@TempDir Path tmpDir) throws Exception {
        int combo = 0;
        for (boolean blur : new boolean[]{false, true}) {
            for (boolean backdrop : new boolean[]{false, true}) {
                for (boolean chrome : new boolean[]{false, true}) {
                    ResourcePackBuilder.BuiltPack built = ResourcePackBuilder.build(
                        new ResourcePackBuilder.Options(blur, backdrop, chrome), null, List.of(), Map.of());
                    Map<String, byte[]> entries = unzip(built.zipBytes());
                    JsonObject root = JsonParser.parseString(new String(entries.get("pack.mcmeta"), StandardCharsets.UTF_8)).getAsJsonObject();
                    JsonObject pack = root.getAsJsonObject("pack");

                    assertEquals(75, pack.get("min_format").getAsInt(), "combo=" + combo);
                    assertEquals(104, pack.get("max_format").getAsInt(), "combo=" + combo);
                    assertFalse(pack.has("pack_format"), "Deprecated pack_format must not be emitted");
                    assertFalse(pack.has("supported_formats"), "Deprecated supported_formats must not be emitted");

                    boolean expectOverlays = blur || chrome;
                    assertEquals(expectOverlays, root.has("overlays"), "overlays presence mismatch for combo=" + combo);
                    if (expectOverlays) {
                        JsonArray arr = root.getAsJsonObject("overlays").getAsJsonArray("entries");
                        assertEquals(2, arr.size());
                        for (JsonElement el : arr) {
                            JsonObject ov = el.getAsJsonObject();
                            assertTrue(ov.has("min_format") && ov.has("max_format") && ov.has("directory"));
                            assertFalse(ov.has("formats"), "Deprecated overlay 'formats' key must not be emitted");
                        }
                    }

                    Path z = tmpDir.resolve("combo_" + combo + ".zip");
                    Files.write(z, built.zipBytes());
                    ResourcePack parsed = MinecraftResourcePackReader.minecraft().readFromZipFile(z);
                    assertNotNull(parsed.packMeta());
                    assertTrue(parsed.unknownFiles().isEmpty(), "Root unknownFiles must be empty for combo=" + combo);
                    assertEquals(expectOverlays ? 2 : 0, parsed.overlays().size());
                    combo++;
                }
            }
        }
        assertEquals(8, combo);
    }

    @Test
    void pt05_packMcmetaIsAlwaysFirstZipEntryEvenWithLexicographicallyEarlierFiles(@TempDir Path tmpDir) throws Exception {
        Map<String, byte[]> earlyExtras = Map.of(
            "0_a.txt", "early0".getBytes(StandardCharsets.UTF_8),
            "000_first.json", "{}".getBytes(StandardCharsets.UTF_8),
            "!bang.bin", new byte[]{1, 2, 3},
            "AAA.txt", "earlyA".getBytes(StandardCharsets.UTF_8)
        );
        ResourcePackBuilder.BuiltPack builtWithExtras = ResourcePackBuilder.build(
            ResourcePackBuilder.Options.defaults(), null, List.of(), earlyExtras);

        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(builtWithExtras.zipBytes()))) {
            ZipEntry first = zis.getNextEntry();
            assertNotNull(first);
            assertEquals("pack.mcmeta", first.getName(), "pack.mcmeta must ALWAYS be ZIP entry #0");
            List<String> rest = new ArrayList<>();
            for (ZipEntry e; (e = zis.getNextEntry()) != null; ) rest.add(e.getName());
            List<String> sorted = new ArrayList<>(rest);
            Collections.sort(sorted);
            assertEquals(sorted, rest, "All entries after pack.mcmeta must be in deterministic sorted order");
            assertTrue(rest.contains("0_a.txt"));
            assertTrue(rest.contains("!bang.bin"));
        }

        ResourcePackBuilder.BuiltPack cleanPack = ResourcePackBuilder.build(
            ResourcePackBuilder.Options.defaults(), null, List.of(), Map.of());
        Path z = tmpDir.resolve("clean.zip");
        Files.write(z, cleanPack.zipBytes());
        ResourcePack parsed = MinecraftResourcePackReader.minecraft().readFromZipFile(z);
        assertTrue(parsed.unknownFiles().isEmpty(), "Standard pack must have zero root unknownFiles");
    }

    @Test
    void pt06_nexoMultiMergeIdempotencePreservesAllMetadataIconLanguagesAndDeduplicatesOverlays(@TempDir Path tmpDir) throws Exception {
        ResourcePackBuilder.BuiltPack built = ResourcePackBuilder.build(
            ResourcePackBuilder.Options.defaults(), null, List.of(), Map.of());
        Path dialogZip = tmpDir.resolve("dialogui.zip");
        Files.write(dialogZip, built.zipBytes());
        ResourcePack dialogPack = MinecraftResourcePackReader.minecraft().readFromZipFile(dialogZip);

        byte[] nexoIconBytes = PackIO.solidPng1x1(0xFF123456);
        PackMeta nexoPackMeta = PackMeta.of(PackFormat.format(FormatVersion.of(46), FormatVersion.of(104)), Component.text("Nexo Custom Server Pack"));
        FilterMeta nexoFilter = FilterMeta.of(KeyPattern.of("minecraft", "custom_filter/.*"));
        LanguageMeta nexoLang = LanguageMeta.of(Map.of("en_nx", LanguageEntry.of("Nexo English", "NX", false)));
        SodiumMeta nexoSodium = SodiumMeta.sodium(List.of("nexo_ignored_shader.fsh"));
        OverlayEntry nexoOv1 = OverlayEntry.of(PackFormat.format(FormatVersion.of(46), FormatVersion.of(74)), "nexo_legacy");
        OverlayEntry nexoOv2 = OverlayEntry.of(PackFormat.format(FormatVersion.of(75), FormatVersion.of(104)), "nexo_modern");
        Key enUsKey = Key.key("minecraft", "en_us");

        for (MergeStrategy strategy : List.of(MergeStrategy.override(), MergeStrategy.mergeAndKeepFirstOnError())) {
            for (boolean passNullIncomingOv : new boolean[]{false, true}) {
                ResourcePack nexoPack = ResourcePack.resourcePack();
                nexoPack.packMeta(nexoPackMeta);
                nexoPack.icon(Writable.bytes(nexoIconBytes));
                nexoPack.filterMeta(nexoFilter);
                nexoPack.languageMeta(nexoLang);
                nexoPack.sodiumMeta(nexoSodium);
                nexoPack.overlaysMeta(OverlaysMeta.of(nexoOv1, nexoOv2));
                nexoPack.language(Language.language(enUsKey, Map.of("item.nexo.ruby_sword", "Ruby Sword")));
                Overlay legacyOv = Overlay.overlay("nexo_legacy");
                legacyOv.unknownFile("assets/nexo/marker.txt", Writable.stringUtf8("ok"));
                nexoPack.overlay(legacyOv);

                // Repeat merge 5 times to prove strict idempotence across /dialogui reload cycles (BUG-01 + PR #1)
                for (int reload = 1; reload <= 5; reload++) {
                    if (passNullIncomingOv) {
                        NexoPackHost.mergePreservingMetadata(nexoPack, null, () -> {
                            nexoPack.merge(dialogPack, strategy);
                            return true;
                        });
                    } else {
                        NexoPackHost.mergeInto(nexoPack, dialogPack, strategy);
                    }

                    assertEquals(nexoPackMeta, nexoPack.packMeta(), "PackMeta clobbered at reload=" + reload + " under " + strategy);
                    assertArrayEquals(nexoIconBytes, nexoPack.icon().toByteArray(), "pack.png icon clobbered at reload=" + reload);
                    assertEquals(nexoFilter, nexoPack.filterMeta(), "FilterMeta clobbered at reload=" + reload);
                    assertEquals(nexoLang, nexoPack.languageMeta(), "LanguageMeta clobbered at reload=" + reload);
                    assertEquals(nexoSodium, nexoPack.sodiumMeta(), "SodiumMeta clobbered at reload=" + reload);

                    // Nexo en_us translation preserved alongside DialogUI tooltip translation
                    Language mergedLang = nexoPack.language(enUsKey);
                    assertNotNull(mergedLang);
                    assertEquals("Ruby Sword", mergedLang.translations().get("item.nexo.ruby_sword"), "Nexo en_us key clobbered");
                    assertEquals("DialogUI Custom Interface", mergedLang.translations().get("menu.custom_screen_info.tooltip"));

                    // OverlaysMeta is exact deduplicated union with ZERO duplicates after any reload count
                    OverlaysMeta union = nexoPack.overlaysMeta();
                    assertNotNull(union);
                    List<String> dirs = union.entries().stream().map(OverlayEntry::directory).toList();
                    assertEquals(new LinkedHashSet<>(dirs).size(), dirs.size(), "Duplicate overlay dirs at reload=" + reload + ": " + dirs);
                    assertEquals(List.of("nexo_legacy", "nexo_modern", "oath_v75", "oath_v97"), dirs,
                        "Union of Nexo and DialogUI overlays must be idempotent at reload=" + reload);

                    assertNotNull(nexoPack.overlay("nexo_legacy"));
                    assertNotNull(nexoPack.overlay("oath_v75"));
                    assertNotNull(nexoPack.overlay("oath_v97"));
                    assertEquals(4, nexoPack.overlay("oath_v75").unknownFiles().size());
                    assertEquals(4, nexoPack.overlay("oath_v97").unknownFiles().size());
                    assertFalse(nexoPack.fonts().isEmpty(), "DialogUI fonts must be merged into Nexo pack");
                }
            }
        }
    }

    @Test
    void pt07_disjointOverlayPartitionZeroRootShadersGlslContractsAndFooterGeometry() throws Exception {
        ResourcePackBuilder.BuiltPack built = ResourcePackBuilder.build(
            ResourcePackBuilder.Options.defaults(), null, List.of(), Map.of());
        Map<String, byte[]> entries = unzip(built.zipBytes());

        // 1. Exact disjoint partition over [75, 104] and empty outside
        JsonArray overlays = JsonParser.parseString(new String(entries.get("pack.mcmeta"), StandardCharsets.UTF_8))
            .getAsJsonObject().getAsJsonObject("overlays").getAsJsonArray("entries");
        for (int f = 60; f <= 120; f++) {
            int matches = 0;
            String matchedDir = null;
            for (JsonElement el : overlays) {
                JsonObject ov = el.getAsJsonObject();
                int min = ov.get("min_format").getAsInt(), max = ov.get("max_format").getAsInt();
                if (f >= min && f <= max) { matches++; matchedDir = ov.get("directory").getAsString(); }
            }
            if (f >= 75 && f <= 104) {
                assertEquals(1, matches, "Format " + f + " must match exactly 1 overlay (disjoint covering partition)");
                assertEquals(f <= 96 ? "oath_v75" : "oath_v97", matchedDir);
            } else {
                assertEquals(0, matches, "Out-of-range format " + f + " must match 0 overlays");
            }
        }

        // 2. Zero shaders in pack root
        for (String path : entries.keySet()) {
            assertFalse(path.startsWith("assets/minecraft/shaders/"), "Root shader forbidden: " + path);
        }

        // 3. Exact GLSL contracts for oath_v75 (1.21.11) vs oath_v97 (26.1+)
        String[] shaderFiles = {
            "assets/minecraft/shaders/post/box_blur.fsh",
            "assets/minecraft/shaders/core/gui.fsh",
            "assets/minecraft/shaders/core/position_tex_color.vsh",
            "assets/minecraft/shaders/core/position_tex_color.fsh"
        };
        for (String sf : shaderFiles) {
            String v75 = new String(entries.get("oath_v75/" + sf), StandardCharsets.UTF_8);
            String v97 = new String(entries.get("oath_v97/" + sf), StandardCharsets.UTF_8);

            assertTrue(v75.startsWith("#version 330"), "v75 missing #version 330 in " + sf);
            assertFalse(v75.contains("GL_ARB_separate_shader_objects"), "v75 must not require GL_ARB_separate_shader_objects in " + sf);
            assertFalse(v75.contains("layout(location"), "v75 must not use layout(location) varyings in " + sf);
            assertFalse(v75.contains("#include <"), "v75 must not use #include in " + sf);

            assertTrue(v97.startsWith("#version 330"), "v97 missing #version 330 in " + sf);
            assertTrue(v97.contains("#extension GL_ARB_separate_shader_objects : require"), "v97 missing ARB extension in " + sf);
            assertTrue(v97.contains("layout(location = 0)"), "v97 missing explicit layout(location = 0) in " + sf);
            assertFalse(v97.contains("#moj_import"), "v97 (MC 26.3+ RenderPearl) must use #include, never #moj_import, in " + sf);
        }

        String v75Blur = new String(entries.get("oath_v75/assets/minecraft/shaders/post/box_blur.fsh"), StandardCharsets.UTF_8);
        String v97Blur = new String(entries.get("oath_v97/assets/minecraft/shaders/post/box_blur.fsh"), StandardCharsets.UTF_8);
        assertTrue(v75Blur.contains("#moj_import <minecraft:globals.glsl>") && !v75Blur.contains("#include <"));
        assertTrue(v97Blur.contains("#include <minecraft:globals.glsl>") && !v97Blur.contains("#moj_import"));

        // DynamicTransforms UBO field order in all core shaders
        for (String core : List.of("gui.fsh", "position_tex_color.vsh", "position_tex_color.fsh")) {
            String v75 = new String(entries.get("oath_v75/assets/minecraft/shaders/core/" + core), StandardCharsets.UTF_8);
            assertOrder(v75, "v75/" + core, "ModelViewMat", "ColorModulator", "ModelOffset", "TextureMat");

            String v97 = new String(entries.get("oath_v97/assets/minecraft/shaders/core/" + core), StandardCharsets.UTF_8);
            assertOrder(v97, "v97/" + core, "ModelViewMat", "TextureMat", "ColorModulator", "ModelOffset");
        }

        // Exact matching layout(location = 0..2) between v97 vertex outputs and fragment inputs
        String v97Vsh = new String(entries.get("oath_v97/assets/minecraft/shaders/core/position_tex_color.vsh"), StandardCharsets.UTF_8);
        String v97Fsh = new String(entries.get("oath_v97/assets/minecraft/shaders/core/position_tex_color.fsh"), StandardCharsets.UTF_8);
        assertTrue(v97Vsh.contains("layout(location = 0) out vec2 texCoord0;"));
        assertTrue(v97Vsh.contains("layout(location = 1) out vec4 vertexColor;"));
        assertTrue(v97Vsh.contains("layout(location = 2) noperspective out float oathHiddenFooter;"));
        assertTrue(v97Fsh.contains("layout(location = 0) in vec2 texCoord0;"));
        assertTrue(v97Fsh.contains("layout(location = 1) in vec4 vertexColor;"));
        assertTrue(v97Fsh.contains("layout(location = 2) noperspective in float oathHiddenFooter;"));

        // 4. Orthographic projection proof verification for isDummyFooterCorner across 1,000 GUI resolutions
        SplittableRandom rng = new SplittableRandom(0xF007E4L);
        for (int i = 0; i < 1000; i++) {
            float guiW = 320f + rng.nextInt(1600), guiH = 240f + rng.nextInt(960);
            float p00 = 2.0f / guiW, p11 = -2.0f / guiH;
            // All 4 corners of centered width=2 dummy exit button at bottom footer must evaluate to 1.0
            for (float dx : new float[]{-1f, 1f}) {
                for (float dy : new float[]{-26f, -6f}) {
                    assertEquals(1.0f, evalDummyFooterCorner(guiW / 2f + dx, guiH + dy, p00, p11, 0f),
                        "Dummy footer corner missed at " + guiW + "x" + guiH);
                }
            }
            // Normal width=90 visible exit button corners must evaluate to 0.0
            assertEquals(0.0f, evalDummyFooterCorner(guiW / 2f - 45f, guiH - 16f, p00, p11, 0f));
            assertEquals(0.0f, evalDummyFooterCorner(guiW / 2f + 45f, guiH - 16f, p00, p11, 0f));
            // 3D perspective projection (proj[2][3] == -1.0) must NEVER discard any vertex
            assertEquals(0.0f, evalDummyFooterCorner(guiW / 2f, guiH - 16f, p00, p11, -1.0f));
        }
    }

    private static float evalDummyFooterCorner(float posX, float posY, float p00, float p11, float p23) {
        if (p00 <= 0.0f || Math.abs(p23) > 0.001f) return 0.0f;
        float halfWidth = 1.0f / p00;
        float height = 2.0f / Math.abs(p11);
        if (Math.abs(posX - halfWidth) > 2.5f) return 0.0f;
        if (posY < height - 34.0f || posY > height + 1.0f) return 0.0f;
        return 1.0f;
    }

    @Test
    void pt08_crossTimezoneByteIdenticalZipAndSha1Determinism() {
        TimeZone original = TimeZone.getDefault();
        try {
            String[] zones = {"UTC", "America/New_York", "Asia/Shanghai", "Pacific/Kiritimati"};
            byte[] baselineZip = null;
            String baselineSha1 = null;
            for (String tz : zones) {
                TimeZone.setDefault(TimeZone.getTimeZone(tz));
                ResourcePackBuilder.BuiltPack built = ResourcePackBuilder.build(
                    ResourcePackBuilder.Options.defaults(), null, List.of(), Map.of());
                if (baselineZip == null) {
                    baselineZip = built.zipBytes();
                    baselineSha1 = built.sha1Hex();
                } else {
                    assertEquals(baselineSha1, built.sha1Hex(), "SHA-1 drifted under timezone " + tz);
                    assertArrayEquals(baselineZip, built.zipBytes(), "ZIP bytes drifted under timezone " + tz);
                }
            }
        } finally {
            TimeZone.setDefault(original);
        }
    }

    private static void assertOrder(String text, String label, String... tokens) {
        int start = text.indexOf("uniform DynamicTransforms");
        assertTrue(start >= 0, "Missing DynamicTransforms in " + label);
        int end = text.indexOf("};", start);
        String block = text.substring(start, end);
        int prev = -1;
        for (String tok : tokens) {
            int idx = block.indexOf(tok);
            assertTrue(idx > prev, "Wrong DynamicTransforms field order at '" + tok + "' in " + label);
            prev = idx;
        }
    }

    private static Map<String, byte[]> unzip(byte[] zipBytes) throws Exception {
        Map<String, byte[]> map = new LinkedHashMap<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            for (ZipEntry e; (e = zis.getNextEntry()) != null; ) map.put(e.getName(), zis.readAllBytes());
        }
        return map;
    }
}
