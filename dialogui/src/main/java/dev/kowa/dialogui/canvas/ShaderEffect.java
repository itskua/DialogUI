package dev.kowa.dialogui.canvas;

import java.util.Locale;

/**
 * 60 FPS client-side GPU core-shader effects supported by DialogUI's bundled
 * {@code position_tex_color} shaders ({@code oath_v75} for 1.21.11 and {@code oath_v97} for 26.1+).
 * <p>
 * Effects are transmitted with zero extra packets by encoding a reserved sentinel RGB triplet
 * ({@code 0xFE0100..0xFE013F}) carrying the 2-bit effect ID and a 4-bit nearest palette tint.
 * Normal UI colors never trigger shader animation.
 */
public enum ShaderEffect {
    NONE(0, "none"),
    SHIMMER(1, "shimmer"),
    PULSE(2, "pulse"),
    RAINBOW(3, "rainbow"),
    WAVE(4, "wave");

    public static final int SENTINEL_PREFIX = 0xFE0100;
    public static final int SENTINEL_MASK = 0xFFFFC0;

    /** 16-entry palette matching {@code dialogEffectPalette(int)} in {@code position_tex_color.vsh}. */
    public static final int[] PALETTE = {
        0xFFFFFF, // 0: white
        0xF5C451, // 1: gold
        0x4CC9F0, // 2: cyan
        0x52D17B, // 3: emerald
        0xB16EF5, // 4: violet
        0xE06C75, // 5: crimson
        0xF0A04B, // 6: amber
        0x7CC6FE, // 7: sky
        0xF472B6, // 8: rose
        0xA3E635, // 9: lime
        0x2DD4BF, // 10: teal
        0x818CF8, // 11: indigo
        0xCBD5E1, // 12: silver
        0xFDE68A, // 13: warm gold
        0x38BDF8, // 14: azure
        0x1E293B  // 15: dark slate
    };

    private final int id;
    private final String key;

    ShaderEffect(int id, String key) {
        this.id = id;
        this.key = key;
    }

    public int id() { return id; }
    public String key() { return key; }

    /** Parses a YAML effect string ({@code shimmer}, {@code pulse}, {@code rainbow}, {@code wave}); returns {@link #NONE} if blank/unknown. */
    public static ShaderEffect parse(String raw) {
        if (raw == null || raw.isBlank()) return NONE;
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "shimmer", "shine", "glint" -> SHIMMER;
            case "pulse", "breathe", "glow" -> PULSE;
            case "rainbow", "chroma", "prism" -> RAINBOW;
            case "wave", "wavy", "float" -> WAVE;
            default -> NONE;
        };
    }

    /** Encodes a base RGB tint with this shader effect into the sentinel RGB channel (or returns {@code baseRgb & 0xFFFFFF} for {@link #NONE}). */
    public static int encode(int baseRgb, ShaderEffect effect) {
        int clean = baseRgb & 0xFFFFFF;
        if (effect == null || effect == NONE) return clean;
        int effectBits = (effect.id - 1) & 0x3;
        int palIdx = nearestPaletteIndex(clean) & 0xF;
        return SENTINEL_PREFIX | (effectBits << 4) | palIdx;
    }

    /** Decodes the {@link ShaderEffect} from an RGB integer (returns {@link #NONE} for normal colors). */
    public static ShaderEffect decode(int rgb) {
        int clean = rgb & 0xFFFFFF;
        if ((clean & SENTINEL_MASK) != SENTINEL_PREFIX) return NONE;
        int code = (clean >> 4) & 0x3;
        return switch (code) {
            case 0 -> SHIMMER;
            case 1 -> PULSE;
            case 2 -> RAINBOW;
            case 3 -> WAVE;
            default -> NONE;
        };
    }

    /** Decodes the base palette RGB tint from an encoded sentinel RGB (or returns {@code rgb & 0xFFFFFF} if not encoded). */
    public static int decodeBaseRgb(int rgb) {
        int clean = rgb & 0xFFFFFF;
        if ((clean & SENTINEL_MASK) != SENTINEL_PREFIX) return clean;
        return PALETTE[clean & 0xF];
    }

    /** Finds the perceptually nearest entry in {@link #PALETTE}. */
    public static int nearestPaletteIndex(int rgb) {
        int r = (rgb >>> 16) & 0xFF;
        int g = (rgb >>> 8) & 0xFF;
        int b = rgb & 0xFF;
        int bestIdx = 0;
        long bestDist = Long.MAX_VALUE;
        for (int i = 0; i < PALETTE.length; i++) {
            int p = PALETTE[i];
            long dr = r - ((p >>> 16) & 0xFF);
            long dg = g - ((p >>> 8) & 0xFF);
            long db = b - (p & 0xFF);
            long dist = dr * dr * 3 + dg * dg * 4 + db * db * 2;
            if (dist < bestDist) {
                bestDist = dist;
                bestIdx = i;
            }
        }
        return bestIdx;
    }
}
