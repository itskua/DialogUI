import type { StateMap } from './types';
import { lookupStateOrLang } from './dataSources';

const MAX_EXPR_LENGTH = 512;
const MAX_TOKENS = 192;
const MAX_DEPTH = 24;

type TokType =
  | 'NUM'
  | 'STR'
  | 'IDENT'
  | 'BRACE'
  | 'PLUS'
  | 'MINUS'
  | 'STAR'
  | 'SLASH'
  | 'MOD'
  | 'EQ'
  | 'NEQ'
  | 'LT'
  | 'LTE'
  | 'GT'
  | 'GTE'
  | 'AND'
  | 'OR'
  | 'NOT'
  | 'LPAREN'
  | 'RPAREN'
  | 'COMMA';

interface Token {
  type: TokType;
  text: string;
  value: unknown;
}

export function formatExprValue(v: unknown): string {
  if (v == null) return '';
  if (typeof v === 'boolean') return v ? 'true' : 'false';
  if (typeof v === 'number') {
    if (!Number.isFinite(v)) return '0';
    if (Math.abs(v - Math.round(v)) < 1e-9 && Math.abs(v) < 9e15) {
      return String(Math.round(v));
    }
    return Number(v.toFixed(4)).toString();
  }
  return String(v);
}

function isTruthyVal(v: unknown): boolean {
  if (v == null) return false;
  if (typeof v === 'boolean') return v;
  if (typeof v === 'number') return Number.isFinite(v) && v !== 0;
  const s = String(v).trim();
  return s.length > 0 && s.toLowerCase() !== 'false' && s !== '0';
}

function toNum(v: unknown): number {
  if (v == null) return 0;
  if (typeof v === 'number') return Number.isFinite(v) ? v : 0;
  if (typeof v === 'boolean') return v ? 1 : 0;
  const n = Number(String(v).trim());
  return Number.isFinite(n) ? n : 0;
}

function tryNum(v: unknown): number | null {
  if (v == null || typeof v === 'boolean') return null;
  if (typeof v === 'number') return Number.isFinite(v) ? v : null;
  const s = String(v).trim();
  if (!s) return null;
  const n = Number(s);
  return Number.isFinite(n) ? n : null;
}

function valuesEq(a: unknown, b: unknown): boolean {
  const da = tryNum(a);
  const db = tryNum(b);
  if (da !== null && db !== null) return Math.abs(da - db) < 1e-9;
  if (typeof a === 'boolean' && typeof b === 'boolean') return a === b;
  return formatExprValue(a).toLowerCase() === formatExprValue(b).toLowerCase();
}

export function findMatchingBrace(s: string, open: number): number {
  let depth = 0;
  let quote = '';
  for (let i = open; i < s.length; i++) {
    const c = s.charAt(i);
    if (quote) {
      if (c === '\\' && i + 1 < s.length) {
        i++;
        continue;
      }
      if (c === quote) quote = '';
      continue;
    }
    if (c === "'" || c === '"') quote = c;
    else if (c === '{') depth++;
    else if (c === '}') {
      depth--;
      if (depth === 0) return i;
    }
  }
  return -1;
}

