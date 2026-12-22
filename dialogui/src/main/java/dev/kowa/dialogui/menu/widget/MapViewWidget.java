package dev.kowa.dialogui.menu.widget;

import dev.kowa.dialogui.api.MapWaypoint;
import dev.kowa.dialogui.api.ThemePalette;
import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.map.WorldMapRenderer;
import dev.kowa.dialogui.menu.ActionRules;
import dev.kowa.dialogui.menu.YamlMenu;
import dev.kowa.dialogui.pack.DialogFonts;
import dev.kowa.dialogui.pack.SpriteAtlas;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.*;

/**
 * Interactive live world map widget ({@code type: map_view}).
 * <p>
 * Renders an async-cached top-block color grid via {@link WorldMapRenderer}, overlays live player
 * position and registered {@link MapWaypoint} markers, optionally draws pan/zoom/recenter controls,
 * and supports click-on-map coordinate actions expanding {@code {map_x}}, {@code {map_z}}, and
 * {@code {map_world}}.
 */
public final class MapViewWidget implements Widget {

    private static final int CONTROL_BTN_SIZE = 12;

    private final int x;
    private final int y;
    private final int width;
    private final int height;
    private final String mode;
    private final double radius;
    private final boolean round;
    private final int tileSize;
    private final String camXKey;
    private final String camZKey;
    private final String zoomKey;
    private final int panStep;
    private final boolean showControls;
    private final boolean showPlayer;
    private final boolean showWaypoints;
    private final String worldOverride;
    private final YamlMenu.Val centerXVal;
    private final YamlMenu.Val centerZVal;
    private final String bgSpec;
    private final String borderSpec;
    private final YamlMenu.Val clickAction;
    private final YamlMenu.Condition when;

    private MapViewWidget(int x, int y, int width, int height, String mode, double radius, boolean round,
                          int tileSize, String camXKey, String camZKey, String zoomKey, int panStep,
                          boolean showControls, boolean showPlayer, boolean showWaypoints,
                          String worldOverride, YamlMenu.Val centerXVal, YamlMenu.Val centerZVal,
                          String bgSpec, String borderSpec, YamlMenu.Val clickAction, YamlMenu.Condition when) {
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
        this.mode = mode;
        this.radius = radius;
        this.round = round;
        this.tileSize = tileSize;
        this.camXKey = camXKey;
        this.camZKey = camZKey;
        this.zoomKey = zoomKey;
        this.panStep = panStep;
        this.showControls = showControls;
        this.showPlayer = showPlayer;
        this.showWaypoints = showWaypoints;
        this.worldOverride = worldOverride;
        this.centerXVal = centerXVal;
        this.centerZVal = centerZVal;
        this.bgSpec = bgSpec;
        this.borderSpec = borderSpec;
        this.clickAction = clickAction;
        this.when = when;
    }

