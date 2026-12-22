package dev.kowa.dialogui.canvas;

import com.destroystokyo.paper.profile.PlayerProfile;
import dev.kowa.dialogui.api.ThemePalette;
import dev.kowa.dialogui.api.dialog.*;
import dev.kowa.dialogui.pack.*;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.api.BinaryTagHolder;
import net.kyori.adventure.text.*;
import net.kyori.adventure.text.event.*;
import net.kyori.adventure.text.format.*;
import net.kyori.adventure.text.object.ObjectContents;
import net.kyori.adventure.text.object.PlayerHeadObjectContents;
import net.kyori.adventure.text.object.SpriteObjectContents;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Ultra-fast pixel-exact 2D canvas compiling into a compact Minecraft 1.21.11-26.4 {@code plain_message} {@link Component}. */
public final class PixelCanvas {

    public enum Align { LEFT, CENTER, RIGHT }

    public static final Key CLICK_ACTION_KEY = Key.key(DialogFonts.NAMESPACE, "ui_click");
    public static final int OBJECT_ADVANCE = 8;
    private static final ShadowColor DEFAULT_SHADOW = ShadowColor.shadowColor(0xA805060A);
    private static final Style SPACE_STYLE = Style.style().font(DialogFonts.SPACE_KEY).build();
    private static final Style[] PLAIN_Y_STYLES = new Style[SpriteAtlas.MAX_CANVAS_HEIGHT];
    private static final ConcurrentHashMap<String, ClickEvent> CLICK_CACHE = new ConcurrentHashMap<>(128);
    private static final ConcurrentHashMap<Integer, TextColor> COLOR_CACHE = new ConcurrentHashMap<>(256);
    private static final ConcurrentHashMap<Long, Style> COLOR_Y_STYLE_CACHE = new ConcurrentHashMap<>(512);
    private static final ConcurrentHashMap<Long, Style> TEXT_STYLE_CACHE = new ConcurrentHashMap<>(256);
    private static final int MAX_TEXT_STYLE_CACHE = 4096;
    static { for (int y = 0; y < SpriteAtlas.MAX_CANVAS_HEIGHT; y++) PLAIN_Y_STYLES[y] = Style.style().font(SpriteAtlas.spriteFontKey(y)).build(); }

    public record SpriteDraw(SpriteAtlas.Sprite sprite, int x, int y, int tintRgb) {}
    public record TextDraw(String text, int x, int y, int colorRgb, boolean micro, boolean bold, boolean shadow, boolean large, String customFont) {
        public TextDraw(String text, int x, int y, int colorRgb, boolean micro, boolean bold, boolean shadow, boolean large) {
            this(text, x, y, colorRgb, micro, bold, shadow, large, null);
        }
        public TextDraw(String text, int x, int y, int colorRgb, boolean micro, boolean bold, boolean shadow) {
            this(text, x, y, colorRgb, micro, bold, shadow, false, null);
        }
    }
    public record HitRegion(SpriteAtlas.Sprite hitSprite, String actionId, int x, int y, int w, int h, Component tooltip) {
        public boolean contains(int px, int py) { return px >= x && px < x + w && py >= y && py < y + h; }
    }

    public sealed interface HitClick permits HitClick.Custom, HitClick.OpenUrl, HitClick.CopyToClipboard, HitClick.SuggestCommand {
        ClickEvent toClickEvent();

        record Custom(String actionId) implements HitClick {
            public Custom {
                if (actionId == null) throw new IllegalArgumentException("HitClick actionId must not be null");
            }
            @Override public ClickEvent toClickEvent() { return PixelCanvas.clickEventFor(actionId); }
        }

        record OpenUrl(String url) implements HitClick {
            public OpenUrl {
                url = validateHttpUrl(url);
            }
            @Override public ClickEvent toClickEvent() { return ClickEvent.openUrl(url); }
        }

        record CopyToClipboard(String text) implements HitClick {
            public CopyToClipboard {
                if (text == null) throw new IllegalArgumentException("HitClick copy text must not be null");
            }
            @Override public ClickEvent toClickEvent() { return ClickEvent.copyToClipboard(text); }
        }

        record SuggestCommand(String command) implements HitClick {
            public SuggestCommand {
                if (command == null) throw new IllegalArgumentException("HitClick command must not be null");
            }
            @Override public ClickEvent toClickEvent() { return ClickEvent.suggestCommand(command); }
        }
    }

    private record HitEntry(SpriteAtlas.Sprite hitSprite, HitClick click, HoverEvent<?> hover, int x, int y, int w, int h, String hoverTag) {
        boolean contains(int px, int py) { return px >= x && px < x + w && py >= y && py < y + h; }
    }

    private record ObjectDraw(ObjectComponent component, int x, int y, String sigTag) {}

    private final SpriteAtlas atlas;
    private final int width, height;
    private final List<SpriteDraw> spriteDraws = new ArrayList<>(48);
    private final List<TextDraw> textDraws = new ArrayList<>(48);
    private final List<HitRegion> hitRegions = new ArrayList<>(16);
    private final List<HitEntry> hitEntries = new ArrayList<>(16);
    private final List<ObjectDraw> objectDraws = new ArrayList<>(8);
    private final List<DialogInputSpec> inputs = new ArrayList<>(8);
    private final List<ItemBodySpec> itemBodies = new ArrayList<>(4);
    private final List<DialogButtonSpec> submitButtons = new ArrayList<>(4);
    private DialogTypeSpec dialogType = DialogTypeSpec.Notice.INSTANCE;
    private Component title = Component.empty();
    private Component externalTitle = null;
    private int submitColumns = 0;
    private boolean canCloseWithEscape = true;
    private boolean pause = false;
    private DialogAfterAction afterAction = DialogAfterAction.NONE;
    private boolean debugWireframe = false;
    private Component cachedCompiled;

    public PixelCanvas(SpriteAtlas atlas, int width, int height) {
        if (atlas == null || width <= 0 || width > 992 || height <= 0 || height > SpriteAtlas.MAX_CANVAS_HEIGHT) throw new IllegalArgumentException("Invalid canvas size");
        this.atlas = atlas; this.width = width; this.height = height;
    }

    private void checkY(int y) { if (y < 0 || y >= height) throw new IllegalArgumentException("Y out of canvas bounds [0," + height + "): " + y); }
    private static int alignX(int x, int w, Align a) { return a == Align.LEFT ? x : (a == Align.CENTER ? x - w / 2 : x - w); }
    public int width() { return width; }
    public int height() { return height; }
    public void drawSprite(String id, int x, int y, int tintRgb) { drawSprite(atlas.get(id), x, y, tintRgb); }
    public void drawSprite(SpriteAtlas.Sprite s, int x, int y, int tintRgb) {
        checkY(y);
        if (s == null || !atlas.isBoundAtY(s, y)) throw new IllegalArgumentException("Unbound sprite at y=" + y);
        spriteDraws.add(new SpriteDraw(s, x, y, tintRgb & 0xFFFFFF));
        cachedCompiled = null;
    }

    public void drawBar(int x, int y, int filled, int rgb) { drawBar(x, y, filled, 10, rgb); }
    public void drawBar(int x, int y, int filled, int total, int rgb) {
        checkY(y);
        if (total <= 0) throw new IllegalArgumentException("Bar total must be > 0: " + total);
        int c = Math.clamp((int) Math.round(Math.clamp(filled, 0, total) * 10.0 / total), 0, 10);
        if (c > 0) drawSprite("bar_" + c, x, y, rgb);
    }

    private static final int[] SMOOTH_STRIP_HEIGHTS = {8, 6, 4, 2, 1};
    private static final int[] SMOOTH_STRIP_WIDTHS = {16, 8, 4, 2, 1};

    private static int pickGreedy(int value, int[] sizes) {
        for (int s : sizes) if (s <= value) return s;
        return 1;
    }

    private void drawSolidStripRect(int rx, int ry, int rw, int rh, int rgb) {
        if (rw <= 0 || rh <= 0) return;
        int color = rgb & 0xFFFFFF;
        int curY = ry, remH = rh;
        while (remH > 0) {
            if (curY >= height) break;
            int sh = pickGreedy(remH, SMOOTH_STRIP_HEIGHTS);
            int curX = rx, remW = rw;
            while (remW > 0) {
                int sw = pickGreedy(remW, SMOOTH_STRIP_WIDTHS);
                String id = sw == sh ? "px_" + sw : "px_" + sw + "x" + sh;
                drawSprite(id, curX, curY, color);
                curX += sw;
                remW -= sw;
            }
            curY += sh;
            remH -= sh;
        }
    }

    /** Draws a tintable arbitrary-width progress bar using the built-in smooth strip icons. */
    public void drawSmoothBar(int x, int y, int width, int height, double progress, int fillRgb, int bgRgb) {
        checkY(y);
        if (width < 1) throw new IllegalArgumentException("Smooth bar width must be >= 1: " + width);
        if (height < 1) throw new IllegalArgumentException("Smooth bar height must be >= 1: " + height);
        double p = Double.isNaN(progress) ? 0.0d : Math.clamp(progress, 0.0d, 1.0d);
        int fillW = Math.clamp((int) Math.round(width * p), 0, width);
        if (fillW > 0) drawSolidStripRect(x, y, fillW, height, fillRgb);
        if (bgRgb >= 0 && fillW < width) drawSolidStripRect(x + fillW, y, width - fillW, height, bgRgb);
        if (fillW == 0 && bgRgb < 0) {
            SpriteAtlas.Sprite base = atlas.get("px_1");
            if (!atlas.isBoundAtY(base, y)) throw new IllegalArgumentException("Unbound sprite at y=" + y);
        }
    }

    private void drawNineSliceTiled(SpriteAtlas.Sprite s, int startX, int startY, int span, boolean horizontal, int tintRgb) {
        if (s == null || span <= 0) return;
        int step = Math.max(1, horizontal ? s.width() : s.height());
        int maxDelta = Math.max(0, span - step);
        for (int off = 0; off < span; off += step) {
            int pos = Math.min(off, maxDelta);
            int px = horizontal ? startX + pos : startX;
            int py = horizontal ? startY : startY + pos;
            if (py < 0 || py >= height) continue;
            drawSprite(s, px, py, tintRgb);
        }
    }

    private void drawNineSlicePiece(SpriteAtlas.Sprite s, int px, int py, int tintRgb) {
        if (s == null) return;
        if (py < 0 || py >= height) return;
        drawSprite(s, px, py, tintRgb);
    }

    /** Draws a registered 9-slice panel stretched to {@code width x height}. */
    public void drawNineSlice(String nineSliceId, int x, int y, int width, int height, int tintRgb) {
        checkY(y);
        if (width < 1 || height < 1) throw new IllegalArgumentException("Nine-slice size must be >= 1: " + width + "x" + height);
        SpriteAtlas.NineSlice ns = atlas.getNineSlice(nineSliceId);
        int bl = ns.borderL(), br = ns.borderR(), bt = ns.borderT(), bb = ns.borderB();
        int innerX = x + bl, innerY = y + bt, innerW = width - bl - br, innerH = height - bt - bb;
        if (innerW > 0 && innerH > 0 && ns.c() != null) {
            SpriteAtlas.Sprite c = ns.c();
            int cw = Math.max(1, c.width()), ch = Math.max(1, c.height());
            int maxOffX = Math.max(0, innerW - cw), maxOffY = Math.max(0, innerH - ch);
            for (int oy = 0; oy < innerH; oy += ch) {
                int py = innerY + Math.min(oy, maxOffY);
                if (py < 0 || py >= this.height) continue;
                for (int ox = 0; ox < innerW; ox += cw) {
                    int px = innerX + Math.min(ox, maxOffX);
                    drawSprite(c, px, py, tintRgb);
                }
            }
        }
        if (innerW > 0) {
            drawNineSliceTiled(ns.t(), innerX, y, innerW, true, tintRgb);
            drawNineSliceTiled(ns.b(), innerX, y + height - bb, innerW, true, tintRgb);
        }
        if (innerH > 0) {
            drawNineSliceTiled(ns.l(), x, innerY, innerH, false, tintRgb);
            drawNineSliceTiled(ns.r(), x + width - br, innerY, innerH, false, tintRgb);
        }
        drawNineSlicePiece(ns.tl(), x, y, tintRgb);
        drawNineSlicePiece(ns.tr(), x + width - br, y, tintRgb);
        drawNineSlicePiece(ns.bl(), x, y + height - bb, tintRgb);
        drawNineSlicePiece(ns.br(), x + width - br, y + height - bb, tintRgb);
    }

