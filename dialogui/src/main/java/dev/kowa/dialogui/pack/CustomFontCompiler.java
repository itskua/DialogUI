package dev.kowa.dialogui.pack;

import com.google.gson.Gson;
import net.kyori.adventure.key.Key;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.List;
import java.util.logging.Logger;
import java.util.stream.Stream;

/**
 * Compiles drop-in {@code .ttf} / {@code .otf} font files from {@code plugins/DialogUI/fonts/}
 * into crisp alpha-thresholded Minecraft bitmap font pages ({@code assets/dialogui/textures/font/cf_<id>.png})
 * and shifted font providers ({@code assets/dialogui/font/cf_<id>_0..8.json}) with exact advance tables.
 */
public final class CustomFontCompiler {

    public static final String DEFAULT_CHARSET = buildDefaultCharset();
    private static final int ALPHA_THRESHOLD = 112;
    private static final int COLS = 16;

    public record CompiledFont(
        String id,
        int pixelHeight,
        int spaceAdvance,
        byte[] sheetPng,
        Map<Integer, Integer> advances,
        String[] shiftedFontJsons,
        Key[] shiftedFontKeys
    ) {
        public int charWidth(char c, boolean bold) {
            if (c == ' ') return spaceAdvance;
            int adv = advances.getOrDefault((int) c, advances.getOrDefault((int) '?', Math.max(4, pixelHeight / 2)));
            return bold ? adv + 1 : adv;
        }

        public int measure(String text, boolean bold) {
            if (text == null || text.isEmpty()) return 0;
            int w = 0;
            for (int i = 0; i < text.length(); i++) w += charWidth(text.charAt(i), bold);
            return w;
        }

        public Key fontKey(int shift) {
            int s = Math.clamp(shift, 0, DialogFonts.LINE_HEIGHT - 1);
            return shiftedFontKeys[s];
        }
    }

    private CustomFontCompiler() {}