    public static MapViewWidget parse(Map<?, ?> m, int canvasHeight) {
        if (m == null) throw new IllegalArgumentException("map_view widget requires a mapping");
        int x = WidgetSupport.num(m, "x", 0);
        int y = WidgetSupport.num(m, "y", 0);
        int width = Math.max(32, WidgetSupport.num(m, "width", 140));
        int height = Math.max(32, WidgetSupport.num(m, "height", 100));
        String mode = WidgetSupport.str(m, "mode", "auto").trim().toLowerCase(Locale.ROOT);
        double radius = Math.max(8.0d, WidgetSupport.dbl(m, "radius", 64.0d));
        String shape = WidgetSupport.str(m, "shape", "square").trim().toLowerCase(Locale.ROOT);
        boolean round = "round".equals(shape) || "circle".equals(shape);
        int rawTile = m.containsKey("tile-size") ? WidgetSupport.num(m, "tile-size", 4) : WidgetSupport.num(m, "tile_size", 4);
        int tileSize = rawTile >= 8 ? 8 : (rawTile >= 6 ? 6 : 4);
        String camXKey = WidgetSupport.str(m, "cam-x-key", "map_cam_x").trim();
        String camZKey = WidgetSupport.str(m, "cam-z-key", "map_cam_z").trim();
        String zoomKey = WidgetSupport.str(m, "zoom-key", "map_zoom").trim();
        int panStep = Math.max(4, WidgetSupport.num(m, "pan-step", 32));
        boolean showControls = WidgetSupport.bool(m, "show-controls", true);
        boolean showPlayer = WidgetSupport.bool(m, "show-player", true);
        boolean showWaypoints = WidgetSupport.bool(m, "show-waypoints", true);
        String worldOverride = WidgetSupport.str(m, "world", null);
        if (worldOverride != null && worldOverride.isBlank()) worldOverride = null;
        YamlMenu.Val centerXVal = m.containsKey("center-x") ? WidgetSupport.valStr(WidgetSupport.str(m, "center-x", "")) : null;
        YamlMenu.Val centerZVal = m.containsKey("center-z") ? WidgetSupport.valStr(WidgetSupport.str(m, "center-z", "")) : null;
        String bgSpec = WidgetSupport.str(m, "bg", null);
        String borderSpec = WidgetSupport.str(m, "border", null);
        String compiledAction = ActionRules.compileOnClick(m.get("on-click"),
            m.get("action") == null ? null : WidgetSupport.str(m, "action", null),
            "map_" + x + "_" + y);
        YamlMenu.Val clickAction = (compiledAction == null || compiledAction.isBlank()) ? null : WidgetSupport.valStr(compiledAction);
        YamlMenu.Condition when = YamlMenu.Condition.parse(WidgetSupport.str(m, "when", null));
        return new MapViewWidget(x, y, width, height, mode, radius, round, tileSize,
            camXKey, camZKey, zoomKey, panStep, showControls, showPlayer, showWaypoints,
            worldOverride, centerXVal, centerZVal, bgSpec, borderSpec, clickAction, when);
    }

    @Override
    public YamlMenu.Condition when() {
        return when;
    }

    @Override
    public void contributeToAtlas(SpriteAtlas atlas, int baseOffsetY, int canvasWidth, int canvasHeight, ChildHost host) {
        int absY = baseOffsetY + y;
        WidgetSupport.registerThemedBox(atlas, width, height, absY);
        int innerY = absY + 2;
        int innerH = Math.max(tileSize, height - 4);
        int rows = Math.max(1, innerH / tileSize);
        for (int r = 0; r < rows; r++) {
            WidgetSupport.bindIconYs(atlas, innerY + r * tileSize);
        }
        // Bind marker Y range across the map area for waypoints and player pin
        for (int py = innerY; py < innerY + innerH; py += 2) {
            WidgetSupport.bindIconYs(atlas, py);
        }
        if (showControls) {
            int ctrlY = absY + height - CONTROL_BTN_SIZE - 4;
            int panBaseY = ctrlY - CONTROL_BTN_SIZE - 2;
            WidgetSupport.registerThemedBox(atlas, CONTROL_BTN_SIZE, CONTROL_BTN_SIZE, ctrlY, panBaseY);
            WidgetSupport.registerHitbox(atlas, CONTROL_BTN_SIZE, CONTROL_BTN_SIZE, ctrlY, panBaseY);
            WidgetSupport.bindIconYs(atlas, ctrlY + 2, panBaseY + 2);
        }
        if (clickAction != null) {
            int cell = clickCellSize();
            int innerW = Math.max(tileSize, width - 4);
            int gRows = Math.max(1, innerH / cell);
            int[] ys = new int[gRows];
            for (int r = 0; r < gRows; r++) ys[r] = innerY + r * cell;
            WidgetSupport.registerHitbox(atlas, cell, cell, ys);
        }
        if (showWaypoints) {
            int[] markerYs = new int[Math.max(1, innerH / 4)];
            for (int i = 0; i < markerYs.length; i++) markerYs[i] = innerY + i * 4;
            WidgetSupport.registerHitbox(atlas, 10, 10, markerYs);
        }
    }

