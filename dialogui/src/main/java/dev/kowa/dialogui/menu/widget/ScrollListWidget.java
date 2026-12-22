package dev.kowa.dialogui.menu.widget;

import dev.kowa.dialogui.api.DataSourceProvider;
import dev.kowa.dialogui.api.ThemePalette;
import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.menu.ActionRules;
import dev.kowa.dialogui.menu.YamlMenu;
import dev.kowa.dialogui.pack.DialogFonts;
import dev.kowa.dialogui.pack.SpriteAtlas;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Scrollable clipped list viewport widget ({@code type: scroll_list}) with up/down step buttons,
 * proportional scrollbar thumb, clickable scroll-jump track segments, selection state, and live
 * {@code filter-key:} substring filtering.
 */
public final class ScrollListWidget implements Widget {

    private static final int PAD = 3;
    private static final int SCROLLBAR_W = 12;
    private static final int CTRL_SIZE = 12;
    private static final int TRACK_W = 8;

    public record ItemDef(
        String id,
        YamlMenu.Val label,
        YamlMenu.Val subtitle,
        YamlMenu.Val badge,
        YamlMenu.Val icon,
        YamlMenu.Val action,
        YamlMenu.Val tooltip,
        YamlMenu.Condition when
    ) {}

    private final int x;
    private final int y;
    private final int width;
    private final int height;
    private final String key;
    private final String selectedKey;
    private final String filterKey;
    private final int rowHeight;
    private final int gap;
    private final int step;
    private final boolean showScrollbar;
    private final YamlMenu.Val onSelect;
    private final String emptyText;
    private final String bgSpec;
    private final String borderSpec;
    private final String accentSpec;
    private final List<ItemDef> items;
    private final YamlMenu.Val source;
    private final YamlMenu.Val itemLabelTpl;
    private final YamlMenu.Val itemSubtitleTpl;
    private final YamlMenu.Val itemBadgeTpl;
    private final YamlMenu.Val itemIconTpl;
    private final YamlMenu.Val itemActionTpl;
    private final YamlMenu.Val itemTooltipTpl;
    private final YamlMenu.Condition when;

    private ScrollListWidget(int x, int y, int width, int height, String key, String selectedKey,
                             String filterKey, int rowHeight, int gap, int step, boolean showScrollbar,
                             YamlMenu.Val onSelect, String emptyText, String bgSpec, String borderSpec,
                             String accentSpec, List<ItemDef> items,
                             YamlMenu.Val source, YamlMenu.Val itemLabelTpl, YamlMenu.Val itemSubtitleTpl,
                             YamlMenu.Val itemBadgeTpl, YamlMenu.Val itemIconTpl, YamlMenu.Val itemActionTpl,
                             YamlMenu.Val itemTooltipTpl, YamlMenu.Condition when) {
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
        this.key = key;
        this.selectedKey = selectedKey;
        this.filterKey = filterKey;
        this.rowHeight = rowHeight;
        this.gap = gap;
        this.step = step;
        this.showScrollbar = showScrollbar;
        this.onSelect = onSelect;
        this.emptyText = emptyText;
        this.bgSpec = bgSpec;
        this.borderSpec = borderSpec;
        this.accentSpec = accentSpec;
        this.items = List.copyOf(items);
        this.source = source;
        this.itemLabelTpl = itemLabelTpl;
        this.itemSubtitleTpl = itemSubtitleTpl;
        this.itemBadgeTpl = itemBadgeTpl;
        this.itemIconTpl = itemIconTpl;
        this.itemActionTpl = itemActionTpl;
        this.itemTooltipTpl = itemTooltipTpl;
        this.when = when;
    }

