package dev.kowa.dialogui.bedrock;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.kowa.dialogui.api.ThemePalette;
import dev.kowa.dialogui.api.ThemeRegistry;
import dev.kowa.dialogui.menu.YamlMenu;
import dev.kowa.dialogui.pack.PackIO;
import dev.kowa.dialogui.pack.SpriteAtlas;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Compiles a deterministic companion Minecraft Bedrock Edition Resource Pack ({@code DialogUI-bedrock.mcpack})
 * containing pixel-exact JSON UI layouts ({@code ui/dialogui/*.json}), non-invasive {@code ui/server_form.json}
 * title-flag routing, shared 60 FPS client animations, and every sprite PNG from {@link SpriteAtlas}.
 */
public final class BedrockPackCompiler {

    public static final String PACK_FILENAME = "DialogUI-bedrock.mcpack";
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();
    private static final UUID HEADER_UUID = UUID.nameUUIDFromBytes("dialogui:bedrock:pack:header:v3.2".getBytes(StandardCharsets.UTF_8));
    private static final UUID MODULE_UUID = UUID.nameUUIDFromBytes("dialogui:bedrock:pack:module:v3.2".getBytes(StandardCharsets.UTF_8));
    private static final byte[] PACK_ICON_PNG = buildPackIconPng();
    private static final byte[] PANEL_9SLICE_PNG = PackIO.encodePng(PackIO.roundedBoxFillMask(16, 16));
    private static final byte[] SOLID_WHITE_PNG = PackIO.solidPng1x1(0xFFFFFFFF);

    public record BuiltBedrockPack(
        byte[] zipBytes,
        String sha1Hex,
        int fileCount,
        int patchVersion,
        Map<String, BedrockMenuJsonGenerator.MenuBlueprint> blueprints
    ) {
        public BuiltBedrockPack {
            blueprints = blueprints == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(blueprints));
        }

        public BedrockMenuJsonGenerator.MenuBlueprint blueprint(String menuId) {
            if (menuId == null) return null;
            return blueprints.get(menuId.trim().toLowerCase(Locale.ROOT));
        }

        public int jsonUiMenuCount() {
            int count = 0;
            for (BedrockMenuJsonGenerator.MenuBlueprint bp : blueprints.values()) {
                if (bp.jsonUiEligible()) count++;
            }
            return count;
        }
    }

    private BedrockPackCompiler() {}

    /** Builds a deterministic {@link BuiltBedrockPack} from the active {@link SpriteAtlas}, YAML menus, and themes. */
    public static BuiltBedrockPack build(SpriteAtlas atlas, Collection<YamlMenu> menus, ThemeRegistry themes) {
        Objects.requireNonNull(atlas, "atlas");
        ThemePalette defaultTheme = themes != null ? themes.defaultTheme() : ThemePalette.OBSIDIAN_CYAN;

        Map<String, BedrockMenuJsonGenerator.MenuBlueprint> blueprints = new LinkedHashMap<>();
        List<YamlMenu> sortedMenus = new ArrayList<>();
        if (menus != null) {
            for (YamlMenu m : menus) if (m != null) sortedMenus.add(m);
            sortedMenus.sort(Comparator.comparing(YamlMenu::id));
        }

        for (YamlMenu menu : sortedMenus) {
            if ("none".equalsIgnoreCase(menu.bedrockMode())) continue;
            ThemePalette menuTheme = defaultTheme;
            if (menu.themeId() != null && themes != null) {
                ThemePalette found = themes.getOrNull(menu.themeId());
                if (found != null) menuTheme = found;
            }
            try {
                BedrockMenuJsonGenerator.MenuBlueprint bp = BedrockMenuJsonGenerator.compileMenu(menu, atlas, menuTheme);
                blueprints.put(menu.id().toLowerCase(Locale.ROOT), bp);
            } catch (Throwable ignored) {
                // Individual malformed menu should never block pack compilation for other menus
            }
        }

        // Assemble sorted deterministic entry map
        TreeMap<String, byte[]> files = new TreeMap<>();
        files.put("pack_icon.png", PACK_ICON_PNG);
        files.put("textures/dialogui/panel_9slice.png", PANEL_9SLICE_PNG);
        files.put("textures/dialogui/solid_white.png", SOLID_WHITE_PNG);

        // Export non-mask sprites from SpriteAtlas so custom & built-in icons render natively on Bedrock
        for (SpriteAtlas.Sprite sp : atlas.allSprites().values()) {
            if (sp == null || sp.id() == null) continue;
            String id = sp.id();
            if (id.startsWith("hit_") || id.startsWith("wt_f_") || id.startsWith("wt_b_")
                    || id.startsWith("wt_s_") || id.startsWith("wt_r_") || id.startsWith("wb_")
                    || id.startsWith("px_") || id.startsWith("wt9_")) {
                continue;
            }
            byte[] png = sp.png();
            if ((png == null || png.length == 0) && sp.image() != null) {
                png = PackIO.encodePng(sp.image());
            }
            if (png != null && png.length > 0) {
                files.put("textures/dialogui/" + id + ".png", png);
            }
        }

        // UI definitions
        List<String> uiDefs = new ArrayList<>();
        uiDefs.add("ui/dialogui/_animations.json");
        files.put("ui/dialogui/_animations.json",
            BedrockMenuJsonGenerator.generateAnimationsJson().getBytes(StandardCharsets.UTF_8));

        for (BedrockMenuJsonGenerator.MenuBlueprint bp : blueprints.values()) {
            if (!bp.jsonUiEligible()) continue;
            String uiPath = "ui/dialogui/" + BedrockMenuJsonGenerator.sanitizeId(bp.menuId()) + ".json";
            uiDefs.add(uiPath);
            files.put(uiPath, bp.jsonContent().getBytes(StandardCharsets.UTF_8));
        }
        Collections.sort(uiDefs);

        Map<String, Object> uiDefsDoc = new LinkedHashMap<>();
        uiDefsDoc.put("ui_defs", uiDefs);
        files.put("ui/_ui_defs.json", GSON.toJson(uiDefsDoc).getBytes(StandardCharsets.UTF_8));

        String serverFormJson = BedrockMenuJsonGenerator.generateServerFormRouterJson(blueprints.values(), defaultTheme);
        files.put("ui/server_form.json", serverFormJson.getBytes(StandardCharsets.UTF_8));

        // Compute deterministic content hash for manifest version bump
        byte[] contentDigest = sha1(files);
        int patchVersion = (((contentDigest[0] & 0x7F) << 8) | (contentDigest[1] & 0xFF)) % 30000 + 1;

        String manifestJson = buildManifestJson(patchVersion, blueprints.size());
        files.put("manifest.json", manifestJson.getBytes(StandardCharsets.UTF_8));

        byte[] zipBytes = buildDeterministicZip(files);
        String finalSha1 = sha1Hex(zipBytes);
        return new BuiltBedrockPack(zipBytes, finalSha1, files.size(), patchVersion, blueprints);
    }

    /** Writes the compiled {@code DialogUI-bedrock.mcpack} into {@code targetDir} and returns the written path. */
    public static Path writeToDirectory(BuiltBedrockPack pack, Path targetDir) throws IOException {
        Objects.requireNonNull(pack, "pack");
        Objects.requireNonNull(targetDir, "targetDir");
        Files.createDirectories(targetDir);
        Path out = targetDir.resolve(PACK_FILENAME);
        Files.write(out, pack.zipBytes());
        return out;
    }

    private static String buildManifestJson(int patchVersion, int menuCount) {
        List<Integer> ver = List.of(3, 2, patchVersion);
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("name", "DialogUI Bedrock Parity Pack");
        header.put("description", "Auto-compiled pixel-exact JSON UI layouts for " + menuCount + " DialogUI menu(s) via Geyser.");
        header.put("uuid", HEADER_UUID.toString());
        header.put("version", ver);
        header.put("min_engine_version", List.of(1, 21, 0));

        Map<String, Object> module = new LinkedHashMap<>();
        module.put("type", "resources");
        module.put("uuid", MODULE_UUID.toString());
        module.put("version", ver);

        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("format_version", 2);
        manifest.put("header", header);
        manifest.put("modules", List.of(module));
        return GSON.toJson(manifest);
    }

    private static byte[] buildDeterministicZip(Map<String, byte[]> entries) {
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream(32768);
             ZipOutputStream zos = new ZipOutputStream(baos)) {
            zos.setLevel(6);
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                ZipEntry ze = new ZipEntry(e.getKey());
                ze.setTime(0L);
                zos.putNextEntry(ze);
                zos.write(e.getValue());
                zos.closeEntry();
            }
            zos.finish();
            return baos.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed writing Bedrock .mcpack ZIP", ex);
        }
    }

    private static byte[] sha1(Map<String, byte[]> entries) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                md.update(e.getKey().getBytes(StandardCharsets.UTF_8));
                md.update((byte) 0);
                md.update(e.getValue());
            }
            return md.digest();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String sha1Hex(byte[] data) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-1").digest(data);
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) sb.append(String.format(Locale.ROOT, "%02x", b & 0xFF));
            return sb.toString();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static byte[] buildPackIconPng() {
        BufferedImage img = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(0x111520));
        g.fillRoundRect(0, 0, 64, 64, 12, 12);
        g.setColor(new Color(0x4CC9F0));
        g.drawRoundRect(2, 2, 59, 59, 10, 10);
        int[] xs = {32, 50, 32, 14};
        int[] ys = {12, 32, 52, 32};
        g.setColor(new Color(0x4CC9F0));
        g.fillPolygon(xs, ys, 4);
        int[] ixs = {32, 42, 32, 22};
        int[] iys = {22, 32, 42, 32};
        g.setColor(new Color(0xF5C451));
        g.fillPolygon(ixs, iys, 4);
        g.dispose();
        return PackIO.encodePng(img);
    }
}
