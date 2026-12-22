import type { StateMap, ThemePalette } from '../types';
import { PixelCanvas, SubCanvas } from '../canvas';
import { applyPapi, Val } from '../placeholders';
import { Condition, isTruthy, type PapiResolver } from '../condition';
import { blendRgb, resolveThemeColor, themeFromState } from '../themes';

export interface WidgetChildHost {
  renderChild(
    root: PixelCanvas,
    target: SubCanvas,
    state: StateMap,
    tick: number,
    element: unknown
  ): void;
}

export interface Widget {
  readonly when: Condition | null;
  readonly overlayPriority?: number;
  readonly children?: unknown[];
  renderBase(
    root: PixelCanvas,
    target: SubCanvas,
    state: StateMap,
    tick: number,
    host: WidgetChildHost,
    papi?: PapiResolver,
    customThemes?: Map<string, ThemePalette>
  ): void;
  renderOverlay?(
    root: PixelCanvas,
    target: SubCanvas,
    state: StateMap,
    tick: number,
    host: WidgetChildHost,
    papi?: PapiResolver,
    customThemes?: Map<string, ThemePalette>
  ): void;
}

export interface TonePalette {
  fill: number;
  border: number;
  sheen: number;
  accent: number;
  text: number;
}

export function tonePalette(theme: ThemePalette, tone: string | null | undefined): TonePalette {
  let accent = theme.primary;
  if (tone) {
    switch (tone.trim().toLowerCase()) {
      case 'success':
      case 'ok':
      case 'green':
        accent = theme.success;
        break;
      case 'warn':
      case 'warning':
      case 'gold':
        accent = theme.gold;
        break;
      case 'danger':
      case 'error':
      case 'red':
        accent = theme.danger;
        break;
      default:
        accent = theme.primary;
        break;
    }
  }
  const fillMix = theme.light ? 0.14 : 0.16;
  const sheenMix = theme.light ? 0.2 : 0.22;
  const fill = blendRgb(theme.recess, accent, fillMix);
  const sheen = blendRgb(theme.recess, accent, sheenMix);
  return { fill, border: accent, sheen, accent, text: theme.text };
}

export function rarityBorder(theme: ThemePalette, rarity: string | null | undefined): number {
  if (!rarity) return theme.borderStrong;
  switch (rarity.trim().toLowerCase()) {
    case 'uncommon': return theme.success;
    case 'rare': return theme.primary;
    case 'epic': return theme.epic;
    case 'legendary': return theme.gold;
    default: return theme.borderStrong;
  }
}

export function drawThemedBox(
  root: PixelCanvas,
  target: SubCanvas,
  x: number,
  y: number,
  w: number,
  h: number,
  fillRgb: number,
  borderRgb: number,
  sheenRgb: number = fillRgb
): void {
  if (w < 1 || h < 1 || !target.yInBounds(y)) return;
  const fill = root.atlas.ensureThemedFill(w, h);
  target.drawSprite(fill, x, y, fillRgb);
  if (h >= 64 && sheenRgb !== fillRgb && w >= 4) {
    const sheen = root.atlas.ensureThemedSheen(w);
    target.drawSprite(sheen, x, y, sheenRgb);
  }
  const border = root.atlas.ensureThemedBorder(w, h);
  target.drawSprite(border, x, y, borderRgb);
}

export function drawThemedRule(
  root: PixelCanvas,
  target: SubCanvas,
  x: number,
  y: number,
  w: number,
  colorRgb: number
): void {
  if (w < 1 || !target.yInBounds(y)) return;
  const rule = root.atlas.ensureThemedRule(w);
  target.drawSprite(rule, x, y, colorRgb);
}

export function drawIcon(
  root: PixelCanvas,
  target: SubCanvas,
  iconId: string,
  x: number,
  y: number,
  tintRgb: number
): void {
  if (!iconId || !target.yInBounds(y)) return;
  const sp = root.atlas.get(iconId);
  if (sp) target.drawSprite(sp, x, y, tintRgb);
}

