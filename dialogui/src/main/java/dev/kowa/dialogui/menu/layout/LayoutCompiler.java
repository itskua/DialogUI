package dev.kowa.dialogui.menu.layout;

import dev.kowa.dialogui.api.DialogViewport;
import dev.kowa.dialogui.pack.DialogFonts;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Load-time responsive auto-layout compiler for declarative DialogUI menus.
 * <p>
 * Layout containers ({@code column}/{@code vstack}/{@code stack}, {@code row}/{@code hstack},
 * {@code grid}, {@code card}, and {@code spacer}) are flattened into standard element maps with
 * exact integer coordinates and sizes so rendering performs zero layout math. Non-layout top-level
 * elements are passed through untouched, preserving legacy menu behavior.
 */
public final class LayoutCompiler {

    /** Flattened element list plus the maximum bottom edge coordinate of emitted elements. */
    public record CompiledLayout(List<Map<?, ?>> elements, int contentBottomY) {}

    private LayoutCompiler() {}

    /**
     * Compiles all layout containers in {@code rawElements} for the supplied canvas geometry and viewport.
     * If there are no layout containers, existing elements pass through unaltered.
     */
    public static CompiledLayout compile(List<Map<?, ?>> rawElements, int canvasWidth, int canvasHeight,
                                         DialogViewport viewport) {
        DialogViewport vp = viewport == null ? DialogViewport.defaultViewport() : viewport;
        int cw = Math.max(0, canvasWidth);
        List<Map<?, ?>> flat = new ArrayList<>();

        if (rawElements != null) {
            for (Map<?, ?> raw : rawElements) {
                if (raw == null) continue;
                String type = type(raw);
                if ("spacer".equals(type)) continue;
                if (isLayoutContainer(type)) {
                    int x = num(raw, "x", 0);
                    int y = num(raw, "y", 0);
                    Integer explicitWidth = intOrNull(raw.get("width"));
                    int width = explicitWidth != null ? Math.max(0, explicitWidth) : Math.max(0, cw - x);
                    flat.addAll(layoutChild(raw, x, y, width, vp));
                } else {
                    flat.add(raw);
                }
            }
        }

        int contentBottom = 0;
        for (Map<?, ?> el : flat) {
            int ey = num(el, "y", 0);
            Integer ew = intOrNull(el.get("width"));
            int avail = ew != null ? Math.max(0, ew) : Math.max(0, cw - Math.max(0, ey));
            int eh = estimateHeight(el, avail, vp);
            long bottom = (long) ey + (long) eh;
            if (bottom > contentBottom) {
                contentBottom = (int) Math.min(Integer.MAX_VALUE, bottom);
            }
        }
        return new CompiledLayout(flat, contentBottom);
    }

    /**
     * Estimates the vertical height consumed by a child element inside a layout container.
     * Explicit {@code height} always wins; otherwise element-type defaults or recursive container
     * measurements are used.
     */
    public static int estimateHeight(Map<?, ?> child, int availWidth, DialogViewport vp) {
        if (child == null) return 0;
        DialogViewport viewport = vp == null ? DialogViewport.defaultViewport() : vp;
        Integer explicitHeight = intOrNull(child.get("height"));
        if (explicitHeight != null) return Math.max(0, explicitHeight);

        int safeWidth = Math.max(0, availWidth);
        String type = type(child);
        return switch (type) {
            case "spacer" -> 6;
            case "column", "vstack", "stack" -> estimateColumnHeight(child, safeWidth, viewport);
            case "row", "hstack" -> estimateRowHeight(child, safeWidth, viewport);
            case "grid" -> estimateGridHeight(child, safeWidth, viewport);
            case "card" -> estimateCardHeight(child, safeWidth, viewport);
            case "divider" -> 1;
            case "text" -> estimateTextHeight(child, safeWidth);
            case "button" -> 20;
            case "toggle", "stepper", "slider", "segmented", "tabs", "pager", "dropdown" -> 18;
            case "graph", "skill_tree" -> 140;
            case "scroll_list" -> 104;
            case "radial_ring" -> Math.max(24, num(child, "size", 48));
            case "sparkline" -> 36;
            case "radar_chart" -> Math.max(64, num(child, "size", 110));
            case "map_view" -> Math.max(32, num(child, "height", 100));
            case "checkbox" -> 16;
            case "radio" -> estimateRadioHeight(child);
            case "toast" -> 20;
            case "bar", "smooth_bar" -> 8;
            case "item_slot" -> 36;
            case "item_grid" -> estimateItemGridHeight(child);
            case "nine_slice" -> 16;
            default -> 16;
        };
    }

