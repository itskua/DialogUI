import type {
  Align,
  CompiledFrame,
  DialogAfterAction,
  DialogButtonSpec,
  DialogInputSpec,
  DialogTypeSpec,
  HitClick,
  HitRegion,
  ItemBodySpec,
  ItemHoverInfo,
  ObjectDraw,
  SpriteDef,
  SpriteDraw,
  TextDraw,
  ThemePalette,
} from './types';
import {
  LARGE_HEIGHT,
  measure,
  measureLarge,
  measureMicro,
  normalizeMicroText,
  normalizeText,
  wrap,
  wrapLarge,
  wrapMicro,
} from './fonts';
import { SpriteAtlas } from './sprites';
import { OBSIDIAN_CYAN } from './themes';
import {
  measureRichSpans,
  normalizeRichSpans,
  parseRichSpans,
  wrapRichSpans,
  type RichSpan,
} from './richText';

export const OBJECT_ADVANCE = 8;
export const MAX_CANVAS_WIDTH = 992;
export const MAX_CANVAS_HEIGHT = 360;

const SMOOTH_STRIP_HEIGHTS = [8, 6, 4, 2, 1];
const SMOOTH_STRIP_WIDTHS = [16, 8, 4, 2, 1];

function pickGreedy(val: number, sizes: number[]): number {
  for (const s of sizes) if (s <= val) return s;
  return 1;
}

function alignX(x: number, w: number, align: Align): number {
  if (align === 'LEFT') return x;
  if (align === 'CENTER') return x - Math.trunc(w / 2);
  return x - w;
}

function rectsIntersect(
  ax: number,
  ay: number,
  aw: number,
  ah: number,
  bx: number,
  by: number,
  bw: number,
  bh: number
): boolean {
  return ax < bx + bw && ax + aw > bx && ay < by + bh && ay + ah > by;
}

export function validateHttpUrl(url: string): string {
  const trimmed = (url ?? '').trim();
  if (!trimmed || /\s/.test(trimmed)) {
    throw new Error(`Invalid URL: ${url}`);
  }
  let parsed: URL;
  try {
    parsed = new URL(trimmed);
  } catch {
    throw new Error(`Invalid URL: ${url}`);
  }
  if ((parsed.protocol !== 'http:' && parsed.protocol !== 'https:') || !parsed.hostname) {
    throw new Error(`URL must use http:// or https:// with a valid host: ${url}`);
  }
  return trimmed;
}

export class PixelCanvas {
  readonly atlas: SpriteAtlas;
  readonly width: number;
  readonly height: number;
  readonly spriteDraws: SpriteDraw[] = [];
  readonly textDraws: TextDraw[] = [];
  readonly objectDraws: ObjectDraw[] = [];
  readonly hitRegions: HitRegion[] = [];
  readonly inputs: DialogInputSpec[] = [];
  readonly itemBodies: ItemBodySpec[] = [];
  readonly submitButtons: DialogButtonSpec[] = [];
  dialogType: DialogTypeSpec = { kind: 'notice' };
  title = '';
  externalTitle: string | null = null;
  submitColumns = 0;
  canCloseWithEscape = true;
  pause = false;
  afterAction: DialogAfterAction = 'none';
  debugWireframe = false;

  constructor(atlas: SpriteAtlas, width: number, height: number) {
    if (width < 1 || width > MAX_CANVAS_WIDTH || height < 1 || height > MAX_CANVAS_HEIGHT) {
      throw new Error(`Invalid canvas size: ${width}x${height}`);
    }
    this.atlas = atlas;
    this.width = width;
    this.height = height;
  }

  private inY(y: number): boolean {
    return y >= 0 && y < this.height;
  }

  drawSprite(spriteOrId: SpriteDef | string | null, x: number, y: number, tintRgb = 0xffffff): void {
    if (!this.inY(y) || spriteOrId == null) return;
    const sp = typeof spriteOrId === 'string' ? this.atlas.get(spriteOrId) : spriteOrId;
    if (!sp) return;
    this.spriteDraws.push({
      spriteId: sp.id,
      sprite: sp,
      x: Math.trunc(x),
      y: Math.trunc(y),
      tintRgb: tintRgb & 0xffffff,
    });
  }