    public static String normalizeFontId(String raw) {
        if (raw == null) return "";
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        if (lower.endsWith(".ttf") || lower.endsWith(".otf")) lower = lower.substring(0, lower.length() - 4);
        StringBuilder sb = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_') sb.append(c);
            else if (c == '-' || c == ' ') sb.append('_');
        }
        return sb.toString();
    }

    /** Scans {@code fontsDir} for {@code .ttf} and {@code .otf} files and compiles each into a bitmap font. */
    public static Map<String, CompiledFont> loadDirectory(Path fontsDir, Set<Integer> extraCodepoints, Logger logger) {
        Map<String, CompiledFont> out = new LinkedHashMap<>();
        if (fontsDir == null || !Files.isDirectory(fontsDir)) return out;
        String charset = mergeCharset(DEFAULT_CHARSET, extraCodepoints);
        try (Stream<Path> walk = Files.list(fontsDir)) {
            List<Path> files = walk.filter(Files::isRegularFile)
                .filter(p -> {
                    String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
                    return n.endsWith(".ttf") || n.endsWith(".otf");
                })
                .sorted(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)))
                .toList();
            for (Path file : files) {
                String id = normalizeFontId(file.getFileName().toString());
                if (id.isEmpty()) continue;
                try (InputStream in = Files.newInputStream(file)) {
                    CompiledFont cf = compileStream(id, in, 8, charset);
                    out.put(id, cf);
                } catch (Exception ex) {
                    if (logger != null) logger.warning("Failed compiling custom font " + file.getFileName() + ": " + ex.getMessage());
                }
            }
        } catch (IOException ex) {
            if (logger != null) logger.warning("Failed scanning fonts directory: " + ex.getMessage());
        }
        return Collections.unmodifiableMap(out);
    }

    /** Compiles a TrueType/OpenType font stream into a packed bitmap sheet and shifted provider JSONs. */
    public static CompiledFont compileStream(String id, InputStream stream, int pixelHeight, String charset)
        throws IOException, FontFormatException {
        Font base = Font.createFont(Font.TRUETYPE_FONT, stream);
        return compileAwtFont(id, base, pixelHeight, charset);
    }

    /** Compiles an existing Java2D {@link Font} (useful for tests or system fonts) into a Minecraft bitmap font. */
    public static CompiledFont compileAwtFont(String rawId, Font baseFont, int rawPixelHeight, String charset) {
        String id = normalizeFontId(rawId);
        if (id.isEmpty()) throw new IllegalArgumentException("Font id must not be blank");
        if (baseFont == null) throw new IllegalArgumentException("Font must not be null");
        int pixelH = Math.clamp(rawPixelHeight <= 0 ? 8 : rawPixelHeight, 8, 16);
        int cell = Math.max(8, pixelH + 2);
        String chars = (charset == null || charset.isEmpty()) ? DEFAULT_CHARSET : charset;

        // Deduplicate non-space BMP codepoints
        List<Character> glyphs = new ArrayList<>(chars.length());
        Set<Character> seen = new HashSet<>();
        for (int i = 0; i < chars.length(); i++) {
            char c = chars.charAt(i);
            if (c <= ' ' || c == 127) continue;
            if (seen.add(c)) glyphs.add(c);
        }
        if (glyphs.isEmpty()) glyphs.add('?');

        int rows = Math.max(1, (glyphs.size() + COLS - 1) / COLS);
        BufferedImage sheet = new BufferedImage(COLS * cell, rows * cell, BufferedImage.TYPE_INT_ARGB);
        Font sized = baseFont.deriveFont(Font.PLAIN, (float) pixelH);

        BufferedImage scratch = new BufferedImage(cell, cell, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = scratch.createGraphics();
        g.setFont(sized);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
        FontMetrics fm = g.getFontMetrics();
        int baseline = Math.min(cell - 1, Math.max(1, fm.getAscent()));
        int spaceAdv = Math.max(3, Math.min(cell, fm.charWidth(' ')));

        Map<Integer, Integer> advances = new LinkedHashMap<>();
        advances.put((int) ' ', spaceAdv);
        int[] clearBuf = new int[cell * cell];

        for (int idx = 0; idx < glyphs.size(); idx++) {
            char ch = glyphs.get(idx);
            scratch.setRGB(0, 0, cell, cell, clearBuf, 0, cell);
            g.setColor(Color.WHITE);
            g.drawString(String.valueOf(ch), 0, baseline);

            int ox = (idx % COLS) * cell;
            int oy = (idx / COLS) * cell;
            int maxX = -1;
            for (int py = 0; py < cell; py++) {
                for (int px = 0; px < cell; px++) {
                    int alpha = (scratch.getRGB(px, py) >>> 24) & 0xFF;
                    if (alpha >= ALPHA_THRESHOLD) {
                        sheet.setRGB(ox + px, oy + py, 0xFFFFFFFF);
                        if (px > maxX) maxX = px;
                    }
                }
            }
            int adv = maxX >= 0 ? (maxX + 2) : Math.max(3, Math.min(cell, fm.charWidth(ch)));
            advances.put((int) ch, Math.clamp(adv, 2, cell + 1));
        }
        g.dispose();

        byte[] pngBytes = PackIO.encodePng(sheet);

        List<String> charRows = new ArrayList<>(rows);
        for (int r = 0; r < rows; r++) {
            StringBuilder row = new StringBuilder(COLS);
            for (int c = 0; c < COLS; c++) {
                int i = r * COLS + c;
                row.append(i < glyphs.size() ? glyphs.get(i) : '\0');
            }
            charRows.add(row.toString());
        }
        String charsJson = new Gson().toJson(charRows);
        String textureRef = DialogFonts.NAMESPACE + ":font/cf_" + id + ".png";
        String[] jsons = new String[DialogFonts.LINE_HEIGHT];
        Key[] keys = new Key[DialogFonts.LINE_HEIGHT];
        int baseAscent = Math.max(6, pixelH - 1);
        for (int s = 0; s < DialogFonts.LINE_HEIGHT; s++) {
            keys[s] = Key.key(DialogFonts.NAMESPACE, "cf_" + id + "_" + s);
            jsons[s] = "{\"providers\":[" + DialogFonts.spaceProviderJson()
                + ",{\"type\":\"space\",\"advances\":{\" \":" + spaceAdv + "}}"
                + ",{\"type\":\"bitmap\",\"file\":\"" + textureRef + "\",\"height\":" + pixelH
                + ",\"ascent\":" + (baseAscent - s) + ",\"chars\":" + charsJson + "}]}";
        }
        return new CompiledFont(id, pixelH, spaceAdv, pngBytes, Collections.unmodifiableMap(advances), jsons, keys);
    }

    /** Writes a compiled custom font's PNG sheet and shifted font JSON files into {@code pack}. */
    public static void writeToPack(PackIO pack, CompiledFont font) {
        if (pack == null || font == null) return;
        pack.put("assets/" + DialogFonts.NAMESPACE + "/textures/font/cf_" + font.id() + ".png", font.sheetPng());
        for (int s = 0; s < DialogFonts.LINE_HEIGHT; s++) {
            pack.put("assets/" + DialogFonts.NAMESPACE + "/font/cf_" + font.id() + "_" + s + ".json", font.shiftedFontJsons()[s]);
        }
    }

    private static String buildDefaultCharset() {
        StringBuilder sb = new StringBuilder(220);
        for (char c = 33; c <= 126; c++) sb.append(c);
        for (char c = 0x00A1; c <= 0x00FF; c++) {
            if (c == 0x00AD) continue;
            sb.append(c);
        }
        sb.append("★☆♥⚡✓✗→←▲▼•♦⚔⚙€™");
        return sb.toString();
    }

    private static String mergeCharset(String base, Set<Integer> extras) {
        if (extras == null || extras.isEmpty()) return base;
        StringBuilder sb = new StringBuilder(base);
        for (Integer cp : extras) {
            if (cp != null && cp >= 33 && cp <= 0xFFFF && !Character.isSurrogate((char) cp.intValue())) {
                sb.append((char) cp.intValue());
            }
        }
        return sb.toString();
    }
}
