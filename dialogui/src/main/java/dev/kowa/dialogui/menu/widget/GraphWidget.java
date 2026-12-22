package dev.kowa.dialogui.menu.widget;

import dev.kowa.dialogui.api.ThemePalette;
import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.menu.YamlMenu;
import dev.kowa.dialogui.pack.DialogFonts;
import dev.kowa.dialogui.pack.SpriteAtlas;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

import java.util.*;

/**
 * Interactive pan-and-zoom node-graph / skill-tree widget backed by {@link PixelCanvas.Viewport}.
 * Renders clipped world-space nodes, edges, optional decorative starfield/rings, and pan/zoom/recenter controls
 * using pure session state ({@code set_state} / {@code step_state}) with zero custom client mods.
 */
public final class GraphWidget implements Widget {

    private static final int TOOLBAR_HEIGHT = 16;
    private static final int CTRL_SIZE = 12;
    private static final int GRID_Y_STEP = 6;
    private static final double[] DEFAULT_ZOOMS = {0.72d, 1.0d, 1.35d};
    private static final String[] DEFAULT_ZOOM_LABELS = {"OVERVIEW", "STANDARD", "DETAIL"};

    public record NodeDef(
        String id,
        double worldX,
        double worldY,
        YamlMenu.Val label,
        YamlMenu.Val icon,
        YamlMenu.Val atlas,
        YamlMenu.Val atlasSprite,
        YamlMenu.Val status,
        YamlMenu.Condition unlockedWhen,
        YamlMenu.Condition availableWhen,
        YamlMenu.Condition lockedWhen,
        String colorSpec,
        String borderSpec,
        YamlMenu.Val tooltip,
        YamlMenu.Val action,
        YamlMenu.Condition when
    ) {}

    public record EdgeDef(
        String fromId,
        String toId,
        String colorSpec,
        boolean solid,
        int dotSize,
        int stepPx,
        YamlMenu.Condition when
    ) {}

    private final int x, y, width, height;
    private final int nodeSize;
    private final String camXKey, camYKey, zoomKey, selectedKey;
    private final double[] zoomLevels;
    private final String[] zoomLabels;
    private final int defaultZoomIndex;
    private final int panStep;
    private final int maxPanX, maxPanY;
    private final boolean showControls;
    private final boolean starfield;
    private final boolean focusOnClick;
    private final double[] ringRadii;
    private final String bgSpec, borderSpec;
    private final YamlMenu.Val onSelect;
    private final List<NodeDef> nodes;
    private final Map<String, NodeDef> nodeById;
    private final List<EdgeDef> edges;
    private final YamlMenu.Condition when;

    private GraphWidget(int x, int y, int width, int height, int nodeSize,
                        String camXKey, String camYKey, String zoomKey, String selectedKey,
                        double[] zoomLevels, String[] zoomLabels, int defaultZoomIndex,
                        int panStep, int maxPanX, int maxPanY,
                        boolean showControls, boolean starfield, boolean focusOnClick,
                        double[] ringRadii, String bgSpec, String borderSpec,
                        YamlMenu.Val onSelect, List<NodeDef> nodes, List<EdgeDef> edges,
                        YamlMenu.Condition when) {
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
        this.nodeSize = nodeSize;
        this.camXKey = camXKey;
        this.camYKey = camYKey;
        this.zoomKey = zoomKey;
        this.selectedKey = selectedKey;
        this.zoomLevels = zoomLevels;
        this.zoomLabels = zoomLabels;
        this.defaultZoomIndex = defaultZoomIndex;
        this.panStep = panStep;
        this.maxPanX = maxPanX;
        this.maxPanY = maxPanY;
        this.showControls = showControls;
        this.starfield = starfield;
        this.focusOnClick = focusOnClick;
        this.ringRadii = ringRadii;
        this.bgSpec = bgSpec;
        this.borderSpec = borderSpec;
        this.onSelect = onSelect;
        this.nodes = List.copyOf(nodes);
        Map<String, NodeDef> map = new LinkedHashMap<>(nodes.size() * 2);
        for (NodeDef n : nodes) map.put(n.id(), n);
        this.nodeById = Collections.unmodifiableMap(map);
        this.edges = List.copyOf(edges);
        this.when = when;
    }