    // ---- Container Layout Implementations ----

    private static List<Map<String, Object>> layoutChild(Map<?, ?> child, int x, int y, int width,
                                                         DialogViewport vp) {
        String type = type(child);
        return switch (type) {
            case "spacer" -> List.of();
            case "column", "vstack", "stack" -> layoutColumn(child, x, y, width, vp);
            case "row", "hstack" -> layoutRow(child, x, y, width, vp);
            case "grid" -> layoutGrid(child, x, y, width, vp);
            case "card" -> layoutCard(child, x, y, width, vp);
            default -> List.of(layoutStandard(child, x, y, width, vp));
        };
    }

    private static Map<String, Object> layoutStandard(Map<?, ?> child, int x, int y, int width,
                                                      DialogViewport vp) {
        Map<String, Object> copy = copyMap(child);
        int height = estimateHeight(child, width, vp);
        copy.put("x", x);
        copy.put("y", y);
        copy.put("width", width);
        copy.put("height", height);
        if ("repeat".equals(type(child))) {
            copy.put("offset-x", x);
            copy.put("offset-y", y);
        }
        return copy;
    }

    private static List<Map<String, Object>> layoutColumn(Map<?, ?> el, int x, int y, int width,
                                                          DialogViewport vp) {
        Pad pad = readPadding(el, 0);
        int gap = Math.max(0, num(el, "gap", 6));
        int innerX = x + pad.left();
        int innerWidth = pad.innerWidth(width);
        int cursor = y + pad.top();
        String outerWhen = ownWhen(el);
        List<Map<?, ?>> rawChildren = children(el);
        List<Map<String, Object>> out = new ArrayList<>();
        boolean first = true;

        for (Map<?, ?> rawChild : rawChildren) {
            if (rawChild == null) continue;
            Map<?, ?> child = applyOuterWhen(rawChild, outerWhen);
            String childType = type(child);
            int childWidth = "spacer".equals(childType) ? 0 : childWidth(child, innerWidth);
            int childHeight = "spacer".equals(childType)
                ? spacerHeight(child)
                : estimateHeight(child, childWidth, vp);

            if (!first) cursor += gap;
            first = false;

            if (!"spacer".equals(childType)) {
                int childX = innerX;
                if ("text".equals(childType)) {
                    String align = lowerTrim(str(child, "align", "left"));
                    if ("center".equals(align)) childX = innerX + innerWidth / 2;
                    else if ("right".equals(align)) childX = innerX + innerWidth;
                }
                out.addAll(layoutChild(child, childX, cursor, childWidth, vp));
            }
            cursor += childHeight;
        }
        return out;
    }

    private static List<Map<String, Object>> layoutRow(Map<?, ?> el, int x, int y, int width,
                                                       DialogViewport vp) {
        Pad pad = readPadding(el, 0);
        int gap = Math.max(0, num(el, "gap", 6));
        int innerX = x + pad.left();
        int innerWidth = pad.innerWidth(width);
        int innerTop = y + pad.top();
        String outerWhen = ownWhen(el);

        List<Map<?, ?>> children = effectiveChildren(el, outerWhen);
        if (children.isEmpty()) return List.of();

        int[] widths = computeRowWidths(children, innerWidth, gap);
        Integer explicitHeight = intOrNull(el.get("height"));
        int maxChildHeight = 0;
        for (int i = 0; i < children.size(); i++) {
            Map<?, ?> child = children.get(i);
            if ("spacer".equals(type(child))) continue;
            maxChildHeight = Math.max(maxChildHeight, estimateHeight(child, widths[i], vp));
        }
        int rowHeight = explicitHeight != null
            ? Math.max(0, explicitHeight)
            : pad.top() + maxChildHeight + pad.bottom();
        int innerHeight = explicitHeight != null
            ? Math.max(0, explicitHeight - pad.top() - pad.bottom())
            : maxChildHeight;
        boolean center = "center".equals(lowerTrim(str(el, "align", "top")));

        List<Map<String, Object>> out = new ArrayList<>();
        int cursorX = innerX;
        for (int i = 0; i < children.size(); i++) {
            Map<?, ?> child = children.get(i);
            int childW = widths[i];
            String childType = type(child);
            if (!"spacer".equals(childType)) {
                int childH = estimateHeight(child, childW, vp);
                int childY = center ? innerTop + (innerHeight - childH) / 2 : innerTop;
                out.addAll(layoutChild(child, cursorX, childY, childW, vp));
            }
            cursorX += childW;
            if (i < children.size() - 1) cursorX += gap;
        }
        return out;
    }