function tokenize(expr: string): Token[] {
  const out: Token[] = [];
  const len = expr.length;
  let i = 0;
  while (i < len) {
    const c = expr.charAt(i);
    if (/\s/.test(c)) {
      i++;
      continue;
    }
    let tok: Token;
    if (c === '(') {
      tok = { type: 'LPAREN', text: '(', value: null };
      i++;
    } else if (c === ')') {
      tok = { type: 'RPAREN', text: ')', value: null };
      i++;
    } else if (c === ',') {
      tok = { type: 'COMMA', text: ',', value: null };
      i++;
    } else if (c === '+') {
      tok = { type: 'PLUS', text: '+', value: null };
      i++;
    } else if (c === '-') {
      tok = { type: 'MINUS', text: '-', value: null };
      i++;
    } else if (c === '*') {
      tok = { type: 'STAR', text: '*', value: null };
      i++;
    } else if (c === '/') {
      tok = { type: 'SLASH', text: '/', value: null };
      i++;
    } else if (c === '%') {
      tok = { type: 'MOD', text: '%', value: null };
      i++;
    } else if (c === '=' && expr.charAt(i + 1) === '=') {
      tok = { type: 'EQ', text: '==', value: null };
      i += 2;
    } else if (c === '!' && expr.charAt(i + 1) === '=') {
      tok = { type: 'NEQ', text: '!=', value: null };
      i += 2;
    } else if (c === '!') {
      tok = { type: 'NOT', text: '!', value: null };
      i++;
    } else if (c === '<') {
      if (expr.charAt(i + 1) === '=') {
        tok = { type: 'LTE', text: '<=', value: null };
        i += 2;
      } else {
        tok = { type: 'LT', text: '<', value: null };
        i++;
      }
    } else if (c === '>') {
      if (expr.charAt(i + 1) === '=') {
        tok = { type: 'GTE', text: '>=', value: null };
        i += 2;
      } else {
        tok = { type: 'GT', text: '>', value: null };
        i++;
      }
    } else if (c === '&' && expr.charAt(i + 1) === '&') {
      tok = { type: 'AND', text: '&&', value: null };
      i += 2;
    } else if (c === '|' && expr.charAt(i + 1) === '|') {
      tok = { type: 'OR', text: '||', value: null };
      i += 2;
    } else if (c === "'" || c === '"') {
      const q = c;
      i++;
      let s = '';
      let closed = false;
      while (i < len) {
        const ch = expr.charAt(i++);
        if (ch === '\\' && i < len) s += expr.charAt(i++);
        else if (ch === q) {
          closed = true;
          break;
        } else s += ch;
      }
      if (!closed) throw new Error('Unterminated string literal');
      tok = { type: 'STR', text: s, value: s };
    } else if (c === '{') {
      const close = expr.indexOf('}', i + 1);
      if (close < 0) throw new Error('Unterminated {');
      const key = expr.slice(i + 1, close).trim();
      tok = { type: 'BRACE', text: `{${key}}`, value: key };
      i = close + 1;
    } else if (/[0-9]/.test(c) || (c === '.' && /[0-9]/.test(expr.charAt(i + 1)))) {
      const start = i;
      while (i < len && /[0-9]/.test(expr.charAt(i))) i++;
      if (i < len && expr.charAt(i) === '.') {
        i++;
        while (i < len && /[0-9]/.test(expr.charAt(i))) i++;
      }
      const raw = expr.slice(start, i);
      tok = { type: 'NUM', text: raw, value: parseFloat(raw) };
    } else if (/[a-zA-Z_]/.test(c)) {
      const start = i++;
      while (i < len && /[a-zA-Z0-9_.:]/.test(expr.charAt(i))) i++;
      const raw = expr.slice(start, i);
      tok = { type: 'IDENT', text: raw, value: raw };
    } else {
      throw new Error(`Unexpected char '${c}' in expression`);
    }
    if (out.length >= MAX_TOKENS) throw new Error('Expression exceeds max tokens');
    out.push(tok);
  }
  return out;
}