    private int clickCellSize() {
        int innerW = Math.max(16, width - 4);
        int innerH = Math.max(16, height - 4);
        int target = Math.max(16, Math.max(innerW, innerH) / 5);
        return Math.clamp((target / 4) * 4, 16, 32);
    }

    @Override
    public void renderBase(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                           Map<String, Object> state, Player player, long tick, ChildHost host) {
        if (when != null && !when.test(state, player)) return;

        ThemePalette theme = WidgetSupport.resolveTheme(state);
        int bgRgb = bgSpec != null ? WidgetSupport.resolveColor(bgSpec, theme, theme.recess()) : theme.recess();
        int borderRgb = borderSpec != null ? WidgetSupport.resolveColor(borderSpec, theme, theme.borderStrong()) : theme.borderStrong();

        WidgetSupport.drawThemedBox(root, target, atlas, x, y, width, height, bgRgb, borderRgb, theme.sheen());

        int innerX = x + 2;
        int innerY = y + 2;
        int innerW = Math.max(tileSize, width - 4);
        int innerH = Math.max(tileSize, height - 4);
        int cols = Math.max(1, innerW / tileSize);
        int rows = Math.max(1, innerH / tileSize);
        int gridX = innerX + (innerW - cols * tileSize) / 2;
        int gridY = innerY + (innerH - rows * tileSize) / 2;

        // Resolve player location & world
        World world = null;
        String worldName = worldOverride != null ? worldOverride : "world";
        double playerX = 0.0d;
        double playerZ = 0.0d;
        boolean hasPlayerLoc = false;
        if (player != null) {
            try {
                Location loc = player.getLocation();
                if (loc != null) {
                    playerX = loc.getX();
                    playerZ = loc.getZ();
                    hasPlayerLoc = true;
                    if (worldOverride == null && loc.getWorld() != null) {
                        world = loc.getWorld();
                        worldName = world.getName();
                    }
                }
            } catch (Throwable ignored) {}
        }
        if (world == null && worldOverride != null) {
            try {
                if (org.bukkit.Bukkit.getServer() != null) world = org.bukkit.Bukkit.getWorld(worldOverride);
            } catch (Throwable ignored) {}
        }
        if (!hasPlayerLoc && state != null) {
            playerX = stateDouble(state, "x", 0.0d);
            playerZ = stateDouble(state, "z", 0.0d);
            if (worldOverride == null && state.get("world") != null) {
                worldName = String.valueOf(state.get("world"));
            }
        }

        double baseCenterX = centerXVal != null ? parseDoubleOr(WidgetSupport.resolveText(centerXVal, state, player), playerX) : playerX;
        double baseCenterZ = centerZVal != null ? parseDoubleOr(WidgetSupport.resolveText(centerZVal, state, player), playerZ) : playerZ;
        double camOffX = stateDouble(state, camXKey, 0.0d);
        double camOffZ = stateDouble(state, camZKey, 0.0d);
        double zoom = Math.clamp(stateDouble(state, zoomKey, 1.0d), 0.25d, 4.0d);

        double centerX = baseCenterX + camOffX;
        double centerZ = baseCenterZ + camOffZ;
        double effectiveRadius = Math.max(8.0d, radius / zoom);
        double blocksPerTile = (effectiveRadius * 2.0d) / Math.max(1, Math.min(cols, rows));

        WorldMapRenderer renderer = resolveRenderer(state);
        int[] colors = renderer.sampleGrid(world, worldName, centerX, centerZ, cols, rows, blocksPerTile, mode, round);

        // Draw terrain tile grid
        SpriteAtlas.Sprite tile = atlas.getOrNull("px_" + tileSize);
        if (tile != null) {
            for (int r = 0; r < rows; r++) {
                int cy = gridY + r * tileSize;
                if (!WidgetSupport.yInBounds(root, target, cy)) continue;
                int absY = target.offsetY() + cy;
                if (!atlas.isBoundAtY(tile, absY)) continue;
                for (int c = 0; c < cols; c++) {
                    int rgb = colors[r * cols + c];
                    if (rgb < 0) continue;
                    target.drawSprite(tile, gridX + c * tileSize, cy, rgb);
                }
            }
        }

        // Click-on-map coordinate grid hitboxes
        if (clickAction != null) {
            int cell = clickCellSize();
            int gCols = Math.max(1, innerW / cell);
            int gRows = Math.max(1, innerH / cell);
            double gridCenterPxX = gridX + (cols * tileSize) * 0.5d;
            double gridCenterPxY = gridY + (rows * tileSize) * 0.5d;
            double blocksPerPx = blocksPerTile / tileSize;
            Map<String, Object> cellState = new LinkedHashMap<>();
            if (state != null) cellState.putAll(state);
            cellState.put("map_world", worldName);
            for (int r = 0; r < gRows; r++) {
                int hy = innerY + r * cell;
                if (!WidgetSupport.yInBounds(root, target, hy)) continue;
                for (int c = 0; c < gCols; c++) {
                    int hx = innerX + c * cell;
                    // Avoid overlapping control buttons in bottom corners
                    if (showControls && hy + cell > y + height - CONTROL_BTN_SIZE * 2 - 8
                            && (hx < x + CONTROL_BTN_SIZE * 3 + 8 || hx + cell > x + width - CONTROL_BTN_SIZE * 3 - 8)) {
                        continue;
                    }
                    int wx = (int) Math.round(centerX + ((hx + cell * 0.5d) - gridCenterPxX) * blocksPerPx);
                    int wz = (int) Math.round(centerZ + ((hy + cell * 0.5d) - gridCenterPxY) * blocksPerPx);
                    cellState.put("map_x", wx);
                    cellState.put("map_z", wz);
                    String expanded = WidgetSupport.resolveText(clickAction, cellState, player);
                    WidgetSupport.addHitbox(root, target, atlas, hx, hy, cell, cell,
                        expanded, Component.text(worldName + " (" + wx + ", " + wz + ")"));
                }
            }
        }

        double gridCenterPxX = gridX + (cols * tileSize) * 0.5d;
        double gridCenterPxY = gridY + (rows * tileSize) * 0.5d;
        double pxPerBlock = tileSize / blocksPerTile;
        double maxR = Math.min(cols, rows) * tileSize * 0.5d - 4.0d;

        // Render waypoints
        if (showWaypoints) {
            Collection<MapWaypoint> waypoints = resolveWaypoints(state);
            for (MapWaypoint wp : waypoints) {
                if (wp == null) continue;
                if (wp.world() != null && !wp.world().equalsIgnoreCase(worldName)) continue;
                double relX = (wp.x() - centerX) * pxPerBlock;
                double relY = (wp.z() - centerZ) * pxPerBlock;
                if (round && (relX * relX + relY * relY > maxR * maxR)) continue;
                int mx = (int) Math.round(gridCenterPxX + relX);
                int my = (int) Math.round(gridCenterPxY + relY);
                if (mx < innerX + 2 || mx > innerX + innerW - 6 || my < innerY + 2 || my > innerY + innerH - 6) continue;
                drawMarkerIcon(root, target, atlas, wp.icon(), mx, my, wp.colorRgb());
                if (wp.label() != null && WidgetSupport.yInBounds(root, target, my - 8)) {
                    String shortLbl = DialogFonts.truncateMicro(wp.label(), 56);
                    if (!shortLbl.isEmpty()) {
                        target.drawMicro(shortLbl, mx, my - 8, wp.colorRgb(), true, PixelCanvas.Align.CENTER);
                    }
                }
                if (wp.action() != null || wp.hoverText() != null) {
                    String act = wp.action() != null ? wp.action()
                        : ("set:" + camXKey + "=" + (int) Math.round(wp.x() - baseCenterX)
                            + ";set:" + camZKey + "=" + (int) Math.round(wp.z() - baseCenterZ));
                    String tipText = wp.hoverText() != null ? wp.hoverText()
                        : ((wp.label() != null ? wp.label() : wp.id()) + " (" + (int) Math.round(wp.x()) + ", " + (int) Math.round(wp.z()) + ")");
                    int snappedHy = innerY + Math.max(0, ((my - 5 - innerY) / 4) * 4);
                    WidgetSupport.addHitbox(root, target, atlas, mx - 5, snappedHy, 10, 10, act, Component.text(tipText));
                }
            }
        }

        // Render live player marker
        if (showPlayer) {
            double relX = (playerX - centerX) * pxPerBlock;
            double relY = (playerZ - centerZ) * pxPerBlock;
            if (!round || (relX * relX + relY * relY <= maxR * maxR)) {
                int px = (int) Math.round(gridCenterPxX + relX);
                int py = (int) Math.round(gridCenterPxY + relY);
                if (px >= innerX + 2 && px <= innerX + innerW - 6 && py >= innerY + 2 && py <= innerY + innerH - 6) {
                    drawMarkerIcon(root, target, atlas, "ico_player", px, py, theme.primary());
                }
            }
        }

        // Compact coordinate HUD strip at top-left
        String hud = (int) Math.round(centerX) + ", " + (int) Math.round(centerZ);
        if (WidgetSupport.yInBounds(root, target, innerY + 2)) {
            target.drawMicro(hud, innerX + 3, innerY + 2, theme.text(), true, PixelCanvas.Align.LEFT);
        }

        // Pan / Zoom / Recenter controls
        if (showControls && width >= 84 && height >= 48) {
            int ctrlY = y + height - CONTROL_BTN_SIZE - 4;
            int stepBlocks = Math.max(4, (int) Math.round(panStep / zoom));
            int curCamX = (int) Math.round(camOffX);
            int curCamZ = (int) Math.round(camOffZ);

            // Bottom-left: W / N / S / E compact controls
            int bx = x + 4;
            drawControlBtn(root, target, atlas, theme, bx, ctrlY, "ico_chev_left",
                "set:" + camXKey + "=" + (curCamX - stepBlocks), "Pan West");
            drawControlBtn(root, target, atlas, theme, bx + CONTROL_BTN_SIZE + 2, ctrlY - CONTROL_BTN_SIZE - 2, "ico_chev_up",
                "set:" + camZKey + "=" + (curCamZ - stepBlocks), "Pan North");
            drawControlBtn(root, target, atlas, theme, bx + CONTROL_BTN_SIZE + 2, ctrlY, "ico_chev_down",
                "set:" + camZKey + "=" + (curCamZ + stepBlocks), "Pan South");
            drawControlBtn(root, target, atlas, theme, bx + (CONTROL_BTN_SIZE + 2) * 2, ctrlY, "ico_chev_right",
                "set:" + camXKey + "=" + (curCamX + stepBlocks), "Pan East");

            // Bottom-right: Zoom Out / Recenter / Zoom In
            int rx = x + width - CONTROL_BTN_SIZE - 4;
            double zoomInVal = Math.min(4.0d, zoom * 2.0d);
            double zoomOutVal = Math.max(0.25d, zoom * 0.5d);
            drawControlBtn(root, target, atlas, theme, rx, ctrlY, "ico_zoom_in",
                "set:" + zoomKey + "=" + formatZoom(zoomInVal), "Zoom In");
            drawControlBtn(root, target, atlas, theme, rx - (CONTROL_BTN_SIZE + 2), ctrlY, "ico_target",
                "set:" + camXKey + "=0;set:" + camZKey + "=0;set:" + zoomKey + "=1", "Recenter");
            drawControlBtn(root, target, atlas, theme, rx - (CONTROL_BTN_SIZE + 2) * 2, ctrlY, "ico_zoom_out",
                "set:" + zoomKey + "=" + formatZoom(zoomOutVal), "Zoom Out");
        }
    }