    public static ScrollListWidget parse(Map<?, ?> m, int canvasHeight) {
        if (m == null) throw new IllegalArgumentException("scroll_list widget requires a mapping");
        int x = WidgetSupport.num(m, "x", 0);
        int y = WidgetSupport.num(m, "y", 0);
        int width = Math.max(60, WidgetSupport.num(m, "width", 200));
        int height = Math.max(32, WidgetSupport.num(m, "height", 104));
        String keyRaw = WidgetSupport.str(m, "key", "scroll_offset");
        String key = (keyRaw == null || keyRaw.isBlank()) ? "scroll_offset" : keyRaw.trim();
        String selRaw = WidgetSupport.str(m, "selected-key", WidgetSupport.str(m, "selected_key", null));
        String selectedKey = (selRaw == null || selRaw.isBlank()) ? null : selRaw.trim();
        String filtRaw = WidgetSupport.str(m, "filter-key", WidgetSupport.str(m, "filter_key", null));
        String filterKey = (filtRaw == null || filtRaw.isBlank()) ? null : filtRaw.trim();
        int rowHeight = Math.clamp(WidgetSupport.num(m, "row-height", WidgetSupport.num(m, "row_height", 18)), 12, 48);
        int gap = Math.clamp(WidgetSupport.num(m, "gap", 2), 0, 12);
        int step = Math.max(1, WidgetSupport.num(m, "step", 1));
        boolean showScrollbar = WidgetSupport.bool(m, "show-scrollbar", true);
        Object onSelectRaw = m.get("on-select") != null ? m.get("on-select") : m.get("on_select");
        YamlMenu.Val onSelect = onSelectRaw == null ? null : WidgetSupport.valStr(String.valueOf(onSelectRaw));
        String emptyText = WidgetSupport.str(m, "empty-text", "NO MATCHING ITEMS");
        if (emptyText == null || emptyText.isBlank()) emptyText = "NO MATCHING ITEMS";
        String bgSpec = colorSpec(m, "bg");
        String borderSpec = colorSpec(m, "border");
        String accentSpec = colorSpec(m, "accent");
        YamlMenu.Condition when = YamlMenu.Condition.parse(WidgetSupport.str(m, "when", null));

        List<ItemDef> items = parseItems(m.get("items"), key);
        String srcRaw = WidgetSupport.str(m, "source", null);
        YamlMenu.Val source = (srcRaw == null || srcRaw.isBlank()) ? null : WidgetSupport.valStr(srcRaw.trim());
        YamlMenu.Val itemLabelTpl = optVal(m, "item-label", "item_label");
        YamlMenu.Val itemSubtitleTpl = optVal(m, "item-subtitle", "item_subtitle");
        YamlMenu.Val itemBadgeTpl = optVal(m, "item-badge", "item_badge");
        YamlMenu.Val itemIconTpl = optVal(m, "item-icon", "item_icon");
        YamlMenu.Val itemActionTpl = optVal(m, "item-action", "item_action");
        YamlMenu.Val itemTooltipTpl = optVal(m, "item-tooltip", "item_tooltip");
        return new ScrollListWidget(x, y, width, height, key, selectedKey, filterKey,
            rowHeight, gap, step, showScrollbar, onSelect, emptyText, bgSpec, borderSpec, accentSpec, items,
            source, itemLabelTpl, itemSubtitleTpl, itemBadgeTpl, itemIconTpl, itemActionTpl, itemTooltipTpl, when);
    }

    private static YamlMenu.Val optVal(Map<?, ?> m, String k1, String k2) {
        Object v = m.get(k1) != null ? m.get(k1) : m.get(k2);
        return v == null ? null : WidgetSupport.valStr(String.valueOf(v));
    }

    private static String colorSpec(Map<?, ?> m, String k) {
        Object v = m.get(k);
        if (v == null) return null;
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s;
    }

