import type { ViewportId } from './types';
import { wrap, wrapLarge, wrapMicro } from './fonts';
import type { RawElementMap } from './partials';

export interface CompiledLayout {
  elements: RawElementMap[];
  contentBottomY: number;
}

interface Pad {
  top: number;
  right: number;
  bottom: number;
  left: number;
}

function innerWidthOf(pad: Pad, width: number): number {
  return Math.max(0, width - pad.left - pad.right);
}

function lowerTrim(raw: string): string {
  return raw ? raw.trim().toLowerCase() : '';
}

function str(el: RawElementMap | null | undefined, key: string, def: string): string {
  if (!el) return def;
  const v = el[key];
  return v == null ? def : String(v);
}

function intOrNull(value: unknown): number | null {
  if (typeof value === 'number' && Number.isFinite(value)) return Math.trunc(value);
  if (value == null) return null;
  const s = String(value).trim();
  if (!s) return null;
  const n = Number(s);
  return Number.isFinite(n) ? Math.trunc(n) : null;
}

function doubleOrNull(value: unknown): number | null {
  if (typeof value === 'number' && Number.isFinite(value)) return value;
  if (value == null) return null;
  const s = String(value).trim();
  if (!s) return null;
  const n = Number(s);
  return Number.isFinite(n) ? n : null;
}

function num(el: RawElementMap | null | undefined, key: string, def: number): number {
  const v = intOrNull(el ? el[key] : null);
  return v !== null ? v : def;
}

function bool(el: RawElementMap | null | undefined, key: string, def: boolean): boolean {
  if (!el) return def;
  const v = el[key];
  if (typeof v === 'boolean') return v;
  if (v == null) return def;
  const s = String(v).trim().toLowerCase();
  if (s === 'true') return true;
  if (s === 'false') return false;
  return def;
}

function typeOf(el: RawElementMap): string {
  const t = lowerTrim(str(el, 'type', 'sprite'));
  return t || 'sprite';
}

function isLayoutContainer(type: string): boolean {
  return (
    type === 'column' ||
    type === 'vstack' ||
    type === 'stack' ||
    type === 'row' ||
    type === 'hstack' ||
    type === 'grid' ||
    type === 'card'
  );
}

function nonBlankTrimmed(v: unknown): string | null {
  if (v == null) return null;
  const s = String(v).trim();
  return s ? s : null;
}

function nonBlankText(v: unknown): string | null {
  if (v == null) return null;
  const s = String(v);
  return s.trim() ? s : null;
}

function readPadding(el: RawElementMap, def: number): Pad {
  const raw = el.padding;
  if (raw == null) return { top: def, right: def, bottom: def, left: def };
  if (Array.isArray(raw)) {
    if (raw.length === 0) return { top: def, right: def, bottom: def, left: def };
    const vals = raw.map((x) => intOrNull(x) ?? def);
    if (vals.length === 1) return { top: vals[0], right: vals[0], bottom: vals[0], left: vals[0] };
    if (vals.length === 2) return { top: vals[0], right: vals[1], bottom: vals[0], left: vals[1] };
    if (vals.length === 3) return { top: vals[0], right: vals[1], bottom: vals[2], left: vals[1] };
    return { top: vals[0], right: vals[1], bottom: vals[2], left: vals[3] };
  }
  const p = intOrNull(raw) ?? def;
  return { top: p, right: p, bottom: p, left: p };
}

function childrenOf(el: RawElementMap): RawElementMap[] {
  const raw = el.children !== undefined ? el.children : el.elements;
  if (raw == null) return [];
  if (!Array.isArray(raw)) {
    throw new Error(`Layout '${typeOf(el)}' children must be a list`);
  }
  const out: RawElementMap[] = [];
  for (const entry of raw) {
    if (entry == null) continue;
    if (typeof entry !== 'object' || Array.isArray(entry)) {
      throw new Error(`Layout '${typeOf(el)}' child elements must be mappings`);
    }
    out.push(entry as RawElementMap);
  }
  return out;
}

function ownWhen(el: RawElementMap): string | null {
  return nonBlankTrimmed(el.when);
}