  drawBar(x: number, y: number, filled: number, total: number, tintRgb: number): void {
    if (!this.inY(y)) return;
    const safeTotal = Math.max(1, total);
    const clampedFilled = Math.max(0, Math.min(safeTotal, filled));
    const c = Math.max(0, Math.min(10, Math.round((clampedFilled * 10) / safeTotal)));
    if (c > 0) this.drawSprite(`bar_${c}`, x, y, tintRgb);
  }

  private drawSolidStripRect(rx: number, ry: number, rw: number, rh: number, rgb: number): void {
    if (rw <= 0 || rh <= 0) return;
    const color = rgb & 0xffffff;
    let curY = ry;
    let remH = rh;
    while (remH > 0) {
      if (curY >= this.height) break;
      const sh = pickGreedy(remH, SMOOTH_STRIP_HEIGHTS);
      let curX = rx;
      let remW = rw;
      while (remW > 0) {
        const sw = pickGreedy(remW, SMOOTH_STRIP_WIDTHS);
        const id = sw === sh ? `px_${sw}` : `px_${sw}x${sh}`;
        this.drawSprite(id, curX, curY, color);
        curX += sw;
        remW -= sw;
      }
      curY += sh;
      remH -= sh;
    }
  }

  drawSmoothBar(
    x: number,
    y: number,
    width: number,
    height: number,
    progress: number,
    fillRgb: number,
    bgRgb: number
  ): void {
    if (!this.inY(y) || width < 1 || height < 1) return;
    const p = Number.isNaN(progress) ? 0 : Math.max(0, Math.min(1, progress));
    const fillW = Math.max(0, Math.min(width, Math.round(width * p)));
    if (fillW > 0) this.drawSolidStripRect(x, y, fillW, height, fillRgb);
    if (bgRgb >= 0 && fillW < width) this.drawSolidStripRect(x + fillW, y, width - fillW, height, bgRgb);
  }

  private drawNineSliceTiled(
    s: SpriteDef | null,
    startX: number,
    startY: number,
    span: number,
    horizontal: boolean,
    tintRgb: number
  ): void {
    if (!s || span <= 0) return;
    const step = Math.max(1, horizontal ? s.width : s.height);
    const maxDelta = Math.max(0, span - step);
    for (let off = 0; off < span; off += step) {
      const pos = Math.min(off, maxDelta);
      const px = horizontal ? startX + pos : startX;
      const py = horizontal ? startY : startY + pos;
      if (py < 0 || py >= this.height) continue;
      this.drawSprite(s, px, py, tintRgb);
    }
  }

  drawNineSlice(
    nineSliceId: string,
    x: number,
    y: number,
    width: number,
    height: number,
    tintRgb: number
  ): void {
    if (!this.inY(y) || width < 1 || height < 1) return;
    const ns = this.atlas.getNineSlice(nineSliceId);
    if (!ns) return;
    const { borderL: bl, borderR: br, borderT: bt, borderB: bb } = ns;
    const innerX = x + bl;
    const innerY = y + bt;
    const innerW = width - bl - br;
    const innerH = height - bt - bb;

    if (innerW > 0 && innerH > 0 && ns.c) {
      const cw = Math.max(1, ns.c.width);
      const ch = Math.max(1, ns.c.height);
      const maxOffX = Math.max(0, innerW - cw);
      const maxOffY = Math.max(0, innerH - ch);
      for (let oy = 0; oy < innerH; oy += ch) {
        const py = innerY + Math.min(oy, maxOffY);
        if (py < 0 || py >= this.height) continue;
        for (let ox = 0; ox < innerW; ox += cw) {
          const px = innerX + Math.min(ox, maxOffX);
          this.drawSprite(ns.c, px, py, tintRgb);
        }
      }
    }
    if (innerW > 0) {
      this.drawNineSliceTiled(ns.t, innerX, y, innerW, true, tintRgb);
      this.drawNineSliceTiled(ns.b, innerX, y + height - bb, innerW, true, tintRgb);
    }
    if (innerH > 0) {
      this.drawNineSliceTiled(ns.l, x, innerY, innerH, false, tintRgb);
      this.drawNineSliceTiled(ns.r, x + width - br, innerY, innerH, false, tintRgb);
    }
    if (ns.tl && this.inY(y)) this.drawSprite(ns.tl, x, y, tintRgb);
    if (ns.tr && this.inY(y)) this.drawSprite(ns.tr, x + width - br, y, tintRgb);
    if (ns.bl && this.inY(y + height - bb)) this.drawSprite(ns.bl, x, y + height - bb, tintRgb);
    if (ns.br && this.inY(y + height - bb)) this.drawSprite(ns.br, x + width - br, y + height - bb, tintRgb);
  }

