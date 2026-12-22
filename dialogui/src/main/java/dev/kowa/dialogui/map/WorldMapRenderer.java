package dev.kowa.dialogui.map;

import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.pack.SpriteAtlas;
import net.kyori.adventure.text.Component;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Material;
import org.bukkit.World;

import java.awt.image.BufferedImage;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Virtual-thread-backed cached chunk top-block color sampler for {@code type: map_view}
 * and dynamic {@link BufferedImage} canvas renderer for {@code engine.showImage(...)}.
 * <p>
 * Sampling is strictly non-blocking on the render path: cached chunk tiles render immediately,
 * while uncached loaded chunks are snapshotted safely and cached asynchronously on Java 21
 * virtual threads. When a chunk is unloaded or in headless/unit-test environments, deterministic
 * procedural terrain colors provide a realistic preview.
 */
public final class WorldMapRenderer {

    /** Reserved session state key injecting the engine's {@link WorldMapRenderer}. */
    public static final String STATE_KEY = "__map_renderer";
    /** Reserved session state key injecting the engine's live {@code Collection<MapWaypoint>}. */
    public static final String WAYPOINTS_STATE_KEY = "__map_waypoints";

    private static final int MAX_CACHED_CHUNKS = 512;

    private record ChunkKey(String world, int cx, int cz, String mode) {}
    private record CachedChunk(int[] colors256, long cachedAtMs) {}

    private final ConcurrentHashMap<ChunkKey, CachedChunk> chunkCache = new ConcurrentHashMap<>(128);
    private final Set<ChunkKey> inFlight = ConcurrentHashMap.newKeySet();
    private final ExecutorService virtualPool = Executors.newVirtualThreadPerTaskExecutor();
    private volatile boolean closed = false;

    public WorldMapRenderer() {}

    public int cachedChunkCount() {
        return chunkCache.size();
    }

    public void clearCache() {
        chunkCache.clear();
    }

    public void shutdown() {
        closed = true;
        virtualPool.shutdownNow();
        chunkCache.clear();
        inFlight.clear();
    }

    /** Normalizes a map mode token ({@code auto}, {@code surface}, {@code cave}, {@code nether}, {@code end}). */
    public static String resolveMode(String rawMode, World world) {
        String m = rawMode == null ? "auto" : rawMode.trim().toLowerCase(Locale.ROOT);
        if ("surface".equals(m) || "cave".equals(m) || "nether".equals(m) || "end".equals(m)) return m;
        if (world != null) {
            try {
                World.Environment env = world.getEnvironment();
                if (env == World.Environment.NETHER) return "nether";
                if (env == World.Environment.THE_END) return "end";
            } catch (Throwable ignored) {}
        }
        return "surface";
    }

    /**
     * Samples a {@code cols x rows} RGB tile grid centered at {@code (centerX, centerZ)} where each
     * tile covers {@code blocksPerTile} world blocks. Circular clipping sets exterior cells to {@code -1}.
     */
    public int[] sampleGrid(World world, String worldName, double centerX, double centerZ,
                            int cols, int rows, double blocksPerTile, String rawMode, boolean round) {
        int safeCols = Math.max(1, cols);
        int safeRows = Math.max(1, rows);
        int[] out = new int[safeCols * safeRows];
        String mode = resolveMode(rawMode, world);
        String wn = (world != null && world.getName() != null)
            ? world.getName()
            : ((worldName == null || worldName.isBlank()) ? "world" : worldName.trim());
        double step = Math.max(0.25d, blocksPerTile);
        double halfCols = safeCols * 0.5d;
        double halfRows = safeRows * 0.5d;
        double radSq = Math.min(halfCols, halfRows) * Math.min(halfCols, halfRows);

        Set<ChunkKey> missingSnapshots = null;

        for (int r = 0; r < safeRows; r++) {
            double dy = (r + 0.5d) - halfRows;
            for (int c = 0; c < safeCols; c++) {
                double dx = (c + 0.5d) - halfCols;
                if (round && (dx * dx + dy * dy > radSq)) {
                    out[r * safeCols + c] = -1;
                    continue;
                }
                int bx = (int) Math.floor(centerX + dx * step);
                int bz = (int) Math.floor(centerZ + dy * step);
                int cx = bx >> 4;
                int cz = bz >> 4;
                ChunkKey key = new ChunkKey(wn, cx, cz, mode);
                CachedChunk cached = chunkCache.get(key);
                if (cached != null) {
                    int lx = bx & 15;
                    int lz = bz & 15;
                    out[r * safeCols + c] = cached.colors256()[(lz << 4) | lx];
                } else {
                    if (world != null && !closed && !inFlight.contains(key)) {
                        if (missingSnapshots == null) missingSnapshots = new LinkedHashSet<>();
                        missingSnapshots.add(key);
                    }
                    out[r * safeCols + c] = proceduralTerrainColor(wn, bx, bz, mode);
                }
            }
        }

        if (world != null && missingSnapshots != null && !missingSnapshots.isEmpty()) {
            scheduleChunkSampling(world, missingSnapshots);
        }
        return out;
    }