function mergeWhen(outer: string | null, inner: string | null): string | null {
  if (!outer || !outer.trim()) return inner;
  if (!inner || !inner.trim()) return outer;
  return `(${outer.trim()}) && (${inner.trim()})`;
}

function applyOuterWhen(child: RawElementMap, outerWhen: string | null): RawElementMap {
  if (!outerWhen) return child;
  return { ...child, when: mergeWhen(outerWhen, ownWhen(child)) };
}

function effectiveChildren(el: RawElementMap, outerWhen: string | null): RawElementMap[] {
  const raw = childrenOf(el);
  if (!raw.length || !outerWhen) return raw;
  return raw.map((c) => applyOuterWhen(c, outerWhen));
}

function spacerHeight(child: RawElementMap): number {
  const explicit = intOrNull(child.height);
  return explicit !== null ? Math.max(0, explicit) : 6;
}

function childWidth(child: RawElementMap, availWidth: number): number {
  const explicit = intOrNull(child.width);
  return explicit !== null ? Math.max(0, explicit) : Math.max(0, availWidth);
}

function resolveOwnWidth(el: RawElementMap, availWidth: number): number {
  const explicit = intOrNull(el.width);
  return explicit !== null ? Math.max(0, explicit) : Math.max(0, availWidth);
}

function resolveColumns(el: RawElementMap, vp: ViewportId): number {
  let cols: number | null;
  if (vp === 'compact') {
    cols = intOrNull(el['columns-compact']) ?? intOrNull(el.columns) ?? 1;
  } else {
    cols = intOrNull(el['columns-wide']) ?? intOrNull(el.columns) ?? 2;
  }
  return Math.max(1, cols);
}

function cardColorRaw(el: RawElementMap, primary: string, fallback: string | null): string | null {
  const raw = el[primary] ?? (fallback ? el[fallback] : undefined);
  if (raw == null) return null;
  const s = String(raw).trim();
  return s || null;
}

function normalizeColorSpec(raw: string | null, def: string): string {
  if (!raw || !raw.trim()) return def;
  const s = raw.trim();
  if (s.startsWith('$') || s.startsWith('#') || s.startsWith('0x') || s.startsWith('0X')) return s;
  return '$' + s.toLowerCase();
}

function cardHeaderHeight(el: RawElementMap): number {
  const hasTitle = nonBlankText(el.title) !== null;
  const hasSubtitle = nonBlankText(el.subtitle) !== null;
  const hasBadge = nonBlankText(el.badge) !== null;
  let h = (hasTitle ? 10 : 0) + (hasSubtitle ? 8 : 0);
  if (hasBadge && h < 8) h = 8;
  return h;
}

function buildCardHeader(
  el: RawElementMap,
  x: number,
  topY: number,
  width: number,
  pad: Pad,
  when: string | null
): { elements: RawElementMap[]; height: number } {
  const titleText = nonBlankText(el.title);
  const subtitleText = nonBlankText(el.subtitle);
  const badgeText = nonBlankText(el.badge);
  const elements: RawElementMap[] = [];
  const innerX = x + pad.left;
  const innerWidth = innerWidthOf(pad, width);

  if (titleText !== null) {
    const title: RawElementMap = {
      type: 'text',
      text: titleText,
      x: innerX,
      y: topY,
      width: innerWidth,
      height: 10,
      color: '$text',
      bold: true,
      align: 'left',
    };
    if (when) title.when = when;
    elements.push(title);
  }
  if (subtitleText !== null) {
    const subtitle: RawElementMap = {
      type: 'text',
      text: subtitleText,
      x: innerX,
      y: topY + (titleText !== null ? 10 : 0),
      width: innerWidth,
      height: 8,
      color: '$text_muted',
      micro: true,
      align: 'left',
    };
    if (when) subtitle.when = when;
    elements.push(subtitle);
  }
  if (badgeText !== null) {
    const badge: RawElementMap = {
      type: 'text',
      text: badgeText,
      x: x + width - pad.right,
      y: topY,
      width: innerWidth,
      height: 8,
      color: '$gold',
      micro: true,
      align: 'right',
    };
    if (when) badge.when = when;
    elements.push(badge);
  }
  return { elements, height: cardHeaderHeight(el) };
}

