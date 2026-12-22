package dev.kowa.dialogui.pack;

import com.google.gson.Gson;
import net.kyori.adventure.key.Key;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.IntUnaryOperator;

/** Unified font metrics &amp; pack definitions: O(1) SpaceFont table (-1024..+1024), shifted vanilla ASCII (t0..t8), 2x display ASCII (l0..l8), and pre-baked micro small-caps (m0..m8). */
public final class DialogFonts {

    public static final String NAMESPACE = "dialogui";
    public static final int LINE_HEIGHT = 9, MICRO_SPACE = 3, LARGE_HEIGHT = 16, LARGE_SPACE = 8;
    public static final Key SPACE_KEY = Key.key(NAMESPACE, "space");
    public static final String MICRO_TEXTURE_PATH = "assets/" + NAMESPACE + "/textures/font/micro_caps.png";

    private static final int BITS = 11, POS = 0xE000, NEG = 0xE020, RADIUS = 1024;
    private static final String[] SPACE_TABLE = new String[RADIUS * 2 + 1];
    private static final String SPACE_PROVIDER_JSON, SPACE_FONT_JSON;
    private static final int[] ASCII_ADV = {
        4,2,4,6,6,6,6,2,4,4,4,6,2,6,2,6, 6,6,6,6,6,6,6,6,6,6,2,2,5,6,5,6,
        7,6,6,6,6,6,6,6,6,4,6,6,6,6,6,6, 6,6,6,6,6,6,6,6,6,6,6,4,6,4,6,6,
        3,6,6,6,6,6,5,6,6,2,6,5,3,6,6,6, 6,6,6,6,4,6,6,6,6,6,6,4,2,4,7
    };
    private static final String MICRO_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789+-/%:.,!?()[]|'\"&·★☆◀▶<>";
    private static final byte[] MICRO_PNG = PackIO.readResourceBytes(DialogFonts.class, "/assets/micro_caps.png");
    private static final byte[] MICRO_ADV = new byte[128];
    private static final Key[] TEXT_KEYS = new Key[LINE_HEIGHT], MICRO_KEYS = new Key[LINE_HEIGHT], LARGE_KEYS = new Key[LINE_HEIGHT];
    private static final String[] TEXT_JSONS = new String[LINE_HEIGHT], MICRO_JSONS = new String[LINE_HEIGHT], LARGE_JSONS = new String[LINE_HEIGHT];
    private static volatile Map<String, CustomFontCompiler.CompiledFont> CUSTOM_FONTS = Map.of();