    private static List<ItemDef> parseItems(Object raw, String key) {
        if (!(raw instanceof List<?> list) || list.isEmpty()) return List.of();
        List<ItemDef> out = new ArrayList<>(list.size());
        int idx = 0;
        for (Object entry : list) {
            if (entry == null) continue;
            if (entry instanceof Map<?, ?> im) {
                String labelRaw = WidgetSupport.str(im, "label", WidgetSupport.str(im, "text", ""));
                String idRaw = WidgetSupport.str(im, "id", WidgetSupport.str(im, "value", null));
                String id = (idRaw == null || idRaw.isBlank())
                    ? (labelRaw.isBlank() ? "item_" + idx : labelRaw.trim())
                    : idRaw.trim();
                YamlMenu.Val label = WidgetSupport.valStr(labelRaw.isBlank() ? id : labelRaw);
                YamlMenu.Val subtitle = im.get("subtitle") == null ? null : WidgetSupport.valStr(String.valueOf(im.get("subtitle")));
                YamlMenu.Val badge = im.get("badge") == null ? null : WidgetSupport.valStr(String.valueOf(im.get("badge")));
                YamlMenu.Val icon = im.get("icon") == null ? null : WidgetSupport.valStr(String.valueOf(im.get("icon")));
                String compiledAct = ActionRules.compileOnClick(im.get("on-click"), WidgetSupport.str(im, "action", ""),
                    "slist_" + key + "_" + idx);
                YamlMenu.Val action = (compiledAct == null || compiledAct.isBlank()) ? null : WidgetSupport.valStr(compiledAct);
                YamlMenu.Val tooltip = im.get("tooltip") == null ? null : WidgetSupport.valStr(String.valueOf(im.get("tooltip")));
                YamlMenu.Condition itemWhen = YamlMenu.Condition.parse(WidgetSupport.str(im, "when", null));
                out.add(new ItemDef(id, label, subtitle, badge, icon, action, tooltip, itemWhen));
            } else {
                String s = String.valueOf(entry).trim();
                if (!s.isEmpty()) {
                    out.add(new ItemDef(s, WidgetSupport.valStr(s), null, null, null, null, null, null));
                }
            }
            idx++;
        }
        return out;
    }

    @Override public YamlMenu.Condition when() { return when; }
    public List<ItemDef> items() { return items; }
    public String key() { return key; }

    private boolean hasScrollbar() {
        return showScrollbar && width >= 60 && height >= 36;
    }

    private int contentW() {
        return Math.max(16, width - PAD * 2 - (hasScrollbar() ? SCROLLBAR_W + 3 : 0));
    }

    private int contentH() {
        return Math.max(rowHeight, height - PAD * 2);
    }

    private int visibleRows() {
        return Math.max(1, (contentH() + gap) / (rowHeight + gap));
    }

    private int trackH() {
        return contentH() - CTRL_SIZE * 2 - 4;
    }

    private static int jumpSegments(int trackH) {
        if (trackH < 12) return 0;
        return Math.clamp(trackH / 14, 2, 4);
    }