function estimateTextHeight(el: RawElementMap, availWidth: number): number {
  const micro = bool(el, 'micro', false);
  const large =
    !micro &&
    (bool(el, 'large', false) ||
      str(el, 'size', '').toLowerCase() === 'large' ||
      num(el, 'scale', 1) >= 2);
  const wrapFlag = bool(el, 'wrap', false);
  if (!wrapFlag) return micro ? 8 : large ? 18 : 10;

  let lineHeight = num(el, 'line-height', micro ? 7 : large ? 18 : 10);
  if (lineHeight < 1) lineHeight = 1;
  const maxLines = num(el, 'max-lines', 0);
  let maxWidth = num(el, 'max-width', 0);
  if (maxWidth <= 0) maxWidth = Math.max(0, availWidth);
  if (maxWidth <= 0) return micro ? 8 : large ? 18 : 10;

  const text = str(el, 'text', '');
  const lines = micro
    ? wrapMicro(text, maxWidth)
    : large
      ? wrapLarge(text, maxWidth, bool(el, 'bold', false))
      : wrap(text, maxWidth, bool(el, 'bold', false));
  let count = Math.max(1, lines.length);
  if (maxLines > 0) count = Math.min(count, maxLines);
  return Math.max(1, count * lineHeight);
}

function estimateRadioHeight(el: RawElementMap): number {
  const raw = el.options;
  if (Array.isArray(raw)) return raw.length * 16;
  return 16;
}

function estimateItemGridHeight(el: RawElementMap): number {
  const cols = Math.max(1, num(el, 'columns', 4));
  const count = Array.isArray(el.slots) ? el.slots.length : 0;
  if (count <= 0) return 0;
  const rows = Math.floor((count + cols - 1) / cols);
  const slotHeight = Math.max(0, num(el, 'slot-height', 36));
  const gapY = Math.max(0, num(el, 'gap-y', 6));
  return rows * slotHeight + Math.max(0, rows - 1) * gapY;
}

function computeRowWidths(children: RawElementMap[], innerWidth: number, gap: number): number[] {
  const n = children.length;
  const widths = new Array<number>(n).fill(0);
  if (n === 0) return widths;

  const available = Math.max(0, innerWidth - gap * Math.max(0, n - 1));
  const flex = new Array<boolean>(n).fill(false);
  const weights = new Array<number>(n).fill(0);
  let sumFixed = 0;
  let totalWeight = 0;
  let flexCount = 0;
  let lastFlex = -1;

  for (let i = 0; i < n; i++) {
    const child = children[i];
    if (typeOf(child) === 'spacer') {
      const explicit = intOrNull(child.width);
      const w = explicit !== null ? Math.max(0, explicit) : 6;
      widths[i] = w;
      sumFixed += w;
      continue;
    }
    const fixedWidth = intOrNull(child.width);
    if (fixedWidth !== null) {
      const w = Math.max(0, fixedWidth);
      widths[i] = w;
      sumFixed += w;
      continue;
    }
    flex[i] = true;
    flexCount++;
    lastFlex = i;
    let weight = 1;
    if (child.flex != null) {
      const parsed = doubleOrNull(child.flex);
      weight = parsed !== null && parsed > 0 ? parsed : 0;
    }
    weights[i] = weight;
    totalWeight += weight;
  }

  if (flexCount === 0) return widths;
  if (totalWeight <= 0) {
    for (let i = 0; i < n; i++) if (flex[i]) weights[i] = 1;
    totalWeight = flexCount;
  }

  const remaining = Math.max(0, available - sumFixed);
  let cumulativeWeight = 0;
  let previousCumulative = 0;
  for (let i = 0; i < n; i++) {
    if (!flex[i]) continue;
    if (i === lastFlex) {
      widths[i] = Math.max(0, remaining - previousCumulative);
    } else {
      cumulativeWeight += weights[i];
      const cumulative = Math.round(remaining * (cumulativeWeight / totalWeight));
      widths[i] = Math.max(0, cumulative - previousCumulative);
      previousCumulative = cumulative;
    }
  }
  return widths;
}

