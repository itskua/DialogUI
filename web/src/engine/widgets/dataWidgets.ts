import { compileOnClick } from '../actionRules';
import { Condition } from '../condition';
import { measureMicro, truncate, truncateMicro } from '../fonts';
import { Val } from '../placeholders';
import { resolveMockDataSource } from '../dataSources';
import { blendRgb, themeTextShadow } from '../themes';
import type { Align } from '../types';
import {
  clamp,
  combineActions,
  drawIcon,
  drawThemedBox,
  formatNumber,
  resolveText,
  resolveThemeColor,
  resolveTooltip,
  stateDouble,
  stateStr,
  themeFromState,
  wBool,
  wColorSpec,
  wDbl,
  wNum,
  wStr,
  type Widget,
} from './support';

function snapEven(y: number): number {
  return (y + 1) & ~1;
}

function parseFinite(raw: string, def: number): number {
  if (!raw || !raw.trim()) return def;
  const d = Number(raw.trim());
  return Number.isFinite(d) ? d : def;
}

// ---- Scroll List Widget ----

interface ScrollItemDef {
  id: string;
  label: Val;
  subtitle: Val | null;
  badge: Val | null;
  icon: Val | null;
  action: Val | null;
  tooltip: Val | null;
  when: Condition | null;
}

const SL_PAD = 3;
const SL_SCROLLBAR_W = 12;
const SL_CTRL_SIZE = 12;
const SL_TRACK_W = 8;

function substituteRowFields(
  raw: string,
  rowData: Record<string, unknown> | null,
  id: string,
  label: string,
  index: number
): string {
  let out = substituteRowTokens(raw, id, label, index);
  if (rowData && out.includes('{')) {
    for (const [k, v] of Object.entries(rowData)) {
      if (v != null) out = out.replaceAll(`{item.${k}}`, String(v));
    }
  }
  return out;
}

function substituteRowTokens(raw: string, id: string, label: string, index: number): string {
  if (!raw || !raw.includes('{')) return raw;
  return raw
    .replaceAll('{item_id}', id)
    .replaceAll('{item_label}', label)
    .replaceAll('{item_index}', String(index));
}