  drawSolidRect(x: number, y: number, w: number, h: number, rgb: number): void {
    if (!this.inY(y) || w <= 0 || h <= 0) return;
    this.drawSolidStripRect(x, y, w, h, rgb);
  }

  drawCustomFontText(
    text: string,
    fontId: string,
    x: number,
    y: number,
    rgb: number,
    bold: boolean,
    shadow: boolean,
    align: Align
  ): void {
    if (!text || !this.inY(y)) return;
    const w = measure(text, bold);
    this.textDraws.push({
      text,
      x: alignX(Math.trunc(x), w, align),
      y: Math.trunc(y),
      colorRgb: rgb & 0xffffff,
      micro: false,
      bold,
      shadow,
      large: false,
      customFont: fontId.trim().toLowerCase().replace(/\.(ttf|otf)$/i, '').replace(/[-\s]+/g, '_'),
    });
  }

  drawText(
    text: string,
    x: number,
    y: number,
    rgb: number,
    bold: boolean,
    shadow: boolean,
    align: Align
  ): void {
    if (!text || !this.inY(y)) return;
    const norm = normalizeText(text);
    if (!norm) return;
    const w = measure(norm, bold);
    this.textDraws.push({
      text: norm,
      x: alignX(Math.trunc(x), w, align),
      y: Math.trunc(y),
      colorRgb: rgb & 0xffffff,
      micro: false,
      bold,
      shadow,
      large: false,
    });
  }

  drawMicro(text: string, x: number, y: number, rgb: number, shadow: boolean, align: Align): void {
    if (!text || !this.inY(y)) return;
    const norm = normalizeMicroText(text);
    if (!norm) return;
    const w = measureMicro(norm);
    this.textDraws.push({
      text: norm,
      x: alignX(Math.trunc(x), w, align),
      y: Math.trunc(y),
      colorRgb: rgb & 0xffffff,
      micro: true,
      bold: false,
      shadow,
      large: false,
    });
  }

  drawLargeText(
    text: string,
    x: number,
    y: number,
    rgb: number,
    bold: boolean,
    shadow: boolean,
    align: Align
  ): void {
    if (!text || !this.inY(y)) return;
    const norm = normalizeText(text);
    if (!norm) return;
    const w = measureLarge(norm, bold);
    this.textDraws.push({
      text: norm,
      x: alignX(Math.trunc(x), w, align),
      y: Math.trunc(y),
      colorRgb: rgb & 0xffffff,
      micro: false,
      bold,
      shadow,
      large: true,
    });
  }

  drawWrappedText(
    text: string,
    x: number,
    y: number,
    maxWidth: number,
    lineHeight: number,
    maxLines: number,
    rgb: number,
    bold: boolean,
    shadow: boolean,
    align: Align
  ): number {
    if (!text || maxWidth <= 0 || maxLines <= 0) return 0;
    const lines = wrap(text, maxWidth, bold);
    let drawn = 0;
    for (let i = 0; i < lines.length && drawn < maxLines; i++) {
      const cy = y + i * lineHeight;
      if (cy >= this.height) break;
      if (cy >= 0 && lines[i]) this.drawText(lines[i], x, cy, rgb, bold, shadow, align);
      drawn++;
    }
    return drawn;
  }

  drawWrappedMicro(
    text: string,
    x: number,
    y: number,
    maxWidth: number,
    lineHeight: number,
    maxLines: number,
    rgb: number,
    shadow: boolean,
    align: Align
  ): number {
    if (!text || maxWidth <= 0 || maxLines <= 0) return 0;
    const lines = wrapMicro(text, maxWidth);
    let drawn = 0;
    for (let i = 0; i < lines.length && drawn < maxLines; i++) {
      const cy = y + i * lineHeight;
      if (cy >= this.height) break;
      if (cy >= 0 && lines[i]) this.drawMicro(lines[i], x, cy, rgb, shadow, align);
      drawn++;
    }
    return drawn;
  }