    public static GraphWidget parse(Map<?, ?> m, int canvasHeight) {
        if (m == null) throw new IllegalArgumentException("Graph widget configuration must not be null");
        int x = WidgetSupport.num(m, "x", 0);
        int y = WidgetSupport.num(m, "y", 0);
        int width = Math.max(40, WidgetSupport.num(m, "width", 220));
        int height = Math.max(40, WidgetSupport.num(m, "height", 140));
        int nodeSize = Math.clamp(WidgetSupport.num(m, "node-size", 18), 12, 24);

        String camXKey = nonBlank(WidgetSupport.str(m, "cam-x-key", "graph_cam_x"), "graph_cam_x");
        String camYKey = nonBlank(WidgetSupport.str(m, "cam-y-key", "graph_cam_y"), "graph_cam_y");
        String zoomKey = nonBlank(WidgetSupport.str(m, "zoom-key", "graph_zoom"), "graph_zoom");
        String selectedKey = nonBlank(WidgetSupport.str(m, "selected-key", "graph_selected"), "graph_selected");

        double[] zoomLevels = parseZoomLevels(m.get("zoom-levels"));
        String[] zoomLabels = parseZoomLabels(m.get("zoom-labels"), zoomLevels);
        int defaultZoomIdx = Math.clamp(WidgetSupport.num(m, "default-zoom", zoomLevels.length > 1 ? 1 : 0),
            0, zoomLevels.length - 1);
        int panStep = Math.max(4, WidgetSupport.num(m, "pan-step", 28));
        boolean showControls = WidgetSupport.bool(m, "show-controls", true);
        boolean starfield = WidgetSupport.bool(m, "starfield", true);
        boolean focusOnClick = WidgetSupport.bool(m, "focus-on-click", false);
        double[] ringRadii = parseRingRadii(m.get("rings"));
        String bgSpec = colorSpec(m, "bg");
        String borderSpec = colorSpec(m, "border");
        YamlMenu.Val onSelect = m.get("on-select") == null ? null : WidgetSupport.valStr(WidgetSupport.str(m, "on-select", ""));
        YamlMenu.Condition when = YamlMenu.Condition.parse(WidgetSupport.str(m, "when", null));

        List<NodeDef> nodes = parseNodes(m.get("nodes"));
        List<EdgeDef> edges = parseEdges(m.get("edges"));

        double maxAbsX = 48.0d, maxAbsY = 48.0d;
        for (NodeDef n : nodes) {
            maxAbsX = Math.max(maxAbsX, Math.abs(n.worldX()) + 24.0d);
            maxAbsY = Math.max(maxAbsY, Math.abs(n.worldY()) + 24.0d);
        }
        int maxPanX = Math.max(panStep, WidgetSupport.num(m, "max-pan-x", (int) Math.ceil(maxAbsX)));
        int maxPanY = Math.max(panStep, WidgetSupport.num(m, "max-pan-y", (int) Math.ceil(maxAbsY)));

        return new GraphWidget(x, y, width, height, nodeSize,
            camXKey, camYKey, zoomKey, selectedKey,
            zoomLevels, zoomLabels, defaultZoomIdx,
            panStep, maxPanX, maxPanY,
            showControls, starfield, focusOnClick,
            ringRadii, bgSpec, borderSpec,
            onSelect, nodes, edges, when);
    }

    private static String nonBlank(String raw, String def) {
        return raw == null || raw.isBlank() ? def : raw.trim();
    }

    private static String colorSpec(Map<?, ?> m, String key) {
        Object v = m.get(key);
        if (v == null) return null;
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s;
    }

    private static double[] parseZoomLevels(Object raw) {
        if (!(raw instanceof List<?> list) || list.isEmpty()) return DEFAULT_ZOOMS.clone();
        List<Double> vals = new ArrayList<>(list.size());
        for (Object o : list) {
            if (o instanceof Number n) {
                double d = n.doubleValue();
                if (Double.isFinite(d) && d > 0.1d && d <= 4.0d) vals.add(d);
            } else if (o != null) {
                try {
                    double d = Double.parseDouble(String.valueOf(o).trim());
                    if (Double.isFinite(d) && d > 0.1d && d <= 4.0d) vals.add(d);
                } catch (NumberFormatException ignored) {}
            }
        }
        if (vals.isEmpty()) return DEFAULT_ZOOMS.clone();
        double[] out = new double[vals.size()];
        for (int i = 0; i < vals.size(); i++) out[i] = vals.get(i);
        return out;
    }

