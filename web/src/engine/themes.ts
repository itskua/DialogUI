import yaml from 'js-yaml';
import type { StateMap, ThemePalette } from './types';

export const THEME_STATE_KEY = '_theme';

export const OBSIDIAN_CYAN: ThemePalette = {
  id: 'obsidian_cyan',
  displayName: 'Obsidian Cyan',
  light: false,
  bg: 0x0b0d12,
  surface: 0x11141c,
  surfaceAlt: 0x141822,
  elevated: 0x181d29,
  recess: 0x0d1017,
  sheen: 0x1e2433,
  border: 0x252c3e,
  borderStrong: 0x2f3952,
  borderActive: 0x4cc9f0,
  divider: 0x22293b,
  text: 0xf4f6fa,
  textSecondary: 0xc4cce0,
  textMuted: 0x8c96b2,
  textDim: 0x677290,
  onAccent: 0x0b0d12,
  primary: 0x4cc9f0,
  primarySoft: 0x8ee2fb,
  success: 0x52d17b,
  gold: 0xe8a855,
  epic: 0xb987f5,
  danger: 0xe06c75,
};

export const GILDED_AETHER: ThemePalette = {
  id: 'gilded_aether',
  displayName: 'Gilded Aether',
  light: false,
  bg: 0x120f0c,
  surface: 0x1b1612,
  surfaceAlt: 0x221c16,
  elevated: 0x2a221a,
  recess: 0x14100c,
  sheen: 0x382d22,
  border: 0x3d3124,
  borderStrong: 0x584632,
  borderActive: 0xe8b454,
  divider: 0x32271d,
  text: 0xfaf3e3,
  textSecondary: 0xd8cab2,
  textMuted: 0xa29178,
  textDim: 0x7a6c58,
  onAccent: 0x14100b,
  primary: 0xe8b454,
  primarySoft: 0xf7d58a,
  success: 0x66c97e,
  gold: 0xf5c663,
  epic: 0xc08cff,
  danger: 0xe06464,
};

export const PARCHMENT_CODEX: ThemePalette = {
  id: 'parchment_codex',
  displayName: 'Parchment Codex',
  light: true,
  bg: 0xdfd2b8,
  surface: 0xefe6d2,
  surfaceAlt: 0xe6dac0,
  elevated: 0xf7f1e2,
  recess: 0xd5c6a7,
  sheen: 0xfaf5e8,
  border: 0xb9a482,
  borderStrong: 0x8f7754,
  borderActive: 0xa8442a,
  divider: 0xc8b696,
  text: 0x241b12,
  textSecondary: 0x463726,
  textMuted: 0x725e46,
  textDim: 0x8c775c,
  onAccent: 0xfaf4e8,
  primary: 0xa8442a,
  primarySoft: 0xc9644a,
  success: 0x2e7d4a,
  gold: 0x9c6510,
  epic: 0x6d3fb5,
  danger: 0xb33131,
};

export const NETHER_EMBER: ThemePalette = {
  id: 'nether_ember',
  displayName: 'Nether Ember',
  light: false,
  bg: 0x120b0c,
  surface: 0x1b1113,
  surfaceAlt: 0x231518,
  elevated: 0x2c1a1e,
  recess: 0x140c0e,
  sheen: 0x3b2328,
  border: 0x42252a,
  borderStrong: 0x5e3339,
  borderActive: 0xff7a3d,
  divider: 0x351d22,
  text: 0xfcf2ee,
  textSecondary: 0xdfc5be,
  textMuted: 0xa8847d,
  textDim: 0x7f615b,
  onAccent: 0x140a09,
  primary: 0xff7a3d,
  primarySoft: 0xffa478,
  success: 0x46d3b8,
  gold: 0xf5c249,
  epic: 0xd47cff,
  danger: 0xf04f5f,
};