  drawWrappedLargeText(
    text: string,
    x: number,
    y: number,
    maxWidth: number,
    lineHeight: number,
    maxLines: number,
    rgb: number,
    bold: boolean,
    shadow: boolean,
    align: Align
  ): number {
    if (!text || maxWidth <= 0 || maxLines <= 0) return 0;
    const lines = wrapLarge(text, maxWidth, bold);
    let drawn = 0;
    for (let i = 0; i < lines.length && drawn < maxLines; i++) {
      const cy = y + i * lineHeight;
      if (cy >= this.height) break;
      if (cy >= 0 && lines[i]) this.drawLargeText(lines[i], x, cy, rgb, bold, shadow, align);
      drawn++;
    }
    return drawn;
  }

  drawRichSpans(
    spans: RichSpan[],
    x: number,
    y: number,
    micro: boolean,
    shadow: boolean,
    large: boolean,
    align: Align
  ): void {
    if (!this.inY(y) || !spans.length) return;
    const norm = normalizeRichSpans(spans, micro);
    if (!norm.length) return;
    const effLarge = !micro && large;
    const totalW = measureRichSpans(norm, micro, effLarge);
    let curX = alignX(Math.trunc(x), totalW, align);
    for (const s of norm) {
      const effBold = !micro && s.bold;
      this.textDraws.push({
        text: s.text,
        x: curX,
        y: Math.trunc(y),
        colorRgb: s.colorRgb & 0xffffff,
        micro,
        bold: effBold,
        shadow,
        large: effLarge,
      });
      curX += micro
        ? measureMicro(s.text)
        : effLarge
          ? measureLarge(s.text, effBold)
          : measure(s.text, effBold);
    }
  }

  drawRichText(
    text: string,
    x: number,
    y: number,
    baseRgb: number,
    baseBold: boolean,
    micro: boolean,
    shadow: boolean,
    large: boolean,
    align: Align,
    theme?: ThemePalette | null
  ): void {
    if (!text || !this.inY(y)) return;
    this.drawRichSpans(parseRichSpans(text, baseRgb, baseBold, theme), x, y, micro, shadow, large, align);
  }

  drawWrappedRichText(
    spans: RichSpan[],
    x: number,
    y: number,
    maxWidth: number,
    lineHeight: number,
    maxLines: number,
    micro: boolean,
    shadow: boolean,
    large: boolean,
    align: Align
  ): number {
    if (!spans.length || maxWidth <= 0 || maxLines <= 0) return 0;
    const effLarge = !micro && large;
    const lines = wrapRichSpans(spans, maxWidth, micro, effLarge);
    let drawn = 0;
    for (let i = 0; i < lines.length && drawn < maxLines; i++) {
      const cy = y + i * lineHeight;
      if (cy >= this.height) break;
      if (cy >= 0 && lines[i].length > 0) {
        this.drawRichSpans(lines[i], x, cy, micro, shadow, effLarge, align);
      }
      drawn++;
    }
    return drawn;
  }

  drawPlayerHead(player: string, uuid: string, x: number, y: number, hat: boolean): void {
    if (!this.inY(y)) return;
    this.objectDraws.push({
      kind: 'player_head',
      player,
      uuid,
      hat,
      x: Math.trunc(x),
      y: Math.trunc(y),
    });
  }

  drawAtlasSprite(atlas: string, sprite: string, x: number, y: number): void {
    if (!this.inY(y) || !sprite) return;
    this.objectDraws.push({
      kind: 'atlas_sprite',
      atlas,
      sprite,
      x: Math.trunc(x),
      y: Math.trunc(y),
    });
  }

  addHitbox(
    x: number,
    y: number,
    w: number,
    h: number,
    click: HitClick,
    tooltip: string | null = null,
    itemHover: ItemHoverInfo | null = null
  ): void {
    if (!this.inY(y) || w < 1 || h < 1) return;
    this.hitRegions.push({
      x: Math.trunc(x),
      y: Math.trunc(y),
      w: Math.trunc(w),
      h: Math.trunc(h),
      click,
      tooltip: tooltip && tooltip.length > 0 ? tooltip : null,
      itemHover,
    });
  }