export function emitBackdropHitboxes(
  root: PixelCanvas,
  ox: number,
  oy: number,
  ow: number,
  oh: number,
  dismissAction: string,
  tooltip: string | null = null
): void {
  const canvasW = root.width;
  const canvasH = root.height;
  if (oy >= 8) root.addCustomHitbox(0, 0, canvasW, oy, dismissAction, tooltip);
  const bottomY = oy + oh;
  const bottomH = canvasH - bottomY;
  if (bottomH > 0 && bottomY >= 0 && bottomY < canvasH) {
    root.addCustomHitbox(0, bottomY, canvasW, bottomH, dismissAction, tooltip);
  }
  const clampedY = Math.max(0, oy);
  const clampedH = Math.min(canvasH, oy + oh) - clampedY;
  if (clampedH > 0) {
    if (ox > 0) root.addCustomHitbox(0, clampedY, ox, clampedH, dismissAction, tooltip);
    const rightX = ox + ow;
    const rightW = canvasW - rightX;
    if (rightW > 0) root.addCustomHitbox(rightX, clampedY, rightW, clampedH, dismissAction, tooltip);
  }
}

export function resolveText(val: Val | null | undefined, state: StateMap, papi?: PapiResolver): string {
  if (!val) return '';
  return applyPapi(val.asStr(state), papi);
}

export function resolveTooltip(val: Val | null | undefined, state: StateMap, papi?: PapiResolver): string | null {
  if (!val) return null;
  const text = resolveText(val, state, papi);
  return text ? text : null;
}

export function combineActions(primary: string | null | undefined, secondary: string | null | undefined): string {
  const p = primary && primary.trim() ? primary.trim() : '';
  const s = secondary && secondary.trim() ? secondary.trim() : '';
  if (p && s) return `${p};${s}`;
  if (p) return p;
  if (s) return s;
  return 'noop';
}

export function stateStr(state: StateMap | null | undefined, key: string, def: string): string {
  if (!state || !key) return def;
  const v = state[key];
  if (v == null) return def;
  const s = String(v);
  return s ? s : def;
}

export function stateDouble(state: StateMap | null | undefined, key: string, def: number): number {
  if (!state || !key) return def;
  const v = state[key];
  if (v == null) return def;
  if (typeof v === 'number') return Number.isFinite(v) ? v : def;
  const n = Number(String(v).trim());
  return Number.isFinite(n) ? n : def;
}

export function formatNumber(value: number, preferInt: boolean): string {
  if (!Number.isFinite(value)) return '0';
  if (preferInt || (value === Math.round(value) && Math.abs(value) < 9e15)) {
    return String(Math.round(value));
  }
  const fixed = value.toFixed(4).replace(/\.?0+$/, '');
  return fixed === '-0' ? '0' : fixed;
}

export function wStr(m: Record<string, unknown>, k: string, def: string | null): string | null {
  const v = m[k];
  return v == null ? def : String(v);
}

export function wNum(m: Record<string, unknown>, k: string, def: number): number {
  const v = m[k];
  if (typeof v === 'number' && Number.isFinite(v)) return Math.trunc(v);
  if (v == null) return def;
  const parsed = parseInt(String(v).trim(), 10);
  return Number.isFinite(parsed) ? parsed : def;
}

export function wDbl(m: Record<string, unknown>, k: string, def: number): number {
  const v = m[k];
  if (typeof v === 'number' && Number.isFinite(v)) return v;
  if (v == null) return def;
  const parsed = Number(String(v).trim());
  return Number.isFinite(parsed) ? parsed : def;
}

export function wBool(m: Record<string, unknown>, k: string, def: boolean): boolean {
  const v = m[k];
  if (typeof v === 'boolean') return v;
  if (v == null) return def;
  const s = String(v).trim().toLowerCase();
  if (s === 'true') return true;
  if (s === 'false') return false;
  return def;
}

export function wColorSpec(m: Record<string, unknown>, primary: string, fallback?: string): string | null {
  let v = m[primary];
  if (v == null && fallback) v = m[fallback];
  if (v == null) return null;
  const s = String(v).trim();
  return s || null;
}

export function clamp(val: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, val));
}

export function isWhole(v: number): boolean {
  return Number.isFinite(v) && Math.abs(v - Math.round(v)) < 1e-9 && Math.abs(v) < 9e15;
}

export { isTruthy, resolveThemeColor, themeFromState };