export const EMERALD_GROVE: ThemePalette = {
  id: 'emerald_grove',
  displayName: 'Emerald Grove',
  light: false,
  bg: 0x0b120f,
  surface: 0x111c17,
  surfaceAlt: 0x15231d,
  elevated: 0x1b2c24,
  recess: 0x0d1512,
  sheen: 0x243a30,
  border: 0x263e33,
  borderStrong: 0x355747,
  borderActive: 0x4cd98b,
  divider: 0x1f332a,
  text: 0xeffaf3,
  textSecondary: 0xc0ddd0,
  textMuted: 0x83a897,
  textDim: 0x5f8171,
  onAccent: 0x0a140f,
  primary: 0x4cd98b,
  primarySoft: 0x88ebb4,
  success: 0x7fe06b,
  gold: 0xf0be5c,
  epic: 0xb78bfa,
  danger: 0xe86b6b,
};

export const VANILLA_SLATE: ThemePalette = {
  id: 'vanilla_slate',
  displayName: 'Vanilla Slate',
  light: false,
  bg: 0x141416,
  surface: 0x1e1f22,
  surfaceAlt: 0x26272b,
  elevated: 0x2e3036,
  recess: 0x16171a,
  sheen: 0x3b3e46,
  border: 0x3c3e45,
  borderStrong: 0x565963,
  borderActive: 0x7fa6ff,
  divider: 0x32343b,
  text: 0xf2f3f5,
  textSecondary: 0xc9ccd3,
  textMuted: 0x8e929c,
  textDim: 0x6a6e78,
  onAccent: 0x111216,
  primary: 0x7fa6ff,
  primarySoft: 0xa8c3ff,
  success: 0x78d957,
  gold: 0xf2c94c,
  epic: 0xc084fc,
  danger: 0xeb6363,
};

export const BUILT_IN_THEMES: readonly ThemePalette[] = [
  OBSIDIAN_CYAN,
  GILDED_AETHER,
  PARCHMENT_CODEX,
  NETHER_EMBER,
  EMERALD_GROVE,
  VANILLA_SLATE,
];

export function normalizeThemeId(raw: string | null | undefined): string {
  if (!raw) return '';
  return raw.trim().toLowerCase().replace(/[-\s]+/g, '_');
}

export function getBuiltInTheme(id: string | null | undefined): ThemePalette | null {
  const norm = normalizeThemeId(id);
  if (!norm) return null;
  for (const t of BUILT_IN_THEMES) {
    if (t.id === norm) return t;
  }
  return null;
}

export function themeTextShadow(theme: ThemePalette): boolean {
  return !theme.light;
}

export function rgbToHex(rgb: number): string {
  return '#' + (rgb & 0xffffff).toString(16).toUpperCase().padStart(6, '0');
}

export function blendRgb(rgbA: number, rgbB: number, t: number): number {
  const a = rgbA & 0xffffff;
  const b = rgbB & 0xffffff;
  if (!Number.isFinite(t) || t <= 0) return a;
  if (t >= 1) return b;
  const k = Math.max(0, Math.min(1, t));
  const ar = (a >>> 16) & 0xff;
  const ag = (a >>> 8) & 0xff;
  const ab = a & 0xff;
  const br = (b >>> 16) & 0xff;
  const bg = (b >>> 8) & 0xff;
  const bb = b & 0xff;
  const r = Math.max(0, Math.min(255, Math.round(ar + (br - ar) * k)));
  const g = Math.max(0, Math.min(255, Math.round(ag + (bg - ag) * k)));
  const bl = Math.max(0, Math.min(255, Math.round(ab + (bb - ab) * k)));
  return (r << 16) | (g << 8) | bl;
}

export function parseColorInt(raw: string | null | undefined, fallback: number, withAlpha: boolean): number {
  if (raw == null) return fallback;
  let s = String(raw).trim();
  if (!s) return fallback;
  if (s.startsWith('#')) s = s.slice(1);
  else if (s.startsWith('0x') || s.startsWith('0X')) s = s.slice(2);
  if (!/^[0-9a-fA-F]{1,8}$/.test(s)) return fallback;
  const v = parseInt(s, 16) >>> 0;
  if (!withAlpha) return v & 0xffffff;
  if (s.length <= 6) return (0xff000000 | (v & 0xffffff)) >>> 0;
  return v >>> 0;
}