export function evalExpression(expr: string, state: StateMap | null | undefined): unknown {
  if (!expr || !expr.trim()) return '';
  if (expr.length > MAX_EXPR_LENGTH) throw new Error('Expression too long');
  const tokens = tokenize(expr);
  if (tokens.length === 0) return '';
  const st: StateMap = state ?? {};
  let pos = 0;

  const peek = () => (pos < tokens.length ? tokens[pos] : null);
  const advance = () => tokens[pos++];
  const match = (t: TokType) => {
    if (pos < tokens.length && tokens[pos].type === t) {
      pos++;
      return true;
    }
    return false;
  };

  const checkDepth = (d: number) => {
    if (d > MAX_DEPTH) throw new Error('Max expression depth exceeded');
  };

  const invokeFn = (fn: string, args: unknown[]): unknown => {
    switch (fn) {
      case 'min':
        return args.length ? Math.min(...args.map(toNum)) : 0;
      case 'max':
        return args.length ? Math.max(...args.map(toNum)) : 0;
      case 'clamp': {
        if (args.length < 3) return args.length ? toNum(args[0]) : 0;
        const x = toNum(args[0]);
        let lo = toNum(args[1]);
        let hi = toNum(args[2]);
        if (lo > hi) [lo, hi] = [hi, lo];
        return Math.max(lo, Math.min(hi, x));
      }
      case 'round':
        return args.length ? Math.round(toNum(args[0])) : 0;
      case 'floor':
        return args.length ? Math.floor(toNum(args[0])) : 0;
      case 'ceil':
        return args.length ? Math.ceil(toNum(args[0])) : 0;
      case 'abs':
        return args.length ? Math.abs(toNum(args[0])) : 0;
      case 'if':
        if (args.length < 2) return '';
        return isTruthyVal(args[0]) ? args[1] : args.length >= 3 ? args[2] : '';
      case 'format': {
        if (!args.length) return '0';
        const num = toNum(args[0]);
        const dec = args.length >= 2 ? Math.max(0, Math.min(6, Math.round(toNum(args[1])))) : 2;
        return num.toFixed(dec);
      }
      default:
        throw new Error(`Unknown function: ${fn}`);
    }
  };

  const parseOr = (d: number): unknown => {
    checkDepth(d);
    let left = parseAnd(d);
    while (match('OR')) {
      const right = parseAnd(d);
      left = isTruthyVal(left) || isTruthyVal(right);
    }
    return left;
  };

  const parseAnd = (d: number): unknown => {
    checkDepth(d);
    let left = parseCompare(d);
    while (match('AND')) {
      const right = parseCompare(d);
      left = isTruthyVal(left) && isTruthyVal(right);
    }
    return left;
  };

  const parseCompare = (d: number): unknown => {
    checkDepth(d);
    let left = parseAdd(d);
    while (pos < tokens.length) {
      const t = tokens[pos].type;
      if (t === 'EQ' || t === 'NEQ' || t === 'LT' || t === 'LTE' || t === 'GT' || t === 'GTE') {
        advance();
        const right = parseAdd(d);
        if (t === 'EQ') left = valuesEq(left, right);
        else if (t === 'NEQ') left = !valuesEq(left, right);
        else if (t === 'LT') left = toNum(left) < toNum(right);
        else if (t === 'LTE') left = toNum(left) <= toNum(right);
        else if (t === 'GT') left = toNum(left) > toNum(right);
        else left = toNum(left) >= toNum(right);
      } else {
        break;
      }
    }
    return left;
  };

  const parseAdd = (d: number): unknown => {
    checkDepth(d);
    let left = parseMul(d);
    while (pos < tokens.length) {
      const t = tokens[pos].type;
      if (t === 'PLUS') {
        advance();
        const right = parseMul(d);
        if (typeof left === 'string' || typeof right === 'string') {
          const dl = tryNum(left);
          const dr = tryNum(right);
          left = dl !== null && dr !== null ? dl + dr : formatExprValue(left) + formatExprValue(right);
        } else {
          left = toNum(left) + toNum(right);
        }
      } else if (t === 'MINUS') {
        advance();
        left = toNum(left) - toNum(parseMul(d));
      } else {
        break;
      }
    }
    return left;
  };

  const parseMul = (d: number): unknown => {
    checkDepth(d);
    let left = parseUnary(d);
    while (pos < tokens.length) {
      const t = tokens[pos].type;
      if (t === 'STAR') {
        advance();
        left = toNum(left) * toNum(parseUnary(d));
      } else if (t === 'SLASH') {
        advance();
        const denom = toNum(parseUnary(d));
        left = denom === 0 ? 0 : toNum(left) / denom;
      } else if (t === 'MOD') {
        advance();
        const denom = toNum(parseUnary(d));
        left = denom === 0 ? 0 : toNum(left) % denom;
      } else {
        break;
      }
    }
    return left;
  };

  const parseUnary = (d: number): unknown => {
    checkDepth(d);
    if (match('NOT')) return !isTruthyVal(parseUnary(d + 1));
    if (match('MINUS')) return -toNum(parseUnary(d + 1));
    if (match('PLUS')) return toNum(parseUnary(d + 1));
    return parsePrimary(d);
  };

  const parsePrimary = (d: number): unknown => {
    checkDepth(d);
    const t = peek();
    if (!t) throw new Error('Unexpected end of expression');
    if (match('LPAREN')) {
      const inner = parseOr(d + 1);
      if (!match('RPAREN')) throw new Error("Missing ')'");
      return inner;
    }
    advance();
    if (t.type === 'NUM' || t.type === 'STR') return t.value;
    if (t.type === 'BRACE') {
      const v = lookupStateOrLang(st, String(t.value));
      return v == null ? 0 : v;
    }
    if (t.type === 'IDENT') {
      if (match('LPAREN')) {
        const args: unknown[] = [];
        if (peek() && peek()!.type !== 'RPAREN') {
          args.push(parseOr(d + 1));
          while (match('COMMA')) args.push(parseOr(d + 1));
        }
        if (!match('RPAREN')) throw new Error(`Missing ')' after ${t.text}`);
        return invokeFn(t.text.toLowerCase(), args);
      }
      if (t.text.toLowerCase() === 'true') return true;
      if (t.text.toLowerCase() === 'false') return false;
      const v = lookupStateOrLang(st, t.text);
      return v == null ? 0 : v;
    }
    throw new Error(`Unexpected token '${t.text}'`);
  };

  const res = parseOr(0);
  if (pos < tokens.length) throw new Error(`Trailing token '${tokens[pos].text}'`);
  return res;
}

export function evalExpressionToString(expr: string, state: StateMap | null | undefined): string {
  try {
    return formatExprValue(evalExpression(expr, state));
  } catch {
    return '';
  }
}

export function evalExpressionToBoolean(expr: string, state: StateMap | null | undefined): boolean {
  try {
    return isTruthyVal(evalExpression(expr, state));
  } catch {
    return false;
  }
}