    private static String[] parseZoomLabels(Object raw, double[] zooms) {
        String[] labels = new String[zooms.length];
        if (raw instanceof List<?> list && !list.isEmpty()) {
            for (int i = 0; i < zooms.length; i++) {
                if (i < list.size() && list.get(i) != null && !String.valueOf(list.get(i)).isBlank()) {
                    labels[i] = String.valueOf(list.get(i)).trim();
                } else {
                    labels[i] = Math.round(zooms[i] * 100.0d) + "%";
                }
            }
            return labels;
        }
        if (zooms.length == DEFAULT_ZOOM_LABELS.length) return DEFAULT_ZOOM_LABELS.clone();
        for (int i = 0; i < zooms.length; i++) labels[i] = Math.round(zooms[i] * 100.0d) + "%";
        return labels;
    }

    private static double[] parseRingRadii(Object raw) {
        if (raw == null) return new double[]{32.0d};
        if (raw instanceof Boolean b) return b ? new double[]{32.0d} : new double[0];
        if (raw instanceof List<?> list) {
            List<Double> out = new ArrayList<>(list.size());
            for (Object o : list) {
                if (o instanceof Number n) {
                    double d = n.doubleValue();
                    if (Double.isFinite(d) && d > 0.0d) out.add(d);
                } else if (o != null) {
                    try {
                        double d = Double.parseDouble(String.valueOf(o).trim());
                        if (Double.isFinite(d) && d > 0.0d) out.add(d);
                    } catch (NumberFormatException ignored) {}
                }
            }
            double[] arr = new double[out.size()];
            for (int i = 0; i < out.size(); i++) arr[i] = out.get(i);
            return arr;
        }
        return new double[]{32.0d};
    }