  addCustomHitbox(
    x: number,
    y: number,
    w: number,
    h: number,
    actionId: string,
    tooltip: string | null = null
  ): void {
    this.addHitbox(x, y, w, h, { kind: 'custom', actionId: actionId || 'noop' }, tooltip, null);
  }

  addItemHitbox(
    x: number,
    y: number,
    w: number,
    h: number,
    actionId: string,
    itemHover: ItemHoverInfo
  ): void {
    this.addHitbox(x, y, w, h, { kind: 'custom', actionId: actionId || 'noop' }, null, itemHover);
  }

  occludeRegion(rx: number, ry: number, rw: number, rh: number): void {
    if (rw <= 0 || rh <= 0) return;
    for (let i = this.textDraws.length - 1; i >= 0; i--) {
      const td = this.textDraws[i];
      const tw = td.micro
        ? measureMicro(td.text)
        : td.large
          ? measureLarge(td.text, td.bold)
          : measure(td.text, td.bold);
      const th = td.micro ? 6 : td.large ? LARGE_HEIGHT : 8;
      if (rectsIntersect(rx, ry, rw, rh, td.x, td.y, tw, th)) {
        this.textDraws.splice(i, 1);
      }
    }
    for (let i = this.objectDraws.length - 1; i >= 0; i--) {
      const od = this.objectDraws[i];
      if (rectsIntersect(rx, ry, rw, rh, od.x, od.y, OBJECT_ADVANCE, OBJECT_ADVANCE)) {
        this.objectDraws.splice(i, 1);
      }
    }
  }

  clearHitboxes(): void {
    this.hitRegions.length = 0;
  }

  hitTest(px: number, py: number): HitRegion | null {
    for (let i = this.hitRegions.length - 1; i >= 0; i--) {
      const hr = this.hitRegions[i];
      if (px >= hr.x && px < hr.x + hr.w && py >= hr.y && py < hr.y + hr.h) {
        return hr;
      }
    }
    return null;
  }

  subCanvas(offsetX: number, offsetY: number): SubCanvas {
    return new SubCanvas(this, offsetX, offsetY);
  }

  toCompiledFrame(menuId: string, hideFooter: boolean, theme: ThemePalette = OBSIDIAN_CYAN): CompiledFrame {
    return {
      menuId,
      width: this.width,
      height: this.height,
      hideFooter,
      title: this.title,
      externalTitle: this.externalTitle,
      dialogType: this.dialogType,
      submitColumns: this.submitColumns,
      canCloseWithEscape: this.canCloseWithEscape,
      pause: this.pause,
      afterAction: this.afterAction,
      spriteDraws: [...this.spriteDraws],
      textDraws: [...this.textDraws],
      objectDraws: [...this.objectDraws],
      hitRegions: [...this.hitRegions],
      inputs: [...this.inputs],
      itemBodies: [...this.itemBodies],
      submitButtons: [...this.submitButtons],
      debugWireframe: this.debugWireframe,
      theme,
    };
  }
}

export class SubCanvas {
  constructor(
    readonly root: PixelCanvas,
    readonly offsetX: number,
    readonly offsetY: number
  ) {}

  subCanvas(dx: number, dy: number): SubCanvas {
    return new SubCanvas(this.root, this.offsetX + dx, this.offsetY + dy);
  }

  viewport(
    clipX: number,
    clipY: number,
    clipWidth: number,
    clipHeight: number,
    camX = 0,
    camY = 0,
    zoom = 1
  ): CanvasViewport {
    return new CanvasViewport(
      this.root,
      this.offsetX + clipX,
      this.offsetY + clipY,
      clipWidth,
      clipHeight,
      camX,
      camY,
      zoom
    );
  }

  yInBounds(y: number): boolean {
    const ty = this.offsetY + y;
    return ty >= 0 && ty < this.root.height;
  }