    private static List<Map<String, Object>> layoutGrid(Map<?, ?> el, int x, int y, int width,
                                                        DialogViewport vp) {
        Pad pad = readPadding(el, 0);
        int gap = Math.max(0, num(el, "gap", 6));
        int gapX = Math.max(0, num(el, "gap-x", gap));
        int gapY = Math.max(0, num(el, "gap-y", gap));
        int cols = resolveColumns(el, vp);
        int innerX = x + pad.left();
        int innerWidth = pad.innerWidth(width);
        int available = Math.max(0, innerWidth - gapX * (cols - 1));
        int baseWidth = available / cols;
        int remainder = available % cols;
        int[] colWidths = new int[cols];
        int[] colOffsets = new int[cols];
        int colCursor = 0;
        for (int c = 0; c < cols; c++) {
            colWidths[c] = baseWidth + (c < remainder ? 1 : 0);
            colOffsets[c] = colCursor;
            colCursor += colWidths[c] + gapX;
        }

        List<Map<?, ?>> children = effectiveChildren(el, ownWhen(el));
        if (children.isEmpty()) return List.of();
        Integer fixedRowHeight = intOrNull(el.get("row-height"));
        int rows = (children.size() + cols - 1) / cols;
        int cursorY = y + pad.top();
        List<Map<String, Object>> out = new ArrayList<>();

        for (int r = 0; r < rows; r++) {
            int start = r * cols;
            int end = Math.min(children.size(), start + cols);
            int rowHeight;
            if (fixedRowHeight != null) {
                rowHeight = Math.max(0, fixedRowHeight);
            } else {
                int maxHeight = 0;
                for (int idx = start; idx < end; idx++) {
                    Map<?, ?> child = children.get(idx);
                    if ("spacer".equals(type(child))) continue;
                    int col = idx - start;
                    maxHeight = Math.max(maxHeight, estimateHeight(child, colWidths[col], vp));
                }
                rowHeight = maxHeight;
            }
            for (int idx = start; idx < end; idx++) {
                Map<?, ?> child = children.get(idx);
                if ("spacer".equals(type(child))) continue;
                int col = idx - start;
                int cellX = innerX + colOffsets[col];
                out.addAll(layoutChild(child, cellX, cursorY, colWidths[col], vp));
            }
            cursorY += rowHeight;
            if (r < rows - 1) cursorY += gapY;
        }
        return out;
    }