export function isTokenRef(spec: string | null | undefined): boolean {
  if (!spec) return false;
  const trimmed = spec.trim();
  return trimmed.length > 0 && trimmed.charAt(0) === '$';
}

export function hasThemeToken(tokenName: string | null | undefined): boolean {
  if (!tokenName) return false;
  return canonicalToken(tokenName) !== null;
}

function normalizeTokenName(raw: string): string {
  let s = raw.trim();
  if (!s) return '';
  if (s.startsWith('$')) s = s.slice(1).trim();
  if (s.startsWith('{')) s = s.slice(1).trim();
  if (s.endsWith('}')) s = s.slice(0, -1).trim();
  return s.toLowerCase().replace(/[-\s]+/g, '_');
}

function canonicalToken(raw: string): keyof ThemePalette | null {
  const token = normalizeTokenName(raw);
  switch (token) {
    case 'bg': return 'bg';
    case 'surface': return 'surface';
    case 'surface_alt': return 'surfaceAlt';
    case 'elevated':
    case 'surface_elevated': return 'elevated';
    case 'recess':
    case 'surface_recess': return 'recess';
    case 'sheen': return 'sheen';
    case 'border': return 'border';
    case 'border_strong': return 'borderStrong';
    case 'border_active': return 'borderActive';
    case 'divider': return 'divider';
    case 'text':
    case 'text_primary': return 'text';
    case 'text_secondary':
    case 'text_sec': return 'textSecondary';
    case 'text_muted':
    case 'muted': return 'textMuted';
    case 'text_dim':
    case 'dim': return 'textDim';
    case 'on_accent':
    case 'text_on_accent': return 'onAccent';
    case 'primary':
    case 'accent':
    case 'cyan': return 'primary';
    case 'primary_soft':
    case 'accent_soft': return 'primarySoft';
    case 'success':
    case 'green': return 'success';
    case 'gold':
    case 'special':
    case 'warn':
    case 'warning': return 'gold';
    case 'epic':
    case 'purple': return 'epic';
    case 'danger':
    case 'error':
    case 'red': return 'danger';
    default: return null;
  }
}

export function resolveThemeToken(theme: ThemePalette, tokenName: string, fallbackRgb: number): number {
  const key = canonicalToken(tokenName);
  if (!key) return fallbackRgb & 0xffffff;
  const val = theme[key];
  return typeof val === 'number' ? val & 0xffffff : fallbackRgb & 0xffffff;
}

export function resolveThemeColor(
  theme: ThemePalette,
  spec: string | null | undefined,
  fallbackRgb: number
): number {
  const fb = fallbackRgb & 0xffffff;
  if (!spec) return fb;
  const trimmed = spec.trim();
  if (!trimmed) return fb;
  if (trimmed.charAt(0) === '$') {
    return resolveThemeToken(theme, trimmed, fb);
  }
  return parseColorInt(trimmed, fb, false) & 0xffffff;
}

export function themeFromState(
  state: StateMap | null | undefined,
  customThemes?: Map<string, ThemePalette>
): ThemePalette {
  if (!state) return OBSIDIAN_CYAN;
  const direct = state[THEME_STATE_KEY];
  if (direct && typeof direct === 'object' && 'surface' in direct) {
    return direct as ThemePalette;
  }
  if (typeof direct === 'string') {
    const found = lookupTheme(direct, customThemes);
    if (found) return found;
  }
  const t = state['theme'];
  if (t && typeof t === 'object' && 'surface' in t) {
    return t as ThemePalette;
  }
  if (typeof t === 'string') {
    const found = lookupTheme(t, customThemes);
    if (found) return found;
  }
  return OBSIDIAN_CYAN;
}