  drawSprite(spriteOrId: SpriteDef | string | null, x: number, y: number, tintRgb = 0xffffff): void {
    this.root.drawSprite(spriteOrId, this.offsetX + x, this.offsetY + y, tintRgb);
  }
  drawBar(x: number, y: number, filled: number, total: number, rgb: number): void {
    this.root.drawBar(this.offsetX + x, this.offsetY + y, filled, total, rgb);
  }
  drawSmoothBar(
    x: number,
    y: number,
    width: number,
    height: number,
    progress: number,
    fillRgb: number,
    bgRgb: number
  ): void {
    this.root.drawSmoothBar(this.offsetX + x, this.offsetY + y, width, height, progress, fillRgb, bgRgb);
  }
  drawNineSlice(id: string, x: number, y: number, width: number, height: number, tintRgb: number): void {
    this.root.drawNineSlice(id, this.offsetX + x, this.offsetY + y, width, height, tintRgb);
  }
  drawCustomFontText(
    text: string,
    fontId: string,
    x: number,
    y: number,
    rgb: number,
    bold: boolean,
    shadow: boolean,
    align: Align
  ): void {
    this.root.drawCustomFontText(text, fontId, this.offsetX + x, this.offsetY + y, rgb, bold, shadow, align);
  }
  drawText(
    text: string,
    x: number,
    y: number,
    rgb: number,
    bold: boolean,
    shadow: boolean,
    align: Align
  ): void {
    this.root.drawText(text, this.offsetX + x, this.offsetY + y, rgb, bold, shadow, align);
  }
  drawMicro(text: string, x: number, y: number, rgb: number, shadow: boolean, align: Align): void {
    this.root.drawMicro(text, this.offsetX + x, this.offsetY + y, rgb, shadow, align);
  }
  drawLargeText(
    text: string,
    x: number,
    y: number,
    rgb: number,
    bold: boolean,
    shadow: boolean,
    align: Align
  ): void {
    this.root.drawLargeText(text, this.offsetX + x, this.offsetY + y, rgb, bold, shadow, align);
  }
  drawWrappedText(
    text: string,
    x: number,
    y: number,
    maxWidth: number,
    lineHeight: number,
    maxLines: number,
    rgb: number,
    bold: boolean,
    shadow: boolean,
    align: Align
  ): number {
    return this.root.drawWrappedText(
      text,
      this.offsetX + x,
      this.offsetY + y,
      maxWidth,
      lineHeight,
      maxLines,
      rgb,
      bold,
      shadow,
      align
    );
  }
  drawWrappedMicro(
    text: string,
    x: number,
    y: number,
    maxWidth: number,
    lineHeight: number,
    maxLines: number,
    rgb: number,
    shadow: boolean,
    align: Align
  ): number {
    return this.root.drawWrappedMicro(
      text,
      this.offsetX + x,
      this.offsetY + y,
      maxWidth,
      lineHeight,
      maxLines,
      rgb,
      shadow,
      align
    );
  }
  drawRichSpans(
    spans: RichSpan[],
    x: number,
    y: number,
    micro: boolean,
    shadow: boolean,
    large: boolean,
    align: Align
  ): void {
    this.root.drawRichSpans(spans, this.offsetX + x, this.offsetY + y, micro, shadow, large, align);
  }
  drawWrappedRichText(
    spans: RichSpan[],
    x: number,
    y: number,
    maxWidth: number,
    lineHeight: number,
    maxLines: number,
    micro: boolean,
    shadow: boolean,
    large: boolean,
    align: Align
  ): number {
    return this.root.drawWrappedRichText(
      spans,
      this.offsetX + x,
      this.offsetY + y,
      maxWidth,
      lineHeight,
      maxLines,
      micro,
      shadow,
      large,
      align
    );
  }
  drawWrappedLargeText(
    text: string,
    x: number,
    y: number,
    maxWidth: number,
    lineHeight: number,
    maxLines: number,
    rgb: number,
    bold: boolean,
    shadow: boolean,
    align: Align
  ): number {
    return this.root.drawWrappedLargeText(
      text,
      this.offsetX + x,
      this.offsetY + y,
      maxWidth,
      lineHeight,
      maxLines,
      rgb,
      bold,
      shadow,
      align
    );
  }
  drawPlayerHead(player: string, uuid: string, x: number, y: number, hat: boolean): void {
    this.root.drawPlayerHead(player, uuid, this.offsetX + x, this.offsetY + y, hat);
  }
  drawAtlasSprite(atlas: string, sprite: string, x: number, y: number): void {
    this.root.drawAtlasSprite(atlas, sprite, this.offsetX + x, this.offsetY + y);
  }
  addHitbox(
    x: number,
    y: number,
    w: number,
    h: number,
    click: HitClick,
    tooltip: string | null = null,
    itemHover: ItemHoverInfo | null = null
  ): void {
    this.root.addHitbox(this.offsetX + x, this.offsetY + y, w, h, click, tooltip, itemHover);
  }
  addCustomHitbox(
    x: number,
    y: number,
    w: number,
    h: number,
    actionId: string,
    tooltip: string | null = null
  ): void {
    this.root.addCustomHitbox(this.offsetX + x, this.offsetY + y, w, h, actionId, tooltip);
  }
  addItemHitbox(
    x: number,
    y: number,
    w: number,
    h: number,
    actionId: string,
    itemHover: ItemHoverInfo
  ): void {
    this.root.addItemHitbox(this.offsetX + x, this.offsetY + y, w, h, actionId, itemHover);
  }
}