    private static List<Map<String, Object>> layoutCard(Map<?, ?> el, int x, int y, int width,
                                                        DialogViewport vp) {
        Pad pad = readPadding(el, 8);
        int gap = Math.max(0, num(el, "gap", 6));
        String outerWhen = ownWhen(el);
        String surface = normalizeColorSpec(cardColorRaw(el, "surface", "fill"), "$surface");
        String border = normalizeColorSpec(cardColorRaw(el, "border", null), "$border");
        String sheen = normalizeColorSpec(cardColorRaw(el, "sheen", null), "$sheen");
        String action = nonBlankTrimmed(el.get("action"));
        String tooltip = nonBlankText(el.get("tooltip"));

        int innerX = x + pad.left();
        int innerWidth = pad.innerWidth(width);
        int topY = y + pad.top();
        CardHeader header = buildCardHeader(el, x, topY, width, pad, outerWhen);
        int headerHeight = header.height();
        int cursor = topY + headerHeight;
        boolean hasChildren = !children(el).isEmpty();
        if (hasChildren && headerHeight > 0) cursor += gap;
        List<Map<?, ?>> children = effectiveChildren(el, outerWhen);
        List<Map<String, Object>> childMaps = new ArrayList<>();
        boolean first = true;
        for (Map<?, ?> child : children) {
            if (!first) cursor += gap;
            first = false;
            String childType = type(child);
            if ("spacer".equals(childType)) {
                cursor += spacerHeight(child);
                continue;
            }
            int childWidth = childWidth(child, innerWidth);
            int childHeight = estimateHeight(child, childWidth, vp);
            int childX = innerX;
            if ("text".equals(childType)) {
                String align = lowerTrim(str(child, "align", "left"));
                if ("center".equals(align)) childX = innerX + innerWidth / 2;
                else if ("right".equals(align)) childX = innerX + innerWidth;
            }
            childMaps.addAll(layoutChild(child, childX, cursor, childWidth, vp));
            cursor += childHeight;
        }

        int cardHeight;
        Integer explicitHeight = intOrNull(el.get("height"));
        if (explicitHeight != null) {
            cardHeight = Math.max(0, explicitHeight);
        } else if (!children.isEmpty()) {
            cardHeight = (cursor - y) + pad.bottom();
        } else {
            cardHeight = pad.top() + headerHeight + pad.bottom();
        }

        List<Map<String, Object>> out = new ArrayList<>();
        Map<String, Object> box = new LinkedHashMap<>();
        box.put("type", "box");
        box.put("x", x);
        box.put("y", y);
        box.put("width", width);
        box.put("height", cardHeight);
        box.put("fill", surface);
        box.put("border", border);
        box.put("sheen", sheen);
        String effect = nonBlankTrimmed(el.get("effect"));
        if (effect != null) box.put("effect", effect);
        if (action != null) box.put("action", action);
        if (tooltip != null) box.put("tooltip", tooltip);
        if (outerWhen != null) box.put("when", outerWhen);
        out.add(box);
        out.addAll(header.elements());
        out.addAll(childMaps);
        return out;
    }

    // ---- Height Estimation Helpers ----

    private static int estimateColumnHeight(Map<?, ?> el, int availWidth, DialogViewport vp) {
        Pad pad = readPadding(el, 0);
        int ownWidth = resolveOwnWidth(el, availWidth);
        int innerWidth = pad.innerWidth(ownWidth);
        int gap = Math.max(0, num(el, "gap", 6));
        int cursor = pad.top();
        boolean first = true;
        for (Map<?, ?> child : children(el)) {
            if (child == null) continue;
            if (!first) cursor += gap;
            first = false;
            String childType = type(child);
            if ("spacer".equals(childType)) {
                cursor += spacerHeight(child);
            } else {
                int childWidth = childWidth(child, innerWidth);
                cursor += estimateHeight(child, childWidth, vp);
            }
        }
        return cursor + pad.bottom();
    }

    private static int estimateRowHeight(Map<?, ?> el, int availWidth, DialogViewport vp) {
        Pad pad = readPadding(el, 0);
        int ownWidth = resolveOwnWidth(el, availWidth);
        int innerWidth = pad.innerWidth(ownWidth);
        int gap = Math.max(0, num(el, "gap", 6));
        List<Map<?, ?>> children = children(el);
        if (children.isEmpty()) return pad.top() + pad.bottom();
        int[] widths = computeRowWidths(children, innerWidth, gap);
        int maxHeight = 0;
        for (int i = 0; i < children.size(); i++) {
            Map<?, ?> child = children.get(i);
            if ("spacer".equals(type(child))) continue;
            maxHeight = Math.max(maxHeight, estimateHeight(child, widths[i], vp));
        }
        return pad.top() + maxHeight + pad.bottom();
    }

