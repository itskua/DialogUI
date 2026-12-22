import type { CompiledFrame } from './types';

export type ShaderEffectName = 'none' | 'shimmer' | 'pulse' | 'rainbow' | 'wave';

export const SENTINEL_PREFIX = 0xfe0100;
export const SENTINEL_MASK = 0xffffc0;

/** 16-entry palette matching ShaderEffect.java and position_tex_color.vsh 1:1. */
export const SHADER_EFFECT_PALETTE: readonly number[] = [
  0xffffff, // 0: white
  0xf5c451, // 1: gold
  0x4cc9f0, // 2: cyan
  0x52d17b, // 3: emerald
  0xb16ef5, // 4: violet
  0xe06c75, // 5: crimson
  0xf0a04b, // 6: amber
  0x7cc6fe, // 7: sky
  0xf472b6, // 8: rose
  0xa3e635, // 9: lime
  0x2dd4bf, // 10: teal
  0x818cf8, // 11: indigo
  0xcbd5e1, // 12: silver
  0xfde68a, // 13: warm gold
  0x38bdf8, // 14: azure
  0x1e293b, // 15: dark slate
];

export function parseShaderEffect(raw: string | null | undefined): ShaderEffectName {
  if (!raw) return 'none';
  switch (raw.trim().toLowerCase()) {
    case 'shimmer':
    case 'shine':
    case 'glint':
      return 'shimmer';
    case 'pulse':
    case 'breathe':
    case 'glow':
      return 'pulse';
    case 'rainbow':
    case 'chroma':
    case 'prism':
      return 'rainbow';
    case 'wave':
    case 'wavy':
    case 'float':
      return 'wave';
    default:
      return 'none';
  }
}

export function nearestPaletteIndex(rgb: number): number {
  const r = (rgb >>> 16) & 0xff;
  const g = (rgb >>> 8) & 0xff;
  const b = rgb & 0xff;
  let bestIdx = 0;
  let bestDist = Number.MAX_SAFE_INTEGER;
  for (let i = 0; i < SHADER_EFFECT_PALETTE.length; i++) {
    const p = SHADER_EFFECT_PALETTE[i];
    const dr = r - ((p >>> 16) & 0xff);
    const dg = g - ((p >>> 8) & 0xff);
    const db = b - (p & 0xff);
    const dist = dr * dr * 3 + dg * dg * 4 + db * db * 2;
    if (dist < bestDist) {
      bestDist = dist;
      bestIdx = i;
    }
  }
  return bestIdx;
}

export function encodeShaderEffect(baseRgb: number, effect: ShaderEffectName): number {
  const clean = baseRgb & 0xffffff;
  if (effect === 'none') return clean;
  const code = effect === 'shimmer' ? 0 : effect === 'pulse' ? 1 : effect === 'rainbow' ? 2 : 3;
  const palIdx = nearestPaletteIndex(clean) & 0xf;
  return SENTINEL_PREFIX | (code << 4) | palIdx;
}

export function decodeShaderEffect(rgb: number): ShaderEffectName {
  const clean = rgb & 0xffffff;
  if ((clean & SENTINEL_MASK) !== SENTINEL_PREFIX) return 'none';
  const code = (clean >>> 4) & 3;
  if (code === 0) return 'shimmer';
  if (code === 1) return 'pulse';
  if (code === 2) return 'rainbow';
  return 'wave';
}

export function decodeShaderBaseRgb(rgb: number): number {
  const clean = rgb & 0xffffff;
  if ((clean & SENTINEL_MASK) !== SENTINEL_PREFIX) return clean;
  return SHADER_EFFECT_PALETTE[clean & 0xf];
}

export function frameHasShaderEffects(frame: CompiledFrame | null): boolean {
  if (!frame) return false;
  for (const sd of frame.spriteDraws) {
    if (decodeShaderEffect(sd.tintRgb) !== 'none') return true;
  }
  for (const td of frame.textDraws) {
    if (decodeShaderEffect(td.colorRgb) !== 'none') return true;
  }
  return false;
}

function hsvToRgb(h: number, s: number, v: number): [number, number, number] {
  const fh = ((h % 1) + 1) % 1;
  const i = Math.floor(fh * 6);
  const f = fh * 6 - i;
  const p = v * (1 - s);
  const q = v * (1 - f * s);
  const t = v * (1 - (1 - f) * s);
  let r = 0, g = 0, b = 0;
  switch (i % 6) {
    case 0: r = v; g = t; b = p; break;
    case 1: r = q; g = v; b = p; break;
    case 2: r = p; g = v; b = t; break;
    case 3: r = p; g = q; b = v; break;
    case 4: r = t; g = p; b = v; break;
    default: r = v; g = p; b = q; break;
  }
  return [Math.round(r * 255), Math.round(g * 255), Math.round(b * 255)];
}

/** Computes animated RGB color matching position_tex_color.fsh at GUI pixel (x, y) and time in seconds. */
export function applyShaderEffectColor(
  effect: ShaderEffectName,
  baseR: number,
  baseG: number,
  baseB: number,
  x: number,
  y: number,
  timeSec: number
): [number, number, number] {
  if (effect === 'shimmer') {
    const wave = 0.5 + 0.5 * Math.sin((x + y * 0.45) * 0.09 - timeSec * 4.2);
    const shine = Math.pow(wave, 5) * 0.65;
    return [
      Math.min(255, Math.round(baseR + (255 - baseR) * shine)),
      Math.min(255, Math.round(baseG + (255 - baseG) * shine)),
      Math.min(255, Math.round(baseB + (255 - baseB) * shine)),
    ];
  }
  if (effect === 'pulse') {
    const p = 0.72 + 0.34 * (0.5 + 0.5 * Math.sin(timeSec * 3.2));
    return [
      Math.min(255, Math.round(baseR * p)),
      Math.min(255, Math.round(baseG * p)),
      Math.min(255, Math.round(baseB * p)),
    ];
  }
  if (effect === 'rainbow') {
    const hue = (timeSec * 0.32 + x * 0.0045) % 1;
    return hsvToRgb(hue, 0.72, 1.0);
  }
  return [baseR, baseG, baseB];
}

export function shaderWaveOffsetY(effect: ShaderEffectName, x: number, timeSec: number): number {
  if (effect !== 'wave') return 0;
  return Math.round(Math.sin(timeSec * 4.5 + x * 0.14) * 1.5);
}
