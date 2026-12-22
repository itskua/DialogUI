import type { LiveMockContext, StateMap, ThemePalette } from './types';
import { isTokenRef, parseColorInt, resolveThemeColor, resolveThemeToken, themeFromState } from './themes';
import type { PapiResolver } from './condition';
import { evalExpressionToString, findMatchingBrace } from './expressions';
import { lookupStateOrLang } from './dataSources';

export function resolvePlaceholders(expr: string | null | undefined, state: StateMap | null | undefined): string {
  if (!expr) return '';
  if (!expr.includes('{')) return expr;
  const st = state ?? {};
  const len = expr.length;
  if (
    !expr.includes('{=') &&
    len > 2 &&
    expr.charAt(0) === '{' &&
    expr.indexOf('}', 1) === len - 1 &&
    expr.indexOf('{', 1) < 0
  ) {
    const v = lookupStateOrLang(st, expr.slice(1, len - 1));
    return v == null ? '' : String(v);
  }
  let out = '';
  let i = 0;
  while (i < len) {
    const o = expr.indexOf('{', i);
    if (o < 0) {
      out += expr.slice(i);
      break;
    }
    out += expr.slice(i, o);
    if (o + 1 < len && expr.charAt(o + 1) === '=') {
      const cl = findMatchingBrace(expr, o);
      if (cl < 0) {
        out += expr.slice(o);
        break;
      }
      out += evalExpressionToString(expr.slice(o + 2, cl).trim(), st);
      i = cl + 1;
    } else {
      const cl = expr.indexOf('}', o + 1);
      if (cl < 0) {
        out += expr.slice(o);
        break;
      }
      const v = lookupStateOrLang(st, expr.slice(o + 1, cl));
      if (v != null) out += String(v);
      i = cl + 1;
    }
  }
  return out;
}

export function resolvePreservingInputs(expr: string | null | undefined, state: StateMap | null | undefined): string {
  if (!expr) return '';
  if (!expr.includes('{')) return expr;
  let out = '';
  let i = 0;
  while (i < expr.length) {
    const o = expr.indexOf('{', i);
    if (o < 0) {
      out += expr.slice(i);
      break;
    }
    out += expr.slice(i, o);
    const cl = expr.indexOf('}', o + 1);
    if (cl < 0) {
      out += expr.slice(o);
      break;
    }
    const key = expr.slice(o + 1, cl);
    const v = lookupStateOrLang(state, key);
    if (v != null) out += String(v);
    else if (key.startsWith('input.')) out += expr.slice(o, cl + 1);
    i = cl + 1;
  }
  return out;
}

export function makePapiResolver(mock?: LiveMockContext): PapiResolver {
  return (raw: string) => {
    if (!raw || !raw.includes('%') || !mock) return raw;
    return raw.replace(/%([^%\s]+)%/g, (match, token) => {
      if (token in mock.papi) return mock.papi[token];
      if (token === 'player_name') return mock.player;
      if (token === 'player_ping') return String(mock.ping);
      if (token === 'server_online') return String(mock.online);
      if (token === 'player_world') return mock.world;
      if (token === 'player_x') return String(mock.x);
      if (token === 'player_y') return String(mock.y);
      if (token === 'player_z') return String(mock.z);
      if (token === 'player_biome') return mock.biome;
      return match;
    });
  };
}

export function applyPapi(text: string, papi?: PapiResolver): string {
  if (!text || !papi || !text.includes('%')) return text;
  return papi(text);
}

/** Pre-parsed Val matching YamlMenu.Val (kind: 0=str, 1=int, 2=color, 3=bool). */
export class Val {
  readonly raw: string;
  readonly key: string | null;
  readonly dyn: boolean;
  readonly intVal: number;
  readonly boolVal: boolean;
  readonly themeToken: string | null;