    private void scheduleChunkSampling(World world, Set<ChunkKey> keys) {
        int budget = 8; // cap snapshots per frame so tick time remains sub-millisecond
        for (ChunkKey key : keys) {
            if (budget-- <= 0) break;
            if (!inFlight.add(key)) continue;
            ChunkSnapshot snapshot;
            try {
                if (!world.isChunkLoaded(key.cx(), key.cz())) {
                    inFlight.remove(key);
                    continue;
                }
                snapshot = world.getChunkAt(key.cx(), key.cz()).getChunkSnapshot(true, false, false);
            } catch (Throwable ignored) {
                inFlight.remove(key);
                continue;
            }
            int minY = safeMinHeight(world);
            int maxY = safeMaxHeight(world);
            virtualPool.execute(() -> {
                try {
                    int[] pixels = sampleChunkSnapshot(snapshot, key.mode(), minY, maxY);
                    putCachedChunk(key, pixels);
                } catch (Throwable ignored) {
                } finally {
                    inFlight.remove(key);
                }
            });
        }
    }

    private void putCachedChunk(ChunkKey key, int[] pixels) {
        if (chunkCache.size() >= MAX_CACHED_CHUNKS) {
            // Simple bounded eviction: drop oldest quarter of entries
            List<Map.Entry<ChunkKey, CachedChunk>> entries = new ArrayList<>(chunkCache.entrySet());
            entries.sort(Comparator.comparingLong(e -> e.getValue().cachedAtMs()));
            int toRemove = Math.max(1, entries.size() / 4);
            for (int i = 0; i < toRemove; i++) chunkCache.remove(entries.get(i).getKey());
        }
        chunkCache.put(key, new CachedChunk(pixels, System.currentTimeMillis()));
    }

    private static int safeMinHeight(World world) {
        try { return world.getMinHeight(); } catch (Throwable ignored) { return -64; }
    }

    private static int safeMaxHeight(World world) {
        try { return world.getMaxHeight(); } catch (Throwable ignored) { return 320; }
    }

