package dev.kowa.dialogui.pack;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.List;

/**
 * Built-in extended 8x8 bitmap glyph sheet providing crisp UI symbols
 * ({@code ★ ☆ ♥ ⚡ ✓ ✗ → ← ▲ ▼ ♦ ⚔ ⚙ ◀ ▶ € ™}) and Latin-1 accented characters ({@code À-ÿ})
 * across Minecraft 1.21.11-26.4 with zero external font files required.
 */
public final class ExtendedGlyphSheet {

    public static final String TEXTURE_PATH = "assets/" + DialogFonts.NAMESPACE + "/textures/font/ext_glyphs.png";
    private static final int COLS = 16;
    private static final int CELL = 8;

    private static final Map<Character, String[]> SYMBOL_ART = buildSymbolArt();
    private static final String ALL_CHARS;
    private static final byte[] SHEET_PNG;
    private static final Map<Character, Integer> ADVANCES;
    private static final List<String> CHAR_ROWS;

    static {
        StringBuilder chars = new StringBuilder(128);
        for (char c : SYMBOL_ART.keySet()) chars.append(c);
        // Add full Latin-1 accented block À..ÿ (0x00C0..0x00FF, skipping multiplication/division or keeping them!)
        for (char c = 0x00C0; c <= 0x00FF; c++) chars.append(c);
        // Add useful Latin-1 punctuation/currency
        String extras = "¡¢£¥©®°±¿";
        for (int i = 0; i < extras.length(); i++) chars.append(extras.charAt(i));
        ALL_CHARS = chars.toString();

        int rows = (ALL_CHARS.length() + COLS - 1) / COLS;
        BufferedImage sheet = new BufferedImage(COLS * CELL, rows * CELL, BufferedImage.TYPE_INT_ARGB);
        Map<Character, Integer> advMap = new LinkedHashMap<>();

        // Render Latin-1 characters cleanly via Java2D SansSerif 7px thresholded into 8x8 cells,
        // and pixel-exact hand-drawn matrices for UI symbols!
        BufferedImage scratch = new BufferedImage(CELL, CELL, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = scratch.createGraphics();
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 8));
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
        int[] clearBuf = new int[CELL * CELL];

        for (int idx = 0; idx < ALL_CHARS.length(); idx++) {
            char ch = ALL_CHARS.charAt(idx);
            int ox = (idx % COLS) * CELL;
            int oy = (idx / COLS) * CELL;
            String[] art = SYMBOL_ART.get(ch);
            int maxX = -1;
            if (art != null) {
                for (int y = 0; y < Math.min(CELL, art.length); y++) {
                    String row = art[y];
                    for (int x = 0; x < Math.min(CELL, row.length()); x++) {
                        if (row.charAt(x) == '#') {
                            sheet.setRGB(ox + x, oy + y, 0xFFFFFFFF);
                            if (x > maxX) maxX = x;
                        }
                    }
                }
                advMap.put(ch, maxX >= 0 ? Math.min(CELL, maxX + 2) : 6);
            } else {
                scratch.setRGB(0, 0, CELL, CELL, clearBuf, 0, CELL);
                g.setColor(Color.WHITE);
                g.drawString(String.valueOf(ch), 0, 7);
                for (int y = 0; y < CELL; y++) {
                    for (int x = 0; x < CELL; x++) {
                        if (((scratch.getRGB(x, y) >>> 24) & 0xFF) >= 96) {
                            sheet.setRGB(ox + x, oy + y, 0xFFFFFFFF);
                            if (x > maxX) maxX = x;
                        }
                    }
                }
                // Deterministic advance matching Latin base letter width (6px default, 4px for accented I/i/¡)
                advMap.put(ch, deterministicLatinAdvance(ch));
            }
        }
        g.dispose();

        SHEET_PNG = PackIO.encodePng(sheet);
        ADVANCES = Collections.unmodifiableMap(advMap);