    @Override
    public void contributeToAtlas(SpriteAtlas atlas, int baseOffsetY, int canvasWidth, int canvasHeight, ChildHost host) {
        int absY = baseOffsetY + y;
        WidgetSupport.registerThemedBox(atlas, width, height, absY);
        int cw = contentW();
        int ch = contentH();
        int rows = visibleRows();
        int contentAbsY = absY + PAD;
        for (int i = 0; i < rows; i++) {
            int ry = contentAbsY + i * (rowHeight + gap);
            if (ry + rowHeight > contentAbsY + ch) break;
            WidgetSupport.registerThemedBox(atlas, cw, rowHeight, ry);
            WidgetSupport.registerHitbox(atlas, cw, rowHeight, ry);
            WidgetSupport.bindIconYs(atlas, ry + Math.max(0, (rowHeight - 8) / 2));
        }

        if (hasScrollbar()) {
            int topBtnY = contentAbsY;
            int botBtnY = contentAbsY + ch - CTRL_SIZE;
            WidgetSupport.registerThemedBox(atlas, CTRL_SIZE, CTRL_SIZE, topBtnY, botBtnY);
            WidgetSupport.registerHitbox(atlas, CTRL_SIZE, CTRL_SIZE, topBtnY, botBtnY);
            WidgetSupport.bindIconYs(atlas, topBtnY + 2, botBtnY + 2);

            int th = trackH();
            if (th >= 12) {
                int trackAbsY = topBtnY + CTRL_SIZE + 2;
                WidgetSupport.registerThemedBox(atlas, TRACK_W, th, trackAbsY);
                atlas.registerSmoothBarIcons();
                int maxThumbY = Math.min(SpriteAtlas.MAX_CANVAS_HEIGHT - 1, trackAbsY + th - 1);
                for (int yy = Math.max(0, trackAbsY); yy <= maxThumbY; yy += 2) {
                    atlas.registerIconYs(yy);
                }
                int segs = jumpSegments(th);
                int segH = Math.max(8, th / segs);
                for (int s = 0; s < segs; s++) {
                    int sy = trackAbsY + (s * th) / segs;
                    int sh = (s == segs - 1) ? Math.max(8, (trackAbsY + th) - sy) : segH;
                    WidgetSupport.registerHitbox(atlas, SCROLLBAR_W, sh, sy);
                }
            }
        }
    }