    /** Computes a 16x16 top-block color map from an immutable {@link ChunkSnapshot} off-thread. */
    public static int[] sampleChunkSnapshot(ChunkSnapshot snap, String mode, int minY, int maxY) {
        int[] out = new int[256];
        int hi = Math.max(minY + 1, maxY - 1);
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                int y;
                Material mat;
                if ("nether".equals(mode)) {
                    int startY = Math.min(120, hi);
                    y = Math.max(minY, 32);
                    mat = Material.NETHERRACK;
                    for (int cy = startY; cy >= minY; cy--) {
                        Material candidate = snap.getBlockType(lx, cy, lz);
                        if (candidate != Material.AIR && candidate != Material.CAVE_AIR && candidate != Material.VOID_AIR
                                && candidate != Material.BEDROCK) {
                            y = cy;
                            mat = candidate;
                            break;
                        }
                    }
                } else if ("cave".equals(mode)) {
                    int startY = Math.min(48, hi);
                    y = minY;
                    mat = Material.STONE;
                    for (int cy = startY; cy >= minY; cy--) {
                        Material candidate = snap.getBlockType(lx, cy, lz);
                        if (candidate != Material.AIR && candidate != Material.CAVE_AIR && candidate != Material.VOID_AIR) {
                            y = cy;
                            mat = candidate;
                            break;
                        }
                    }
                } else {
                    int highest = Math.clamp(snap.getHighestBlockYAt(lx, lz), minY, hi);
                    y = highest;
                    mat = snap.getBlockType(lx, highest, lz);
                    if (mat == Material.AIR || mat == Material.CAVE_AIR || mat == Material.VOID_AIR) {
                        if (highest > minY) mat = snap.getBlockType(lx, highest - 1, lz);
                    }
                }
                int base = colorForMaterial(mat, mode);
                double shade = Math.clamp(0.76d + ((y - 40.0d) / 140.0d) * 0.34d, 0.65d, 1.18d);
                out[(lz << 4) | lx] = scaleRgb(base, shade);
            }
        }
        return out;
    }

    /** Maps a Minecraft {@link Material} to a crisp cartographic RGB color. */
    public static int colorForMaterial(Material mat, String mode) {
        if (mat == null || mat == Material.AIR || mat == Material.CAVE_AIR || mat == Material.VOID_AIR) {
            return "end".equals(mode) ? 0x0B0814 : ("nether".equals(mode) ? 0x260E0D : 0x162133);
        }
        String n = mat.name();
        if (n.contains("WATER") || n.contains("KELP") || n.contains("SEAGRASS")) return 0x2F66B8;
        if (n.contains("LAVA") || n.contains("MAGMA")) return 0xE65A1E;
        if (n.contains("ICE") || n.contains("SNOW")) return 0xDCEAF5;
        if (n.contains("GRASS") || n.contains("MOSS") || n.contains("FERN")) return 0x529944;
        if (n.contains("LEAVES") || n.contains("VINE")) return 0x3A7835;
        if (n.contains("SAND") && !n.contains("SOUL")) return 0xD8C98F;
        if (n.contains("SOUL")) return 0x4E3C32;
        if (n.contains("NETHERRACK") || n.contains("CRIMSON")) return 0x7A2B2B;
        if (n.contains("WARPED")) return 0x247B73;
        if (n.contains("END_STONE")) return 0xD7D29B;
        if (n.contains("OBSIDIAN") || n.contains("PURPUR")) return 0x3D2558;
        if (n.contains("DIRT") || n.contains("PODZOL") || n.contains("MUD") || n.contains("LOG") || n.contains("PLANKS")) return 0x7D5A3B;
        if (n.contains("TERRACOTTA") || n.contains("BRICK")) return 0xA85F47;
        if (n.contains("DEEPSLATE") || n.contains("BASALT") || n.contains("BLACKSTONE")) return 0x454A54;
        if (n.contains("GOLD") || n.contains("GLOWSTONE")) return 0xE0B843;
        if (n.contains("DIAMOND")) return 0x4CC9F0;
        if (n.contains("EMERALD")) return 0x44C767;
        if (n.contains("STONE") || n.contains("GRAVEL") || n.contains("ANDESITE") || n.contains("GRANITE") || n.contains("COBBLESTONE")) return 0x7C848F;
        return 0x6A7585;
    }

    /** Deterministic procedural terrain preview color (used for unloaded chunks, headless tests, and Studio parity). */
    public static int proceduralTerrainColor(String worldName, int bx, int bz, String mode) {
        int seed = worldName == null ? 0 : worldName.hashCode();
        double nx = (bx + (seed & 0xFF)) * 0.035d;
        double nz = (bz + ((seed >> 8) & 0xFF)) * 0.035d;
        double elev = Math.sin(nx) * Math.cos(nz) * 0.5d
            + Math.sin(nx * 2.1d + 1.3d) * Math.cos(nz * 1.9d - 0.7d) * 0.3d
            + Math.sin((nx + nz) * 0.7d) * 0.2d;
        double detail = Math.sin(bx * 0.23d) * Math.cos(bz * 0.23d) * 0.08d;

        if ("nether".equals(mode)) {
            if (elev < -0.25d) return scaleRgb(0xE65A1E, 0.92d + detail);
            if (elev < 0.05d) return scaleRgb(0x4E3C32, 0.95d + detail);
            if (elev > 0.45d) return scaleRgb(0x247B73, 0.95d + detail);
            return scaleRgb(0x7A2B2B, 0.92d + elev * 0.25d + detail);
        }
        if ("end".equals(mode)) {
            if (elev < -0.15d) return 0x0B0814;
            if (elev > 0.52d) return 0x3D2558;
            return scaleRgb(0xD7D29B, 0.90d + elev * 0.22d + detail);
        }
        if ("cave".equals(mode)) {
            if (elev < -0.30d) return 0x1E232E;
            if (elev > 0.55d) return 0x4CC9F0;
            return scaleRgb(0x5B6270, 0.85d + elev * 0.25d + detail);
        }
        // Surface biome palette
        if (elev < -0.32d) return scaleRgb(0x245199, 0.95d + detail);
        if (elev < -0.12d) return scaleRgb(0x2F66B8, 0.98d + detail);
        if (elev < -0.02d) return scaleRgb(0xD8C98F, 0.96d + detail);
        if (elev < 0.32d) return scaleRgb(0x529944, 0.90d + elev * 0.35d + detail);
        if (elev < 0.52d) return scaleRgb(0x3A7835, 0.92d + detail);
        if (elev < 0.68d) return scaleRgb(0x7C848F, 0.96d + detail);
        return scaleRgb(0xDCEAF5, 0.98d + detail);
    }

    private static int scaleRgb(int rgb, double factor) {
        int r = Math.clamp((int) Math.round(((rgb >>> 16) & 0xFF) * factor), 0, 255);
        int g = Math.clamp((int) Math.round(((rgb >>> 8) & 0xFF) * factor), 0, 255);
        int b = Math.clamp((int) Math.round((rgb & 0xFF) * factor), 0, 255);
        return (r << 16) | (g << 8) | b;
    }

    /**
     * Converts any arbitrary {@link BufferedImage} into a crisp tile-grid {@link PixelCanvas}
     * rendered with zero extra resource-pack files ({@code px_4}/{@code px_6}/{@code px_8}).
     */
    public static PixelCanvas renderImageCanvas(SpriteAtlas atlas, BufferedImage image,
                                                String title, int maxWidth, int maxHeight, int tileSize) {
        Objects.requireNonNull(atlas, "atlas");
        Objects.requireNonNull(image, "image");
        int safeTile = (tileSize == 4 || tileSize == 6 || tileSize == 8) ? tileSize : 4;
        int headerH = (title != null && !title.isBlank()) ? 16 : 4;
        int pad = 6;
        int availW = Math.max(safeTile * 4, Math.min(maxWidth, 348) - pad * 2);
        int availH = Math.max(safeTile * 4, Math.min(maxHeight, SpriteAtlas.MAX_CANVAS_HEIGHT) - headerH - pad * 2);

        int srcW = Math.max(1, image.getWidth());
        int srcH = Math.max(1, image.getHeight());
        int maxCols = Math.max(1, availW / safeTile);
        int maxRows = Math.max(1, availH / safeTile);
        double scale = Math.min((double) maxCols / srcW, (double) maxRows / srcH);
        int cols = Math.max(1, Math.min(maxCols, (int) Math.round(srcW * scale)));
        int rows = Math.max(1, Math.min(maxRows, (int) Math.round(srcH * scale)));

        int canvasW = Math.max(cols * safeTile + pad * 2, 120);
        int canvasH = Math.min(SpriteAtlas.MAX_CANVAS_HEIGHT, headerH + rows * safeTile + pad * 2);

        // Ensure px_<tileSize> is bound for every grid row
        for (int r = 0; r < rows; r++) {
            int rowY = headerH + r * safeTile;
            if (rowY >= 0 && rowY < SpriteAtlas.MAX_CANVAS_HEIGHT) atlas.registerIconYs(rowY);
        }

        int[] colors = new int[cols * rows];
        for (int r = 0; r < rows; r++) {
            int y0 = (int) Math.floor((r * (double) srcH) / rows);
            int y1 = Math.max(y0 + 1, (int) Math.floor(((r + 1) * (double) srcH) / rows));
            for (int c = 0; c < cols; c++) {
                int x0 = (int) Math.floor((c * (double) srcW) / cols);
                int x1 = Math.max(x0 + 1, (int) Math.floor(((c + 1) * (double) srcW) / cols));
                long sr = 0, sg = 0, sb = 0, sa = 0;
                int count = 0;
                for (int py = y0; py < Math.min(srcH, y1); py++) {
                    for (int px = x0; px < Math.min(srcW, x1); px++) {
                        int argb = image.getRGB(px, py);
                        int a = (argb >>> 24) & 0xFF;
                        sa += a;
                        if (a > 0) {
                            sr += ((argb >>> 16) & 0xFF) * (long) a;
                            sg += ((argb >>> 8) & 0xFF) * (long) a;
                            sb += (argb & 0xFF) * (long) a;
                        }
                        count++;
                    }
                }
                if (count == 0 || sa / count < 24) {
                    colors[r * cols + c] = -1;
                } else {
                    int red = (int) Math.clamp(sr / sa, 0, 255);
                    int green = (int) Math.clamp(sg / sa, 0, 255);
                    int blue = (int) Math.clamp(sb / sa, 0, 255);
                    colors[r * cols + c] = (red << 16) | (green << 8) | blue;
                }
            }
        }

        PixelCanvas canvas = new PixelCanvas(atlas, canvasW, canvasH);
        if (title != null && !title.isBlank()) {
            canvas.setTitle(Component.text(title));
            canvas.drawText(title, canvasW / 2, 4, 0xF4F6FA, true, true, PixelCanvas.Align.CENTER);
        }
        int gx = (canvasW - cols * safeTile) / 2;
        canvas.drawTileGrid(gx, headerH, cols, rows, safeTile, colors);
        return canvas;
    }
}