    private static int estimateGridHeight(Map<?, ?> el, int availWidth, DialogViewport vp) {
        Pad pad = readPadding(el, 0);
        int ownWidth = resolveOwnWidth(el, availWidth);
        int innerWidth = pad.innerWidth(ownWidth);
        int gap = Math.max(0, num(el, "gap", 6));
        int gapX = Math.max(0, num(el, "gap-x", gap));
        int gapY = Math.max(0, num(el, "gap-y", gap));
        int cols = resolveColumns(el, vp);
        int available = Math.max(0, innerWidth - gapX * (cols - 1));
        int baseWidth = available / cols;
        int remainder = available % cols;
        int[] colWidths = new int[cols];
        for (int c = 0; c < cols; c++) colWidths[c] = baseWidth + (c < remainder ? 1 : 0);

        List<Map<?, ?>> children = children(el);
        if (children.isEmpty()) return pad.top() + pad.bottom();
        Integer fixedRowHeight = intOrNull(el.get("row-height"));
        int rows = (children.size() + cols - 1) / cols;
        int height = pad.top();
        for (int r = 0; r < rows; r++) {
            int start = r * cols;
            int end = Math.min(children.size(), start + cols);
            int rowHeight;
            if (fixedRowHeight != null) {
                rowHeight = Math.max(0, fixedRowHeight);
            } else {
                int maxHeight = 0;
                for (int idx = start; idx < end; idx++) {
                    Map<?, ?> child = children.get(idx);
                    if ("spacer".equals(type(child))) continue;
                    int col = idx - start;
                    maxHeight = Math.max(maxHeight, estimateHeight(child, colWidths[col], vp));
                }
                rowHeight = maxHeight;
            }
            height += rowHeight;
            if (r < rows - 1) height += gapY;
        }
        return height + pad.bottom();
    }

    private static int estimateCardHeight(Map<?, ?> el, int availWidth, DialogViewport vp) {
        Pad pad = readPadding(el, 8);
        int ownWidth = resolveOwnWidth(el, availWidth);
        int innerWidth = pad.innerWidth(ownWidth);
        int gap = Math.max(0, num(el, "gap", 6));
        int headerHeight = cardHeaderHeight(el);
        List<Map<?, ?>> children = children(el);
        if (children.isEmpty()) {
            return pad.top() + headerHeight + pad.bottom();
        }
        int cursor = pad.top() + headerHeight;
        if (headerHeight > 0) cursor += gap;
        boolean first = true;
        for (Map<?, ?> child : children) {
            if (child == null) continue;
            if (!first) cursor += gap;
            first = false;
            String childType = type(child);
            if ("spacer".equals(childType)) {
                cursor += spacerHeight(child);
            } else {
                int childWidth = childWidth(child, innerWidth);
                cursor += estimateHeight(child, childWidth, vp);
            }
        }
        return cursor + pad.bottom();
    }

    private static int estimateTextHeight(Map<?, ?> el, int availWidth) {
        boolean micro = bool(el, "micro", false);
        boolean large = !micro && (bool(el, "large", false)
            || "large".equalsIgnoreCase(str(el, "size", ""))
            || num(el, "scale", 1) >= 2);
        boolean wrap = bool(el, "wrap", false);
        if (!wrap) return micro ? 8 : (large ? 18 : 10);

        int lineHeight = num(el, "line-height", micro ? 7 : (large ? 18 : 10));
        if (lineHeight < 1) lineHeight = 1;
        int maxLines = num(el, "max-lines", 0);
        int maxWidth = num(el, "max-width", 0);
        if (maxWidth <= 0) maxWidth = Math.max(0, availWidth);
        if (maxWidth <= 0) return micro ? 8 : (large ? 18 : 10);

        String text = str(el, "text", "");
        List<String> lines = micro
            ? DialogFonts.wrapMicro(text, maxWidth)
            : (large ? DialogFonts.wrapLarge(text, maxWidth, bool(el, "bold", false))
                : DialogFonts.wrap(text, maxWidth, bool(el, "bold", false)));
        int count = Math.max(1, lines.size());
        if (maxLines > 0) count = Math.min(count, maxLines);
        return Math.max(1, count * lineHeight);
    }

    private static int estimateRadioHeight(Map<?, ?> el) {
        Object raw = el.get("options");
        if (raw instanceof List<?> list) return list.size() * 16;
        return 16;
    }