    private static void drawMarkerIcon(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                                       String iconId, int centerX, int centerY, int tintRgb) {
        SpriteAtlas.Sprite sp = atlas.getOrNull(iconId);
        if (sp == null) sp = atlas.getOrNull("ico_pin");
        if (sp == null) sp = atlas.getOrNull("px_4");
        if (sp == null) return;
        int dx = centerX - sp.width() / 2;
        int dy = centerY - sp.height() / 2;
        if (!WidgetSupport.yInBounds(root, target, dy)) return;
        int absY = target.offsetY() + dy;
        if (!atlas.isBoundAtY(sp, absY)) {
            // Snap to nearest bound even row
            int snapped = Math.max(0, dy - (absY & 1));
            if (!WidgetSupport.yInBounds(root, target, snapped) || !atlas.isBoundAtY(sp, target.offsetY() + snapped)) return;
            dy = snapped;
        }
        target.drawSprite(sp, dx, dy, tintRgb & 0xFFFFFF);
    }

    private static void drawControlBtn(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                                       ThemePalette theme, int bx, int by, String iconId, String action, String tip) {
        if (!WidgetSupport.yInBounds(root, target, by)) return;
        WidgetSupport.drawThemedBox(root, target, atlas, bx, by, CONTROL_BTN_SIZE, CONTROL_BTN_SIZE,
            theme.elevated(), theme.borderStrong(), theme.sheen());
        SpriteAtlas.Sprite icon = atlas.getOrNull(iconId);
        if (icon != null && WidgetSupport.yInBounds(root, target, by + 2)
                && atlas.isBoundAtY(icon, target.offsetY() + by + 2)) {
            target.drawSprite(icon, bx + 2, by + 2, theme.text());
        }
        WidgetSupport.addHitbox(root, target, atlas, bx, by, CONTROL_BTN_SIZE, CONTROL_BTN_SIZE,
            action, Component.text(tip));
    }