    @Override
    public void renderBase(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                           Map<String, Object> state, Player player, long tick, ChildHost host) {
        if (when != null && !when.test(state, player)) return;
        ThemePalette theme = WidgetSupport.resolveTheme(state);
        boolean shadow = theme.textShadow();
        int bg = bgSpec != null ? WidgetSupport.resolveColor(bgSpec, theme, theme.recess()) : theme.recess();
        int border = borderSpec != null ? WidgetSupport.resolveColor(borderSpec, theme, theme.borderStrong()) : theme.borderStrong();
        int accent = accentSpec != null ? WidgetSupport.resolveColor(accentSpec, theme, theme.borderActive()) : theme.borderActive();

        WidgetSupport.drawThemedBox(root, target, atlas, x, y, width, height, bg, border, theme.surface());

        String filterQuery = filterKey == null ? "" : WidgetSupport.stateStr(state, filterKey, "").trim().toLowerCase(Locale.ROOT);
        String selectedId = selectedKey == null ? "" : WidgetSupport.stateStr(state, selectedKey, "");

        record ResolvedItem(ItemDef def, int originalIndex, String label, String subtitle, String badge, Map<String, Object> rowData) {}
        List<ResolvedItem> visible = new ArrayList<>();
        if (source != null) {
            String srcSpec = WidgetSupport.resolveText(source, state, player).trim();
            List<Map<String, Object>> rows = DataSourceProvider.resolveFromState(state, player, srcSpec);
            for (int i = 0; i < rows.size(); i++) {
                Map<String, Object> row = rows.get(i);
                if (row == null) continue;
                String id = row.get("id") != null ? String.valueOf(row.get("id"))
                    : (row.get("name") != null ? String.valueOf(row.get("name")) : ("row_" + i));
                String defLbl = row.get("label") != null ? String.valueOf(row.get("label"))
                    : (row.get("name") != null ? String.valueOf(row.get("name")) : id);
                String defSub = row.get("subtitle") != null ? String.valueOf(row.get("subtitle")) : "";
                String defBdg = row.get("badge") != null ? String.valueOf(row.get("badge")) : "";
                String defIcon = row.get("icon") != null ? String.valueOf(row.get("icon")) : "";

                String lbl = itemLabelTpl != null
                    ? WidgetSupport.resolveText(WidgetSupport.valStr(substituteRowFields(itemLabelTpl.raw(), row, id, defLbl, i)), state, player)
                    : defLbl;
                String sub = itemSubtitleTpl != null
                    ? WidgetSupport.resolveText(WidgetSupport.valStr(substituteRowFields(itemSubtitleTpl.raw(), row, id, lbl, i)), state, player)
                    : defSub;
                String bdg = itemBadgeTpl != null
                    ? WidgetSupport.resolveText(WidgetSupport.valStr(substituteRowFields(itemBadgeTpl.raw(), row, id, lbl, i)), state, player)
                    : defBdg;
                YamlMenu.Val iconVal = itemIconTpl != null
                    ? WidgetSupport.valStr(substituteRowFields(itemIconTpl.raw(), row, id, lbl, i))
                    : (defIcon.isEmpty() ? null : WidgetSupport.valStr(defIcon));
                YamlMenu.Val tipVal = itemTooltipTpl != null
                    ? WidgetSupport.valStr(substituteRowFields(itemTooltipTpl.raw(), row, id, lbl, i))
                    : null;
                ItemDef dynDef = new ItemDef(id, WidgetSupport.valStr(lbl),
                    sub.isEmpty() ? null : WidgetSupport.valStr(sub),
                    bdg.isEmpty() ? null : WidgetSupport.valStr(bdg),
                    iconVal, itemActionTpl, tipVal, null);
                if (!filterQuery.isEmpty()) {
                    boolean match = id.toLowerCase(Locale.ROOT).contains(filterQuery)
                        || lbl.toLowerCase(Locale.ROOT).contains(filterQuery)
                        || sub.toLowerCase(Locale.ROOT).contains(filterQuery)
                        || bdg.toLowerCase(Locale.ROOT).contains(filterQuery);
                    if (!match) continue;
                }
                visible.add(new ResolvedItem(dynDef, i, lbl, sub, bdg, row));
            }
        } else {
            for (int i = 0; i < items.size(); i++) {
                ItemDef def = items.get(i);
                if (def.when() != null && !def.when().test(state, player)) continue;
                String lbl = WidgetSupport.resolveText(def.label(), state, player);
                String sub = def.subtitle() == null ? "" : WidgetSupport.resolveText(def.subtitle(), state, player);
                String bdg = def.badge() == null ? "" : WidgetSupport.resolveText(def.badge(), state, player);
                if (!filterQuery.isEmpty()) {
                    boolean match = def.id().toLowerCase(Locale.ROOT).contains(filterQuery)
                        || lbl.toLowerCase(Locale.ROOT).contains(filterQuery)
                        || sub.toLowerCase(Locale.ROOT).contains(filterQuery)
                        || bdg.toLowerCase(Locale.ROOT).contains(filterQuery);
                    if (!match) continue;
                }
                visible.add(new ResolvedItem(def, i, lbl, sub, bdg, null));
            }
        }

        int contentX = x + PAD;
        int contentY = y + PAD;
        int cw = contentW();
        int ch = contentH();
        int rows = visibleRows();
        int maxOffset = Math.max(0, visible.size() - rows);
        int offset = Math.clamp((int) Math.round(WidgetSupport.stateDouble(state, key, 0)), 0, maxOffset);

        if (visible.isEmpty()) {
            int cy = contentY + Math.max(0, (ch - 8) / 2);
            if (WidgetSupport.yInBounds(root, target, cy)) {
                String fitted = DialogFonts.truncateMicro(emptyText, Math.max(0, cw - 8));
                if (!fitted.isEmpty()) {
                    target.drawMicro(fitted, contentX + cw / 2, cy, theme.textDim(), shadow, PixelCanvas.Align.CENTER);
                }
            }
        } else {
            for (int i = 0; i < rows; i++) {
                int idx = offset + i;
                if (idx >= visible.size()) break;
                int ry = contentY + i * (rowHeight + gap);
                if (ry + rowHeight > contentY + ch) break;
                ResolvedItem ri = visible.get(idx);
                boolean selected = selectedKey != null && !selectedId.isEmpty() && ri.def().id().equals(selectedId);

                int rowFill = selected ? ThemePalette.blend(theme.elevated(), accent, 0.18d) : theme.surfaceAlt();
                int rowBorder = selected ? accent : theme.border();
                WidgetSupport.drawThemedBox(root, target, atlas, contentX, ry, cw, rowHeight, rowFill, rowBorder, theme.sheen());

                int textLeft = contentX + 5;
                if (ri.def().icon() != null) {
                    String icoId = WidgetSupport.resolveText(ri.def().icon(), state, player).trim();
                    if (!icoId.isEmpty()) {
                        WidgetSupport.drawIconIfBound(root, target, atlas, icoId, contentX + 4, ry + Math.max(0, (rowHeight - 8) / 2),
                            selected ? accent : theme.textSecondary());
                        textLeft = contentX + 15;
                    }
                }

                int badgeReserve = 0;
                int titleY = (rowHeight >= 22 && !ri.subtitle().isBlank()) ? ry + 3 : ry + Math.max(0, (rowHeight - 8) / 2);
                if (!ri.badge().isBlank()) {
                    String fittedBdg = DialogFonts.truncateMicro(ri.badge(), Math.max(0, cw / 3));
                    int bdgW = DialogFonts.measureMicro(fittedBdg);
                    if (bdgW > 0 && WidgetSupport.yInBounds(root, target, titleY)) {
                        target.drawMicro(fittedBdg, contentX + cw - 5, titleY,
                            selected ? theme.gold() : accent, shadow, PixelCanvas.Align.RIGHT);
                        badgeReserve = bdgW + 6;
                    }
                }

                int availW = (contentX + cw - 5 - badgeReserve) - textLeft;
                if (availW > 0 && WidgetSupport.yInBounds(root, target, titleY)) {
                    String fitted = DialogFonts.truncate(ri.label(), availW, selected);
                    if (!fitted.isEmpty()) {
                        target.drawText(fitted, textLeft, titleY, selected ? theme.text() : theme.textSecondary(),
                            selected, shadow, PixelCanvas.Align.LEFT);
                    }
                }

                if (rowHeight >= 22 && !ri.subtitle().isBlank()) {
                    int subY = ry + 13;
                    int subAvail = (contentX + cw - 5) - textLeft;
                    if (subAvail > 0 && WidgetSupport.yInBounds(root, target, subY)) {
                        String fittedSub = DialogFonts.truncateMicro(ri.subtitle(), subAvail);
                        if (!fittedSub.isEmpty()) {
                            target.drawMicro(fittedSub, textLeft, subY, theme.textMuted(), shadow, PixelCanvas.Align.LEFT);
                        }
                    }
                }

                String act = "";
                if (selectedKey != null) act = "set_state:" + selectedKey + "=" + ri.def().id();
                if (ri.def().action() != null) {
                    String preSub = substituteRowFields(ri.def().action().raw(), ri.rowData(), ri.def().id(), ri.label(), ri.originalIndex());
                    String itemAct = WidgetSupport.resolveText(WidgetSupport.valStr(preSub), state, player);
                    act = WidgetSupport.combineActions(act, itemAct);
                }
                if (onSelect != null) {
                    String preSub = substituteRowFields(onSelect.raw(), ri.rowData(), ri.def().id(), ri.label(), ri.originalIndex());
                    String selAct = WidgetSupport.resolveText(WidgetSupport.valStr(preSub), state, player);
                    act = WidgetSupport.combineActions(act, selAct);
                }
                if (act.isEmpty()) act = "noop";
                Component tip = WidgetSupport.resolveTooltip(ri.def().tooltip(), state, player);
                WidgetSupport.addHitbox(root, target, atlas, contentX, ry, cw, rowHeight, act, tip);
            }
        }

        if (hasScrollbar()) {
            int sbX = x + width - PAD - SCROLLBAR_W;
            int topBtnY = contentY;
            int botBtnY = contentY + ch - CTRL_SIZE;
            boolean canUp = offset > 0;
            boolean canDown = offset < maxOffset;
            String upAct = canUp ? ("step_state:" + key + ":-" + step + ":0:" + maxOffset) : "noop";
            String downAct = canDown ? ("step_state:" + key + ":" + step + ":0:" + maxOffset) : "noop";

            drawScrollButton(root, target, atlas, theme, sbX, topBtnY, "ico_chev_up", canUp, upAct, "SCROLL UP");
            drawScrollButton(root, target, atlas, theme, sbX, botBtnY, "ico_chev_down", canDown, downAct, "SCROLL DOWN");

            int th = trackH();
            if (th >= 12) {
                int trackY = topBtnY + CTRL_SIZE + 2;
                WidgetSupport.drawThemedBox(root, target, atlas, sbX + 2, trackY, TRACK_W, th,
                    theme.recess(), theme.border(), theme.recess());

                int totalCount = Math.max(1, visible.size());
                int thumbH = maxOffset == 0 ? th : Math.clamp((th * rows) / totalCount, 8, th);
                int thumbY = maxOffset == 0 ? trackY : trackY + ((th - thumbH) * offset) / maxOffset;
                int thumbColor = maxOffset == 0 ? theme.borderStrong() : accent;
                int snappedStart = (thumbY & 1) == 0 ? thumbY : thumbY + 1;
                int thumbEnd = thumbY + thumbH - 2;
                for (int yy = snappedStart; yy <= thumbEnd; yy += 2) {
                    WidgetSupport.drawIconIfBound(root, target, atlas, "px_2", sbX + 4, yy, thumbColor);
                    WidgetSupport.drawIconIfBound(root, target, atlas, "px_2", sbX + 6, yy, thumbColor);
                }

                int segs = jumpSegments(th);
                int segH = Math.max(8, th / segs);
                for (int s = 0; s < segs; s++) {
                    int sy = trackY + (s * th) / segs;
                    int sh = (s == segs - 1) ? Math.max(8, (trackY + th) - sy) : segH;
                    int targetOff = maxOffset == 0 ? 0 : (int) Math.round((maxOffset * (double) s) / (double) Math.max(1, segs - 1));
                    String jumpAct = maxOffset == 0 ? "noop" : ("set_state:" + key + "=" + targetOff);
                    WidgetSupport.addHitbox(root, target, atlas, sbX, sy, SCROLLBAR_W, sh, jumpAct, null);
                }
            }
        }
    }

