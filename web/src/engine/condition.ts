import type { StateMap } from './types';
import { evalExpression, evalExpressionToBoolean, findMatchingBrace } from './expressions';
import { lookupStateOrLang } from './dataSources';

export const MAX_EXPR_LENGTH = 512;
export const MAX_TOKENS = 128;
export const MAX_AST_DEPTH = 16;

export type PapiResolver = (raw: string) => string;

type TokenType =
  | 'LPAREN'
  | 'RPAREN'
  | 'OR'
  | 'AND'
  | 'NOT'
  | 'OP'
  | 'IDENT'
  | 'STRING'
  | 'NUMBER'
  | 'BRACE'
  | 'PAPI';

interface Token {
  type: TokenType;
  text: string;
  value: unknown;
}

type CompareOp = '==' | '!=' | '<' | '<=' | '>' | '>=';

type Operand =
  | { kind: 'state'; key: string; brace: boolean }
  | { kind: 'literal'; value: unknown }
  | { kind: 'papi'; raw: string }
  | { kind: 'expr'; expr: string };

type AstNode =
  | { kind: 'or'; terms: AstNode[] }
  | { kind: 'and'; terms: AstNode[] }
  | { kind: 'not'; inner: AstNode }
  | { kind: 'compare'; lhs: Operand; op: CompareOp; rhs: Operand }
  | { kind: 'truthy'; operand: Operand }
  | { kind: 'expr'; expr: string };

function resolveOperand(op: Operand, state: StateMap | null | undefined, papi?: PapiResolver): unknown {
  if (op.kind === 'expr') {
    const resolved = papi && op.expr.includes('%') ? papi(op.expr) : op.expr;
    try {
      return evalExpression(resolved, state);
    } catch {
      return '';
    }
  }
  if (op.kind === 'state') {
    const v = lookupStateOrLang(state, op.key);
    if (v == null && op.brace) return '';
    return v ?? null;
  }
  if (op.kind === 'literal') {
    if (typeof op.value === 'string' && papi && op.value.includes('%')) {
      return papi(op.value);
    }
    return op.value;
  }
  return papi ? papi(op.raw) : op.raw;
}

export function isTruthy(v: unknown): boolean {
  if (v == null) return false;
  if (typeof v === 'boolean') return v;
  if (typeof v === 'number') return Number.isFinite(v) && v !== 0;
  if (Array.isArray(v)) return v.length > 0;
  if (typeof v === 'object') return Object.keys(v).length > 0;
  const s = String(v).trim();
  if (!s) return false;
  if (s.toLowerCase() === 'false' || s === '0') return false;
  return true;
}

function looksNumeric(s: string): boolean {
  const trimmed = s.trim();
  if (!trimmed) return false;
  const c = trimmed.charAt(0);
  return (c >= '0' && c <= '9') || c === '-' || c === '+' || c === '.';
}

function toFiniteDouble(v: unknown): number | null {
  if (v == null) return null;
  if (typeof v === 'number') return Number.isFinite(v) ? v : null;
  if (typeof v === 'boolean') return null;
  const s = String(v);
  if (!looksNumeric(s)) return null;
  const trimmed = s.trim();
  if (!trimmed) return null;
  const n = Number(trimmed);
  return Number.isFinite(n) ? n : null;
}

function valueToString(v: unknown): string {
  if (v == null) return '';
  if (typeof v === 'string') return v;
  if (typeof v === 'number' && Number.isFinite(v) && Math.abs(v) < 9e15 && v === Math.trunc(v)) {
    return String(Math.trunc(v));
  }
  return String(v);
}