export function estimateHeight(child: RawElementMap | null | undefined, availWidth: number, vp: ViewportId): number {
  if (!child) return 0;
  const explicitHeight = intOrNull(child.height);
  if (explicitHeight !== null) return Math.max(0, explicitHeight);

  const safeWidth = Math.max(0, availWidth);
  const type = typeOf(child);
  switch (type) {
    case 'spacer':
      return 6;
    case 'column':
    case 'vstack':
    case 'stack':
      return estimateColumnHeight(child, safeWidth, vp);
    case 'row':
    case 'hstack':
      return estimateRowHeight(child, safeWidth, vp);
    case 'grid':
      return estimateGridHeight(child, safeWidth, vp);
    case 'card':
      return estimateCardHeight(child, safeWidth, vp);
    case 'divider':
      return 1;
    case 'text':
      return estimateTextHeight(child, safeWidth);
    case 'button':
      return 20;
    case 'toggle':
    case 'stepper':
    case 'slider':
    case 'segmented':
    case 'tabs':
    case 'pager':
    case 'dropdown':
      return 18;
    case 'graph':
    case 'skill_tree':
      return 140;
    case 'scroll_list':
      return 104;
    case 'radial_ring':
      return Math.max(24, num(child, 'size', 48));
    case 'sparkline':
      return 36;
    case 'radar_chart':
      return Math.max(64, num(child, 'size', 110));
    case 'map_view':
      return Math.max(32, num(child, 'height', 100));
    case 'checkbox':
      return 16;
    case 'radio':
      return estimateRadioHeight(child);
    case 'toast':
      return 20;
    case 'bar':
    case 'smooth_bar':
      return 8;
    case 'item_slot':
      return 36;
    case 'item_grid':
      return estimateItemGridHeight(child);
    case 'nine_slice':
      return 16;
    default:
      return 16;
  }
}

function estimateColumnHeight(el: RawElementMap, availWidth: number, vp: ViewportId): number {
  const pad = readPadding(el, 0);
  const ownWidth = resolveOwnWidth(el, availWidth);
  const innerWidth = innerWidthOf(pad, ownWidth);
  const gap = Math.max(0, num(el, 'gap', 6));
  let cursor = pad.top;
  let first = true;
  for (const child of childrenOf(el)) {
    if (!first) cursor += gap;
    first = false;
    if (typeOf(child) === 'spacer') cursor += spacerHeight(child);
    else cursor += estimateHeight(child, childWidth(child, innerWidth), vp);
  }
  return cursor + pad.bottom;
}

function estimateRowHeight(el: RawElementMap, availWidth: number, vp: ViewportId): number {
  const pad = readPadding(el, 0);
  const ownWidth = resolveOwnWidth(el, availWidth);
  const innerWidth = innerWidthOf(pad, ownWidth);
  const gap = Math.max(0, num(el, 'gap', 6));
  const children = childrenOf(el);
  if (children.length === 0) return pad.top + pad.bottom;
  const widths = computeRowWidths(children, innerWidth, gap);
  let maxHeight = 0;
  for (let i = 0; i < children.length; i++) {
    if (typeOf(children[i]) === 'spacer') continue;
    maxHeight = Math.max(maxHeight, estimateHeight(children[i], widths[i], vp));
  }
  return pad.top + maxHeight + pad.bottom;
}