    /**
     * Draws a colored tile grid using built-in {@code px_4}/{@code px_6}/{@code px_8} sprites.
     * Negative color entries are transparent sentinels; rows outside the canvas are skipped.
     */
    public void drawTileGrid(int x, int y, int cols, int rows, int tileSize, int[] colors) {
        if (tileSize != 4 && tileSize != 6 && tileSize != 8) throw new IllegalArgumentException("Unsupported tile size: " + tileSize);
        if (cols < 0 || rows < 0) throw new IllegalArgumentException("Tile grid dimensions must be >= 0: " + cols + "x" + rows);
        long need = (long) cols * (long) rows;
        if (colors == null) {
            if (need > 0) throw new IllegalArgumentException("Tile colors array is required for non-empty grid");
            colors = new int[0];
        }
        if (colors.length < need) throw new IllegalArgumentException("Tile colors length " + colors.length + " < " + need);
        SpriteAtlas.Sprite tile = atlas.get("px_" + tileSize);
        for (int r = 0; r < rows; r++) {
            int cy = y + r * tileSize;
            if (cy < 0 || cy >= height) continue;
            for (int c = 0; c < cols; c++) {
                int rgb = colors[r * cols + c];
                if (rgb < 0) continue;
                int cx = x + c * tileSize;
                drawSprite(tile, cx, cy, rgb & 0xFFFFFF);
            }
        }
    }

    /** Plots evenly spaced dots along a line segment, skipping dots whose Y falls outside the canvas. */
    public void drawDashedLine(int x0, int y0, int x1, int y1, int dotSize, int stepPx, int rgb) {
        String tileId = dotSize <= 4 ? "px_4" : (dotSize <= 6 ? "px_6" : "px_8");
        SpriteAtlas.Sprite dot = atlas.get(tileId);
        int step = Math.max(1, stepPx);
        double dx = x1 - x0, dy = y1 - y0;
        double dist = Math.hypot(dx, dy);
        int segments = dist <= 0.0d ? 0 : Math.max(1, (int) Math.round(dist / step));
        int count = segments + 1;
        int color = rgb & 0xFFFFFF;
        for (int i = 0; i < count; i++) {
            double t = segments == 0 ? 0.0d : (double) i / (double) segments;
            int px = (int) Math.round(x0 + dx * t);
            int py = (int) Math.round(y0 + dy * t);
            if (py < 0 || py >= height || !atlas.isBoundAtY(dot, py)) continue;
            drawSprite(dot, px, py, color);
        }
    }

    /** Draws a sprite centered on {@code (centerX, centerY)} when its top row is inside the canvas and bound in the atlas. */
    public void drawMarker(String spriteId, int centerX, int centerY, int tintRgb) {
        SpriteAtlas.Sprite s = atlas.getOrNull(spriteId);
        if (s == null) return;
        int topX = centerX - s.width() / 2;
        int topY = centerY - s.height() / 2;
        if (topY < 0 || topY >= height || !atlas.isBoundAtY(s, topY)) return;
        drawSprite(s, topX, topY, tintRgb & 0xFFFFFF);
    }

    /** Draws text rendered with a compiled drop-in custom TTF/OTF font (falls back to standard text if absent). */
    public void drawCustomFontText(String text, String fontId, int x, int y, int rgb, boolean bold, boolean shadow, Align align) {
        checkY(y);
        if (text == null || text.isEmpty()) return;
        CustomFontCompiler.CompiledFont cf = DialogFonts.customFont(fontId);
        if (cf == null) {
            drawText(text, x, y, rgb, bold, shadow, align);
            return;
        }
        int w = cf.measure(text, bold);
        textDraws.add(new TextDraw(text, alignX(x, w, align), y, rgb & 0xFFFFFF, false, bold, shadow, false, cf.id()));
        cachedCompiled = null;
    }

    public void drawText(String text, int x, int y, int rgb, boolean bold, boolean shadow, Align align) {
        checkY(y); String norm = DialogFonts.normalizeText(text);
        if (!norm.isEmpty()) { textDraws.add(new TextDraw(norm, alignX(x, DialogFonts.measure(norm, bold), align), y, rgb & 0xFFFFFF, false, bold, shadow)); cachedCompiled = null; }
    }

    public void drawMicro(String text, int x, int y, int rgb, boolean shadow, Align align) {
        checkY(y); String norm = DialogFonts.normalizeMicroText(text);
        if (!norm.isEmpty()) { textDraws.add(new TextDraw(norm, alignX(x, DialogFonts.measureMicro(norm), align), y, rgb & 0xFFFFFF, true, false, shadow, false)); cachedCompiled = null; }
    }

    /** Draws 2x scaled display text (16px tall using {@code l0..l8} bitmap fonts). */
    public void drawLargeText(String text, int x, int y, int rgb, boolean bold, boolean shadow, Align align) {
        checkY(y); String norm = DialogFonts.normalizeText(text);
        if (!norm.isEmpty()) { textDraws.add(new TextDraw(norm, alignX(x, DialogFonts.measureLarge(norm, bold), align), y, rgb & 0xFFFFFF, false, bold, shadow, true)); cachedCompiled = null; }
    }

    /** Wraps 2x scaled display text to {@code maxWidth} and draws up to {@code maxLines} lines; returns lines drawn. */
    public int drawWrappedLargeText(String text, int x, int y, int maxWidth, int lineHeight, int maxLines,
                                    int rgb, boolean bold, boolean shadow, Align align) {
        if (maxWidth <= 0) throw new IllegalArgumentException("maxWidth must be > 0: " + maxWidth);
        if (lineHeight <= 0) throw new IllegalArgumentException("lineHeight must be > 0: " + lineHeight);
        if (text == null || text.isEmpty() || maxLines <= 0) return 0;
        if (y < 0) throw new IllegalArgumentException("Y out of canvas bounds: " + y);
        if (y >= height) return 0;
        List<String> lines = DialogFonts.wrapLarge(text, maxWidth, bold);
        int drawn = 0;
        for (int i = 0; i < lines.size() && i < maxLines; i++) {
            long lyLong = (long) y + (long) i * (long) lineHeight;
            if (lyLong >= height) break;
            drawLargeText(lines.get(i), x, (int) lyLong, rgb, bold, shadow, align);
            drawn++;
        }
        return drawn;
    }

    /** Wraps ASCII text to {@code maxWidth} and draws up to {@code maxLines} lines; returns lines drawn. */
    public int drawWrappedText(String text, int x, int y, int maxWidth, int lineHeight, int maxLines,
                               int rgb, boolean bold, boolean shadow, Align align) {
        if (maxWidth <= 0) throw new IllegalArgumentException("maxWidth must be > 0: " + maxWidth);
        if (lineHeight <= 0) throw new IllegalArgumentException("lineHeight must be > 0: " + lineHeight);
        if (text == null || text.isEmpty() || maxLines <= 0) return 0;
        if (y < 0) throw new IllegalArgumentException("Y out of canvas bounds: " + y);
        if (y >= height) return 0;
        List<String> lines = DialogFonts.wrap(text, maxWidth, bold);
        int drawn = 0;
        for (int i = 0; i < lines.size() && i < maxLines; i++) {
            long lyLong = (long) y + (long) i * (long) lineHeight;
            if (lyLong >= height) break;
            drawText(lines.get(i), x, (int) lyLong, rgb, bold, shadow, align);
            drawn++;
        }
        return drawn;
    }

    /** Wraps micro small-caps text to {@code maxWidth} and draws up to {@code maxLines} lines; returns lines drawn. */
    public int drawWrappedMicro(String text, int x, int y, int maxWidth, int lineHeight, int maxLines,
                                int rgb, boolean shadow, Align align) {
        if (maxWidth <= 0) throw new IllegalArgumentException("maxWidth must be > 0: " + maxWidth);
        if (lineHeight <= 0) throw new IllegalArgumentException("lineHeight must be > 0: " + lineHeight);
        if (text == null || text.isEmpty() || maxLines <= 0) return 0;
        if (y < 0) throw new IllegalArgumentException("Y out of canvas bounds: " + y);
        if (y >= height) return 0;
        List<String> lines = DialogFonts.wrapMicro(text, maxWidth);
        int drawn = 0;
        for (int i = 0; i < lines.size() && i < maxLines; i++) {
            long lyLong = (long) y + (long) i * (long) lineHeight;
            if (lyLong >= height) break;
            drawMicro(lines.get(i), x, (int) lyLong, rgb, shadow, align);
            drawn++;
        }
        return drawn;
    }

    /** Draws pre-parsed inline styled spans on a single line with exact per-span pixel advances. */
    public void drawRichSpans(List<RichText.Span> spans, int x, int y,
                              boolean micro, boolean shadow, boolean large, Align align) {
        checkY(y);
        List<RichText.Span> norm = RichText.normalize(spans, micro);
        if (norm.isEmpty()) return;
        boolean effLarge = !micro && large;
        int totalW = RichText.measure(norm, micro, effLarge);
        int curX = alignX(x, totalW, align);
        for (RichText.Span s : norm) {
            boolean effBold = !micro && s.bold();
            textDraws.add(new TextDraw(s.text(), curX, y, s.colorRgb() & 0xFFFFFF, micro, effBold, shadow, effLarge));
            curX += micro ? DialogFonts.measureMicro(s.text())
                : (effLarge ? DialogFonts.measureLarge(s.text(), effBold) : DialogFonts.measure(s.text(), effBold));
        }
        cachedCompiled = null;
    }

    /** Parses inline markup ({@code <#RRGGBB>}, {@code <$token>}, {@code <b>}, {@code <reset>}) and draws styled runs. */
    public void drawRichText(String text, int x, int y, int baseRgb, boolean baseBold,
                             boolean micro, boolean shadow, boolean large, Align align, ThemePalette theme) {
        checkY(y);
        if (text == null || text.isEmpty()) return;
        drawRichSpans(RichText.parse(text, baseRgb, baseBold, theme), x, y, micro, shadow, large, align);
    }

    /** Word-wraps pre-parsed inline styled spans to {@code maxWidth} pixels and draws up to {@code maxLines} lines. */
    public int drawWrappedRichText(List<RichText.Span> spans, int x, int y, int maxWidth, int lineHeight, int maxLines,
                                   boolean micro, boolean shadow, boolean large, Align align) {
        if (maxWidth <= 0) throw new IllegalArgumentException("maxWidth must be > 0: " + maxWidth);
        if (lineHeight <= 0) throw new IllegalArgumentException("lineHeight must be > 0: " + lineHeight);
        if (spans == null || spans.isEmpty() || maxLines <= 0) return 0;
        if (y < 0) throw new IllegalArgumentException("Y out of canvas bounds: " + y);
        if (y >= height) return 0;
        boolean effLarge = !micro && large;
        List<List<RichText.Span>> lines = RichText.wrap(spans, maxWidth, micro, effLarge);
        int drawn = 0;
        for (int i = 0; i < lines.size() && i < maxLines; i++) {
            long lyLong = (long) y + (long) i * (long) lineHeight;
            if (lyLong >= height) break;
            List<RichText.Span> line = lines.get(i);
            if (!line.isEmpty()) drawRichSpans(line, x, (int) lyLong, micro, shadow, effLarge, align);
            drawn++;
        }
        return drawn;
    }