function valuesEqual(lhs: unknown, rhs: unknown): boolean {
  if (typeof lhs === 'string' && typeof rhs === 'string') {
    if (!looksNumeric(lhs) || !looksNumeric(rhs)) {
      return lhs.toLowerCase() === rhs.toLowerCase();
    }
  }
  if (typeof lhs === 'number' && typeof rhs === 'number') {
    if (Number.isFinite(lhs) && Number.isFinite(rhs)) return lhs === rhs;
  }
  if (typeof lhs === 'boolean') {
    if (typeof rhs === 'boolean') return lhs === rhs;
    const rs = rhs == null ? '' : String(rhs);
    if (rs.toLowerCase() === 'true') return lhs;
    if (rs.toLowerCase() === 'false') return !lhs;
    return false;
  }
  const ld = toFiniteDouble(lhs);
  if (ld !== null) {
    const rd = toFiniteDouble(rhs);
    if (rd !== null) return ld === rd;
  }
  return valueToString(lhs).toLowerCase() === valueToString(rhs).toLowerCase();
}

function evalNode(node: AstNode, state: StateMap | null | undefined, papi?: PapiResolver): boolean {
  switch (node.kind) {
    case 'expr': {
      const resolved = papi && node.expr.includes('%') ? papi(node.expr) : node.expr;
      return evalExpressionToBoolean(resolved, state);
    }
    case 'or':
      return node.terms.some((t) => evalNode(t, state, papi));
    case 'and':
      return node.terms.every((t) => evalNode(t, state, papi));
    case 'not':
      return !evalNode(node.inner, state, papi);
    case 'truthy':
      return isTruthy(resolveOperand(node.operand, state, papi));
    case 'compare': {
      const left = resolveOperand(node.lhs, state, papi);
      const right = resolveOperand(node.rhs, state, papi);
      if (node.op === '==') return valuesEqual(left, right);
      if (node.op === '!=') return !valuesEqual(left, right);
      const a = toFiniteDouble(left);
      const b = toFiniteDouble(right);
      if (a === null || b === null) return false;
      if (node.op === '<') return a < b;
      if (node.op === '<=') return a <= b;
      if (node.op === '>') return a > b;
      return a >= b;
    }
  }
}

function isIdentStart(c: string): boolean {
  return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c === '_';
}

function isIdentChar(c: string): boolean {
  return isIdentStart(c) || (c >= '0' && c <= '9') || c === '.' || c === '-' || c === ':';
}

function isDigit(c: string): boolean {
  return c >= '0' && c <= '9';
}