    private static int estimateItemGridHeight(Map<?, ?> el) {
        int cols = Math.max(1, num(el, "columns", 4));
        Object slotsRaw = el.get("slots");
        int count = slotsRaw instanceof List<?> list ? list.size() : 0;
        if (count <= 0) return 0;
        int rows = (count + cols - 1) / cols;
        int slotHeight = Math.max(0, num(el, "slot-height", 36));
        int gapY = Math.max(0, num(el, "gap-y", 6));
        return rows * slotHeight + Math.max(0, rows - 1) * gapY;
    }

    // ---- Row Flex Distribution ----

    private static int[] computeRowWidths(List<Map<?, ?>> children, int innerWidth, int gap) {
        int n = children.size();
        int[] widths = new int[n];
        if (n == 0) return widths;

        int available = Math.max(0, innerWidth - gap * Math.max(0, n - 1));
        boolean[] flex = new boolean[n];
        double[] weights = new double[n];
        long sumFixed = 0L;
        double totalWeight = 0.0d;
        int flexCount = 0;
        int lastFlex = -1;

        for (int i = 0; i < n; i++) {
            Map<?, ?> child = children.get(i);
            if ("spacer".equals(type(child))) {
                Integer explicit = intOrNull(child.get("width"));
                int w = explicit != null ? Math.max(0, explicit) : 6;
                widths[i] = w;
                sumFixed += w;
                continue;
            }
            Integer fixedWidth = explicitWidth(child);
            if (fixedWidth != null) {
                int w = Math.max(0, fixedWidth);
                widths[i] = w;
                sumFixed += w;
                continue;
            }
            flex[i] = true;
            flexCount++;
            lastFlex = i;
            double weight = 1.0d;
            if (child.get("flex") != null) {
                Double parsed = doubleOrNull(child.get("flex"));
                weight = parsed != null && parsed > 0.0d ? parsed : 0.0d;
            }
            weights[i] = weight;
            totalWeight += weight;
        }

        if (flexCount == 0) return widths;
        if (totalWeight <= 0.0d) {
            for (int i = 0; i < n; i++) {
                if (flex[i]) weights[i] = 1.0d;
            }
            totalWeight = flexCount;
        }

        int remaining = (int) Math.max(0L, Math.min(Integer.MAX_VALUE, (long) available - sumFixed));
        double cumulativeWeight = 0.0d;
        int previousCumulative = 0;
        for (int i = 0; i < n; i++) {
            if (!flex[i]) continue;
            if (i == lastFlex) {
                widths[i] = Math.max(0, remaining - previousCumulative);
            } else {
                cumulativeWeight += weights[i];
                double fraction = cumulativeWeight / totalWeight;
                int cumulative = (int) Math.round(remaining * fraction);
                int w = Math.max(0, cumulative - previousCumulative);
                widths[i] = w;
                previousCumulative = cumulative;
            }
        }
        return widths;
    }

    private static int resolveColumns(Map<?, ?> el, DialogViewport vp) {
        DialogViewport viewport = vp == null ? DialogViewport.defaultViewport() : vp;
        Integer cols;
        if (viewport == DialogViewport.COMPACT) {
            cols = intOrNull(el.get("columns-compact"));
            if (cols == null) cols = intOrNull(el.get("columns"));
            if (cols == null) cols = 1;
        } else {
            cols = intOrNull(el.get("columns-wide"));
            if (cols == null) cols = intOrNull(el.get("columns"));
            if (cols == null) cols = 2;
        }
        return Math.max(1, cols);
    }

    // ---- Card Header ----

    private record CardHeader(List<Map<String, Object>> elements, int height) {}

    private static int cardHeaderHeight(Map<?, ?> el) {
        boolean hasTitle = nonBlankText(el.get("title")) != null;
        boolean hasSubtitle = nonBlankText(el.get("subtitle")) != null;
        boolean hasBadge = nonBlankText(el.get("badge")) != null;
        int height = (hasTitle ? 10 : 0) + (hasSubtitle ? 8 : 0);
        if (hasBadge && height < 8) height = 8;
        return height;
    }