    static {
        for (int dx = -RADIUS; dx <= RADIUS; dx++) SPACE_TABLE[dx + RADIUS] = encodeSpace(dx);
        StringBuilder adv = new StringBuilder(512).append("{\"type\":\"space\",\"advances\":{");
        for (int b = 0; b < BITS; b++) {
            if (b > 0) adv.append(',');
            adv.append('"'); PackIO.appendUnicodeEscape(adv, POS + b); adv.append("\":").append(1 << b).append(",\"");
            PackIO.appendUnicodeEscape(adv, NEG + b); adv.append("\":").append(-(1 << b));
        }
        SPACE_PROVIDER_JSON = adv.append("}}").toString();
        SPACE_FONT_JSON = "{\"providers\":[" + SPACE_PROVIDER_JSON + "]}";

        BufferedImage sheet = PackIO.readPng(new ByteArrayInputStream(MICRO_PNG));
        for (int i = 0; i < MICRO_CHARS.length(); i++) {
            char ch = MICRO_CHARS.charAt(i);
            int ox = (i % 16) * 8, oy = (i / 16) * 8, right = 0;
            for (int y = 0; y < 8; y++) for (int x = 0; x < 8; x++) if ((sheet.getRGB(ox + x, oy + y) >>> 24) != 0 && x > right) right = x;
            if (ch < 128) MICRO_ADV[ch] = (byte) (right + 2);
        }
        MICRO_ADV[' '] = MICRO_SPACE;

        String asciiJson = new String(PackIO.readResourceBytes(DialogFonts.class, "/assets/ascii_rows.json"), StandardCharsets.UTF_8).trim();
        List<String> mRows = new ArrayList<>();
        for (int i = 0; i < MICRO_CHARS.length(); i += 16) {
            String chunk = MICRO_CHARS.substring(i, Math.min(MICRO_CHARS.length(), i + 16));
            mRows.add(chunk + "\0".repeat(16 - chunk.length()));
        }
        String microJson = new Gson().toJson(mRows);
        String extJson = new Gson().toJson(ExtendedGlyphSheet.charRows());
        for (int s = 0; s < LINE_HEIGHT; s++) {
            TEXT_KEYS[s] = Key.key(NAMESPACE, "t" + s); MICRO_KEYS[s] = Key.key(NAMESPACE, "m" + s); LARGE_KEYS[s] = Key.key(NAMESPACE, "l" + s);
            TEXT_JSONS[s] = "{\"providers\":[" + SPACE_PROVIDER_JSON + ",{\"type\":\"space\",\"advances\":{\" \":4}},"
                + "{\"type\":\"bitmap\",\"file\":\"minecraft:font/ascii.png\",\"height\":8,\"ascent\":" + (7 - s) + ",\"chars\":" + asciiJson + "},"
                + "{\"type\":\"bitmap\",\"file\":\"" + NAMESPACE + ":font/ext_glyphs.png\",\"height\":8,\"ascent\":" + (7 - s) + ",\"chars\":" + extJson + "}]}";
            MICRO_JSONS[s] = "{\"providers\":[" + SPACE_PROVIDER_JSON + ",{\"type\":\"space\",\"advances\":{\" \":" + MICRO_SPACE + "}},"
                + "{\"type\":\"bitmap\",\"file\":\"" + NAMESPACE + ":font/micro_caps.png\",\"height\":8,\"ascent\":" + (7 - s) + ",\"chars\":" + microJson + "}]}";
            LARGE_JSONS[s] = "{\"providers\":[" + SPACE_PROVIDER_JSON + ",{\"type\":\"space\",\"advances\":{\" \":" + LARGE_SPACE + "}},"
                + "{\"type\":\"bitmap\",\"file\":\"minecraft:font/ascii.png\",\"height\":" + LARGE_HEIGHT + ",\"ascent\":" + (7 - s) + ",\"chars\":" + asciiJson + "},"
                + "{\"type\":\"bitmap\",\"file\":\"" + NAMESPACE + ":font/ext_glyphs.png\",\"height\":" + LARGE_HEIGHT + ",\"ascent\":" + (7 - s) + ",\"chars\":" + extJson + "}]}";
        }
    }

    private DialogFonts() {}

    public static String space(int dx) {
        if (dx >= -RADIUS && dx <= RADIUS) return SPACE_TABLE[dx + RADIUS];
        if (dx <= -(1 << BITS) || dx >= (1 << BITS)) throw new IllegalArgumentException("Horizontal cursor offset out of range: " + dx);
        return encodeSpace(dx);
    }

    private static String encodeSpace(int dx) {
        if (dx == 0) return "";
        int base = dx > 0 ? POS : NEG, n = dx < 0 ? -dx : dx, len = 0;
        char[] buf = new char[BITS];
        for (int b = BITS - 1; b >= 0; b--) if ((n & (1 << b)) != 0) buf[len++] = (char) (base + b);
        return new String(buf, 0, len);
    }