export class CanvasViewport {
  readonly clipX: number;
  readonly clipY: number;
  readonly clipWidth: number;
  readonly clipHeight: number;

  constructor(
    readonly root: PixelCanvas,
    clipX: number,
    clipY: number,
    clipWidth: number,
    clipHeight: number,
    readonly camX: number,
    readonly camY: number,
    readonly zoom: number
  ) {
    const x0 = Math.max(0, clipX);
    const y0 = Math.max(0, clipY);
    const x1 = Math.min(root.width, clipX + Math.max(0, clipWidth));
    const y1 = Math.min(root.height, clipY + Math.max(0, clipHeight));
    this.clipX = x0;
    this.clipY = y0;
    this.clipWidth = Math.max(0, x1 - x0);
    this.clipHeight = Math.max(0, y1 - y0);
  }

  isEmpty(): boolean {
    return this.clipWidth <= 0 || this.clipHeight <= 0;
  }

  screenX(worldX: number): number {
    return this.clipX + Math.trunc(this.clipWidth / 2) + Math.round((worldX - this.camX) * this.zoom);
  }

  screenY(worldY: number): number {
    return this.clipY + Math.trunc(this.clipHeight / 2) + Math.round((worldY - this.camY) * this.zoom);
  }

  containsRect(sx: number, sy: number, sw: number, sh: number): boolean {
    return (
      !this.isEmpty() &&
      sw > 0 &&
      sh > 0 &&
      sx >= this.clipX &&
      sy >= this.clipY &&
      sx + sw <= this.clipX + this.clipWidth &&
      sy + sh <= this.clipY + this.clipHeight
    );
  }

  drawClippedSprite(spriteOrId: SpriteDef | string | null, sx: number, sy: number, tintRgb: number): void {
    if (!spriteOrId || this.isEmpty()) return;
    const sp = typeof spriteOrId === 'string' ? this.root.atlas.get(spriteOrId) : spriteOrId;
    if (!sp) return;
    if (!this.containsRect(sx, sy, sp.width, sp.height)) return;
    this.root.drawSprite(sp, sx, sy, tintRgb);
  }

  drawClippedAtlasSprite(atlas: string, sprite: string, sx: number, sy: number): void {
    if (!sprite || this.isEmpty()) return;
    if (!this.containsRect(sx, sy, OBJECT_ADVANCE, OBJECT_ADVANCE)) return;
    this.root.drawAtlasSprite(atlas, sprite, sx, sy);
  }

  drawClippedMicro(text: string, sx: number, sy: number, rgb: number, shadow: boolean, align: Align): void {
    if (!text || this.isEmpty()) return;
    const norm = normalizeMicroText(text);
    if (!norm) return;
    const w = measureMicro(norm);
    const ax = alignX(sx, w, align);
    if (!this.containsRect(ax, sy, Math.max(1, w), 6)) return;
    this.root.drawMicro(norm, sx, sy, rgb, shadow, align);
  }

  addClippedHitbox(
    sx: number,
    sy: number,
    sw: number,
    sh: number,
    actionId: string,
    tooltip: string | null = null
  ): void {
    if (!actionId || this.isEmpty()) return;
    if (!this.containsRect(sx, sy, sw, sh)) return;
    this.root.addCustomHitbox(sx, sy, sw, sh, actionId, tooltip);
  }
}