    private static List<NodeDef> parseNodes(Object raw) {
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            throw new IllegalArgumentException("Graph widget requires a non-empty 'nodes' list");
        }
        List<NodeDef> out = new ArrayList<>(list.size());
        Set<String> seen = new HashSet<>();
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> nm)) throw new IllegalArgumentException("Graph node entries must be maps");
            String id = WidgetSupport.str(nm, "id", null);
            if (id == null || id.isBlank()) throw new IllegalArgumentException("Graph node requires a non-blank 'id'");
            id = id.trim();
            if (!seen.add(id)) throw new IllegalArgumentException("Duplicate graph node id: " + id);
            double wx = WidgetSupport.dbl(nm, "x", 0.0d);
            double wy = WidgetSupport.dbl(nm, "y", 0.0d);
            YamlMenu.Val label = nm.get("label") == null ? null : WidgetSupport.valStr(WidgetSupport.str(nm, "label", ""));
            YamlMenu.Val icon = nm.get("icon") == null ? null : WidgetSupport.valStr(WidgetSupport.str(nm, "icon", ""));
            YamlMenu.Val atlas = nm.get("atlas") == null ? null : WidgetSupport.valStr(WidgetSupport.str(nm, "atlas", ""));
            YamlMenu.Val atlasSprite = nm.get("atlas-sprite") == null ? null
                : WidgetSupport.valStr(WidgetSupport.str(nm, "atlas-sprite", ""));
            YamlMenu.Val status = WidgetSupport.valStr(WidgetSupport.str(nm, "status",
                WidgetSupport.str(nm, "state", "available")));
            YamlMenu.Condition unlockedWhen = YamlMenu.Condition.parse(WidgetSupport.str(nm, "unlocked-when", null));
            YamlMenu.Condition availableWhen = YamlMenu.Condition.parse(WidgetSupport.str(nm, "available-when", null));
            YamlMenu.Condition lockedWhen = YamlMenu.Condition.parse(WidgetSupport.str(nm, "locked-when", null));
            String colorSpec = colorSpec(nm, "color");
            String borderSpec = colorSpec(nm, "border");
            YamlMenu.Val tooltip = nm.get("tooltip") == null ? null : WidgetSupport.valStr(WidgetSupport.str(nm, "tooltip", ""));
            YamlMenu.Val action = nm.get("action") == null ? null : WidgetSupport.valStr(WidgetSupport.str(nm, "action", ""));
            YamlMenu.Condition when = YamlMenu.Condition.parse(WidgetSupport.str(nm, "when", null));
            out.add(new NodeDef(id, wx, wy, label, icon, atlas, atlasSprite, status,
                unlockedWhen, availableWhen, lockedWhen, colorSpec, borderSpec, tooltip, action, when));
        }
        return out;
    }

    private static List<EdgeDef> parseEdges(Object raw) {
        if (!(raw instanceof List<?> list) || list.isEmpty()) return List.of();
        List<EdgeDef> out = new ArrayList<>(list.size());
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> em)) throw new IllegalArgumentException("Graph edge entries must be maps");
            String from = WidgetSupport.str(em, "from", null);
            String to = WidgetSupport.str(em, "to", null);
            if (from == null || from.isBlank() || to == null || to.isBlank()) {
                throw new IllegalArgumentException("Graph edge requires non-blank 'from' and 'to' node IDs");
            }
            String style = WidgetSupport.str(em, "style", "dashed").trim().toLowerCase(Locale.ROOT);
            boolean solid = "solid".equals(style);
            int dotSize = Math.clamp(WidgetSupport.num(em, "dot-size", solid ? 2 : 2), 1, 6);
            int stepPx = Math.max(1, WidgetSupport.num(em, "step", solid ? 2 : 5));
            String colorSpec = colorSpec(em, "color");
            YamlMenu.Condition when = YamlMenu.Condition.parse(WidgetSupport.str(em, "when", null));
            out.add(new EdgeDef(from.trim(), to.trim(), colorSpec, solid, dotSize, stepPx, when));
        }
        return out;
    }

    @Override public YamlMenu.Condition when() { return when; }
    public List<NodeDef> nodes() { return nodes; }
    public List<EdgeDef> edges() { return edges; }
    public int nodeSize() { return nodeSize; }

    private boolean hasToolbar() { return showControls && width >= 116 && height >= 48; }
    private int viewportX() { return x + 2; }
    private int viewportY() { return y + (hasToolbar() ? TOOLBAR_HEIGHT + 2 : 2); }
    private int viewportW() { return Math.max(1, width - 4); }
    private int viewportH() { return Math.max(1, height - (hasToolbar() ? TOOLBAR_HEIGHT + 4 : 4)); }

    private static int snapGridY(int y) {
        return ((y + (GRID_Y_STEP / 2)) / GRID_Y_STEP) * GRID_Y_STEP;
    }

    @Override
    public void contributeToAtlas(SpriteAtlas atlas, int baseOffsetY, int canvasWidth, int canvasHeight, ChildHost host) {
        int absY = baseOffsetY + y;
        WidgetSupport.registerThemedBox(atlas, width, height, absY);

        int vy = baseOffsetY + viewportY();
        int vh = viewportH();
        int vw = viewportW();
        if (hasToolbar()) {
            WidgetSupport.registerThemedRule(atlas, vw, Math.max(0, vy - 1));
        }
        atlas.registerSmoothBarIcons();

        int minY = Math.max(0, vy);
        int maxY = Math.min(SpriteAtlas.MAX_CANVAS_HEIGHT - 1, vy + vh - 1);
        int firstGridY = ((minY + GRID_Y_STEP - 1) / GRID_Y_STEP) * GRID_Y_STEP;
        if (firstGridY <= maxY) {
            int count = ((maxY - firstGridY) / GRID_Y_STEP) + 1;
            int[] iconYs = new int[count];
            for (int i = 0; i < count; i++) iconYs[i] = firstGridY + i * GRID_Y_STEP;
            atlas.registerIconYs(iconYs);
            WidgetSupport.registerThemedBox(atlas, nodeSize, nodeSize, firstGridY);

            int maxHitY = Math.min(maxY, vy + vh - nodeSize);
            if (firstGridY <= maxHitY) {
                int hitCount = ((maxHitY - firstGridY) / GRID_Y_STEP) + 1;
                int[] hitYs = new int[hitCount];
                for (int i = 0; i < hitCount; i++) hitYs[i] = firstGridY + i * GRID_Y_STEP;
                WidgetSupport.registerHitbox(atlas, nodeSize, nodeSize, hitYs);
            }
        }

        if (hasToolbar()) {
            int barY = absY + 3;
            WidgetSupport.registerThemedBox(atlas, CTRL_SIZE, CTRL_SIZE, barY);
            WidgetSupport.registerHitbox(atlas, CTRL_SIZE, CTRL_SIZE, barY);
            WidgetSupport.bindIconYs(atlas, barY + 2);
        }
    }

    @Override
    public void renderBase(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                           Map<String, Object> state, Player player, long tick, ChildHost host) {
        ThemePalette theme = WidgetSupport.resolveTheme(state);
        boolean shadow = theme.textShadow();
        int outerBorder = borderSpec != null ? WidgetSupport.resolveColor(borderSpec, theme, theme.borderStrong()) : theme.borderStrong();
        int vpBg = bgSpec != null ? WidgetSupport.resolveColor(bgSpec, theme, theme.recess()) : theme.recess();

        WidgetSupport.drawThemedBox(root, target, atlas, x, y, width, height, vpBg, outerBorder, theme.surface());

        int zoomIdx = Math.clamp((int) Math.round(WidgetSupport.stateDouble(state, zoomKey, defaultZoomIndex)),
            0, zoomLevels.length - 1);
        double zoom = zoomLevels[zoomIdx];
        double camX = Math.clamp(WidgetSupport.stateDouble(state, camXKey, 0.0d), -maxPanX, maxPanX);
        double camY = Math.clamp(WidgetSupport.stateDouble(state, camYKey, 0.0d), -maxPanY, maxPanY);
        String selectedId = WidgetSupport.stateStr(state, selectedKey, "");

        int vx = viewportX(), vy = viewportY(), vw = viewportW(), vh = viewportH();
        if (hasToolbar()) {
            renderToolbar(root, target, atlas, theme, shadow, zoomIdx);
            WidgetSupport.drawThemedRule(root, target, atlas, vx, vy - 1, vw, theme.border());
        }

        // Clip inside the viewport interior below the optional toolbar.
        PixelCanvas.Viewport vp = target.viewport(vx, vy, vw, vh, camX, camY, zoom);
        if (vp.isEmpty()) return;

        if (starfield) {
            renderStarfield(vp, theme, camX, camY);
        }
        int ringColor = ThemePalette.blend(vpBg, theme.borderStrong(), 0.55d);
        for (double radius : ringRadii) {
            drawSnappedRing(vp, 0.0d, 0.0d, radius, 5, ringColor);
        }

        Map<String, String> resolvedStatuses = new HashMap<>(nodes.size() * 2);
        Set<String> visibleIds = new HashSet<>(nodes.size() * 2);
        for (NodeDef node : nodes) {
            if (node.when() != null && !node.when().test(state, player)) continue;
            visibleIds.add(node.id());
            resolvedStatuses.put(node.id(), resolveNodeStatus(node, state, player));
        }

        // Pass 1: edges (underneath nodes).
        for (EdgeDef edge : edges) {
            if (edge.when() != null && !edge.when().test(state, player)) continue;
            if (!visibleIds.contains(edge.fromId()) || !visibleIds.contains(edge.toId())) continue;
            NodeDef a = nodeById.get(edge.fromId());
            NodeDef b = nodeById.get(edge.toId());
            if (a == null || b == null) continue;
            int edgeColor = resolveEdgeColor(edge, resolvedStatuses.get(a.id()), resolvedStatuses.get(b.id()), theme);
            int step = edge.solid() ? edge.stepPx() : Math.max(3, (int) Math.round(edge.stepPx() * Math.max(0.7d, zoom)));
            drawSnappedLine(vp, vp.screenX(a.worldX()), vp.screenY(a.worldY()),
                vp.screenX(b.worldX()), vp.screenY(b.worldY()), edge.dotSize(), step, edgeColor);
        }

        // Pass 2: nodes + labels + clipped hitboxes.
        SpriteAtlas.Sprite fillSp = atlas.getOrNull(WidgetSupport.themedFillId(nodeSize, nodeSize));
        SpriteAtlas.Sprite borderSp = atlas.getOrNull(WidgetSupport.themedBorderId(nodeSize, nodeSize));
        SpriteAtlas.Sprite hitSp = atlas.getOrNull(WidgetSupport.hitSpriteId(nodeSize, nodeSize));
        String resolvedOnSelect = WidgetSupport.resolveText(onSelect, state, player);
        int half = nodeSize / 2;

        for (NodeDef node : nodes) {
            if (!visibleIds.contains(node.id())) continue;
            int centerX = vp.screenX(node.worldX());
            int rawNy = vp.screenY(node.worldY()) - half;
            int ny = snapGridY(rawNy);
            int nx = centerX - half;
            if (!vp.containsRect(nx, ny, nodeSize, nodeSize)) continue;

            String status = resolvedStatuses.get(node.id());
            boolean selected = node.id().equals(selectedId);
            int nodeFill = resolveNodeFill(node, status, selected, theme);
            int nodeBorder = resolveNodeBorder(node, status, selected, theme);

            if (fillSp != null) vp.drawClippedSprite(fillSp, nx, ny, nodeFill);
            if (borderSp != null) vp.drawClippedSprite(borderSp, nx, ny, nodeBorder);
            if (selected) {
                int markerY = ny + GRID_Y_STEP;
                vp.drawClippedSprite("px_2", nx - 2, markerY, theme.borderActive());
                vp.drawClippedSprite("px_2", nx + nodeSize, markerY, theme.borderActive());
            }

            renderNodeIcon(vp, atlas, node, status, centerX, ny, theme, state, player);

            if (node.label() != null) {
                String lbl = WidgetSupport.resolveText(node.label(), state, player);
                if (!lbl.isEmpty()) {
                    int labelY = ny + nodeSize + 2;
                    int labelCol = "locked".equals(status) ? theme.textDim()
                        : (selected ? theme.text() : theme.textSecondary());
                    vp.drawClippedMicro(lbl, centerX, labelY, labelCol, shadow, PixelCanvas.Align.CENTER);
                }
            }

            if (hitSp != null) {
                String combined = "set_state:" + selectedKey + "=" + node.id();
                if (focusOnClick) {
                    String cxStr = WidgetSupport.formatNumber(Math.clamp(node.worldX(), -maxPanX, maxPanX), true);
                    String cyStr = WidgetSupport.formatNumber(Math.clamp(node.worldY(), -maxPanY, maxPanY), true);
                    combined = combined + ";set_state:" + camXKey + "=" + cxStr + ";set_state:" + camYKey + "=" + cyStr;
                }
                String nodeAct = node.action() == null ? null : WidgetSupport.resolveText(node.action(), state, player);
                if (nodeAct != null && !nodeAct.isBlank()) combined = combined + ";" + nodeAct.trim();
                if (resolvedOnSelect != null && !resolvedOnSelect.isBlank()) combined = combined + ";" + resolvedOnSelect.trim();
                Component tooltip = WidgetSupport.resolveTooltip(node.tooltip(), state, player);
                vp.addClippedHitbox(hitSp, nx, ny, combined, tooltip);
            }
        }
    }

    private static void drawSnappedLine(PixelCanvas.Viewport vp, int x0, int y0, int x1, int y1,
                                        int dotSize, int stepPx, int rgb) {
        String id = dotSize <= 1 ? "px_1" : (dotSize <= 2 ? "px_2" : "px_4");
        int step = Math.max(2, stepPx);
        double dx = x1 - x0, dy = y1 - y0;
        double dist = Math.hypot(dx, dy);
        int segments = dist <= 0.0d ? 0 : Math.max(1, (int) Math.round(dist / step));
        int color = rgb & 0xFFFFFF;
        for (int i = 0; i <= segments; i++) {
            double t = segments == 0 ? 0.0d : (double) i / (double) segments;
            int px = (int) Math.round(x0 + dx * t);
            int py = snapGridY((int) Math.round(y0 + dy * t));
            vp.drawClippedSprite(id, px, py, color);
        }
    }

    private static void drawSnappedRing(PixelCanvas.Viewport vp, double cx, double cy,
                                        double worldRadius, int stepPx, int rgb) {
        if (worldRadius <= 0.0d) return;
        double screenR = worldRadius * vp.zoom();
        if (screenR < 4.0d) return;
        int scx = vp.screenX(cx), scy = vp.screenY(cy);
        int count = Math.clamp((int) Math.round((2.0d * Math.PI * screenR) / Math.max(3, stepPx)), 12, 64);
        int color = rgb & 0xFFFFFF;
        for (int i = 0; i < count; i++) {
            double angle = (2.0d * Math.PI * i) / count;
            int px = scx + (int) Math.round(Math.cos(angle) * screenR);
            int py = snapGridY(scy + (int) Math.round(Math.sin(angle) * screenR));
            vp.drawClippedSprite("px_1", px, py, color);
        }
    }

    private void renderToolbar(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                               ThemePalette theme, boolean shadow, int zoomIdx) {
        int barY = y + 3;
        int labelY = barY + 3;
        String zoomLabel = "VIEW: " + zoomLabels[zoomIdx];
        int controlsW = CTRL_SIZE * 7 + 14;
        int maxLabelW = Math.max(0, width - controlsW - 14);
        String shown = DialogFonts.truncateMicro(zoomLabel, maxLabelW);
        if (!shown.isEmpty() && WidgetSupport.yInBounds(root, target, labelY)) {
            target.drawMicro(shown, x + 6, labelY, theme.textSecondary(), shadow, PixelCanvas.Align.LEFT);
        }

        int right = x + width - 5;
        int resetX = right - CTRL_SIZE;
        int zoomInX = resetX - CTRL_SIZE - 4;
        int zoomOutX = zoomInX - CTRL_SIZE - 1;
        int panRightX = zoomOutX - CTRL_SIZE - 5;
        int panDownX = panRightX - CTRL_SIZE - 1;
        int panUpX = panDownX - CTRL_SIZE - 1;
        int panLeftX = panUpX - CTRL_SIZE - 1;

        String panL = "step_state:" + camXKey + ":-" + panStep + ":-" + maxPanX + ":" + maxPanX;
        String panR = "step_state:" + camXKey + ":" + panStep + ":-" + maxPanX + ":" + maxPanX;
        String panU = "step_state:" + camYKey + ":-" + panStep + ":-" + maxPanY + ":" + maxPanY;
        String panD = "step_state:" + camYKey + ":" + panStep + ":-" + maxPanY + ":" + maxPanY;
        int maxZoom = zoomLevels.length - 1;
        String zoomOut = "step_state:" + zoomKey + ":-1:0:" + maxZoom;
        String zoomIn = "step_state:" + zoomKey + ":1:0:" + maxZoom;
        String reset = "set_state:" + camXKey + "=0;set_state:" + camYKey + "=0;set_state:" + zoomKey + "=" + defaultZoomIndex;

        drawCtrlButton(root, target, atlas, theme, panLeftX, barY, "ico_chev_left", null, true, panL, "PAN LEFT", shadow);
        drawCtrlButton(root, target, atlas, theme, panUpX, barY, "ico_chev_up", null, true, panU, "PAN UP", shadow);
        drawCtrlButton(root, target, atlas, theme, panDownX, barY, "ico_chev_down", null, true, panD, "PAN DOWN", shadow);
        drawCtrlButton(root, target, atlas, theme, panRightX, barY, "ico_chev_right", null, true, panR, "PAN RIGHT", shadow);
        drawCtrlButton(root, target, atlas, theme, zoomOutX, barY, null, "-", zoomIdx > 0, zoomOut, "ZOOM OUT", shadow);
        drawCtrlButton(root, target, atlas, theme, zoomInX, barY, null, "+", zoomIdx < maxZoom, zoomIn, "ZOOM IN", shadow);
        drawCtrlButton(root, target, atlas, theme, resetX, barY, "ico_target", null, true, reset, "RECENTER VIEW", shadow);
    }

    private static void drawCtrlButton(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                                       ThemePalette theme, int bx, int by, String iconId, String glyph,
                                       boolean enabled, String action, String tooltip, boolean shadow) {
        WidgetSupport.drawThemedBox(root, target, atlas, bx, by, CTRL_SIZE, CTRL_SIZE,
            enabled ? theme.elevated() : theme.recess(),
            enabled ? theme.borderStrong() : theme.border(),
            enabled ? theme.sheen() : theme.recess());
        int fg = enabled ? theme.text() : theme.textDim();
        if (iconId != null) {
            WidgetSupport.drawIconIfBound(root, target, atlas, iconId, bx + 2, by + 2, fg);
        } else if (glyph != null && WidgetSupport.yInBounds(root, target, by + 2)) {
            target.drawText(glyph, bx + CTRL_SIZE / 2, by + 2, fg, true, shadow, PixelCanvas.Align.CENTER);
        }
        WidgetSupport.addHitbox(root, target, atlas, bx, by, CTRL_SIZE, CTRL_SIZE,
            enabled ? action : "noop", Component.text(tooltip));
    }

    private static void renderStarfield(PixelCanvas.Viewport vp, ThemePalette theme, double camX, double camY) {
        int dim = ThemePalette.blend(theme.recess(), theme.textDim(), 0.28d);
        int bright = ThemePalette.blend(theme.recess(), theme.primary(), 0.35d);
        int pxOffX = (int) Math.round(-camX * 0.35d);
        int pxOffY = (int) Math.round(-camY * 0.35d);
        int w = vp.clipWidth();
        int h = vp.clipHeight();
        if (w < 8 || h < 8) return;
        int starCount = Math.clamp((w * h) / 750, 12, 40);
        for (int i = 0; i < starCount; i++) {
            int hash = (i * 0x45d9f3b) ^ 0x27d4eb2d;
            hash = ((hash >>> 16) ^ hash) * 0x45d9f3b;
            int rx = Math.floorMod((hash & 0x7FFF) + pxOffX, w - 2);
            int ry = Math.floorMod(((hash >>> 15) & 0x7FFF) + pxOffY, h - 2);
            int sx = vp.clipX() + 1 + rx;
            int sy = snapGridY(vp.clipY() + 1 + ry);
            vp.drawClippedSprite((i % 7 == 0) ? "px_2" : "px_1", sx, sy, (i % 5 == 0) ? bright : dim);
        }
    }

    private static String resolveNodeStatus(NodeDef node, Map<String, Object> state, Player player) {
        if (node.unlockedWhen() != null && node.unlockedWhen().test(state, player)) return "unlocked";
        if (node.availableWhen() != null && node.availableWhen().test(state, player)) return "available";
        if (node.lockedWhen() != null && node.lockedWhen().test(state, player)) return "locked";
        String raw = WidgetSupport.resolveText(node.status(), state, player).trim().toLowerCase(Locale.ROOT);
        return raw.isEmpty() ? "available" : raw;
    }

    private static int resolveNodeFill(NodeDef node, String status, boolean selected, ThemePalette theme) {
        if (node.colorSpec() != null) return WidgetSupport.resolveColor(node.colorSpec(), theme, theme.elevated());
        int base = switch (status) {
            case "locked" -> theme.recess();
            case "unlocked" -> ThemePalette.blend(theme.recess(), theme.success(), 0.24d);
            case "mastered" -> ThemePalette.blend(theme.recess(), theme.gold(), 0.28d);
            case "core" -> ThemePalette.blend(theme.recess(), theme.epic(), 0.34d);
            default -> ThemePalette.blend(theme.recess(), theme.primary(), 0.18d);
        };
        return selected ? ThemePalette.blend(base, theme.primary(), 0.16d) : base;
    }

    private static int resolveNodeBorder(NodeDef node, String status, boolean selected, ThemePalette theme) {
        if (selected) return theme.borderActive();
        if (node.borderSpec() != null) return WidgetSupport.resolveColor(node.borderSpec(), theme, theme.borderStrong());
        return switch (status) {
            case "locked" -> theme.border();
            case "unlocked" -> theme.success();
            case "mastered" -> theme.gold();
            case "core" -> theme.epic();
            default -> theme.primary();
        };
    }

    private static int resolveEdgeColor(EdgeDef edge, String statusA, String statusB, ThemePalette theme) {
        if (edge.colorSpec() != null) return WidgetSupport.resolveColor(edge.colorSpec(), theme, theme.borderStrong());
        boolean aActive = isActiveStatus(statusA);
        boolean bActive = isActiveStatus(statusB);
        if (aActive && bActive) return theme.gold();
        if (aActive || bActive) {
            boolean otherLocked = "locked".equals(statusA) || "locked".equals(statusB);
            return otherLocked ? theme.borderStrong() : theme.primary();
        }
        return theme.border();
    }

    private static boolean isActiveStatus(String status) {
        return "unlocked".equals(status) || "mastered".equals(status) || "core".equals(status);
    }

    private void renderNodeIcon(PixelCanvas.Viewport vp, SpriteAtlas atlas, NodeDef node, String status,
                                int centerX, int nodeTopY, ThemePalette theme,
                                Map<String, Object> state, Player player) {
        int iconY = nodeTopY + ((nodeSize - 8) >= GRID_Y_STEP ? GRID_Y_STEP : 0);
        if ("locked".equals(status)) {
            vp.drawClippedSprite("ico_lock", centerX - 4, iconY, theme.textDim());
            return;
        }
        if (node.atlasSprite() != null) {
            String spStr = WidgetSupport.resolveText(node.atlasSprite(), state, player).trim();
            if (!spStr.isEmpty()) {
                try {
                    Key spriteKey = Key.key(spStr);
                    String atlasStr = node.atlas() == null ? "" : WidgetSupport.resolveText(node.atlas(), state, player).trim();
                    Key atlasKey = atlasStr.isEmpty() ? null : Key.key(atlasStr);
                    vp.drawClippedAtlasSprite(atlasKey, spriteKey, centerX - PixelCanvas.OBJECT_ADVANCE / 2,
                        nodeTopY + (nodeSize - PixelCanvas.OBJECT_ADVANCE) / 2);
                    return;
                } catch (IllegalArgumentException ignored) {}
            }
        }
        String iconId = node.icon() == null ? "" : WidgetSupport.resolveText(node.icon(), state, player).trim();
        if (iconId.isEmpty()) {
            iconId = "core".equals(status) ? "ico_star" : ("mastered".equals(status) ? "ico_check" : "ico_diamond");
        }
        SpriteAtlas.Sprite sp = atlas.getOrNull(iconId);
        if (sp == null) return;
        int tint = switch (status) {
            case "unlocked" -> theme.success();
            case "mastered" -> theme.gold();
            case "core" -> theme.epic();
            default -> theme.text();
        };
        vp.drawClippedSprite(sp, centerX - sp.width() / 2, iconY, tint);
    }
}