function estimateGridHeight(el: RawElementMap, availWidth: number, vp: ViewportId): number {
  const pad = readPadding(el, 0);
  const ownWidth = resolveOwnWidth(el, availWidth);
  const innerWidth = innerWidthOf(pad, ownWidth);
  const gap = Math.max(0, num(el, 'gap', 6));
  const gapX = Math.max(0, num(el, 'gap-x', gap));
  const gapY = Math.max(0, num(el, 'gap-y', gap));
  const cols = resolveColumns(el, vp);
  const available = Math.max(0, innerWidth - gapX * (cols - 1));
  const baseWidth = Math.floor(available / cols);
  const remainder = available % cols;
  const colWidths = Array.from({ length: cols }, (_, c) => baseWidth + (c < remainder ? 1 : 0));

  const children = childrenOf(el);
  if (children.length === 0) return pad.top + pad.bottom;
  const fixedRowHeight = intOrNull(el['row-height']);
  const rows = Math.floor((children.length + cols - 1) / cols);
  let height = pad.top;
  for (let r = 0; r < rows; r++) {
    const start = r * cols;
    const end = Math.min(children.length, start + cols);
    let rowHeight: number;
    if (fixedRowHeight !== null) {
      rowHeight = Math.max(0, fixedRowHeight);
    } else {
      let maxH = 0;
      for (let idx = start; idx < end; idx++) {
        if (typeOf(children[idx]) === 'spacer') continue;
        maxH = Math.max(maxH, estimateHeight(children[idx], colWidths[idx - start], vp));
      }
      rowHeight = maxH;
    }
    height += rowHeight;
    if (r < rows - 1) height += gapY;
  }
  return height + pad.bottom;
}

function estimateCardHeight(el: RawElementMap, availWidth: number, vp: ViewportId): number {
  const pad = readPadding(el, 8);
  const ownWidth = resolveOwnWidth(el, availWidth);
  const innerWidth = innerWidthOf(pad, ownWidth);
  const gap = Math.max(0, num(el, 'gap', 6));
  const headerHeight = cardHeaderHeight(el);
  const children = childrenOf(el);
  if (children.length === 0) return pad.top + headerHeight + pad.bottom;
  let cursor = pad.top + headerHeight;
  if (headerHeight > 0) cursor += gap;
  let first = true;
  for (const child of children) {
    if (!first) cursor += gap;
    first = false;
    if (typeOf(child) === 'spacer') cursor += spacerHeight(child);
    else cursor += estimateHeight(child, childWidth(child, innerWidth), vp);
  }
  return cursor + pad.bottom;
}

function layoutStandard(child: RawElementMap, x: number, y: number, width: number, vp: ViewportId): RawElementMap {
  const copy: RawElementMap = { ...child };
  const height = estimateHeight(child, width, vp);
  copy.x = x;
  copy.y = y;
  copy.width = width;
  copy.height = height;
  if (typeOf(child) === 'repeat') {
    copy['offset-x'] = x;
    copy['offset-y'] = y;
  }
  return copy;
}

function layoutChild(child: RawElementMap, x: number, y: number, width: number, vp: ViewportId): RawElementMap[] {
  const type = typeOf(child);
  switch (type) {
    case 'spacer':
      return [];
    case 'column':
    case 'vstack':
    case 'stack':
      return layoutColumn(child, x, y, width, vp);
    case 'row':
    case 'hstack':
      return layoutRow(child, x, y, width, vp);
    case 'grid':
      return layoutGrid(child, x, y, width, vp);
    case 'card':
      return layoutCard(child, x, y, width, vp);
    default:
      return [layoutStandard(child, x, y, width, vp)];
  }
}

function layoutColumn(el: RawElementMap, x: number, y: number, width: number, vp: ViewportId): RawElementMap[] {
  const pad = readPadding(el, 0);
  const gap = Math.max(0, num(el, 'gap', 6));
  const innerX = x + pad.left;
  const innerWidth = innerWidthOf(pad, width);
  let cursor = y + pad.top;
  const outerWhen = ownWhen(el);
  const out: RawElementMap[] = [];
  let first = true;

  for (const rawChild of childrenOf(el)) {
    const child = applyOuterWhen(rawChild, outerWhen);
    const childType = typeOf(child);
    const cw = childType === 'spacer' ? 0 : childWidth(child, innerWidth);
    const ch = childType === 'spacer' ? spacerHeight(child) : estimateHeight(child, cw, vp);

    if (!first) cursor += gap;
    first = false;

    if (childType !== 'spacer') {
      let childX = innerX;
      if (childType === 'text') {
        const align = lowerTrim(str(child, 'align', 'left'));
        if (align === 'center') childX = innerX + Math.trunc(innerWidth / 2);
        else if (align === 'right') childX = innerX + innerWidth;
      }
      out.push(...layoutChild(child, childX, cursor, cw, vp));
    }
    cursor += ch;
  }
  return out;
}