export function parseScrollListWidget(m: Record<string, unknown>): Widget {
  const x = wNum(m, 'x', 0);
  const y = wNum(m, 'y', 0);
  const width = Math.max(60, wNum(m, 'width', 200));
  const height = Math.max(32, wNum(m, 'height', 104));
  const key = (wStr(m, 'key', 'scroll_offset') ?? 'scroll_offset').trim() || 'scroll_offset';
  const selRaw = wStr(m, 'selected-key', wStr(m, 'selected_key', null));
  const selectedKey = selRaw && selRaw.trim() ? selRaw.trim() : null;
  const filtRaw = wStr(m, 'filter-key', wStr(m, 'filter_key', null));
  const filterKey = filtRaw && filtRaw.trim() ? filtRaw.trim() : null;
  const rowHeight = clamp(wNum(m, 'row-height', wNum(m, 'row_height', 18)), 12, 48);
  const gap = clamp(wNum(m, 'gap', 2), 0, 12);
  const step = Math.max(1, wNum(m, 'step', 1));
  const showScrollbar = wBool(m, 'show-scrollbar', true);
  const onSelectRaw = m['on-select'] ?? m['on_select'];
  const onSelect = onSelectRaw == null ? null : Val.str(onSelectRaw);
  const emptyText = (wStr(m, 'empty-text', 'NO MATCHING ITEMS') ?? 'NO MATCHING ITEMS').trim() || 'NO MATCHING ITEMS';
  const bgSpec = wColorSpec(m, 'bg');
  const borderSpec = wColorSpec(m, 'border');
  const accentSpec = wColorSpec(m, 'accent');
  const when = Condition.parse(wStr(m, 'when', null));
  const srcRaw = (wStr(m, 'source', '') ?? '').trim();
  const source = srcRaw ? Val.str(srcRaw) : null;
  const optVal = (k1: string, k2: string) => (m[k1] != null ? Val.str(m[k1]) : m[k2] != null ? Val.str(m[k2]) : null);
  const itemLabelTpl = optVal('item-label', 'item_label');
  const itemSubtitleTpl = optVal('item-subtitle', 'item_subtitle');
  const itemBadgeTpl = optVal('item-badge', 'item_badge');
  const itemIconTpl = optVal('item-icon', 'item_icon');
  const itemActionTpl = optVal('item-action', 'item_action');
  const itemTooltipTpl = optVal('item-tooltip', 'item_tooltip');

  const items: ScrollItemDef[] = [];
  if (Array.isArray(m.items)) {
    let idx = 0;
    for (const entry of m.items) {
      if (entry == null) continue;
      if (typeof entry === 'object' && !Array.isArray(entry)) {
        const im = entry as Record<string, unknown>;
        const labelRaw = wStr(im, 'label', wStr(im, 'text', '')) ?? '';
        const idRaw = wStr(im, 'id', wStr(im, 'value', null));
        const id = idRaw && idRaw.trim() ? idRaw.trim() : labelRaw.trim() || `item_${idx}`;
        const compiledAct = compileOnClick(im['on-click'], wStr(im, 'action', '') ?? '', `slist_${key}_${idx}`);
        items.push({
          id,
          label: Val.str(labelRaw.trim() ? labelRaw : id),
          subtitle: im.subtitle == null ? null : Val.str(im.subtitle),
          badge: im.badge == null ? null : Val.str(im.badge),
          icon: im.icon == null ? null : Val.str(im.icon),
          action: compiledAct && compiledAct.trim() ? Val.str(compiledAct) : null,
          tooltip: im.tooltip == null ? null : Val.str(im.tooltip),
          when: Condition.parse(wStr(im, 'when', null)),
        });
      } else {
        const s = String(entry).trim();
        if (s) {
          items.push({
            id: s,
            label: Val.str(s),
            subtitle: null,
            badge: null,
            icon: null,
            action: null,
            tooltip: null,
            when: null,
          });
        }
      }
      idx++;
    }
  }

  const hasScrollbar = showScrollbar && width >= 60 && height >= 36;
  const contentW = Math.max(16, width - SL_PAD * 2 - (hasScrollbar ? SL_SCROLLBAR_W + 3 : 0));
  const contentH = Math.max(rowHeight, height - SL_PAD * 2);
  const visibleRows = Math.max(1, Math.trunc((contentH + gap) / (rowHeight + gap)));
  const trackH = contentH - SL_CTRL_SIZE * 2 - 4;
  const jumpSegments = trackH < 12 ? 0 : clamp(Math.trunc(trackH / 14), 2, 4);

  return {
    when,
    renderBase(root, target, state, _tick, _host, papi, customThemes) {
      if (when && !when.test(state, papi)) return;
      const theme = themeFromState(state, customThemes);
      const shadow = themeTextShadow(theme);
      const bg = bgSpec ? resolveThemeColor(theme, bgSpec, theme.recess) : theme.recess;
      const border = borderSpec ? resolveThemeColor(theme, borderSpec, theme.borderStrong) : theme.borderStrong;
      const accent = accentSpec ? resolveThemeColor(theme, accentSpec, theme.borderActive) : theme.borderActive;

      drawThemedBox(root, target, x, y, width, height, bg, border, theme.surface);

      const filterQuery = filterKey ? stateStr(state, filterKey, '').trim().toLowerCase() : '';
      const selectedId = selectedKey ? stateStr(state, selectedKey, '') : '';

      const visible: { def: ScrollItemDef; originalIndex: number; label: string; subtitle: string; badge: string; rowData: Record<string, unknown> | null }[] = [];
      if (source) {
        const srcSpec = resolveText(source, state, papi).trim();
        const rows = resolveMockDataSource(srcSpec, state);
        for (let i = 0; i < rows.length; i++) {
          const row = rows[i];
          const id = String(row.id ?? row.name ?? `row_${i}`);
          const defLbl = String(row.label ?? row.name ?? id);
          const defSub = row.subtitle != null ? String(row.subtitle) : '';
          const defBdg = row.badge != null ? String(row.badge) : '';
          const defIcon = row.icon != null ? String(row.icon) : '';
          const lbl = itemLabelTpl
            ? resolveText(Val.str(substituteRowFields(itemLabelTpl.raw, row, id, defLbl, i)), state, papi)
            : defLbl;
          const sub = itemSubtitleTpl
            ? resolveText(Val.str(substituteRowFields(itemSubtitleTpl.raw, row, id, lbl, i)), state, papi)
            : defSub;
          const bdg = itemBadgeTpl
            ? resolveText(Val.str(substituteRowFields(itemBadgeTpl.raw, row, id, lbl, i)), state, papi)
            : defBdg;
          const iconVal = itemIconTpl
            ? Val.str(substituteRowFields(itemIconTpl.raw, row, id, lbl, i))
            : defIcon
              ? Val.str(defIcon)
              : null;
          const tipVal = itemTooltipTpl ? Val.str(substituteRowFields(itemTooltipTpl.raw, row, id, lbl, i)) : null;
          const dynDef: ScrollItemDef = {
            id,
            label: Val.str(lbl),
            subtitle: sub ? Val.str(sub) : null,
            badge: bdg ? Val.str(bdg) : null,
            icon: iconVal,
            action: itemActionTpl,
            tooltip: tipVal,
            when: null,
          };
          if (filterQuery) {
            const match =
              id.toLowerCase().includes(filterQuery) ||
              lbl.toLowerCase().includes(filterQuery) ||
              sub.toLowerCase().includes(filterQuery) ||
              bdg.toLowerCase().includes(filterQuery);
            if (!match) continue;
          }
          visible.push({ def: dynDef, originalIndex: i, label: lbl, subtitle: sub, badge: bdg, rowData: row });
        }
      } else {
        for (let i = 0; i < items.length; i++) {
          const def = items[i];
          if (def.when && !def.when.test(state, papi)) continue;
          const lbl = resolveText(def.label, state, papi);
          const sub = def.subtitle ? resolveText(def.subtitle, state, papi) : '';
          const bdg = def.badge ? resolveText(def.badge, state, papi) : '';
          if (filterQuery) {
            const match =
              def.id.toLowerCase().includes(filterQuery) ||
              lbl.toLowerCase().includes(filterQuery) ||
              sub.toLowerCase().includes(filterQuery) ||
              bdg.toLowerCase().includes(filterQuery);
            if (!match) continue;
          }
          visible.push({ def, originalIndex: i, label: lbl, subtitle: sub, badge: bdg, rowData: null });
        }
      }

      const contentX = x + SL_PAD;
      const contentY = y + SL_PAD;
      const maxOffset = Math.max(0, visible.length - visibleRows);
      const offset = clamp(Math.round(stateDouble(state, key, 0)), 0, maxOffset);

      if (visible.length === 0) {
        const cy = contentY + Math.max(0, Math.trunc((contentH - 8) / 2));
        if (target.yInBounds(cy)) {
          const fitted = truncateMicro(emptyText, Math.max(0, contentW - 8));
          if (fitted) target.drawMicro(fitted, contentX + Math.trunc(contentW / 2), cy, theme.textDim, shadow, 'CENTER');
        }
      } else {
        for (let i = 0; i < visibleRows; i++) {
          const idx = offset + i;
          if (idx >= visible.length) break;
          const ry = contentY + i * (rowHeight + gap);
          if (ry + rowHeight > contentY + contentH) break;
          const ri = visible[idx];
          const selected = Boolean(selectedKey && selectedId && ri.def.id === selectedId);

          const rowFill = selected ? blendRgb(theme.elevated, accent, 0.18) : theme.surfaceAlt;
          const rowBorder = selected ? accent : theme.border;
          drawThemedBox(root, target, contentX, ry, contentW, rowHeight, rowFill, rowBorder, theme.sheen);

          let textLeft = contentX + 5;
          if (ri.def.icon) {
            const icoId = resolveText(ri.def.icon, state, papi).trim();
            if (icoId) {
              drawIcon(root, target, icoId, contentX + 4, ry + Math.max(0, Math.trunc((rowHeight - 8) / 2)), selected ? accent : theme.textSecondary);
              textLeft = contentX + 15;
            }
          }

          let badgeReserve = 0;
          const titleY = rowHeight >= 22 && ri.subtitle.trim() ? ry + 3 : ry + Math.max(0, Math.trunc((rowHeight - 8) / 2));
          if (ri.badge.trim()) {
            const fittedBdg = truncateMicro(ri.badge, Math.max(0, Math.trunc(contentW / 3)));
            const bdgW = measureMicro(fittedBdg);
            if (bdgW > 0 && target.yInBounds(titleY)) {
              target.drawMicro(fittedBdg, contentX + contentW - 5, titleY, selected ? theme.gold : accent, shadow, 'RIGHT');
              badgeReserve = bdgW + 6;
            }
          }

          const availW = contentX + contentW - 5 - badgeReserve - textLeft;
          if (availW > 0 && target.yInBounds(titleY)) {
            const fitted = truncate(ri.label, availW, selected);
            if (fitted) {
              target.drawText(fitted, textLeft, titleY, selected ? theme.text : theme.textSecondary, selected, shadow, 'LEFT');
            }
          }

          if (rowHeight >= 22 && ri.subtitle.trim()) {
            const subY = ry + 13;
            const subAvail = contentX + contentW - 5 - textLeft;
            if (subAvail > 0 && target.yInBounds(subY)) {
              const fittedSub = truncateMicro(ri.subtitle, subAvail);
              if (fittedSub) target.drawMicro(fittedSub, textLeft, subY, theme.textMuted, shadow, 'LEFT');
            }
          }

          let act = '';
          if (selectedKey) act = `set_state:${selectedKey}=${ri.def.id}`;
          if (ri.def.action) {
            const preSub = substituteRowFields(ri.def.action.raw, ri.rowData, ri.def.id, ri.label, ri.originalIndex);
            const itemAct = resolveText(Val.str(preSub), state, papi);
            act = combineActions(act, itemAct);
          }
          if (onSelect) {
            const preSub = substituteRowFields(onSelect.raw, ri.rowData, ri.def.id, ri.label, ri.originalIndex);
            const selAct = resolveText(Val.str(preSub), state, papi);
            act = combineActions(act, selAct);
          }
          if (!act) act = 'noop';
          const tip = resolveTooltip(ri.def.tooltip, state, papi);
          target.addCustomHitbox(contentX, ry, contentW, rowHeight, act, tip);
        }
      }

      if (hasScrollbar) {
        const sbX = x + width - SL_PAD - SL_SCROLLBAR_W;
        const topBtnY = contentY;
        const botBtnY = contentY + contentH - SL_CTRL_SIZE;
        const canUp = offset > 0;
        const canDown = offset < maxOffset;
        const upAct = canUp ? `step_state:${key}:-${step}:0:${maxOffset}` : 'noop';
        const downAct = canDown ? `step_state:${key}:${step}:0:${maxOffset}` : 'noop';

        drawThemedBox(root, target, sbX, topBtnY, SL_CTRL_SIZE, SL_CTRL_SIZE,
          canUp ? theme.elevated : theme.recess, canUp ? theme.borderStrong : theme.border, canUp ? theme.sheen : theme.recess);
        drawIcon(root, target, 'ico_chev_up', sbX + 2, topBtnY + 2, canUp ? theme.text : theme.textDim);
        target.addCustomHitbox(sbX, topBtnY, SL_CTRL_SIZE, SL_CTRL_SIZE, upAct, 'SCROLL UP');

        drawThemedBox(root, target, sbX, botBtnY, SL_CTRL_SIZE, SL_CTRL_SIZE,
          canDown ? theme.elevated : theme.recess, canDown ? theme.borderStrong : theme.border, canDown ? theme.sheen : theme.recess);
        drawIcon(root, target, 'ico_chev_down', sbX + 2, botBtnY + 2, canDown ? theme.text : theme.textDim);
        target.addCustomHitbox(sbX, botBtnY, SL_CTRL_SIZE, SL_CTRL_SIZE, downAct, 'SCROLL DOWN');

        if (trackH >= 12) {
          const trackY = topBtnY + SL_CTRL_SIZE + 2;
          drawThemedBox(root, target, sbX + 2, trackY, SL_TRACK_W, trackH, theme.recess, theme.border, theme.recess);

          const totalCount = Math.max(1, visible.length);
          const thumbH = maxOffset === 0 ? trackH : clamp(Math.trunc((trackH * visibleRows) / totalCount), 8, trackH);
          const thumbY = maxOffset === 0 ? trackY : trackY + Math.trunc(((trackH - thumbH) * offset) / maxOffset);
          const thumbColor = maxOffset === 0 ? theme.borderStrong : accent;
          const snappedStart = (thumbY & 1) === 0 ? thumbY : thumbY + 1;
          const thumbEnd = thumbY + thumbH - 2;
          for (let yy = snappedStart; yy <= thumbEnd; yy += 2) {
            drawIcon(root, target, 'px_2', sbX + 4, yy, thumbColor);
            drawIcon(root, target, 'px_2', sbX + 6, yy, thumbColor);
          }

          const segH = Math.max(8, Math.trunc(trackH / jumpSegments));
          for (let s = 0; s < jumpSegments; s++) {
            const sy = trackY + Math.trunc((s * trackH) / jumpSegments);
            const sh = s === jumpSegments - 1 ? Math.max(8, trackY + trackH - sy) : segH;
            const targetOff = maxOffset === 0 ? 0 : Math.round((maxOffset * s) / Math.max(1, jumpSegments - 1));
            const jumpAct = maxOffset === 0 ? 'noop' : `set_state:${key}=${targetOff}`;
            target.addCustomHitbox(sbX, sy, SL_SCROLLBAR_W, sh, jumpAct, null);
          }
        }
      }
    },
  };
}