    private static int checkShift(int s) { if (s < 0 || s >= LINE_HEIGHT) throw new IllegalArgumentException("Shift out of range [0,8]: " + s); return s; }
    public static String spaceProviderJson() { return SPACE_PROVIDER_JSON; }
    public static String spaceFontJson() { return SPACE_FONT_JSON; }
    public static Key textKey(int shift) { return TEXT_KEYS[checkShift(shift)]; }
    public static Key microKey(int shift) { return MICRO_KEYS[checkShift(shift)]; }
    public static Key largeKey(int shift) { return LARGE_KEYS[checkShift(shift)]; }
    public static String textFontJson(int shift) { return TEXT_JSONS[checkShift(shift)]; }
    public static String microFontJson(int shift) { return MICRO_JSONS[checkShift(shift)]; }
    public static String largeFontJson(int shift) { return LARGE_JSONS[checkShift(shift)]; }
    public static byte[] microSheetPng() { return MICRO_PNG; }
    public static byte[] extGlyphSheetPng() { return ExtendedGlyphSheet.sheetPng(); }

    public static void setCustomFonts(Map<String, CustomFontCompiler.CompiledFont> fonts) {
        CUSTOM_FONTS = fonts == null || fonts.isEmpty() ? Map.of() : Map.copyOf(fonts);
    }

    public static CustomFontCompiler.CompiledFont customFont(String id) {
        if (id == null || id.isBlank()) return null;
        return CUSTOM_FONTS.get(CustomFontCompiler.normalizeFontId(id));
    }

    public static Set<String> customFontIds() { return CUSTOM_FONTS.keySet(); }

    public static char normalizeTextChar(char c) {
        if ((c >= 32 && c <= 126) || c == '\u2219') return c;
        if (c < 32 || c == 127) return 0;
        if (c == '\u00b7' || c == '\u2022') return '\u2219';
        if (ExtendedGlyphSheet.contains(c)) return c;
        return switch (c) { case '\u2014', '\u2013' -> '-'; case '\u2018', '\u2019' -> '\''; case '\u201c', '\u201d' -> '"'; default -> '?'; };
    }

    public static String normalizeText(String text) {
        if (text == null || text.isEmpty()) return "";
        if (text.contains("\uD83D\uDEE1")) text = text.replace("\uD83D\uDEE1", "\u26E8");
        return mapChars(text, c -> normalizeTextChar((char) c));
    }
    public static String normalizeMicroText(String text) { return mapChars(text, c -> normalizeMicro((char) c)); }

    private static String mapChars(String text, IntUnaryOperator fn) {
        if (text == null || text.isEmpty()) return "";
        StringBuilder sb = null;
        for (int i = 0, n = text.length(); i < n; i++) {
            char c = text.charAt(i), m = (char) fn.applyAsInt(c);
            if (m != c) {
                if (sb == null) { sb = new StringBuilder(n); sb.append(text, 0, i); }
                if (m != 0) sb.append(m);
            } else if (sb != null) sb.append(c);
        }
        return sb == null ? text : sb.toString();
    }

    public static int charWidth(char c, boolean bold) {
        char m = normalizeTextChar(c); if (m == 0) return 0;
        int base = (m >= 32 && m <= 126) ? ASCII_ADV[m - 32]
            : (ExtendedGlyphSheet.contains(m) ? ExtendedGlyphSheet.advance(m) : 2);
        return (bold && m != ' ') ? base + 1 : base;
    }

    public static int largeCharWidth(char c, boolean bold) {
        char m = normalizeTextChar(c); if (m == 0) return 0;
        if (m == ' ') return LARGE_SPACE;
        int base = (m >= 32 && m <= 126) ? ((ASCII_ADV[m - 32] - 1) * 2 + 1)
            : (ExtendedGlyphSheet.contains(m) ? ((ExtendedGlyphSheet.advance(m) - 1) * 2 + 1) : 3);
        return bold ? base + 1 : base;
    }

    public static int measure(String text, boolean bold) { if (text == null) return 0; int w = 0; for (int i = 0; i < text.length(); i++) w += charWidth(text.charAt(i), bold); return w; }

    public static int measureLarge(String text, boolean bold) { if (text == null) return 0; int w = 0; for (int i = 0; i < text.length(); i++) w += largeCharWidth(text.charAt(i), bold); return w; }