    private static String substituteRowFields(String raw, Map<String, Object> rowData, String id, String label, int index) {
        String out = substituteRowTokens(raw, id, label, index);
        if (rowData != null && !rowData.isEmpty() && out.indexOf('{') >= 0) {
            for (Map.Entry<String, Object> e : rowData.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    out = out.replace("{item." + e.getKey() + "}", String.valueOf(e.getValue()));
                }
            }
        }
        return out;
    }

    private static String substituteRowTokens(String raw, String id, String label, int index) {
        if (raw == null || raw.isEmpty() || raw.indexOf('{') < 0) return raw == null ? "" : raw;
        return raw.replace("{item_id}", id == null ? "" : id)
            .replace("{item_label}", label == null ? "" : label)
            .replace("{item_index}", String.valueOf(index));
    }

    private static void drawScrollButton(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                                         ThemePalette theme, int bx, int by, String iconId, boolean enabled,
                                         String action, String tooltip) {
        WidgetSupport.drawThemedBox(root, target, atlas, bx, by, CTRL_SIZE, CTRL_SIZE,
            enabled ? theme.elevated() : theme.recess(),
            enabled ? theme.borderStrong() : theme.border(),
            enabled ? theme.sheen() : theme.recess());
        WidgetSupport.drawIconIfBound(root, target, atlas, iconId, bx + 2, by + 2,
            enabled ? theme.text() : theme.textDim());
        WidgetSupport.addHitbox(root, target, atlas, bx, by, CTRL_SIZE, CTRL_SIZE, action, Component.text(tooltip));
    }
}