    private static CardHeader buildCardHeader(Map<?, ?> el, int x, int topY, int width, Pad pad, String when) {
        String titleText = nonBlankText(el.get("title"));
        String subtitleText = nonBlankText(el.get("subtitle"));
        String badgeText = nonBlankText(el.get("badge"));
        List<Map<String, Object>> elements = new ArrayList<>();
        int innerX = x + pad.left();
        int innerWidth = pad.innerWidth(width);

        if (titleText != null) {
            Map<String, Object> title = new LinkedHashMap<>();
            title.put("type", "text");
            title.put("text", titleText);
            title.put("x", innerX);
            title.put("y", topY);
            title.put("width", innerWidth);
            title.put("height", 10);
            title.put("color", "$text");
            title.put("bold", true);
            title.put("align", "left");
            if (when != null) title.put("when", when);
            elements.add(title);
        }
        if (subtitleText != null) {
            Map<String, Object> subtitle = new LinkedHashMap<>();
            subtitle.put("type", "text");
            subtitle.put("text", subtitleText);
            subtitle.put("x", innerX);
            subtitle.put("y", topY + (titleText != null ? 10 : 0));
            subtitle.put("width", innerWidth);
            subtitle.put("height", 8);
            subtitle.put("color", "$text_muted");
            subtitle.put("micro", true);
            subtitle.put("align", "left");
            if (when != null) subtitle.put("when", when);
            elements.add(subtitle);
        }
        if (badgeText != null) {
            Map<String, Object> badge = new LinkedHashMap<>();
            badge.put("type", "text");
            badge.put("text", badgeText);
            badge.put("x", x + width - pad.right());
            badge.put("y", topY);
            badge.put("width", innerWidth);
            badge.put("height", 8);
            badge.put("color", "$gold");
            badge.put("micro", true);
            badge.put("align", "right");
            if (when != null) badge.put("when", when);
            elements.add(badge);
        }
        return new CardHeader(elements, cardHeaderHeight(el));
    }

    // ---- Layout Property Helpers ----

    private record Pad(int top, int right, int bottom, int left) {
        int innerWidth(int width) { return Math.max(0, width - left - right); }
    }

    private static Pad readPadding(Map<?, ?> el, int def) {
        Object raw = el.get("padding");
        if (raw == null) return new Pad(def, def, def, def);
        if (raw instanceof List<?> list) {
            if (list.isEmpty()) return new Pad(def, def, def, def);
            int[] vals = new int[list.size()];
            for (int i = 0; i < vals.length; i++) {
                Integer parsed = intOrNull(list.get(i));
                vals[i] = parsed != null ? parsed : def;
            }
            if (vals.length == 1) return new Pad(vals[0], vals[0], vals[0], vals[0]);
            if (vals.length == 2) return new Pad(vals[0], vals[1], vals[0], vals[1]);
            if (vals.length == 3) return new Pad(vals[0], vals[1], vals[2], vals[1]);
            return new Pad(vals[0], vals[1], vals[2], vals[3]);
        }
        Integer parsed = intOrNull(raw);
        int p = parsed != null ? parsed : def;
        return new Pad(p, p, p, p);
    }