    public static String truncateLarge(String text, int maxWidth, boolean bold) {
        if (maxWidth <= 0) return "";
        String s = normalizeText(text); if (measureLarge(s, bold) <= maxWidth) return s;
        int ell = measureLarge("..", bold), limit = ell <= maxWidth ? maxWidth - ell : maxWidth, w = 0;
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) { int cw = largeCharWidth(s.charAt(i), bold); if (w + cw > limit) break; sb.append(s.charAt(i)); w += cw; }
        return ell <= maxWidth ? sb.append("..").toString() : sb.toString();
    }

    public static List<String> wrapLarge(String text, int maxWidth, boolean bold) {
        if (maxWidth <= 0) throw new IllegalArgumentException("maxWidth must be > 0: " + maxWidth);
        if (text == null) return List.of();
        List<String> lines = new ArrayList<>();
        int len = text.length(), lineStart = 0;
        for (int pos = 0; pos <= len; pos++) {
            if (pos < len && text.charAt(pos) != '\n') continue;
            String p = normalizeText(text.substring(lineStart, pos)).trim();
            lineStart = pos + 1;
            if (p.isEmpty()) { lines.add(""); continue; }
            StringBuilder cur = new StringBuilder(); int curW = 0;
            int plen = p.length(), wi = 0;
            while (wi < plen) {
                while (wi < plen && p.charAt(wi) == ' ') wi++;
                if (wi >= plen) break;
                int wend = wi;
                while (wend < plen && p.charAt(wend) != ' ') wend++;
                String word = p.substring(wi, wend);
                wi = wend;
                int ww = measureLarge(word, bold);
                if (!cur.isEmpty() && curW + LARGE_SPACE + ww <= maxWidth) { cur.append(' ').append(word); curW += LARGE_SPACE + ww; continue; }
                if (!cur.isEmpty()) { lines.add(cur.toString()); cur.setLength(0); curW = 0; }
                if (ww <= maxWidth) { cur.append(word); curW = ww; continue; }
                for (int i = 0; i < word.length(); i++) {
                    char ch = word.charAt(i); int cw = largeCharWidth(ch, bold);
                    if (!cur.isEmpty() && curW + cw > maxWidth) { lines.add(cur.toString()); cur.setLength(0); curW = 0; }
                    cur.append(ch); curW += cw;
                }
            }
            if (!cur.isEmpty()) lines.add(cur.toString());
        }
        return lines;
    }

    public static String truncate(String text, int maxWidth, boolean bold) {
        if (maxWidth <= 0) return "";
        String s = normalizeText(text); if (measure(s, bold) <= maxWidth) return s;
        int ell = measure("..", bold), limit = ell <= maxWidth ? maxWidth - ell : maxWidth, w = 0;
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) { int cw = charWidth(s.charAt(i), bold); if (w + cw > limit) break; sb.append(s.charAt(i)); w += cw; }
        return ell <= maxWidth ? sb.append("..").toString() : sb.toString();
    }

    public static List<String> wrap(String text, int maxWidth, boolean bold) {
        if (maxWidth <= 0) throw new IllegalArgumentException("maxWidth must be > 0: " + maxWidth);
        if (text == null) return List.of();
        List<String> lines = new ArrayList<>();
        int len = text.length(), lineStart = 0;
        for (int pos = 0; pos <= len; pos++) {
            if (pos < len && text.charAt(pos) != '\n') continue;
            String p = normalizeText(text.substring(lineStart, pos)).trim();
            lineStart = pos + 1;
            if (p.isEmpty()) { lines.add(""); continue; }
            StringBuilder cur = new StringBuilder(); int curW = 0;
            int plen = p.length(), wi = 0;
            while (wi < plen) {
                while (wi < plen && p.charAt(wi) == ' ') wi++;
                if (wi >= plen) break;
                int wend = wi;
                while (wend < plen && p.charAt(wend) != ' ') wend++;
                String word = p.substring(wi, wend);
                wi = wend;
                int ww = measure(word, bold);
                if (!cur.isEmpty() && curW + 4 + ww <= maxWidth) { cur.append(' ').append(word); curW += 4 + ww; continue; }
                if (!cur.isEmpty()) { lines.add(cur.toString()); cur.setLength(0); curW = 0; }
                if (ww <= maxWidth) { cur.append(word); curW = ww; continue; }
                for (int i = 0; i < word.length(); i++) {
                    char ch = word.charAt(i); int cw = charWidth(ch, bold);
                    if (!cur.isEmpty() && curW + cw > maxWidth) { lines.add(cur.toString()); cur.setLength(0); curW = 0; }
                    cur.append(ch); curW += cw;
                }
            }
            if (!cur.isEmpty()) lines.add(cur.toString());
        }
        return lines;
    }

    public static char normalizeMicro(char c) {
        if (c < 32 || c == 127) return 0;
        if (c >= 'a' && c <= 'z') c = (char) (c - 32);
        if (c < 128) return MICRO_ADV[c] != 0 ? c : ' ';
        return switch (c) { case '\u00b7', '\u2022', '\u2219' -> '\u00b7'; case '\u2014', '\u2013' -> '-'; case '\u2605', '\u2606', '\u25c0', '\u25b6' -> c; default -> ' '; };
    }

    public static int microCharAdvance(char c) { char n = normalizeMicro(c); return n == 0 ? 0 : (n < 128 ? MICRO_ADV[n] : (n == '\u00b7' ? 2 : (n == '\u2605' || n == '\u2606' ? 6 : 4))); }
    public static int measureMicro(String text) { if (text == null) return 0; int w = 0; for (int i = 0; i < text.length(); i++) w += microCharAdvance(text.charAt(i)); return w; }

    public static String truncateMicro(String text, int maxWidth) {
        if (maxWidth <= 0) return "";
        String s = normalizeMicroText(text);
        if (measureMicro(s) <= maxWidth) return s;
        int ell = measureMicro(".."), limit = ell <= maxWidth ? maxWidth - ell : maxWidth, w = 0;
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            int cw = microCharAdvance(s.charAt(i));
            if (w + cw > limit) break;
            sb.append(s.charAt(i));
            w += cw;
        }
        return ell <= maxWidth ? sb.append("..").toString() : sb.toString();
    }

    public static List<String> wrapMicro(String text, int maxWidth) {
        if (maxWidth <= 0) throw new IllegalArgumentException("maxWidth must be > 0: " + maxWidth);
        if (text == null) return List.of();
        List<String> lines = new ArrayList<>();
        int len = text.length(), lineStart = 0;
        for (int pos = 0; pos <= len; pos++) {
            if (pos < len && text.charAt(pos) != '\n') continue;
            String p = normalizeMicroText(text.substring(lineStart, pos)).trim();
            lineStart = pos + 1;
            if (p.isEmpty()) { lines.add(""); continue; }
            StringBuilder cur = new StringBuilder(); int curW = 0;
            int plen = p.length(), wi = 0;
            while (wi < plen) {
                while (wi < plen && p.charAt(wi) == ' ') wi++;
                if (wi >= plen) break;
                int wend = wi;
                while (wend < plen && p.charAt(wend) != ' ') wend++;
                String word = p.substring(wi, wend);
                wi = wend;
                int ww = measureMicro(word);
                if (!cur.isEmpty() && curW + MICRO_SPACE + ww <= maxWidth) { cur.append(' ').append(word); curW += MICRO_SPACE + ww; continue; }
                if (!cur.isEmpty()) { lines.add(cur.toString()); cur.setLength(0); curW = 0; }
                if (ww <= maxWidth) { cur.append(word); curW = ww; continue; }
                for (int i = 0; i < word.length(); i++) {
                    char ch = word.charAt(i); int cw = microCharAdvance(ch);
                    if (!cur.isEmpty() && curW + cw > maxWidth) { lines.add(cur.toString()); cur.setLength(0); curW = 0; }
                    cur.append(ch); curW += cw;
                }
            }
            if (!cur.isEmpty()) lines.add(cur.toString());
        }
        return lines;
    }
}