// ---- Radial Ring Widget ----

export function parseRadialRingWidget(m: Record<string, unknown>): Widget {
  const x = wNum(m, 'x', 0);
  const y = wNum(m, 'y', 0);
  let size = wNum(m, 'size', 0);
  if (size <= 0) {
    const w = wNum(m, 'width', 48);
    const h = wNum(m, 'height', w);
    size = Math.min(w, h);
  }
  size = clamp(size, 24, 160);
  const value = Val.str(wStr(m, 'value', '0') ?? '0');
  const max = Val.str(wStr(m, 'max', wStr(m, 'total', '100')) ?? '100');
  const thickness = clamp(wNum(m, 'thickness', 4), 1, 6);
  const segments = clamp(wNum(m, 'segments', 36), 16, 72);
  const startAngleDeg = wDbl(m, 'start-angle', wDbl(m, 'start_angle', -90.0));
  const colorSpec = wColorSpec(m, 'color') ?? wColorSpec(m, 'fill');
  const trackSpec = wColorSpec(m, 'track-color') ?? wColorSpec(m, 'bg');
  const label = m.label == null ? null : Val.str(m.label);
  const sublabel = m.sublabel == null ? null : Val.str(m.sublabel);
  const showValue = wBool(m, 'show-value', true);
  const when = Condition.parse(wStr(m, 'when', null));

  return {
    when,
    renderBase(root, target, state, _tick, _host, papi, customThemes) {
      if (when && !when.test(state, papi)) return;
      const theme = themeFromState(state, customThemes);
      const shadow = themeTextShadow(theme);
      const fillCol = colorSpec ? resolveThemeColor(theme, colorSpec, theme.primary) : theme.primary;
      const trackCol = trackSpec ? resolveThemeColor(theme, trackSpec, theme.border) : theme.border;

      const curVal = parseFinite(resolveText(value, state, papi), 0);
      const maxVal = Math.max(1e-6, parseFinite(resolveText(max, state, papi), 100));
      const frac = clamp(curVal / maxVal, 0, 1);
      const filledSegs = Math.round(segments * frac);

      const dotSize = thickness <= 2 ? 2 : 4;
      const dotId = dotSize <= 2 ? 'px_2' : 'px_4';
      const cx = x + Math.trunc(size / 2);
      const cy = y + Math.trunc(size / 2);
      const radius = Math.max(6.0, (size - dotSize - 2) / 2.0);

      for (let i = 0; i < segments; i++) {
        const rad = ((startAngleDeg + (360.0 * i) / segments) * Math.PI) / 180.0;
        const px = cx + Math.round(Math.cos(rad) * radius) - Math.trunc(dotSize / 2);
        const py = snapEven(cy + Math.round(Math.sin(rad) * radius) - Math.trunc(dotSize / 2));
        drawIcon(root, target, dotId, px, py, i < filledSegs ? fillCol : trackCol);
      }

      const pct = Math.round(frac * 100.0);
      let centerText: string | null = null;
      if (label) centerText = resolveText(label, state, papi).replaceAll('{percent}', String(pct));
      else if (showValue) centerText = `${pct}%`;
      const subText = sublabel ? resolveText(sublabel, state, papi).trim() : '';
      const innerW = Math.max(8, size - dotSize * 2 - 6);

      if (centerText) {
        const ty = subText ? cy - 7 : cy - 4;
        if (target.yInBounds(ty)) {
          const fitted = truncate(centerText, innerW, true);
          if (fitted) target.drawText(fitted, cx, ty, theme.text, true, shadow, 'CENTER');
        }
      }
      if (subText) {
        const sy = cy + 3;
        if (target.yInBounds(sy)) {
          const fitted = truncateMicro(subText, innerW);
          if (fitted) target.drawMicro(fitted, cx, sy, theme.textMuted, shadow, 'CENTER');
        }
      }
    },
  };
}