function layoutRow(el: RawElementMap, x: number, y: number, width: number, vp: ViewportId): RawElementMap[] {
  const pad = readPadding(el, 0);
  const gap = Math.max(0, num(el, 'gap', 6));
  const innerX = x + pad.left;
  const innerWidth = innerWidthOf(pad, width);
  const innerTop = y + pad.top;
  const outerWhen = ownWhen(el);

  const children = effectiveChildren(el, outerWhen);
  if (children.length === 0) return [];

  const widths = computeRowWidths(children, innerWidth, gap);
  const explicitHeight = intOrNull(el.height);
  let maxChildHeight = 0;
  for (let i = 0; i < children.length; i++) {
    if (typeOf(children[i]) === 'spacer') continue;
    maxChildHeight = Math.max(maxChildHeight, estimateHeight(children[i], widths[i], vp));
  }
  const innerHeight =
    explicitHeight !== null ? Math.max(0, explicitHeight - pad.top - pad.bottom) : maxChildHeight;
  const center = lowerTrim(str(el, 'align', 'top')) === 'center';

  const out: RawElementMap[] = [];
  let cursorX = innerX;
  for (let i = 0; i < children.length; i++) {
    const child = children[i];
    const cw = widths[i];
    if (typeOf(child) !== 'spacer') {
      const ch = estimateHeight(child, cw, vp);
      const childY = center ? innerTop + Math.trunc((innerHeight - ch) / 2) : innerTop;
      out.push(...layoutChild(child, cursorX, childY, cw, vp));
    }
    cursorX += cw;
    if (i < children.length - 1) cursorX += gap;
  }
  return out;
}

function layoutGrid(el: RawElementMap, x: number, y: number, width: number, vp: ViewportId): RawElementMap[] {
  const pad = readPadding(el, 0);
  const gap = Math.max(0, num(el, 'gap', 6));
  const gapX = Math.max(0, num(el, 'gap-x', gap));
  const gapY = Math.max(0, num(el, 'gap-y', gap));
  const cols = resolveColumns(el, vp);
  const innerX = x + pad.left;
  const innerWidth = innerWidthOf(pad, width);
  const available = Math.max(0, innerWidth - gapX * (cols - 1));
  const baseWidth = Math.floor(available / cols);
  const remainder = available % cols;
  const colWidths: number[] = [];
  const colOffsets: number[] = [];
  let colCursor = 0;
  for (let c = 0; c < cols; c++) {
    const cw = baseWidth + (c < remainder ? 1 : 0);
    colWidths.push(cw);
    colOffsets.push(colCursor);
    colCursor += cw + gapX;
  }

  const children = effectiveChildren(el, ownWhen(el));
  if (children.length === 0) return [];
  const fixedRowHeight = intOrNull(el['row-height']);
  const rows = Math.floor((children.length + cols - 1) / cols);
  let cursorY = y + pad.top;
  const out: RawElementMap[] = [];

  for (let r = 0; r < rows; r++) {
    const start = r * cols;
    const end = Math.min(children.length, start + cols);
    let rowHeight: number;
    if (fixedRowHeight !== null) {
      rowHeight = Math.max(0, fixedRowHeight);
    } else {
      let maxH = 0;
      for (let idx = start; idx < end; idx++) {
        if (typeOf(children[idx]) === 'spacer') continue;
        maxH = Math.max(maxH, estimateHeight(children[idx], colWidths[idx - start], vp));
      }
      rowHeight = maxH;
    }
    for (let idx = start; idx < end; idx++) {
      const child = children[idx];
      if (typeOf(child) === 'spacer') continue;
      const col = idx - start;
      out.push(...layoutChild(child, innerX + colOffsets[col], cursorY, colWidths[col], vp));
    }
    cursorY += rowHeight;
    if (r < rows - 1) cursorY += gapY;
  }
  return out;
}