    /** Parses inline markup and wraps styled runs across up to {@code maxLines} lines. */
    public int drawWrappedRichText(String text, int x, int y, int maxWidth, int lineHeight, int maxLines,
                                   int baseRgb, boolean baseBold, boolean micro, boolean shadow, boolean large,
                                   Align align, ThemePalette theme) {
        if (text == null || text.isEmpty()) return 0;
        return drawWrappedRichText(RichText.parse(text, baseRgb, baseBold, theme), x, y, maxWidth, lineHeight, maxLines,
            micro, shadow, large, align);
    }

    public SubCanvas subCanvas(int offsetX, int offsetY) { return new SubCanvas(this, offsetX, offsetY); }

    /** Creates a clipped camera viewport over {@code (clipX, clipY, clipWidth, clipHeight)} with world camera {@code (camX, camY, zoom)}. */
    public Viewport viewport(int clipX, int clipY, int clipWidth, int clipHeight, double camX, double camY, double zoom) {
        return new Viewport(this, clipX, clipY, clipWidth, clipHeight, camX, camY, zoom);
    }

    /** Creates a clipped 1:1 viewport centered at world origin {@code (0, 0)}. */
    public Viewport viewport(int clipX, int clipY, int clipWidth, int clipHeight) {
        return new Viewport(this, clipX, clipY, clipWidth, clipHeight, 0.0d, 0.0d, 1.0d);
    }

    public void drawPlayerHead(Player player, int x, int y, boolean hat) {
        checkY(y);
        if (player == null) throw new IllegalArgumentException("Player must not be null");
        PlayerHeadObjectContents.Builder b = ObjectContents.playerHead().hat(hat);
        PlayerProfile profile = null;
        boolean appliedSkin = false;
        try { profile = player.getPlayerProfile(); } catch (Throwable ignored) {}
        if (profile != null) {
            try {
                b.skin(profile);
                appliedSkin = true;
            } catch (Throwable ignored) {}
        }
        if (!appliedSkin) {
            UUID id = null;
            String name = null;
            try { id = player.getUniqueId(); } catch (Throwable ignored) {}
            if (id != null) {
                b.id(id);
            } else {
                try { name = player.getName(); } catch (Throwable ignored) {}
                if (name != null && !name.isBlank()) b.name(name.trim());
            }
        }
        PlayerHeadObjectContents contents = b.build();
        addObject(contents, x, y, playerHeadSigTag(player, profile, hat, contents));
    }

    public void drawPlayerHead(UUID uuid, int x, int y, boolean hat) {
        checkY(y);
        if (uuid == null) throw new IllegalArgumentException("UUID must not be null");
        PlayerHeadObjectContents contents = ObjectContents.playerHead().id(uuid).hat(hat).build();
        addObject(contents, x, y, "head:id=" + uuid + ":hat=" + hat);
    }

    public void drawPlayerHead(String playerName, int x, int y, boolean hat) {
        checkY(y);
        if (playerName == null || playerName.isBlank()) throw new IllegalArgumentException("Player name must not be null or blank");
        String trimmed = playerName.trim();
        PlayerHeadObjectContents contents = ObjectContents.playerHead().name(trimmed).hat(hat).build();
        addObject(contents, x, y, "head:name=" + trimmed + ":hat=" + hat);
    }

    public void drawAtlasSprite(Key atlas, Key sprite, int x, int y) {
        checkY(y);
        if (sprite == null) throw new IllegalArgumentException("Sprite key must not be null");
        ObjectContents contents = atlas == null ? ObjectContents.sprite(sprite) : ObjectContents.sprite(atlas, sprite);
        String atlasTag = atlas == null ? SpriteObjectContents.DEFAULT_ATLAS.asString() : atlas.asString();
        addObject(contents, x, y, "sprite:" + atlasTag + ":" + sprite.asString());
    }

    public void drawAtlasSprite(Key sprite, int x, int y) {
        drawAtlasSprite(null, sprite, x, y);
    }

    private void addObject(ObjectContents contents, int x, int y, String sigTag) {
        ObjectComponent component = Component.object(contents);
        objectDraws.add(new ObjectDraw(component, x, y, sigTag));
        cachedCompiled = null;
    }

    private static String playerHeadSigTag(Player player, PlayerProfile profile, boolean hat, PlayerHeadObjectContents contents) {
        StringBuilder sb = new StringBuilder("head:hat=").append(hat);
        sb.append(":puuid=");
        try { sb.append(player.getUniqueId()); } catch (Throwable ignored) {}
        sb.append(":pname=");
        try { sb.append(player.getName()); } catch (Throwable ignored) {}
        sb.append(":id=").append(contents.id());
        sb.append(":name=").append(contents.name());
        sb.append(":texture=").append(contents.texture());
        List<String> props = new ArrayList<>();
        try {
            for (PlayerHeadObjectContents.ProfileProperty property : contents.profileProperties()) {
                if (property != null) props.add(property.name() + "=" + property.value() + "=" + property.signature());
            }
        } catch (Throwable ignored) {}
        Collections.sort(props);
        sb.append(":props=").append(props);
        if (profile != null) {
            List<String> profileProps = new ArrayList<>();
            try {
                sb.append(":profileId=").append(profile.getId());
                sb.append(":profileName=").append(profile.getName());
                for (var property : profile.getProperties()) {
                    if (property != null) profileProps.add(property.getName() + "=" + property.getValue() + "=" + property.getSignature());
                }
            } catch (Throwable ignored) {}
            Collections.sort(profileProps);
            sb.append(":profileProps=").append(profileProps);
        }
        return sb.toString();
    }

    public void addHitbox(SpriteAtlas.Sprite s, int x, int y, String actionId, Component tooltip) {
        checkY(y);
        if (s == null || actionId == null || !atlas.isBoundAtY(s, y)) throw new IllegalArgumentException("Unbound hitbox at y=" + y);
        hitRegions.add(new HitRegion(s, actionId, x, y, s.width(), s.height(), tooltip));
        HoverEvent<?> hover = tooltip != null ? HoverEvent.showText(tooltip) : null;
        hitEntries.add(new HitEntry(s, new HitClick.Custom(actionId), hover, x, y, s.width(), s.height(), hoverTag(hover)));
        cachedCompiled = null;
    }

    public void addItemHitbox(SpriteAtlas.Sprite s, int x, int y, String actionId, ItemStack hoverItem) {
        checkY(y);
        if (s == null || actionId == null || hoverItem == null || !atlas.isBoundAtY(s, y)) {
            throw new IllegalArgumentException("Unbound item hitbox at y=" + y);
        }
        HoverEvent<HoverEvent.ShowItem> hover = itemHoverEvent(hoverItem);
        hitRegions.add(new HitRegion(s, actionId, x, y, s.width(), s.height(), null));
        hitEntries.add(new HitEntry(s, new HitClick.Custom(actionId), hover, x, y, s.width(), s.height(), hoverTag(hover)));
        cachedCompiled = null;
    }

    public void addUrlHitbox(SpriteAtlas.Sprite s, int x, int y, String url, Component tooltip) {
        checkY(y);
        if (s == null || !atlas.isBoundAtY(s, y)) throw new IllegalArgumentException("Unbound hitbox at y=" + y);
        HitClick click = new HitClick.OpenUrl(url);
        HoverEvent<?> hover = tooltip != null ? HoverEvent.showText(tooltip) : null;
        hitEntries.add(new HitEntry(s, click, hover, x, y, s.width(), s.height(), hoverTag(hover)));
        cachedCompiled = null;
    }

    public void addCopyHitbox(SpriteAtlas.Sprite s, int x, int y, String copyText, Component tooltip) {
        checkY(y);
        if (s == null || !atlas.isBoundAtY(s, y)) throw new IllegalArgumentException("Unbound hitbox at y=" + y);
        HitClick click = new HitClick.CopyToClipboard(copyText);
        HoverEvent<?> hover = tooltip != null ? HoverEvent.showText(tooltip) : null;
        hitEntries.add(new HitEntry(s, click, hover, x, y, s.width(), s.height(), hoverTag(hover)));
        cachedCompiled = null;
    }

    public void addSuggestHitbox(SpriteAtlas.Sprite s, int x, int y, String command, Component tooltip) {
        checkY(y);
        if (s == null || !atlas.isBoundAtY(s, y)) throw new IllegalArgumentException("Unbound hitbox at y=" + y);
        HitClick click = new HitClick.SuggestCommand(command);
        HoverEvent<?> hover = tooltip != null ? HoverEvent.showText(tooltip) : null;
        hitEntries.add(new HitEntry(s, click, hover, x, y, s.width(), s.height(), hoverTag(hover)));
        cachedCompiled = null;
    }

    public void addHitbox(SpriteAtlas.Sprite s, int x, int y, HitClick click, HoverEvent<?> hover) {
        checkY(y);
        if (s == null || click == null || !atlas.isBoundAtY(s, y)) throw new IllegalArgumentException("Unbound hitbox at y=" + y);
        hitEntries.add(new HitEntry(s, click, hover, x, y, s.width(), s.height(), hoverTag(hover)));
        cachedCompiled = null;
    }

    public PixelCanvas addInput(DialogInputSpec input) {
        if (input == null) throw new IllegalArgumentException("Input must not be null");
        for (DialogInputSpec existing : inputs) {
            if (existing.key().equals(input.key())) throw new IllegalArgumentException("Duplicate input key: " + input.key());
        }
        inputs.add(input);
        cachedCompiled = null;
        return this;
    }

    public PixelCanvas addItemBody(ItemBodySpec itemBody) {
        if (itemBody == null) throw new IllegalArgumentException("Item body must not be null");
        itemBodies.add(itemBody);
        cachedCompiled = null;
        return this;
    }

    public PixelCanvas addSubmitButton(DialogButtonSpec button) {
        if (button == null) throw new IllegalArgumentException("Submit button must not be null");
        submitButtons.add(button);
        cachedCompiled = null;
        return this;
    }

    public List<DialogInputSpec> inputs() { return List.copyOf(inputs); }
    public List<ItemBodySpec> itemBodies() { return List.copyOf(itemBodies); }
    public List<DialogButtonSpec> submitButtons() { return List.copyOf(submitButtons); }

    public PixelCanvas setDialogType(DialogTypeSpec type) {
        this.dialogType = type == null ? DialogTypeSpec.Notice.INSTANCE : type;
        cachedCompiled = null;
        return this;
    }

    public DialogTypeSpec dialogType() { return dialogType; }

    public PixelCanvas setTitle(Component title) {
        this.title = title == null ? Component.empty() : title;
        cachedCompiled = null;
        return this;
    }

    public Component title() { return title; }

    public PixelCanvas setExternalTitle(Component externalTitle) {
        this.externalTitle = externalTitle;
        cachedCompiled = null;
        return this;
    }

    public Component externalTitle() { return externalTitle; }

    public PixelCanvas setSubmitColumns(int columns) {
        if (columns < 0) throw new IllegalArgumentException("Submit columns must be >= 0: " + columns);
        this.submitColumns = columns;
        cachedCompiled = null;
        return this;
    }

    public int submitColumns() { return submitColumns; }

    public PixelCanvas setCanCloseWithEscape(boolean canCloseWithEscape) {
        this.canCloseWithEscape = canCloseWithEscape;
        cachedCompiled = null;
        return this;
    }

    public boolean canCloseWithEscape() { return canCloseWithEscape; }

    public PixelCanvas setPause(boolean pause) {
        this.pause = pause;
        cachedCompiled = null;
        return this;
    }

    public boolean pause() { return pause; }