  private constructor(
    raw: string,
    key: string | null,
    dyn: boolean,
    intVal: number,
    boolVal: boolean,
    themeToken: string | null
  ) {
    this.raw = raw;
    this.key = key;
    this.dyn = dyn;
    this.intVal = intVal;
    this.boolVal = boolVal;
    this.themeToken = themeToken;
  }

  static of(rawIn: unknown, kind: 0 | 1 | 2 | 3, defInt: number, defBool: boolean): Val {
    const raw = rawIn == null ? '' : String(rawIn);
    const key =
      raw.length > 2 &&
      raw.charAt(0) === '{' &&
      raw.indexOf('}', 1) === raw.length - 1 &&
      raw.indexOf('{', 1) < 0
        ? raw.slice(1, -1)
        : null;
    const dyn = key !== null || raw.includes('{');
    if (dyn || kind === 0) {
      return new Val(raw, key, dyn, defInt, defBool, null);
    }
    if (kind === 1) {
      const parsed = parseInt(raw.trim(), 10);
      return new Val(raw, null, false, Number.isFinite(parsed) ? parsed : defInt, false, null);
    }
    if (kind === 2) {
      if (isTokenRef(raw)) {
        return new Val(raw, null, false, defInt & 0xffffff, false, raw.trim());
      }
      return new Val(raw, null, false, parseColorInt(raw, defInt, false), false, null);
    }
    const trimmed = raw.trim().toLowerCase();
    const b = trimmed ? trimmed === 'true' : defBool;
    return new Val(raw, null, false, 0, b, null);
  }

  static str(raw: unknown): Val {
    return Val.of(raw ?? '', 0, 0, false);
  }

  static int(raw: unknown, def: number): Val {
    return Val.of(raw ?? String(def), 1, def, false);
  }

  static col(raw: unknown, defRgb: number): Val {
    return Val.of(raw ?? `#${(defRgb & 0xffffff).toString(16).padStart(6, '0')}`, 2, defRgb & 0xffffff, false);
  }

  static bool(raw: unknown, def: boolean): Val {
    return Val.of(raw ?? String(def), 3, 0, def);
  }

  asStr(state: StateMap | null | undefined): string {
    if (!this.dyn) return this.raw;
    if (this.raw.includes('{=')) return resolvePlaceholders(this.raw, state);
    if (this.key !== null) {
      const v = lookupStateOrLang(state, this.key);
      return v == null ? '' : String(v);
    }
    return resolvePlaceholders(this.raw, state);
  }

  asInt(state: StateMap | null | undefined): number {
    if (!this.dyn) return this.intVal;
    if (this.key !== null && !this.key.startsWith('=') && state && typeof state[this.key] === 'number') {
      return Math.trunc(state[this.key] as number);
    }
    const raw = this.asStr(state).trim();
    const n = Number(raw);
    return Number.isFinite(n) && raw !== '' ? Math.round(n) : this.intVal;
  }

  asCol(state: StateMap | null | undefined, customThemes?: Map<string, ThemePalette>): number {
    const theme = themeFromState(state, customThemes);
    if (this.themeToken !== null) {
      return resolveThemeToken(theme, this.themeToken, this.intVal);
    }
    if (!this.dyn) return this.intVal;
    if (this.key !== null && state && typeof state[this.key] === 'number') {
      return (state[this.key] as number) & 0xffffff;
    }
    return resolveThemeColor(theme, this.asStr(state), this.intVal);
  }

  asBool(state: StateMap | null | undefined, papi?: PapiResolver): boolean {
    if (!this.dyn) return this.boolVal;
    if (this.key !== null && state && typeof state[this.key] === 'boolean') {
      return state[this.key] as boolean;
    }
    const s = applyPapi(this.asStr(state), papi).trim().toLowerCase();
    return s ? s === 'true' : this.boolVal;
  }
}

export function stripMiniMessage(text: string): string {
  return text.replace(/<\/?[a-zA-Z0-9_#:,-]+>/g, '');
}