export function lookupTheme(
  id: string | null | undefined,
  customThemes?: Map<string, ThemePalette>
): ThemePalette | null {
  const norm = normalizeThemeId(id);
  if (!norm) return null;
  if (customThemes && customThemes.has(norm)) return customThemes.get(norm)!;
  return getBuiltInTheme(norm);
}

function luminance(rgb: number): number {
  const r = ((rgb >>> 16) & 0xff) / 255;
  const g = ((rgb >>> 8) & 0xff) / 255;
  const b = (rgb & 0xff) / 255;
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

function displayNameFromId(id: string): string {
  return id
    .split(/[_\-\s]+/)
    .filter(Boolean)
    .map((w) => w.charAt(0).toUpperCase() + w.slice(1))
    .join(' ');
}

export function parseCustomThemeYaml(
  yamlText: string,
  fallbackId: string,
  existingThemes?: Map<string, ThemePalette>
): ThemePalette {
  const doc = (yaml.load(yamlText) as Record<string, unknown> | null) ?? {};
  const id = normalizeThemeId(String(doc.id ?? '')) || normalizeThemeId(fallbackId) || OBSIDIAN_CYAN.id;
  const extendsRaw = doc.extends != null ? String(doc.extends) : '';
  const parent =
    (extendsRaw ? lookupTheme(extendsRaw, existingThemes) : null) ??
    lookupTheme(id, existingThemes) ??
    OBSIDIAN_CYAN;

  const overrides = new Map<keyof ThemePalette, string>();
  const readObj = (obj: Record<string, unknown>) => {
    for (const [k, v] of Object.entries(obj)) {
      const ck = canonicalToken(k);
      if (!ck || v == null || typeof v === 'object' || typeof v === 'boolean') continue;
      const spec = typeof v === 'number' ? rgbToHex(v) : String(v).trim();
      if (spec) overrides.set(ck, spec);
    }
  };
  readObj(doc);
  if (doc.tokens && typeof doc.tokens === 'object' && !Array.isArray(doc.tokens)) {
    readObj(doc.tokens as Record<string, unknown>);
  }

  const resolveField = (key: keyof ThemePalette, depth = 0): number => {
    const fb = parent[key] as number;
    const spec = overrides.get(key);
    if (!spec) return fb;
    if (spec.startsWith('$') && depth < 12) {
      const target = canonicalToken(spec);
      if (!target) return fb;
      if (overrides.has(target)) return resolveField(target, depth + 1);
      return parent[target] as number;
    }
    return parseColorInt(spec, fb, false);
  };

  const surface = resolveField('surface');
  let light = luminance(surface) > 0.55;
  if (doc.light !== undefined && doc.light !== null) {
    if (typeof doc.light === 'boolean') light = doc.light;
    else {
      const s = String(doc.light).trim().toLowerCase();
      if (s === 'true' || s === 'yes' || s === 'on' || s === '1') light = true;
      else if (s === 'false' || s === 'no' || s === 'off' || s === '0') light = false;
    }
  }

  const rawDisplay = doc['display-name'] ?? doc['display_name'];
  const displayName =
    rawDisplay && String(rawDisplay).trim()
      ? String(rawDisplay).trim()
      : displayNameFromId(id);

  return {
    id,
    displayName,
    light,
    bg: resolveField('bg'),
    surface,
    surfaceAlt: resolveField('surfaceAlt'),
    elevated: resolveField('elevated'),
    recess: resolveField('recess'),
    sheen: resolveField('sheen'),
    border: resolveField('border'),
    borderStrong: resolveField('borderStrong'),
    borderActive: resolveField('borderActive'),
    divider: resolveField('divider'),
    text: resolveField('text'),
    textSecondary: resolveField('textSecondary'),
    textMuted: resolveField('textMuted'),
    textDim: resolveField('textDim'),
    onAccent: resolveField('onAccent'),
    primary: resolveField('primary'),
    primarySoft: resolveField('primarySoft'),
    success: resolveField('success'),
    gold: resolveField('gold'),
    epic: resolveField('epic'),
    danger: resolveField('danger'),
  };
}