    public PixelCanvas setAfterAction(DialogAfterAction afterAction) {
        this.afterAction = afterAction == null ? DialogAfterAction.NONE : afterAction;
        cachedCompiled = null;
        return this;
    }

    public DialogAfterAction afterAction() { return afterAction; }

    public PixelCanvas setDebugWireframe(boolean enabled) {
        if (this.debugWireframe != enabled) {
            this.debugWireframe = enabled;
            cachedCompiled = null;
        }
        return this;
    }

    public boolean isDebugWireframe() { return debugWireframe; }

    public boolean hasVisualContent() {
        return !spriteDraws.isEmpty() || !textDraws.isEmpty() || !hitEntries.isEmpty() || !objectDraws.isEmpty();
    }

    public List<SpriteDraw> spriteDraws() { return List.copyOf(spriteDraws); }
    public List<TextDraw> textDraws() { return List.copyOf(textDraws); }
    public List<HitRegion> hitRegions() { return List.copyOf(hitRegions); }

    /** Draws a solid tinted rectangle using the built-in smooth strip pixel sprites. */
    public void drawSolidRect(int x, int y, int w, int h, int rgb) {
        checkY(y);
        if (w <= 0 || h <= 0) return;
        drawSolidStripRect(x, y, w, h, rgb);
        cachedCompiled = null;
    }

    /** Draws a crisp 1px tinted perimeter around the rectangle without ever throwing on unbound rows. */
    public void drawBoxOutline(int x, int y, int w, int h, int rgb) {
        if (w <= 0 || h <= 0) return;
        SpriteAtlas.Sprite px1 = atlas.getOrNull("px_1");
        if (px1 == null) return;
        int color = rgb & 0xFFFFFF;
        drawOutlineRow(x, y, w, color, px1);
        if (h > 1) drawOutlineRow(x, y + h - 1, w, color, px1);
        int startY = Math.max(0, y + 1);
        int endY = Math.min(height - 1, y + h - 2);
        for (int cy = startY; cy <= endY; cy++) {
            if (!atlas.isBoundAtY(px1, cy)) continue;
            drawSolidStripRect(x, cy, 1, 1, color);
            if (w > 1) drawSolidStripRect(x + w - 1, cy, 1, 1, color);
        }
        cachedCompiled = null;
    }

    private void drawOutlineRow(int x, int y, int w, int rgb, SpriteAtlas.Sprite px1) {
        if (y < 0 || y >= height) return;
        if (!atlas.isBoundAtY(px1, y)) return;
        if (hasRowStripSprites(w)) {
            drawSolidStripRect(x, y, w, 1, rgb);
        } else {
            for (int i = 0; i < w; i++) drawSprite(px1, x + i, y, rgb);
        }
    }

    private boolean hasRowStripSprites(int w) {
        if (atlas.getOrNull("px_1") == null) return false;
        if (w >= 2 && atlas.getOrNull("px_2x1") == null) return false;
        if (w >= 4 && atlas.getOrNull("px_4x1") == null) return false;
        if (w >= 8 && atlas.getOrNull("px_8x1") == null) return false;
        if (w >= 16 && atlas.getOrNull("px_16x1") == null) return false;
        return true;
    }

    /** Removes any text and object draws intersecting the rectangle (for overlay occlusion). */
    public void occludeRegion(int rx, int ry, int rw, int rh) {
        if (rw <= 0 || rh <= 0) return;
        textDraws.removeIf(td -> {
            int tw = td.micro() ? DialogFonts.measureMicro(td.text())
                : (td.large() ? DialogFonts.measureLarge(td.text(), td.bold()) : DialogFonts.measure(td.text(), td.bold()));
            int th = td.micro() ? 6 : (td.large() ? DialogFonts.LARGE_HEIGHT : 8);
            return intersects(rx, ry, rw, rh, td.x(), td.y(), tw, th);
        });
        objectDraws.removeIf(od -> intersects(rx, ry, rw, rh, od.x(), od.y(), OBJECT_ADVANCE, OBJECT_ADVANCE));
        cachedCompiled = null;
    }

    private static boolean intersects(int ax, int ay, int aw, int ah, int bx, int by, int bw, int bh) {
        return bx < ax + aw && bx + bw > ax && by < ay + ah && by + bh > ay;
    }

    /** Clears all registered hitboxes and hit regions. */
    public void clearHitboxes() {
        hitEntries.clear();
        hitRegions.clear();
        cachedCompiled = null;
    }