// ---- Sparkline Widget ----

export function parseSparklineWidget(m: Record<string, unknown>): Widget {
  const x = wNum(m, 'x', 0);
  const y = wNum(m, 'y', 0);
  const width = clamp(wNum(m, 'width', 140), 32, 640);
  const height = clamp(wNum(m, 'height', 36), 16, 180);

  const rawVals = m.values !== undefined ? m.values : m.points;
  const valsStr = Array.isArray(rawVals)
    ? rawVals.filter((o) => o != null).join(',')
    : rawVals == null
      ? ''
      : String(rawVals);
  const values = Val.str(valsStr);

  const optNum = (v: unknown): number | null => {
    if (v == null) return null;
    const d = Number(String(v).trim());
    return Number.isFinite(d) ? d : null;
  };
  const minVal = optNum(m.min);
  const maxVal = optNum(m.max);
  const colorSpec = wColorSpec(m, 'color') ?? wColorSpec(m, 'line-color');
  const bgSpec = wColorSpec(m, 'bg');
  const borderSpec = wColorSpec(m, 'border');
  const fillArea = wBool(m, 'fill-area', true);
  const showDots = wBool(m, 'show-dots', true);
  const showFrame = wBool(m, 'show-frame', true);
  const showLatest = wBool(m, 'show-latest', true);
  const label = m.label == null ? null : Val.str(m.label);
  const when = Condition.parse(wStr(m, 'when', null));

  return {
    when,
    renderBase(root, target, state, _tick, _host, papi, customThemes) {
      if (when && !when.test(state, papi)) return;
      const theme = themeFromState(state, customThemes);
      const shadow = themeTextShadow(theme);
      const bg = bgSpec ? resolveThemeColor(theme, bgSpec, theme.recess) : theme.recess;
      const border = borderSpec ? resolveThemeColor(theme, borderSpec, theme.borderStrong) : theme.borderStrong;
      const lineColor = colorSpec ? resolveThemeColor(theme, colorSpec, theme.primary) : theme.primary;

      if (showFrame) {
        drawThemedBox(root, target, x, y, width, height, bg, border, theme.surface);
      }

      const raw = resolveText(values, state, papi);
      const pts: number[] = [];
      for (const p of raw.split(/[,\s]+/)) {
        if (!p.trim()) continue;
        const d = Number(p.trim());
        if (Number.isFinite(d)) pts.push(d);
      }

      const labelText = label ? resolveText(label, state, papi).trim() : '';
      const hasHeader = height >= 26 && (Boolean(labelText) || (showLatest && pts.length > 0));
      if (hasHeader) {
        const hy = y + 3;
        if (target.yInBounds(hy)) {
          let latestReserve = 0;
          if (showLatest && pts.length > 0) {
            const latest = formatNumber(pts[pts.length - 1], false);
            target.drawMicro(latest, x + width - 5, hy, lineColor, shadow, 'RIGHT');
            latestReserve = measureMicro(latest) + 6;
          }
          if (labelText) {
            const fitted = truncateMicro(labelText, Math.max(0, width - 10 - latestReserve));
            if (fitted) target.drawMicro(fitted, x + 5, hy, theme.textSecondary, shadow, 'LEFT');
          }
        }
      }

      const px0 = x + 4;
      const py0 = y + (hasHeader ? 12 : 4);
      const pw = Math.max(8, width - 8);
      const ph = Math.max(6, height - (hasHeader ? 16 : 8));
      const baseY = snapEven(py0 + ph - 2);

      if (pts.length === 0) {
        const cy = py0 + Math.max(0, Math.trunc((ph - 8) / 2));
        if (target.yInBounds(cy)) {
          target.drawMicro('NO DATA', px0 + Math.trunc(pw / 2), cy, theme.textDim, shadow, 'CENTER');
        }
        return;
      }

      let lo = minVal ?? Infinity;
      let hi = maxVal ?? -Infinity;
      if (minVal === null || maxVal === null) {
        for (const v of pts) {
          if (minVal === null && v < lo) lo = v;
          if (maxVal === null && v > hi) hi = v;
        }
      }
      if (hi - lo < 1e-6) {
        lo -= 0.5;
        hi += 0.5;
      }

      const sx: number[] = [];
      const sy: number[] = [];
      for (let i = 0; i < pts.length; i++) {
        const tx = pts.length === 1 ? 0.5 : i / (pts.length - 1);
        const ty = clamp((pts[i] - lo) / (hi - lo), 0, 1);
        sx.push(px0 + Math.round(tx * (pw - 2)));
        sy.push(clamp(snapEven(py0 + Math.round((1.0 - ty) * (ph - 2))), py0 & ~1, baseY));
      }

      const areaColor = blendRgb(bg, lineColor, 0.25);
      if (pts.length === 1) {
        drawIcon(root, target, 'px_2', sx[0], sy[0], lineColor);
        return;
      }

      for (let i = 0; i < pts.length - 1; i++) {
        const x0 = sx[i];
        const y0 = sy[i];
        const x1 = sx[i + 1];
        const y1 = sy[i + 1];
        const dist = Math.hypot(x1 - x0, y1 - y0);
        const steps = Math.max(1, Math.round(dist / 2.0));
        for (let s = 0; s <= steps; s++) {
          const t = s / steps;
          const px = Math.round(x0 + (x1 - x0) * t);
          const py = snapEven(Math.round(y0 + (y1 - y0) * t));
          if (fillArea && s % 2 === 0) {
            for (let fy = py + 2; fy <= baseY; fy += 2) {
              drawIcon(root, target, 'px_2', px, fy, areaColor);
            }
          }
          drawIcon(root, target, 'px_2', px, py, lineColor);
        }
      }

      if (showDots) {
        for (let i = 0; i < pts.length; i++) {
          drawIcon(root, target, 'px_2', sx[i], sy[i], i === pts.length - 1 ? theme.text : lineColor);
        }
      }
    },
  };
}