        List<String> rowList = new ArrayList<>(rows);
        for (int r = 0; r < rows; r++) {
            StringBuilder row = new StringBuilder(COLS);
            for (int c = 0; c < COLS; c++) {
                int i = r * COLS + c;
                row.append(i < ALL_CHARS.length() ? ALL_CHARS.charAt(i) : '\0');
            }
            rowList.add(row.toString());
        }
        CHAR_ROWS = Collections.unmodifiableList(rowList);
    }

    private ExtendedGlyphSheet() {}

    public static boolean contains(char c) {
        return ADVANCES.containsKey(c);
    }

    public static int advance(char c) {
        return ADVANCES.getOrDefault(c, 6);
    }

    public static byte[] sheetPng() {
        return SHEET_PNG;
    }

    public static List<String> charRows() {
        return CHAR_ROWS;
    }

    private static int deterministicLatinAdvance(char c) {
        return switch (c) {
            case 'Ì', 'Í', 'Î', 'Ï', 'ì', 'í', 'î', 'ï', '¡' -> 4;
            case '°' -> 4;
            case 'Æ', 'æ', 'Œ', 'œ', '©', '®' -> 7;
            default -> 6;
        };
    }

    private static Map<Character, String[]> buildSymbolArt() {
        Map<Character, String[]> m = new LinkedHashMap<>();
        m.put('★', new String[]{
            "...#....",
            "...#....",
            "#######.",
            ".#####..",
            "..###...",
            ".##.##..",
            "#.....#.",
            "........"
        });
        m.put('☆', new String[]{
            "...#....",
            "..#.#...",
            "###.###.",
            ".#...#..",
            "..#.#...",
            ".#.#.#..",
            "#.....#.",
            "........"
        });
        m.put('♥', new String[]{
            "........",
            ".##.##..",
            "#######.",
            "#######.",
            ".#####..",
            "..###...",
            "...#....",
            "........"
        });
        m.put('⚡', new String[]{
            "...##...",
            "..##....",
            ".#####..",
            "...##...",
            "..##....",
            ".##.....",
            "#.......",
            "........"
        });
        m.put('✓', new String[]{
            "........",
            "......#.",
            ".....##.",
            "#...##..",
            "##.##...",
            ".###....",
            "..#.....",
            "........"
        });
        m.put('✗', new String[]{
            "........",
            "#.....#.",
            ".#...#..",
            "..#.#...",
            "...#....",
            "..#.#...",
            ".#...#..",
            "#.....#."
        });
        m.put('→', new String[]{
            "........",
            "....#...",
            ".....#..",
            "#######.",
            ".....#..",
            "....#...",
            "........",
            "........"
        });
        m.put('←', new String[]{
            "........",
            "..#.....",
            ".#......",
            "#######.",
            ".#......",
            "..#.....",
            "........",
            "........"
        });
        m.put('▲', new String[]{
            "........",
            "...#....",
            "..###...",
            ".#####..",
            "#######.",
            "........",
            "........",
            "........"
        });
        m.put('▼', new String[]{
            "........",
            "........",
            "#######.",
            ".#####..",
            "..###...",
            "...#....",
            "........",
            "........"
        });
        m.put('♦', new String[]{
            "...#....",
            "..###...",
            ".#####..",
            "#######.",
            ".#####..",
            "..###...",
            "...#....",
            "........"
        });
        m.put('⚔', new String[]{
            "#.....#.",
            "##...##.",
            ".##.##..",
            "..###...",
            ".##.##..",
            "##...##.",
            "#.#.#.#.",
            "........"
        });
        m.put('⚙', new String[]{
            "..#.#...",
            ".#####..",
            "##...##.",
            "##.#.##.",
            "##...##.",
            ".#####..",
            "..#.#...",
            "........"
        });
        m.put('⛨', new String[]{
            ".#####..",
            "#######.",
            "###.###.",
            "##...##.",
            ".#####..",
            "..###...",
            "...#....",
            "........"
        });
        m.put('◀', new String[]{
            "....#...",
            "...##...",
            "..###...",
            ".####...",
            "..###...",
            "...##...",
            "....#...",
            "........"
        });
        m.put('▶', new String[]{
            ".#......",
            ".##.....",
            ".###....",
            ".####...",
            ".###....",
            ".##.....",
            ".#......",
            "........"
        });
        m.put('€', new String[]{
            "..####..",
            ".#....#.",
            "#####...",
            ".#......",
            "#####...",
            ".#....#.",
            "..####..",
            "........"
        });
        m.put('™', new String[]{
            "###.#.#.",
            ".#..###.",
            ".#..#.#.",
            "........",
            "........",
            "........",
            "........",
            "........"
        });
        return Collections.unmodifiableMap(m);
    }
}