    public static String validateHttpUrl(String url) {
        if (url == null) throw new IllegalArgumentException("URL must not be null");
        for (int i = 0, n = url.length(); i < n; i++) {
            char c = url.charAt(i);
            if (c <= 0x1F || c == 0x7F) throw new IllegalArgumentException("URL must not contain control characters");
        }
        String trimmed = url.trim();
        if (trimmed.isEmpty()) throw new IllegalArgumentException("URL must not be blank");
        for (int i = 0, n = trimmed.length(); i < n; i++) {
            char c = trimmed.charAt(i);
            if (Character.isWhitespace(c) || Character.isSpaceChar(c)) {
                throw new IllegalArgumentException("URL must not contain whitespace");
            }
        }
        URI uri;
        try {
            uri = new URI(trimmed);
        } catch (URISyntaxException ex) {
            throw new IllegalArgumentException("Invalid URL: " + url, ex);
        }
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
            throw new IllegalArgumentException("URL scheme must be http or https: " + url);
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) throw new IllegalArgumentException("URL must include a host: " + url);
        return trimmed;
    }

    public static HoverEvent<HoverEvent.ShowItem> itemHoverEvent(ItemStack item) {
        if (item == null) throw new IllegalArgumentException("Item must not be null");
        try {
            HoverEvent<HoverEvent.ShowItem> event = item.asHoverEvent();
            if (event != null) return event;
        } catch (Throwable ignored) {}
        Key key = Key.key(item.getType().getKey().asString());
        return HoverEvent.showItem(key, Math.max(1, item.getAmount()));
    }

    private static String hoverTag(HoverEvent<?> hover) {
        if (hover == null) return null;
        Object value = hover.value();
        if (hover.action().equals(HoverEvent.Action.SHOW_TEXT)) {
            return value instanceof Component c ? "text:" + c : "text:" + value;
        }
        if (hover.action().equals(HoverEvent.Action.SHOW_ITEM)) {
            if (value instanceof HoverEvent.ShowItem item) {
                StringBuilder sb = new StringBuilder("item:").append(item.item().asString()).append(':').append(item.count());
                if (item.nbt() != null) sb.append(":nbt:").append(item.nbt().string());
                Map<Key, ?> data = item.dataComponents();
                if (data != null && !data.isEmpty()) {
                    List<String> parts = new ArrayList<>(data.size());
                    for (Map.Entry<Key, ?> entry : data.entrySet()) {
                        parts.add(entry.getKey().asString() + "=" + entry.getValue());
                    }
                    Collections.sort(parts);
                    sb.append(":dc:").append(parts);
                }
                return sb.toString();
            }
            return "item:" + value;
        }
        return hover.action() + ":" + value;
    }

    public Set<String> allowedActions() {
        Set<String> out = new HashSet<>(hitEntries.size() + submitButtons.size() + 4); out.add("close");
        for (HitEntry entry : hitEntries) if (entry.click() instanceof HitClick.Custom custom) out.add(custom.actionId());
        for (DialogButtonSpec button : submitButtons) out.add(button.actionId());
        if (dialogType instanceof DialogTypeSpec.Confirmation conf) {
            out.add(conf.yes().actionId());
            out.add(conf.no().actionId());
        }
        return Set.copyOf(out);
    }

    public String hitTest(int px, int py) {
        for (int i = hitEntries.size() - 1; i >= 0; i--) {
            HitEntry entry = hitEntries.get(i);
            if (entry.contains(px, py)) {
                return entry.click() instanceof HitClick.Custom custom ? custom.actionId() : null;
            }
        }
        return null;
    }

    public static String encodeSnbtAction(String id) {
        return "{action:\"" + id.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r") + "\"}";
    }

    public static BinaryTagHolder actionTag(String id) { return BinaryTagHolder.binaryTagHolder(encodeSnbtAction(id)); }

    public static String decodeSnbtAction(String snbt) {
        if (snbt == null || snbt.length() > 4096) return null;
        for (int i = 0, n = snbt.length(); i < n; i++) {
            char c = snbt.charAt(i);
            if (c == '"' || c == '\'') { while (++i < n && snbt.charAt(i) != c) if (snbt.charAt(i) == '\\') i++; continue; }
            if (i > 0 && c != '{' && c != ',') continue;
            int j = (c == '{' || c == ',') ? i + 1 : i;
            while (j < n && Character.isWhitespace(snbt.charAt(j))) j++;
            char kq = (j < n && (snbt.charAt(j) == '"' || snbt.charAt(j) == '\'')) ? snbt.charAt(j++) : 0;
            if (!snbt.startsWith("action", j)) continue;
            j += 6;
            if (kq != 0 && (j >= n || snbt.charAt(j++) != kq)) continue;
            while (j < n && Character.isWhitespace(snbt.charAt(j))) j++;
            if (j >= n || snbt.charAt(j++) != ':') continue;
            while (j < n && Character.isWhitespace(snbt.charAt(j))) j++;
            if (j >= n || (snbt.charAt(j) != '"' && snbt.charAt(j) != '\'')) continue;
            char q = snbt.charAt(j++); StringBuilder out = new StringBuilder();
            for (; j < n; j++) {
                char ch = snbt.charAt(j);
                if (ch == '\\' && j + 1 < n) { char e = snbt.charAt(++j); out.append(e == 'n' ? '\n' : e == 'r' ? '\r' : e); }
                else if (ch == q) return out.toString(); else out.append(ch);
            }
            return null;
        }
        return null;
    }

    public static ClickEvent clickEventFor(String actionId) {
        if (CLICK_CACHE.size() > 1024) CLICK_CACHE.clear();
        return CLICK_CACHE.computeIfAbsent(actionId, id -> ClickEvent.custom(CLICK_ACTION_KEY, actionTag(id)));
    }

    private static TextColor cachedColor(int rgb) {
        if (rgb == 0xFFFFFF) return null;
        if (COLOR_CACHE.size() > 4096) COLOR_CACHE.clear();
        return COLOR_CACHE.computeIfAbsent(rgb, TextColor::color);
    }

    private static Style cachedColoredYStyle(int yIdx, int rgb, Key font, TextColor color) {
        long key = (((long) yIdx) << 24) | (rgb & 0xFFFFFFL);
        Style cached = COLOR_Y_STYLE_CACHE.get(key);
        if (cached != null) return cached;
        if (COLOR_Y_STYLE_CACHE.size() > 4096) COLOR_Y_STYLE_CACHE.clear();
        Style built = Style.style().font(font).color(color).build();
        COLOR_Y_STYLE_CACHE.put(key, built);
        return built;
    }

    private static long textStyleKey(boolean micro, boolean bold, boolean shadow, boolean large, int shift, int rgb) {
        long key = (micro ? 1L : 0L) | (bold ? 2L : 0L) | (shadow ? 4L : 0L)
            | (((long) shift & 0x3FL) << 3)
            | (large ? (1L << 10) : 0L)
            | (((long) (rgb & 0xFFFFFF)) << 16);
        if ((rgb & 0xFFFFFF) == 0xFFFFFF) key |= 1L << 40;
        return key;
    }

    private static Style cachedTextStyle(long key, Key font, TextColor color, ShadowColor shadow, boolean bold) {
        Style cached = TEXT_STYLE_CACHE.get(key);
        if (cached != null) return cached;
        if (TEXT_STYLE_CACHE.size() >= MAX_TEXT_STYLE_CACHE) TEXT_STYLE_CACHE.clear();
        Style.Builder sb = Style.style().font(font);
        if (color != null) sb.color(color);
        if (shadow != null) sb.shadowColor(shadow);
        if (bold) sb.decoration(TextDecoration.BOLD, true);
        Style built = sb.build();
        TEXT_STYLE_CACHE.put(key, built);
        return built;
    }

    private static String itemTag(ItemStack item) {
        if (item == null) return "null";
        StringBuilder sb = new StringBuilder("item:");
        try {
            Material type = item.getType();
            sb.append(type == null ? "null" : type.getKey().asString());
        } catch (Throwable ignored) { sb.append('?'); }
        sb.append(':');
        try { sb.append(item.getAmount()); } catch (Throwable ignored) { sb.append('?'); }
        sb.append(':');
        try {
            ItemMeta meta = item.getItemMeta();
            sb.append(meta == null ? "none" : Integer.toHexString(meta.hashCode()));
        } catch (Throwable ignored) { sb.append('?'); }
        return sb.toString();
    }

    private static long nullableFloatWord(Float value) {
        return value == null ? -1L : (Float.floatToIntBits(value) & 0xFFFFFFFFL);
    }

    private static long mixString1(long h, String s) {
        if (s == null) return mix1(h, 0x9E3779B97F4A7C15L);
        h = mix1(h, s.length());
        for (int i = 0, n = s.length(); i < n; i++) h = mix1(h, s.charAt(i));
        return mix1(h, 0xFFFFL);
    }

    private static long mixString2(long h, String s) {
        if (s == null) return mix2(h, 0x9E3779B97F4A7C15L);
        h = mix2(h, s.length());
        for (int i = 0, n = s.length(); i < n; i++) h = mix2(h, s.charAt(i));
        return mix2(h, 0xFFFFL);
    }

    /**
     * Zero-compilation 128-bit structural fingerprint of this canvas for ultra-fast live frame deduplication
     * and compiled-dialog caching (avoids double {@link #compile()} and JSON serialization on the server tick).
     */
    public String fastSignature() {
        long h1 = 0xcbf29ce484222325L;
        long h2 = 0x9e3779b97f4a7c15L;
        h1 = mix1(h1, width); h2 = mix2(h2, height);
        if (dialogType instanceof DialogTypeSpec.Notice) {
            h1 = mix1(h1, 0x4E4F5449L); h2 = mix2(h2, 0x4E4F5449L);
        } else {
            String dialogTypeKey = String.valueOf(dialogType);
            h1 = mixString1(h1, dialogTypeKey); h2 = mixString2(h2, dialogTypeKey);
        }
        if (title == null || title.equals(Component.empty())) {
            h1 = mix1(h1, 0x5449544CL); h2 = mix2(h2, 0x5449544CL);
        } else {
            String titleKey = title.toString();
            h1 = mixString1(h1, titleKey); h2 = mixString2(h2, titleKey);
        }
        if (externalTitle == null) {
            h1 = mix1(h1, 0x4558544CL); h2 = mix2(h2, 0x4558544CL);
        } else {
            String externalTitleKey = externalTitle.toString();
            h1 = mixString1(h1, externalTitleKey); h2 = mixString2(h2, externalTitleKey);
        }
        h1 = mix1(h1, submitColumns); h2 = mix2(h2, submitColumns);
        int debugFlag = debugWireframe ? 1 : 0;
        h1 = mix1(h1, debugFlag); h2 = mix2(h2, debugFlag);
        h1 = mix1(h1, spriteDraws.size()); h2 = mix2(h2, textDraws.size());
        h1 = mix1(h1, hitEntries.size());
        for (int i = 0, n = spriteDraws.size(); i < n; i++) {
            SpriteDraw d = spriteDraws.get(i);
            SpriteAtlas.Sprite sp = d.sprite();
            long packed = (((long) sp.codepoint()) << 48) ^ (((long) (d.x() & 0xFFFF)) << 32)
                ^ (d.tintRgb() & 0xFFFFFFL);
            long yWord = ((long) d.y() * 0x9e3779b97f4a7c15L);
            h1 = mix1(h1, packed);
            h1 = mix1(h1, yWord);
            h2 = mix2(h2, packed ^ sp.advance());
            h2 = mix2(h2, yWord ^ 0x517CC1B727220A95L);
        }
        for (int i = 0, n = textDraws.size(); i < n; i++) {
            TextDraw td = textDraws.get(i);
            int flags = (td.micro() ? 1 : 0) | (td.bold() ? 2 : 0) | (td.shadow() ? 4 : 0) | (td.large() ? 8 : 0);
            long packed = (((long) (td.x() & 0xFFFF)) << 40) ^ (((long) (td.y() & 0xFFFF)) << 24) ^ (td.colorRgb() & 0xFFFFFFL);
            h1 = mix1(h1, packed ^ flags);
            h2 = mix2(h2, packed);
            String txt = td.text();
            for (int j = 0, len = txt.length(); j < len; j++) {
                char ch = txt.charAt(j);
                h1 = mix1(h1, ch);
                h2 = mix2(h2, ch + j * 31L);
            }
            h1 = mix1(h1, 0xFFFFL);
        }
        for (int i = 0, n = hitEntries.size(); i < n; i++) {
            HitEntry entry = hitEntries.get(i);
            SpriteAtlas.Sprite sp = entry.hitSprite();
            long packed = (((long) sp.codepoint()) << 48) ^ (((long) (entry.x() & 0xFFFF)) << 32)
                ^ (((long) (entry.y() & 0xFFFF)) << 16) ^ (entry.w() ^ (entry.h() << 8));
            h1 = mix1(h1, packed);
            h2 = mix2(h2, packed);
            HitClick click = entry.click();
            int clickType;
            String clickValue;
            if (click instanceof HitClick.Custom custom) { clickType = 1; clickValue = custom.actionId(); }
            else if (click instanceof HitClick.OpenUrl url) { clickType = 2; clickValue = url.url(); }
            else if (click instanceof HitClick.CopyToClipboard copy) { clickType = 3; clickValue = copy.text(); }
            else if (click instanceof HitClick.SuggestCommand suggest) { clickType = 4; clickValue = suggest.command(); }
            else { clickType = 0; clickValue = null; }
            h1 = mix1(h1, clickType); h2 = mix2(h2, clickType);
            h1 = mixString1(h1, clickValue); h2 = mixString2(h2, clickValue);
            String hover = entry.hoverTag();
            h1 = mixString1(h1, hover); h2 = mixString2(h2, hover);
        }
        h1 = mix1(h1, inputs.size()); h2 = mix2(h2, inputs.size());
        for (int i = 0, n = inputs.size(); i < n; i++) {
            DialogInputSpec input = inputs.get(i);
            h1 = mixString1(h1, input.key()); h2 = mixString2(h2, input.key());
            String label = String.valueOf(input.label());
            h1 = mixString1(h1, label); h2 = mixString2(h2, label);
            if (input instanceof DialogInputSpec.TextInput text) {
                h1 = mix1(h1, 1); h2 = mix2(h2, 1);
                h1 = mix1(h1, text.width()); h2 = mix2(h2, text.width());
                h1 = mixString1(h1, text.initial()); h2 = mixString2(h2, text.initial());
                h1 = mix1(h1, text.maxLength()); h2 = mix2(h2, text.maxLength());
                int visible = text.labelVisible() ? 1 : 0;
                h1 = mix1(h1, visible); h2 = mix2(h2, visible);
                int maxLines = text.multilineMaxLines() == null ? -1 : text.multilineMaxLines();
                h1 = mix1(h1, maxLines); h2 = mix2(h2, maxLines);
                int height = text.multilineHeight() == null ? -1 : text.multilineHeight();
                h1 = mix1(h1, height); h2 = mix2(h2, height);
            } else if (input instanceof DialogInputSpec.NumberRangeInput number) {
                h1 = mix1(h1, 2); h2 = mix2(h2, 2);
                h1 = mix1(h1, number.width()); h2 = mix2(h2, number.width());
                int startBits = Float.floatToIntBits(number.start());
                int endBits = Float.floatToIntBits(number.end());
                h1 = mix1(h1, startBits); h2 = mix2(h2, startBits);
                h1 = mix1(h1, endBits); h2 = mix2(h2, endBits);
                long step = nullableFloatWord(number.step());
                h1 = mix1(h1, step); h2 = mix2(h2, step);
                long initial = nullableFloatWord(number.initial());
                h1 = mix1(h1, initial); h2 = mix2(h2, initial);
                h1 = mixString1(h1, number.labelFormat()); h2 = mixString2(h2, number.labelFormat());
            } else if (input instanceof DialogInputSpec.BooleanInput bool) {
                h1 = mix1(h1, 3); h2 = mix2(h2, 3);
                int initial = bool.initial() ? 1 : 0;
                h1 = mix1(h1, initial); h2 = mix2(h2, initial);
                h1 = mixString1(h1, bool.onTrue()); h2 = mixString2(h2, bool.onTrue());
                h1 = mixString1(h1, bool.onFalse()); h2 = mixString2(h2, bool.onFalse());
            } else if (input instanceof DialogInputSpec.SingleOptionInput option) {
                h1 = mix1(h1, 4); h2 = mix2(h2, 4);
                h1 = mix1(h1, option.width()); h2 = mix2(h2, option.width());
                int visible = option.labelVisible() ? 1 : 0;
                h1 = mix1(h1, visible); h2 = mix2(h2, visible);
                List<DialogInputSpec.SingleOptionInput.OptionEntry> entries = option.entries();
                h1 = mix1(h1, entries.size()); h2 = mix2(h2, entries.size());
                for (DialogInputSpec.SingleOptionInput.OptionEntry entry : entries) {
                    h1 = mixString1(h1, entry.id()); h2 = mixString2(h2, entry.id());
                    String display = String.valueOf(entry.display());
                    h1 = mixString1(h1, display); h2 = mixString2(h2, display);
                    int initial = entry.initial() ? 1 : 0;
                    h1 = mix1(h1, initial); h2 = mix2(h2, initial);
                }
            }
        }
        h1 = mix1(h1, itemBodies.size()); h2 = mix2(h2, itemBodies.size());
        for (int i = 0, n = itemBodies.size(); i < n; i++) {
            ItemBodySpec body = itemBodies.get(i);
            String item = itemTag(body.item());
            h1 = mixString1(h1, item); h2 = mixString2(h2, item);
            String description = body.description() == null ? null : body.description().toString();
            h1 = mixString1(h1, description); h2 = mixString2(h2, description);
            h1 = mix1(h1, body.descriptionWidth()); h2 = mix2(h2, body.descriptionWidth());
            int decorations = body.showDecorations() ? 1 : 0;
            h1 = mix1(h1, decorations); h2 = mix2(h2, decorations);
            int tooltip = body.showTooltip() ? 1 : 0;
            h1 = mix1(h1, tooltip); h2 = mix2(h2, tooltip);
            h1 = mix1(h1, body.width()); h2 = mix2(h2, body.width());
            h1 = mix1(h1, body.height()); h2 = mix2(h2, body.height());
        }
        h1 = mix1(h1, submitButtons.size()); h2 = mix2(h2, submitButtons.size());
        for (int i = 0, n = submitButtons.size(); i < n; i++) {
            DialogButtonSpec button = submitButtons.get(i);
            String label = String.valueOf(button.label());
            h1 = mixString1(h1, label); h2 = mixString2(h2, label);
            String tooltip = button.tooltip() == null ? null : button.tooltip().toString();
            h1 = mixString1(h1, tooltip); h2 = mixString2(h2, tooltip);
            h1 = mix1(h1, button.width()); h2 = mix2(h2, button.width());
            h1 = mixString1(h1, button.actionId()); h2 = mixString2(h2, button.actionId());
        }
        h1 = mix1(h1, objectDraws.size()); h2 = mix2(h2, objectDraws.size());
        for (int i = 0, n = objectDraws.size(); i < n; i++) {
            ObjectDraw draw = objectDraws.get(i);
            long packed = (((long) (draw.x() & 0xFFFF)) << 32) ^ (((long) (draw.y() & 0xFFFF)) << 16);
            h1 = mix1(h1, packed); h2 = mix2(h2, packed);
            h1 = mixString1(h1, draw.sigTag()); h2 = mixString2(h2, draw.sigTag());
        }
        return Long.toHexString(h1) + ':' + Long.toHexString(h2);
    }

    private static long mix1(long h, long v) { return (h ^ v) * 0x100000001b3L; }
    private static long mix2(long h, long v) {
        long z = h ^ (v + 0x9e3779b97f4a7c15L + (h << 6) + (h >>> 2));
        return (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
    }

    private static final int[] DEBUG_WIREFRAME_COLORS = {0x4CC9F0, 0xE8A855, 0x52D17B, 0xE879F9, 0xE06C75};

    private void emitDebugWireframe(Line[] lines, Line line0) {
        SpriteAtlas.Sprite px1 = atlas.getOrNull("px_1");
        if (px1 == null) return;
        for (int i = 0; i < hitEntries.size(); i++) {
            HitEntry entry = hitEntries.get(i);
            int color = DEBUG_WIREFRAME_COLORS[i % DEBUG_WIREFRAME_COLORS.length];
            emitDebugStrip(line0, entry.x(), entry.y(), entry.w(), 1, color, px1);
            if (entry.h() > 1) emitDebugStrip(line0, entry.x(), entry.y() + entry.h() - 1, entry.w(), 1, color, px1);
            if (entry.h() > 2) {
                emitDebugStrip(line0, entry.x(), entry.y() + 1, 1, entry.h() - 2, color, px1);
                if (entry.w() > 1) emitDebugStrip(line0, entry.x() + entry.w() - 1, entry.y() + 1, 1, entry.h() - 2, color, px1);
            }
            if (entry.y() + 2 < height && entry.w() >= 18 && entry.h() >= 10) {
                String rawTag = entry.x() + "," + entry.y() + " " + entry.w() + "x" + entry.h();
                String tag = DialogFonts.truncateMicro(rawTag, entry.w() - 4);
                if (!tag.isEmpty()) emitDebugTag(lines, entry.x() + 2, entry.y() + 2, tag, color);
            }
        }
    }

    private void emitDebugStrip(Line line0, int rx, int ry, int rw, int rh, int rgb, SpriteAtlas.Sprite px1) {
        if (rw <= 0 || rh <= 0) return;
        int color = rgb & 0xFFFFFF;
        int startY = Math.max(0, ry);
        int endY = Math.min(height, ry + rh);
        for (int cy = startY; cy < endY; cy++) {
            if (!atlas.isBoundAtY(px1, cy)) continue;
            Key font = SpriteAtlas.spriteFontKey(cy);
            TextColor col = cachedColor(color);
            int curX = rx, remW = rw;
            while (remW > 0) {
                int sw = pickGreedy(remW, SMOOTH_STRIP_WIDTHS);
                String id = sw == 1 ? "px_1" : "px_" + sw + "x1";
                SpriteAtlas.Sprite sp = atlas.getOrNull(id);
                if (sp != null) {
                    if (atlas.isBoundAtY(sp, cy)) line0.emit(sp.glyph(), sp.advance(), curX, font, cy, col, null, null, null, false);
                } else {
                    for (int k = 0; k < sw; k++) {
                        if (atlas.isBoundAtY(px1, cy)) line0.emit(px1.glyph(), px1.advance(), curX + k, font, cy, col, null, null, null, false);
                    }
                }
                curX += sw;
                remW -= sw;
            }
        }
    }

    private void emitDebugTag(Line[] lines, int x, int y, String tag, int rgb) {
        if (y < 0 || y >= height) return;
        int color = rgb & 0xFFFFFF;
        int idx = y / DialogFonts.LINE_HEIGHT;
        int shift = y % DialogFonts.LINE_HEIGHT;
        Line line = lines[idx];
        if (line == null) lines[idx] = line = new Line();
        Key font = DialogFonts.microKey(shift);
        TextColor col = cachedColor(color);
        ShadowColor sh = DEFAULT_SHADOW;
        long styleKey = textStyleKey(true, false, true, false, shift, color);
        StringBuilder enc = new StringBuilder(tag.length() + 4);
        int adv = 0;
        for (int j = 0, len = tag.length(); j < len; j++) {
            char ch = tag.charAt(j);
            if (ch == ' ') {
                enc.append(DialogFonts.space(DialogFonts.MICRO_SPACE));
                adv += DialogFonts.MICRO_SPACE;
            } else {
                enc.append(ch);
                adv += DialogFonts.microCharAdvance(ch);
            }
        }
        if (adv <= 0) return;
        line.emit(enc.toString(), adv, x, font, -1, col, null, null, sh, false, styleKey);
    }

    /**
     * Z-order-preserving sprite run coalescer: greedily groups non-overlapping sprites sharing the
     * exact same {@code (y, tintRgb)} so {@link Line#emit} merges them into a single JSON component,
     * dramatically reducing dialog packet size on card grids and themed widget rows.
     */
    private void emitCoalescedSprites(Line line0) {
        int n = spriteDraws.size();
        if (n == 0) return;
        if (n <= 2) {
            for (int i = 0; i < n; i++) emitSpriteDraw(line0, spriteDraws.get(i));
            return;
        }
        boolean[] emitted = new boolean[n];
        for (int i = 0; i < n; i++) {
            if (emitted[i]) continue;
            SpriteDraw head = spriteDraws.get(i);
            emitted[i] = true;
            emitSpriteDraw(line0, head);
            int targetY = head.y();
            int targetTint = head.tintRgb();
            for (int j = i + 1; j < n; j++) {
                if (emitted[j]) continue;
                SpriteDraw cand = spriteDraws.get(j);
                if (cand.y() != targetY || cand.tintRgb() != targetTint) continue;
                boolean blocked = false;
                int cx = cand.x(), cy = cand.y(), cw = cand.sprite().width(), ch = cand.sprite().height();
                for (int k = i + 1; k < j; k++) {
                    if (emitted[k]) continue;
                    SpriteDraw prev = spriteDraws.get(k);
                    if (intersects(cx, cy, cw, ch, prev.x(), prev.y(), prev.sprite().width(), prev.sprite().height())) {
                        blocked = true;
                        break;
                    }
                }
                if (!blocked) {
                    emitted[j] = true;
                    emitSpriteDraw(line0, cand);
                }
            }
        }
    }

    private static void emitSpriteDraw(Line line0, SpriteDraw d) {
        line0.emit(d.sprite().glyph(), d.sprite().advance(), d.x(),
            SpriteAtlas.spriteFontKey(d.y()), d.y(), cachedColor(d.tintRgb()), null, null, null, false);
    }

    /**
     * Z-order-preserving text run coalescer: groups non-overlapping non-bold text draws on the same
     * text line sharing identical {@code (micro, shadow, shift, colorRgb)} so {@link Line#emit} merges
     * them into a single JSON component.
     */
    private void emitCoalescedText(Line[] lines) {
        int n = textDraws.size();
        if (n == 0) return;
        StringBuilder enc = new StringBuilder(64);
        if (n <= 2) {
            for (int i = 0; i < n; i++) emitTextDraw(lines, textDraws.get(i), enc);
            return;
        }
        int[] lineIdx = new int[n];
        long[] styleKeys = new long[n];
        int[] widths = new int[n];
        for (int i = 0; i < n; i++) {
            TextDraw td = textDraws.get(i);
            int y = td.y();
            lineIdx[i] = y / DialogFonts.LINE_HEIGHT;
            CustomFontCompiler.CompiledFont cf = td.customFont() == null ? null : DialogFonts.customFont(td.customFont());
            styleKeys[i] = cf != null ? -1L
                : textStyleKey(td.micro(), td.bold(), td.shadow(), td.large(), y % DialogFonts.LINE_HEIGHT, td.colorRgb());
            widths[i] = cf != null ? cf.measure(td.text(), td.bold())
                : (td.micro() ? DialogFonts.measureMicro(td.text())
                : (td.large() ? DialogFonts.measureLarge(td.text(), td.bold()) : DialogFonts.measure(td.text(), td.bold())));
        }
        boolean[] emitted = new boolean[n];
        for (int i = 0; i < n; i++) {
            if (emitted[i]) continue;
            TextDraw head = textDraws.get(i);
            emitted[i] = true;
            emitTextDraw(lines, head, enc);
            if (head.bold()) continue;
            int targetLine = lineIdx[i];
            long targetKey = styleKeys[i];
            for (int j = i + 1; j < n; j++) {
                if (emitted[j] || lineIdx[j] != targetLine || styleKeys[j] != targetKey) continue;
                TextDraw cand = textDraws.get(j);
                if (cand.bold()) continue;
                int cx = cand.x(), cw = widths[j];
                boolean blocked = false;
                for (int k = i + 1; k < j; k++) {
                    if (emitted[k] || lineIdx[k] != targetLine) continue;
                    TextDraw prev = textDraws.get(k);
                    if (cx < prev.x() + widths[k] && cx + cw > prev.x()) {
                        blocked = true;
                        break;
                    }
                }
                if (!blocked) {
                    emitted[j] = true;
                    emitTextDraw(lines, cand, enc);
                }
            }
        }
    }

    private static void emitTextDraw(Line[] lines, TextDraw td, StringBuilder enc) {
        int y = td.y(), idx = y / DialogFonts.LINE_HEIGHT, shift = y % DialogFonts.LINE_HEIGHT, curX = td.x();
        CustomFontCompiler.CompiledFont cf = td.customFont() == null ? null : DialogFonts.customFont(td.customFont());
        int sp = cf != null ? cf.spaceAdvance() : (td.micro() ? DialogFonts.MICRO_SPACE : (td.large() ? DialogFonts.LARGE_SPACE : 4));
        Line line = lines[idx]; if (line == null) lines[idx] = line = new Line();
        Key font = cf != null ? cf.fontKey(shift) : (td.micro() ? DialogFonts.microKey(shift) : (td.large() ? DialogFonts.largeKey(shift) : DialogFonts.textKey(shift)));
        ShadowColor sh = td.shadow() ? DEFAULT_SHADOW : null; TextColor col = cachedColor(td.colorRgb()); String s = td.text();
        long styleKey = cf != null ? -1L : textStyleKey(td.micro(), td.bold(), td.shadow(), td.large(), shift, td.colorRgb());
        if (!td.bold()) {
            enc.setLength(0); int adv = 0;
            for (int j = 0, len = s.length(); j < len; j++) {
                char ch = s.charAt(j);
                if (ch == ' ') { enc.append(DialogFonts.space(sp)); adv += sp; }
                else {
                    enc.append(ch);
                    adv += cf != null ? cf.charWidth(ch, false)
                        : (td.micro() ? DialogFonts.microCharAdvance(ch)
                        : (td.large() ? DialogFonts.largeCharWidth(ch, false) : DialogFonts.charWidth(ch, false)));
                }
            }
            line.emit(enc.toString(), adv, curX, font, -1, col, null, null, sh, false, styleKey);
        } else for (int st = 0, len = s.length(); st < len; ) {
            if (s.charAt(st) == ' ') { curX += sp; st++; continue; }
            int end = st; while (end < len && s.charAt(end) != ' ') end++;
            String w = s.substring(st, end);
            int adv = cf != null ? cf.measure(w, true)
                : (td.large() ? DialogFonts.measureLarge(w, true) : DialogFonts.measure(w, true));
            line.emit(w, adv, curX, font, -1, col, null, null, sh, true, styleKey); curX += adv; st = end;
        }
    }

    public Component compile() {
        Component cached = cachedCompiled;
        if (cached != null) return cached;
        int lastLine = Math.max(0, (height - 1) / DialogFonts.LINE_HEIGHT);
        Line[] lines = new Line[lastLine + 1];
        Line line0 = lines[0] = new Line();

        emitCoalescedSprites(line0);
        for (HitEntry entry : hitEntries) line0.emit(entry.hitSprite().glyph(), entry.hitSprite().advance(), entry.x(), SpriteAtlas.spriteFontKey(entry.y()), -1,
            null, entry.click().toClickEvent(), entry.hover(), null, false);

        for (ObjectDraw draw : objectDraws) {
            int idx = draw.y() / DialogFonts.LINE_HEIGHT;
            Line line = lines[idx]; if (line == null) lines[idx] = line = new Line();
            line.emitObject(draw.component(), OBJECT_ADVANCE, draw.x());
        }

        emitCoalescedText(lines);

        if (debugWireframe) emitDebugWireframe(lines, line0);

        if (lines[lastLine] == null) lines[lastLine] = new Line(); lines[lastLine].used = true;
        TextComponent.Builder root = Component.text().color(NamedTextColor.WHITE).shadowColor(ShadowColor.none())
            .decoration(TextDecoration.ITALIC, false).decoration(TextDecoration.BOLD, false);
        for (int i = 0; i <= lastLine; i++) { if (i > 0) root.append(Component.newline()); if (lines[i] != null && lines[i].used) root.append(lines[i].finish(width)); }
        Component built = root.build();
        cachedCompiled = built;
        return built;
    }

    /** Translation view over a root {@link PixelCanvas}; all coordinates are offset by {@code (offsetX, offsetY)}. */
    public static final class SubCanvas {
        private final PixelCanvas root;
        private final int offsetX, offsetY;

        public SubCanvas(PixelCanvas root, int offsetX, int offsetY) {
            if (root == null) throw new IllegalArgumentException("SubCanvas root must not be null");
            this.root = root;
            this.offsetX = offsetX;
            this.offsetY = offsetY;
        }

        public PixelCanvas root() { return root; }
        public int offsetX() { return offsetX; }
        public int offsetY() { return offsetY; }
        public int width() { return root.width(); }
        public int height() { return root.height(); }

        public SubCanvas subCanvas(int dx, int dy) { return new SubCanvas(root, offsetX + dx, offsetY + dy); }

        public Viewport viewport(int clipX, int clipY, int clipWidth, int clipHeight, double camX, double camY, double zoom) {
            return new Viewport(root, offsetX + clipX, offsetY + clipY, clipWidth, clipHeight, camX, camY, zoom);
        }

        public Viewport viewport(int clipX, int clipY, int clipWidth, int clipHeight) {
            return new Viewport(root, offsetX + clipX, offsetY + clipY, clipWidth, clipHeight, 0.0d, 0.0d, 1.0d);
        }

        public void drawSprite(String id, int x, int y, int tintRgb) { root.drawSprite(id, offsetX + x, offsetY + y, tintRgb); }
        public void drawSprite(SpriteAtlas.Sprite s, int x, int y, int tintRgb) { root.drawSprite(s, offsetX + x, offsetY + y, tintRgb); }
        public void drawBar(int x, int y, int filled, int rgb) { root.drawBar(offsetX + x, offsetY + y, filled, rgb); }
        public void drawBar(int x, int y, int filled, int total, int rgb) { root.drawBar(offsetX + x, offsetY + y, filled, total, rgb); }
        public void drawSmoothBar(int x, int y, int width, int height, double progress, int fillRgb, int bgRgb) {
            root.drawSmoothBar(offsetX + x, offsetY + y, width, height, progress, fillRgb, bgRgb);
        }
        public void drawNineSlice(String nineSliceId, int x, int y, int width, int height, int tintRgb) {
            root.drawNineSlice(nineSliceId, offsetX + x, offsetY + y, width, height, tintRgb);
        }
        public void drawCustomFontText(String text, String fontId, int x, int y, int rgb, boolean bold, boolean shadow, Align align) {
            root.drawCustomFontText(text, fontId, offsetX + x, offsetY + y, rgb, bold, shadow, align);
        }
        public void drawText(String text, int x, int y, int rgb, boolean bold, boolean shadow, Align align) {
            root.drawText(text, offsetX + x, offsetY + y, rgb, bold, shadow, align);
        }
        public void drawMicro(String text, int x, int y, int rgb, boolean shadow, Align align) {
            root.drawMicro(text, offsetX + x, offsetY + y, rgb, shadow, align);
        }
        public void drawLargeText(String text, int x, int y, int rgb, boolean bold, boolean shadow, Align align) {
            root.drawLargeText(text, offsetX + x, offsetY + y, rgb, bold, shadow, align);
        }
        public int drawWrappedLargeText(String text, int x, int y, int maxWidth, int lineHeight, int maxLines,
                                        int rgb, boolean bold, boolean shadow, Align align) {
            return root.drawWrappedLargeText(text, offsetX + x, offsetY + y, maxWidth, lineHeight, maxLines, rgb, bold, shadow, align);
        }
        public int drawWrappedText(String text, int x, int y, int maxWidth, int lineHeight, int maxLines,
                                   int rgb, boolean bold, boolean shadow, Align align) {
            return root.drawWrappedText(text, offsetX + x, offsetY + y, maxWidth, lineHeight, maxLines, rgb, bold, shadow, align);
        }
        public int drawWrappedMicro(String text, int x, int y, int maxWidth, int lineHeight, int maxLines,
                                    int rgb, boolean shadow, Align align) {
            return root.drawWrappedMicro(text, offsetX + x, offsetY + y, maxWidth, lineHeight, maxLines, rgb, shadow, align);
        }
        public void drawRichSpans(List<RichText.Span> spans, int x, int y,
                                  boolean micro, boolean shadow, boolean large, Align align) {
            root.drawRichSpans(spans, offsetX + x, offsetY + y, micro, shadow, large, align);
        }
        public void drawRichText(String text, int x, int y, int baseRgb, boolean baseBold,
                                 boolean micro, boolean shadow, boolean large, Align align, ThemePalette theme) {
            root.drawRichText(text, offsetX + x, offsetY + y, baseRgb, baseBold, micro, shadow, large, align, theme);
        }
        public int drawWrappedRichText(List<RichText.Span> spans, int x, int y, int maxWidth, int lineHeight, int maxLines,
                                       boolean micro, boolean shadow, boolean large, Align align) {
            return root.drawWrappedRichText(spans, offsetX + x, offsetY + y, maxWidth, lineHeight, maxLines, micro, shadow, large, align);
        }
        public void drawTileGrid(int x, int y, int cols, int rows, int tileSize, int[] colors) {
            root.drawTileGrid(offsetX + x, offsetY + y, cols, rows, tileSize, colors);
        }
        public void drawDashedLine(int x0, int y0, int x1, int y1, int dotSize, int stepPx, int rgb) {
            root.drawDashedLine(offsetX + x0, offsetY + y0, offsetX + x1, offsetY + y1, dotSize, stepPx, rgb);
        }
        public void drawMarker(String spriteId, int centerX, int centerY, int tintRgb) {
            root.drawMarker(spriteId, offsetX + centerX, offsetY + centerY, tintRgb);
        }
        public void drawSolidRect(int x, int y, int width, int height, int rgb) {
            root.drawSolidRect(offsetX + x, offsetY + y, width, height, rgb);
        }
        public void drawBoxOutline(int x, int y, int width, int height, int rgb) {
            root.drawBoxOutline(offsetX + x, offsetY + y, width, height, rgb);
        }
        public void occludeRegion(int x, int y, int width, int height) {
            root.occludeRegion(offsetX + x, offsetY + y, width, height);
        }
        public void clearHitboxes() { root.clearHitboxes(); }
        public void drawPlayerHead(Player player, int x, int y, boolean hat) { root.drawPlayerHead(player, offsetX + x, offsetY + y, hat); }
        public void drawPlayerHead(UUID uuid, int x, int y, boolean hat) { root.drawPlayerHead(uuid, offsetX + x, offsetY + y, hat); }
        public void drawPlayerHead(String playerName, int x, int y, boolean hat) { root.drawPlayerHead(playerName, offsetX + x, offsetY + y, hat); }
        public void drawAtlasSprite(Key atlas, Key sprite, int x, int y) { root.drawAtlasSprite(atlas, sprite, offsetX + x, offsetY + y); }
        public void drawAtlasSprite(Key sprite, int x, int y) { root.drawAtlasSprite(sprite, offsetX + x, offsetY + y); }
        public void addHitbox(SpriteAtlas.Sprite s, int x, int y, String actionId, Component tooltip) {
            root.addHitbox(s, offsetX + x, offsetY + y, actionId, tooltip);
        }
        public void addHitbox(SpriteAtlas.Sprite s, int x, int y, HitClick click, HoverEvent<?> hover) {
            root.addHitbox(s, offsetX + x, offsetY + y, click, hover);
        }
        public void addItemHitbox(SpriteAtlas.Sprite s, int x, int y, String actionId, ItemStack hoverItem) {
            root.addItemHitbox(s, offsetX + x, offsetY + y, actionId, hoverItem);
        }
        public void addUrlHitbox(SpriteAtlas.Sprite s, int x, int y, String url, Component tooltip) {
            root.addUrlHitbox(s, offsetX + x, offsetY + y, url, tooltip);
        }
        public void addCopyHitbox(SpriteAtlas.Sprite s, int x, int y, String copyText, Component tooltip) {
            root.addCopyHitbox(s, offsetX + x, offsetY + y, copyText, tooltip);
        }
        public void addSuggestHitbox(SpriteAtlas.Sprite s, int x, int y, String command, Component tooltip) {
            root.addSuggestHitbox(s, offsetX + x, offsetY + y, command, tooltip);
        }
    }

    /**
     * Bounds-clipped camera viewport over a {@link PixelCanvas}. Projects world coordinates
     * {@code (wx, wy)} through camera center {@code (camX, camY)} and {@code zoom} into screen space,
     * discarding or clipping any draw call that falls outside {@code [clipX, clipX + clipWidth) x [clipY, clipY + clipHeight)}.
     */
    public static final class Viewport {
        private final PixelCanvas root;
        private final int clipX, clipY, clipWidth, clipHeight;
        private final double camX, camY, zoom;

        public Viewport(PixelCanvas root, int clipX, int clipY, int clipWidth, int clipHeight,
                        double camX, double camY, double zoom) {
            if (root == null) throw new IllegalArgumentException("Viewport root must not be null");
            if (!Double.isFinite(camX) || !Double.isFinite(camY)) {
                throw new IllegalArgumentException("Camera position must be finite: (" + camX + ", " + camY + ")");
            }
            if (!Double.isFinite(zoom) || zoom <= 0.0d) {
                throw new IllegalArgumentException("Camera zoom must be finite and > 0: " + zoom);
            }
            this.root = root;
            int x0 = Math.max(0, clipX);
            int y0 = Math.max(0, clipY);
            int x1 = Math.min(root.width(), clipX + Math.max(0, clipWidth));
            int y1 = Math.min(root.height(), clipY + Math.max(0, clipHeight));
            this.clipX = x0;
            this.clipY = y0;
            this.clipWidth = Math.max(0, x1 - x0);
            this.clipHeight = Math.max(0, y1 - y0);
            this.camX = camX;
            this.camY = camY;
            this.zoom = zoom;
        }

        public PixelCanvas root() { return root; }
        public int clipX() { return clipX; }
        public int clipY() { return clipY; }
        public int clipWidth() { return clipWidth; }
        public int clipHeight() { return clipHeight; }
        public double camX() { return camX; }
        public double camY() { return camY; }
        public double zoom() { return zoom; }
        public boolean isEmpty() { return clipWidth <= 0 || clipHeight <= 0; }

        public int screenX(double worldX) {
            return clipX + clipWidth / 2 + (int) Math.round((worldX - camX) * zoom);
        }

        public int screenY(double worldY) {
            return clipY + clipHeight / 2 + (int) Math.round((worldY - camY) * zoom);
        }

        public boolean containsPoint(int sx, int sy) {
            return !isEmpty() && sx >= clipX && sx < clipX + clipWidth && sy >= clipY && sy < clipY + clipHeight;
        }

        public boolean containsRect(int sx, int sy, int sw, int sh) {
            return !isEmpty() && sw > 0 && sh > 0
                && sx >= clipX && sy >= clipY
                && (long) sx + (long) sw <= (long) clipX + (long) clipWidth
                && (long) sy + (long) sh <= (long) clipY + (long) clipHeight;
        }

        public void drawClippedSolidRect(int sx, int sy, int sw, int sh, int rgb) {
            if (isEmpty() || sw <= 0 || sh <= 0) return;
            int x0 = Math.max(clipX, sx);
            int y0 = Math.max(clipY, sy);
            int x1 = Math.min(clipX + clipWidth, sx + sw);
            int y1 = Math.min(clipY + clipHeight, sy + sh);
            if (x1 <= x0 || y1 <= y0) return;
            root.drawSolidRect(x0, y0, x1 - x0, y1 - y0, rgb);
        }

        public void drawClippedSprite(SpriteAtlas.Sprite s, int sx, int sy, int tintRgb) {
            if (s == null || isEmpty()) return;
            if (!containsRect(sx, sy, s.width(), s.height())) return;
            if (!root.atlas.isBoundAtY(s, sy)) return;
            root.drawSprite(s, sx, sy, tintRgb);
        }

        public void drawClippedSprite(String id, int sx, int sy, int tintRgb) {
            if (id == null || isEmpty()) return;
            drawClippedSprite(root.atlas.getOrNull(id), sx, sy, tintRgb);
        }

        public void drawClippedAtlasSprite(Key atlasKey, Key spriteKey, int sx, int sy) {
            if (spriteKey == null || isEmpty()) return;
            if (!containsRect(sx, sy, OBJECT_ADVANCE, OBJECT_ADVANCE)) return;
            root.drawAtlasSprite(atlasKey, spriteKey, sx, sy);
        }

        public void drawClippedText(String text, int sx, int sy, int rgb, boolean bold, boolean shadow, Align align) {
            if (text == null || text.isEmpty() || isEmpty()) return;
            String norm = DialogFonts.normalizeText(text);
            if (norm.isEmpty()) return;
            int w = DialogFonts.measure(norm, bold);
            int ax = alignX(sx, w, align);
            if (!containsRect(ax, sy, Math.max(1, w), 8)) return;
            root.drawText(norm, sx, sy, rgb, bold, shadow, align);
        }

        public void drawClippedMicro(String text, int sx, int sy, int rgb, boolean shadow, Align align) {
            if (text == null || text.isEmpty() || isEmpty()) return;
            String norm = DialogFonts.normalizeMicroText(text);
            if (norm.isEmpty()) return;
            int w = DialogFonts.measureMicro(norm);
            int ax = alignX(sx, w, align);
            if (!containsRect(ax, sy, Math.max(1, w), 6)) return;
            root.drawMicro(norm, sx, sy, rgb, shadow, align);
        }

        public void drawClippedDashedLine(int x0, int y0, int x1, int y1, int dotSize, int stepPx, int rgb) {
            if (isEmpty()) return;
            int size = dotSize <= 1 ? 1 : (dotSize <= 2 ? 2 : (dotSize <= 4 ? 4 : (dotSize <= 6 ? 6 : 8)));
            SpriteAtlas.Sprite dot = root.atlas.getOrNull("px_" + size);
            if (dot == null) dot = root.atlas.getOrNull("px_4");
            if (dot == null) return;
            int step = Math.max(1, stepPx);
            double dx = x1 - x0, dy = y1 - y0;
            double dist = Math.hypot(dx, dy);
            int segments = dist <= 0.0d ? 0 : Math.max(1, (int) Math.round(dist / step));
            int count = segments + 1;
            int color = rgb & 0xFFFFFF;
            for (int i = 0; i < count; i++) {
                double t = segments == 0 ? 0.0d : (double) i / (double) segments;
                int px = (int) Math.round(x0 + dx * t) - dot.width() / 2;
                int py = (int) Math.round(y0 + dy * t) - dot.height() / 2;
                if (!containsRect(px, py, dot.width(), dot.height())) continue;
                if (!root.atlas.isBoundAtY(dot, py)) continue;
                root.drawSprite(dot, px, py, color);
            }
        }

        public void addClippedHitbox(SpriteAtlas.Sprite s, int sx, int sy, String actionId, Component tooltip) {
            if (s == null || actionId == null || isEmpty()) return;
            if (!containsRect(sx, sy, s.width(), s.height())) return;
            if (!root.atlas.isBoundAtY(s, sy)) return;
            root.addHitbox(s, sx, sy, actionId, tooltip);
        }

        public void drawWorldDashedLine(double wx0, double wy0, double wx1, double wy1, int dotSize, int stepPx, int rgb) {
            if (isEmpty()) return;
            drawClippedDashedLine(screenX(wx0), screenY(wy0), screenX(wx1), screenY(wy1), dotSize, stepPx, rgb);
        }

        /** Draws a dotted/dashed circle ring centered at world {@code (cx, cy)} clipped strictly inside the viewport. */
        public void drawWorldCircleRing(double cx, double cy, double worldRadius, int dotSize, int stepPx, int rgb) {
            if (isEmpty() || !Double.isFinite(worldRadius) || worldRadius <= 0.0d) return;
            int size = dotSize <= 1 ? 1 : (dotSize <= 2 ? 2 : 4);
            SpriteAtlas.Sprite dot = root.atlas.getOrNull("px_" + size);
            if (dot == null) return;
            double screenR = worldRadius * zoom;
            if (screenR < 2.0d) return;
            int scx = screenX(cx), scy = screenY(cy);
            int step = Math.max(2, stepPx);
            int count = Math.clamp((int) Math.round((2.0d * Math.PI * screenR) / step), 12, 96);
            int color = rgb & 0xFFFFFF;
            for (int i = 0; i < count; i++) {
                double angle = (2.0d * Math.PI * i) / count;
                int px = scx + (int) Math.round(Math.cos(angle) * screenR) - dot.width() / 2;
                int py = scy + (int) Math.round(Math.sin(angle) * screenR) - dot.height() / 2;
                if (!containsRect(px, py, dot.width(), dot.height())) continue;
                if (!root.atlas.isBoundAtY(dot, py)) continue;
                root.drawSprite(dot, px, py, color);
            }
        }

        public void drawWorldSpriteCentered(SpriteAtlas.Sprite s, double wx, double wy, int tintRgb) {
            if (s == null || isEmpty()) return;
            int sx = screenX(wx) - s.width() / 2;
            int sy = screenY(wy) - s.height() / 2;
            drawClippedSprite(s, sx, sy, tintRgb);
        }

        public void drawWorldSpriteCentered(String id, double wx, double wy, int tintRgb) {
            if (id == null || isEmpty()) return;
            drawWorldSpriteCentered(root.atlas.getOrNull(id), wx, wy, tintRgb);
        }

        public void drawWorldAtlasSpriteCentered(Key atlasKey, Key spriteKey, double wx, double wy) {
            if (spriteKey == null || isEmpty()) return;
            drawClippedAtlasSprite(atlasKey, spriteKey, screenX(wx) - OBJECT_ADVANCE / 2, screenY(wy) - OBJECT_ADVANCE / 2);
        }

        public void drawWorldText(String text, double wx, double wy, int rgb, boolean bold, boolean shadow, Align align) {
            if (isEmpty()) return;
            drawClippedText(text, screenX(wx), screenY(wy), rgb, bold, shadow, align);
        }

        public void drawWorldMicro(String text, double wx, double wy, int rgb, boolean shadow, Align align) {
            if (isEmpty()) return;
            drawClippedMicro(text, screenX(wx), screenY(wy), rgb, shadow, align);
        }

        public void addWorldHitboxCentered(SpriteAtlas.Sprite s, double wx, double wy, String actionId, Component tooltip) {
            if (s == null || actionId == null || isEmpty()) return;
            int sx = screenX(wx) - s.width() / 2;
            int sy = screenY(wy) - s.height() / 2;
            addClippedHitbox(s, sx, sy, actionId, tooltip);
        }
    }

    private static final class Line {
        private final TextComponent.Builder out = Component.text();
        private final StringBuilder run = new StringBuilder(32);
        private Key font; private int plainY = -1; private TextColor color;
        private ClickEvent click; private HoverEvent<?> hover; private ShadowColor shadow;
        private boolean bold, used; private int cursor; private long textStyleKey = -1L;

        void emit(String chars, int adv, int x, Key f, int yIdx, TextColor c, ClickEvent ck, HoverEvent<?> hv, ShadowColor sh, boolean b) {
            emit(chars, adv, x, f, yIdx, c, ck, hv, sh, b, -1L);
        }

        void emit(String chars, int adv, int x, Key f, int yIdx, TextColor c, ClickEvent ck, HoverEvent<?> hv, ShadowColor sh, boolean b, long styleKey) {
            used = true;
            if (!run.isEmpty() && b == bold && f == font && Objects.equals(c, color) && ck == click && Objects.equals(hv, hover) && sh == shadow) {
                int dx = x - cursor;
                if (dx == 0) { run.append(chars); cursor += adv; return; }
                if (!bold && click == null && hover == null) { run.append(DialogFonts.space(dx)).append(chars); cursor = x + adv; return; }
            }
            if (!b && ck == null && hv == null) {
                int dx = x - cursor;
                flush();
                font = f; plainY = yIdx; color = c; click = null; hover = null; shadow = sh; bold = false; textStyleKey = styleKey;
                if (dx != 0) run.append(DialogFonts.space(dx));
                run.append(chars);
                cursor = x + adv;
                return;
            }
            moveTo(x); flush();
            font = f; plainY = yIdx; color = c; click = ck; hover = hv; shadow = sh; bold = b; textStyleKey = styleKey;
            run.append(chars); cursor += adv;
        }

        void emitObject(ObjectComponent obj, int adv, int x) {
            used = true;
            moveTo(x);
            flush();
            out.append(obj);
            cursor += adv;
        }

        void moveTo(int targetX) {
            int dx = targetX - cursor; if (dx == 0) return;
            if (!run.isEmpty() && !bold && click == null && hover == null) { run.append(DialogFonts.space(dx)); cursor = targetX; return; }
            flush(); out.append(Component.text(DialogFonts.space(dx), SPACE_STYLE)); cursor = targetX;
        }

        private void flush() {
            if (run.isEmpty()) return;
            Style style;
            if (click == null && hover == null && plainY < 0 && textStyleKey != -1L) {
                style = cachedTextStyle(textStyleKey, font, color, shadow, bold);
            } else if (plainY >= 0 && shadow == null && !bold && click == null && hover == null) {
                style = color == null ? PLAIN_Y_STYLES[plainY] : cachedColoredYStyle(plainY, color.value(), font, color);
            } else {
                Style.Builder sb = Style.style().font(font);
                if (color != null) sb.color(color); if (shadow != null) sb.shadowColor(shadow); if (bold) sb.decoration(TextDecoration.BOLD, true);
                if (click != null) sb.clickEvent(click); if (hover != null) sb.hoverEvent(hover);
                style = sb.build();
            }
            out.append(Component.text(run.toString(), style));
            run.setLength(0); font = null; plainY = -1; color = null; click = null; hover = null; shadow = null; bold = false; textStyleKey = -1L;
        }

        Component finish(int w) { moveTo(w); flush(); return out.build(); }
    }
}