function tokenize(expr: string): Token[] {
  const tokens: Token[] = [];
  const len = expr.length;
  let i = 0;
  while (i < len) {
    const c = expr.charAt(i);
    if (/\s/.test(c)) {
      i++;
      continue;
    }
    let token: Token;
    if (c === '(') {
      token = { type: 'LPAREN', text: '(', value: null };
      i++;
    } else if (c === ')') {
      token = { type: 'RPAREN', text: ')', value: null };
      i++;
    } else if (c === '|') {
      if (i + 1 < len && expr.charAt(i + 1) === '|') {
        token = { type: 'OR', text: '||', value: null };
        i += 2;
      } else {
        throw new Error(`Unexpected character '|' in condition: ${expr}`);
      }
    } else if (c === '&') {
      if (i + 1 < len && expr.charAt(i + 1) === '&') {
        token = { type: 'AND', text: '&&', value: null };
        i += 2;
      } else {
        throw new Error(`Unexpected character '&' in condition: ${expr}`);
      }
    } else if (c === '=') {
      if (i + 1 < len && expr.charAt(i + 1) === '=') {
        token = { type: 'OP', text: '==', value: null };
        i += 2;
      } else {
        throw new Error(`Unexpected character '=' in condition: ${expr}`);
      }
    } else if (c === '!' && i + 1 < len && expr.charAt(i + 1) === '=') {
      token = { type: 'OP', text: '!=', value: null };
      i += 2;
    } else if (c === '!') {
      token = { type: 'NOT', text: '!', value: null };
      i++;
    } else if (c === '<' || c === '>') {
      if (i + 1 < len && expr.charAt(i + 1) === '=') {
        token = { type: 'OP', text: c + '=', value: null };
        i += 2;
      } else {
        token = { type: 'OP', text: c, value: null };
        i++;
      }
    } else if (c === "'" || c === '"') {
      const quote = c;
      i++;
      let sb = '';
      let closed = false;
      while (i < len) {
        const ch = expr.charAt(i++);
        if (ch === '\\') {
          if (i >= len) throw new Error(`Unterminated string literal in condition: ${expr}`);
          sb += expr.charAt(i++);
        } else if (ch === quote) {
          closed = true;
          break;
        } else {
          sb += ch;
        }
      }
      if (!closed) throw new Error(`Unterminated string literal in condition: ${expr}`);
      token = { type: 'STRING', text: sb, value: sb };
    } else if (c === '{') {
      if (i + 1 < len && expr.charAt(i + 1) === '=') {
        const close = findMatchingBrace(expr, i);
        if (close < 0) throw new Error(`Unterminated expression '{=' in condition: ${expr}`);
        const inner = expr.slice(i + 2, close).trim();
        token = { type: 'BRACE', text: expr.slice(i, close + 1), value: '=' + inner };
        i = close + 1;
      } else {
        const close = expr.indexOf('}', i + 1);
        if (close < 0) throw new Error(`Unterminated placeholder '{' in condition: ${expr}`);
        const key = expr.slice(i + 1, close);
        token = { type: 'BRACE', text: `{${key}}`, value: key };
        i = close + 1;
      }
    } else if (c === '%') {
      const close = expr.indexOf('%', i + 1);
      if (close < 0) {
        const raw = expr.slice(i);
        token = { type: 'PAPI', text: raw, value: raw };
        i = len;
      } else {
        const raw = expr.slice(i, close + 1);
        token = { type: 'PAPI', text: raw, value: raw };
        i = close + 1;
      }
    } else if (isDigit(c) || ((c === '-' || c === '+') && i + 1 < len && isDigit(expr.charAt(i + 1)))) {
      const start = i;
      if (c === '-' || c === '+') i++;
      while (i < len && isDigit(expr.charAt(i))) i++;
      if (i < len && expr.charAt(i) === '.') {
        i++;
        while (i < len && isDigit(expr.charAt(i))) i++;
      }
      const raw = expr.slice(start, i);
      const val = Number(raw);
      if (!Number.isFinite(val)) throw new Error(`Non-finite number '${raw}' in condition: ${expr}`);
      token = { type: 'NUMBER', text: raw, value: val };
    } else if (isIdentStart(c)) {
      const start = i;
      i++;
      while (i < len && isIdentChar(expr.charAt(i))) i++;
      const raw = expr.slice(start, i);
      token = { type: 'IDENT', text: raw, value: raw };
    } else {
      throw new Error(`Unexpected character '${c}' in condition: ${expr}`);
    }
    if (tokens.length >= MAX_TOKENS) {
      throw new Error(`Condition expression exceeds max token count ${MAX_TOKENS}`);
    }
    tokens.push(token);
  }
  return tokens;
}

class Parser {
  private index = 0;
  constructor(private readonly tokens: Token[]) {}