    private static List<Map<?, ?>> children(Map<?, ?> el) {
        Object raw = el.get("children");
        if (raw == null) raw = el.get("elements");
        if (raw == null) return Collections.emptyList();
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException("Layout '" + type(el) + "' children must be a list");
        }
        List<Map<?, ?>> out = new ArrayList<>(list.size());
        for (Object entry : list) {
            if (entry == null) continue;
            if (!(entry instanceof Map<?, ?> map)) {
                throw new IllegalArgumentException("Layout '" + type(el) + "' child elements must be mappings");
            }
            out.add(map);
        }
        return out;
    }

    private static List<Map<?, ?>> effectiveChildren(Map<?, ?> el, String outerWhen) {
        List<Map<?, ?>> raw = children(el);
        if (raw.isEmpty() || outerWhen == null) return raw;
        List<Map<?, ?>> out = new ArrayList<>(raw.size());
        for (Map<?, ?> child : raw) {
            if (child != null) out.add(applyOuterWhen(child, outerWhen));
        }
        return out;
    }

    private static int spacerHeight(Map<?, ?> child) {
        Integer explicit = intOrNull(child.get("height"));
        return explicit != null ? Math.max(0, explicit) : 6;
    }

    private static Integer explicitWidth(Map<?, ?> el) {
        return intOrNull(el.get("width"));
    }

    private static int childWidth(Map<?, ?> child, int availWidth) {
        Integer explicit = explicitWidth(child);
        return explicit != null ? Math.max(0, explicit) : Math.max(0, availWidth);
    }

    private static int resolveOwnWidth(Map<?, ?> el, int availWidth) {
        Integer explicit = explicitWidth(el);
        return explicit != null ? Math.max(0, explicit) : Math.max(0, availWidth);
    }

    private static String ownWhen(Map<?, ?> el) {
        return nonBlankTrimmed(el.get("when"));
    }

    private static Map<?, ?> applyOuterWhen(Map<?, ?> child, String outerWhen) {
        if (outerWhen == null || child == null) return child;
        Map<String, Object> copy = copyMap(child);
        String inner = ownWhen(child);
        copy.put("when", mergeWhen(outerWhen, inner));
        return copy;
    }

    private static String mergeWhen(String outer, String inner) {
        if (outer == null || outer.isBlank()) return inner;
        if (inner == null || inner.isBlank()) return outer;
        String o = outer.trim();
        String i = inner.trim();
        return "(" + o + ") && (" + i + ")";
    }

    private static String cardColorRaw(Map<?, ?> el, String primaryKey, String fallbackKey) {
        Object raw = el.get(primaryKey);
        if (raw == null && fallbackKey != null) raw = el.get(fallbackKey);
        if (raw == null) return null;
        String s = String.valueOf(raw);
        return s.isBlank() ? null : s.trim();
    }

    private static String normalizeColorSpec(String raw, String def) {
        if (raw == null || raw.isBlank()) return def;
        String s = raw.trim();
        if (s.startsWith("$") || s.startsWith("#") || s.startsWith("0x") || s.startsWith("0X")) return s;
        return "$" + s.toLowerCase(Locale.ROOT);
    }

    private static Map<String, Object> copyMap(Map<?, ?> raw) {
        Map<String, Object> copy = new LinkedHashMap<>();
        if (raw == null) return copy;
        for (Map.Entry<?, ?> entry : raw.entrySet()) {
            copy.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        return copy;
    }

    private static boolean isLayoutContainer(String type) {
        return switch (type) {
            case "column", "vstack", "stack", "row", "hstack", "grid", "card" -> true;
            default -> false;
        };
    }

    // ---- Safe Scalar Readers ----

    private static String type(Map<?, ?> el) {
        String raw = str(el, "type", "sprite");
        String t = lowerTrim(raw);
        return t.isEmpty() ? "sprite" : t;
    }

    private static String str(Map<?, ?> el, String key, String def) {
        if (el == null) return def;
        Object value = el.get(key);
        return value == null ? def : String.valueOf(value);
    }

    private static int num(Map<?, ?> el, String key, int def) {
        Integer value = intOrNull(el == null ? null : el.get(key));
        return value != null ? value : def;
    }

    private static Integer intOrNull(Object value) {
        if (value instanceof Number n) return n.intValue();
        if (value == null) return null;
        String s = String.valueOf(value).trim();
        if (s.isEmpty()) return null;
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException ignored) {
            try {
                double d = Double.parseDouble(s);
                return Double.isFinite(d) ? (int) d : null;
            } catch (NumberFormatException ignored2) {
                return null;
            }
        }
    }

    private static Double doubleOrNull(Object value) {
        if (value instanceof Number n) {
            double d = n.doubleValue();
            return Double.isFinite(d) ? d : null;
        }
        if (value == null) return null;
        String s = String.valueOf(value).trim();
        if (s.isEmpty()) return null;
        try {
            double d = Double.parseDouble(s);
            return Double.isFinite(d) ? d : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static boolean bool(Map<?, ?> el, String key, boolean def) {
        if (el == null) return def;
        Object value = el.get(key);
        if (value == null) return def;
        if (value instanceof Boolean b) return b;
        return Boolean.parseBoolean(String.valueOf(value).trim());
    }

    private static String lowerTrim(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    }

    private static String nonBlankTrimmed(Object raw) {
        if (raw == null) return null;
        String s = String.valueOf(raw);
        return s.isBlank() ? null : s.trim();
    }

    private static String nonBlankText(Object raw) {
        if (raw == null) return null;
        String s = String.valueOf(raw);
        return s.isBlank() ? null : s;
    }
}