    private static WorldMapRenderer resolveRenderer(Map<String, Object> state) {
        if (state != null && state.get(WorldMapRenderer.STATE_KEY) instanceof WorldMapRenderer r) return r;
        return FALLBACK_RENDERER;
    }

    private static final WorldMapRenderer FALLBACK_RENDERER = new WorldMapRenderer();

    @SuppressWarnings("unchecked")
    private static Collection<MapWaypoint> resolveWaypoints(Map<String, Object> state) {
        if (state == null) return List.of();
        Object raw = state.get(WorldMapRenderer.WAYPOINTS_STATE_KEY);
        if (raw instanceof Collection<?> col) {
            List<MapWaypoint> out = new ArrayList<>(col.size());
            for (Object o : col) if (o instanceof MapWaypoint wp) out.add(wp);
            return out;
        }
        return List.of();
    }

    private static double stateDouble(Map<String, Object> state, String key, double def) {
        if (state == null || key == null || key.isBlank()) return def;
        Object raw = state.get(key);
        if (raw instanceof Number n) return n.doubleValue();
        if (raw == null) return def;
        return parseDoubleOr(String.valueOf(raw), def);
    }

    private static double parseDoubleOr(String raw, double def) {
        if (raw == null || raw.isBlank()) return def;
        try {
            double v = Double.parseDouble(raw.trim());
            return Double.isFinite(v) ? v : def;
        } catch (NumberFormatException ex) {
            return def;
        }
    }

    private static String formatZoom(double z) {
        if (z == Math.rint(z)) return String.valueOf((int) z);
        return String.valueOf(z);
    }
}