  atEnd(): boolean {
    return this.index >= this.tokens.length;
  }
  peek(): Token | null {
    return this.atEnd() ? null : this.tokens[this.index];
  }
  advance(): Token {
    return this.tokens[this.index++];
  }
  match(type: TokenType): boolean {
    if (!this.atEnd() && this.tokens[this.index].type === type) {
      this.index++;
      return true;
    }
    return false;
  }
  checkDepth(depth: number): void {
    if (depth > MAX_AST_DEPTH) {
      throw new Error(`Condition expression exceeds max nesting depth ${MAX_AST_DEPTH}`);
    }
  }
  parseOr(depth: number): AstNode {
    this.checkDepth(depth);
    const terms: AstNode[] = [this.parseAnd(depth)];
    while (this.match('OR')) terms.push(this.parseAnd(depth));
    return terms.length === 1 ? terms[0] : { kind: 'or', terms };
  }
  parseAnd(depth: number): AstNode {
    this.checkDepth(depth);
    const terms: AstNode[] = [this.parseUnary(depth)];
    while (this.match('AND')) terms.push(this.parseUnary(depth));
    return terms.length === 1 ? terms[0] : { kind: 'and', terms };
  }
  parseUnary(depth: number): AstNode {
    this.checkDepth(depth);
    if (this.match('NOT')) return { kind: 'not', inner: this.parseUnary(depth + 1) };
    return this.parsePrimary(depth);
  }
  parsePrimary(depth: number): AstNode {
    this.checkDepth(depth);
    const t = this.peek();
    if (!t) throw new Error('Unexpected end of condition expression');
    if (t.type === 'LPAREN') {
      this.advance();
      if (this.peek()?.type === 'RPAREN') {
        throw new Error('Empty parentheses in condition expression');
      }
      const inner = this.parseOr(depth + 1);
      if (!this.match('RPAREN')) {
        throw new Error('Unbalanced parentheses in condition expression');
      }
      return inner;
    }
    if (!this.isOperandStart(t)) {
      throw new Error(`Unexpected token '${t.text}' in condition expression`);
    }
    const first = this.parseOperand(false);
    const next = this.peek();
    if (next && next.type === 'OP') {
      this.advance();
      const op = next.text as CompareOp;
      const rhsTok = this.peek();
      if (!rhsTok || !this.isOperandStart(rhsTok)) {
        throw new Error(`Expected right operand after '${next.text}' in condition expression`);
      }
      const second = this.parseOperand(true);
      return { kind: 'compare', lhs: first, op, rhs: second };
    }
    return { kind: 'truthy', operand: first };
  }
  isOperandStart(t: Token | null): boolean {
    if (!t) return false;
    return (
      t.type === 'IDENT' ||
      t.type === 'STRING' ||
      t.type === 'NUMBER' ||
      t.type === 'BRACE' ||
      t.type === 'PAPI'
    );
  }
  parseOperand(rhs: boolean): Operand {
    const t = this.advance();
    switch (t.type) {
      case 'IDENT': {
        const lower = t.text.toLowerCase();
        if (lower === 'true' || lower === 'false') {
          return { kind: 'literal', value: lower };
        }
        return rhs ? { kind: 'literal', value: t.text } : { kind: 'state', key: t.text, brace: false };
      }
      case 'STRING':
      case 'NUMBER':
        return { kind: 'literal', value: t.value };
      case 'BRACE': {
        const rawKey = String(t.value);
        if (rawKey.startsWith('=')) return { kind: 'expr', expr: rawKey.slice(1).trim() };
        return { kind: 'state', key: rawKey, brace: true };
      }
      case 'PAPI':
        return { kind: 'papi', raw: String(t.value) };
      default:
        throw new Error(`Expected operand but found '${t.text}' in condition expression`);
    }
  }
}

export class Condition {
  private constructor(
    private readonly root: AstNode,
    public readonly source: string
  ) {}

  static parse(expr: string | null | undefined): Condition | null {
    if (expr == null) return null;
    const s = String(expr);
    if (!s.trim()) return null;
    if (s.length > MAX_EXPR_LENGTH) {
      throw new Error(`Condition expression exceeds max length ${MAX_EXPR_LENGTH}: ${s.length}`);
    }
    const trimmed = s.trim();
    if (trimmed.startsWith('{=') && findMatchingBrace(trimmed, 0) === trimmed.length - 1) {
      return new Condition({ kind: 'expr', expr: trimmed.slice(2, -1).trim() }, s);
    }
    const tokens = tokenize(s);
    if (tokens.length === 0) return null;
    const parser = new Parser(tokens);
    const root = parser.parseOr(0);
    if (!parser.atEnd()) {
      throw new Error(`Unexpected trailing token '${parser.peek()?.text}' in condition: ${s}`);
    }
    return new Condition(root, s);
  }

  test(state: StateMap | null | undefined, papi?: PapiResolver): boolean {
    return evalNode(this.root, state, papi);
  }
}