// ---- Radar Chart Widget ----

interface RadarAxisDef {
  label: Val;
  value: Val;
  max: number;
}

export function parseRadarChartWidget(m: Record<string, unknown>): Widget {
  const x = wNum(m, 'x', 0);
  const y = wNum(m, 'y', 0);
  let size = wNum(m, 'size', 0);
  if (size <= 0) {
    const w = wNum(m, 'width', 110);
    const h = wNum(m, 'height', w);
    size = Math.min(w, h);
  }
  size = clamp(size, 64, 220);

  if (!Array.isArray(m.axes) || m.axes.length < 3) {
    throw new Error("radar_chart widget requires at least 3 entries in 'axes'");
  }
  const axes: RadarAxisDef[] = [];
  for (let i = 0; i < m.axes.length && axes.length < 8; i++) {
    const entry = m.axes[i];
    if (!entry || typeof entry !== 'object' || Array.isArray(entry)) {
      throw new Error('radar_chart axes entries must be mappings');
    }
    const am = entry as Record<string, unknown>;
    axes.push({
      label: Val.str(wStr(am, 'label', `S${i + 1}`) ?? `S${i + 1}`),
      value: Val.str(wStr(am, 'value', '0') ?? '0'),
      max: Math.max(1e-6, wDbl(am, 'max', wDbl(am, 'total', 100.0))),
    });
  }

  const rings = clamp(wNum(m, 'rings', 3), 1, 5);
  const colorSpec = wColorSpec(m, 'color') ?? wColorSpec(m, 'fill');
  const gridSpec = wColorSpec(m, 'grid-color') ?? wColorSpec(m, 'grid_color');
  const bgSpec = wColorSpec(m, 'bg');
  const borderSpec = wColorSpec(m, 'border');
  const showLabels = wBool(m, 'show-labels', true);
  const showFrame = wBool(m, 'show-frame', false);
  const when = Condition.parse(wStr(m, 'when', null));

  return {
    when,
    renderBase(root, target, state, _tick, _host, papi, customThemes) {
      if (when && !when.test(state, papi)) return;
      const theme = themeFromState(state, customThemes);
      const shadow = themeTextShadow(theme);
      const bg = bgSpec ? resolveThemeColor(theme, bgSpec, theme.recess) : theme.recess;
      const border = borderSpec ? resolveThemeColor(theme, borderSpec, theme.borderStrong) : theme.borderStrong;
      const polyCol = colorSpec ? resolveThemeColor(theme, colorSpec, theme.primary) : theme.primary;
      const gridCol = gridSpec ? resolveThemeColor(theme, gridSpec, theme.borderStrong) : theme.borderStrong;
      const spokeCol = blendRgb(bg, gridCol, 0.55);
      const innerCol = blendRgb(bg, polyCol, 0.38);

      if (showFrame) {
        drawThemedBox(root, target, x, y, size, size, bg, border, theme.surface);
      }

      const drawLine = (x0: number, y0: number, x1: number, y1: number, dotId: string, step: number, rgb: number) => {
        const dist = Math.hypot(x1 - x0, y1 - y0);
        const segs = dist <= 0 ? 0 : Math.max(1, Math.round(dist / Math.max(1, step)));
        for (let i = 0; i <= segs; i++) {
          const t = segs === 0 ? 0 : i / segs;
          const px = Math.round(x0 + (x1 - x0) * t);
          const py = snapEven(Math.round(y0 + (y1 - y0) * t));
          drawIcon(root, target, dotId, px, py, rgb);
        }
      };

      const n = axes.length;
      const cx = x + Math.trunc(size / 2);
      const cy = y + Math.trunc(size / 2);
      const maxR = Math.max(12.0, size / 2.0 - (showLabels ? 14.0 : 6.0));

      const cos: number[] = [];
      const sin: number[] = [];
      for (let i = 0; i < n; i++) {
        const angle = -Math.PI / 2.0 + (2.0 * Math.PI * i) / n;
        cos.push(Math.cos(angle));
        sin.push(Math.sin(angle));
      }

      for (let i = 0; i < n; i++) {
        const ox = cx + Math.round(cos[i] * maxR);
        const oy = snapEven(cy + Math.round(sin[i] * maxR));
        drawLine(cx, snapEven(cy), ox, oy, 'px_1', 3, spokeCol);
      }

      for (let r = 1; r <= rings; r++) {
        const rr = maxR * (r / rings);
        for (let i = 0; i < n; i++) {
          const j = (i + 1) % n;
          const x0 = cx + Math.round(cos[i] * rr);
          const y0 = snapEven(cy + Math.round(sin[i] * rr));
          const x1 = cx + Math.round(cos[j] * rr);
          const y1 = snapEven(cy + Math.round(sin[j] * rr));
          drawLine(x0, y0, x1, y1, 'px_1', 3, gridCol);
        }
      }

      const vx: number[] = [];
      const vy: number[] = [];
      for (let i = 0; i < n; i++) {
        const ax = axes[i];
        const v = parseFinite(resolveText(ax.value, state, papi), 0);
        const frac = clamp(v / ax.max, 0, 1);
        vx.push(cx + Math.round(cos[i] * maxR * frac));
        vy.push(snapEven(cy + Math.round(sin[i] * maxR * frac)));
      }

      for (let i = 0; i < n; i++) {
        const j = (i + 1) % n;
        const mx0 = Math.trunc((cx + vx[i]) / 2);
        const my0 = snapEven(Math.trunc((cy + vy[i]) / 2));
        const mx1 = Math.trunc((cx + vx[j]) / 2);
        const my1 = snapEven(Math.trunc((cy + vy[j]) / 2));
        drawLine(mx0, my0, mx1, my1, 'px_2', 3, innerCol);
      }

      for (let i = 0; i < n; i++) {
        const j = (i + 1) % n;
        drawLine(vx[i], vy[i], vx[j], vy[j], 'px_2', 2, polyCol);
      }

      for (let i = 0; i < n; i++) {
        drawIcon(root, target, 'px_2', vx[i], vy[i], theme.text);
      }

      if (showLabels) {
        const labelR = maxR + 8.0;
        for (let i = 0; i < n; i++) {
          const lbl = resolveText(axes[i].label, state, papi).trim();
          if (!lbl) continue;
          const lx = cx + Math.round(cos[i] * labelR);
          const ly = cy + Math.round(sin[i] * labelR) - 3;
          const align: Align = cos[i] > 0.25 ? 'LEFT' : cos[i] < -0.25 ? 'RIGHT' : 'CENTER';
          if (target.yInBounds(ly)) {
            const fitted = truncateMicro(lbl, 36);
            if (fitted) target.drawMicro(fitted, lx, ly, theme.textSecondary, shadow, align);
          }
        }
      }
    },
  };
}