function layoutCard(el: RawElementMap, x: number, y: number, width: number, vp: ViewportId): RawElementMap[] {
  const pad = readPadding(el, 8);
  const gap = Math.max(0, num(el, 'gap', 6));
  const outerWhen = ownWhen(el);
  const surface = normalizeColorSpec(cardColorRaw(el, 'surface', 'fill'), '$surface');
  const border = normalizeColorSpec(cardColorRaw(el, 'border', null), '$border');
  const sheen = normalizeColorSpec(cardColorRaw(el, 'sheen', null), '$sheen');
  const action = nonBlankTrimmed(el.action);
  const tooltip = nonBlankText(el.tooltip);

  const innerX = x + pad.left;
  const innerWidth = innerWidthOf(pad, width);
  const topY = y + pad.top;
  const header = buildCardHeader(el, x, topY, width, pad, outerWhen);
  const headerHeight = header.height;
  let cursor = topY + headerHeight;
  const rawChildren = childrenOf(el);
  if (rawChildren.length > 0 && headerHeight > 0) cursor += gap;
  const children = effectiveChildren(el, outerWhen);
  const childMaps: RawElementMap[] = [];
  let first = true;
  for (const child of children) {
    if (!first) cursor += gap;
    first = false;
    const childType = typeOf(child);
    if (childType === 'spacer') {
      cursor += spacerHeight(child);
      continue;
    }
    const cw = childWidth(child, innerWidth);
    const ch = estimateHeight(child, cw, vp);
    let childX = innerX;
    if (childType === 'text') {
      const align = lowerTrim(str(child, 'align', 'left'));
      if (align === 'center') childX = innerX + Math.trunc(innerWidth / 2);
      else if (align === 'right') childX = innerX + innerWidth;
    }
    childMaps.push(...layoutChild(child, childX, cursor, cw, vp));
    cursor += ch;
  }

  const explicitHeight = intOrNull(el.height);
  let cardHeight: number;
  if (explicitHeight !== null) cardHeight = Math.max(0, explicitHeight);
  else if (children.length > 0) cardHeight = cursor - y + pad.bottom;
  else cardHeight = pad.top + headerHeight + pad.bottom;

  const box: RawElementMap = {
    type: 'box',
    x,
    y,
    width,
    height: cardHeight,
    fill: surface,
    border,
    sheen,
  };
  if (action) box.action = action;
  if (tooltip) box.tooltip = tooltip;
  if (outerWhen) box.when = outerWhen;
  const eff = nonBlankTrimmed(el.effect);
  if (eff) box.effect = eff;

  return [box, ...header.elements, ...childMaps];
}

export function compileLayout(
  rawElements: RawElementMap[],
  canvasWidth: number,
  _canvasHeight: number,
  viewport: ViewportId
): CompiledLayout {
  const cw = Math.max(0, canvasWidth);
  const flat: RawElementMap[] = [];

  for (const raw of rawElements) {
    if (!raw) continue;
    const type = typeOf(raw);
    if (type === 'spacer') continue;
    if (isLayoutContainer(type)) {
      const x = num(raw, 'x', 0);
      const y = num(raw, 'y', 0);
      const explicitWidth = intOrNull(raw.width);
      const width = explicitWidth !== null ? Math.max(0, explicitWidth) : Math.max(0, cw - x);
      flat.push(...layoutChild(raw, x, y, width, viewport));
    } else {
      flat.push(raw);
    }
  }

  let contentBottom = 0;
  for (const el of flat) {
    const ey = num(el, 'y', 0);
    const ew = intOrNull(el.width);
    const avail = ew !== null ? Math.max(0, ew) : Math.max(0, cw - Math.max(0, ey));
    const eh = estimateHeight(el, avail, viewport);
    const bottom = ey + eh;
    if (bottom > contentBottom) contentBottom = bottom;
  }
  return { elements: flat, contentBottomY: contentBottom };
}
