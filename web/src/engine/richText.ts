import type { ThemePalette } from './types';
import {
  charWidth,
  largeCharWidth,
  measure,
  measureLarge,
  measureMicro,
  microCharAdvance,
  normalizeMicroText,
  normalizeText,
} from './fonts';
import { hasThemeToken, OBSIDIAN_CYAN, resolveThemeToken } from './themes';

export interface RichSpan {
  text: string;
  colorRgb: number;
  bold: boolean;
}

export function hasRichMarkup(text: string | null | undefined): boolean {
  if (!text) return false;
  const lt = text.indexOf('<');
  return lt >= 0 && text.indexOf('>', lt + 1) > lt;
}

interface TagAction {
  setColor: boolean;
  colorRgb: number;
  setBold: boolean;
  bold: boolean;
}

function parseStrictHex(s: string): number {
  let start = -1;
  if (s.charAt(0) === '#') start = 1;
  else if (s.length >= 2 && s.charAt(0) === '0' && (s.charAt(1) === 'x' || s.charAt(1) === 'X')) start = 2;
  if (start < 0 || s.length - start !== 6) return -1;
  let val = 0;
  for (let i = start; i < s.length; i++) {
    const code = s.charCodeAt(i);
    let d = -1;
    if (code >= 48 && code <= 57) d = code - 48;
    else if (code >= 97 && code <= 102) d = code - 87;
    else if (code >= 65 && code <= 70) d = code - 55;
    else return -1;
    val = (val << 4) | d;
  }
  return val & 0xffffff;
}

function classifyTag(inner: string, baseRgb: number, baseBold: boolean, theme: ThemePalette): TagAction | null {
  if (!inner) return null;
  const lower = inner.toLowerCase();
  if (lower === 'b' || lower === 'bold') return { setColor: false, colorRgb: 0, setBold: true, bold: true };
  if (lower === '/b' || lower === '/bold') return { setColor: false, colorRgb: 0, setBold: true, bold: false };
  if (lower === 'reset' || lower === 'r') return { setColor: true, colorRgb: baseRgb, setBold: true, bold: baseBold };
  if (lower === '/color' || lower === '/#') return { setColor: true, colorRgb: baseRgb, setBold: false, bold: false };
  if (inner.charAt(0) === '$') {
    if (!hasThemeToken(inner)) return null;
    return { setColor: true, colorRgb: resolveThemeToken(theme, inner, baseRgb), setBold: false, bold: false };
  }
  const hex = parseStrictHex(inner);
  if (hex >= 0) return { setColor: true, colorRgb: hex, setBold: false, bold: false };
  return null;
}

function appendSpan(list: RichSpan[], text: string, colorRgb: number, bold: boolean): void {
  if (!text) return;
  if (list.length > 0) {
    const prev = list[list.length - 1];
    if (prev.colorRgb === colorRgb && prev.bold === bold) {
      prev.text += text;
      return;
    }
  }
  list.push({ text, colorRgb, bold });
}

export function parseRichSpans(
  text: string,
  baseRgb: number,
  baseBold: boolean,
  theme?: ThemePalette | null
): RichSpan[] {
  if (!text) return [];
  const pal = theme ?? OBSIDIAN_CYAN;
  let curColor = baseRgb & 0xffffff;
  let curBold = baseBold;
  const out: RichSpan[] = [];
  let buf = '';
  let i = 0;

  while (i < text.length) {
    const c = text.charAt(i);
    if (c === '<') {
      const close = text.indexOf('>', i + 1);
      if (close > i + 1) {
        const inner = text.slice(i + 1, close).trim();
        const action = classifyTag(inner, baseRgb & 0xffffff, baseBold, pal);
        if (action) {
          if (buf) {
            appendSpan(out, buf, curColor, curBold);
            buf = '';
          }
          if (action.setColor) curColor = action.colorRgb;
          if (action.setBold) curBold = action.bold;
          i = close + 1;
          continue;
        }
      }
    }
    buf += c;
    i++;
  }
  if (buf) appendSpan(out, buf, curColor, curBold);
  return out;
}

export function sliceRichVisibleChars(spans: RichSpan[], visibleChars: number): RichSpan[] {
  if (!spans.length || visibleChars <= 0) return [];
  const out: RichSpan[] = [];
  let rem = visibleChars;
  for (const s of spans) {
    if (rem <= 0) break;
    if (s.text.length <= rem) {
      out.push({ ...s });
      rem -= s.text.length;
    } else {
      out.push({ text: s.text.slice(0, rem), colorRgb: s.colorRgb, bold: s.bold });
      rem = 0;
    }
  }
  return out;
}

export function normalizeRichSpans(spans: RichSpan[], micro: boolean): RichSpan[] {
  if (!spans.length) return [];
  const out: RichSpan[] = [];
  for (const s of spans) {
    const norm = micro ? normalizeMicroText(s.text) : normalizeText(s.text);
    if (norm) appendSpan(out, norm, s.colorRgb, micro ? false : s.bold);
  }
  return out;
}

function measureSpan(text: string, bold: boolean, micro: boolean, large: boolean): number {
  if (!text) return 0;
  if (micro) return measureMicro(text);
  if (large) return measureLarge(text, bold);
  return measure(text, bold);
}

function advanceOfChar(c: string, bold: boolean, micro: boolean, large: boolean): number {
  if (micro) return microCharAdvance(c);
  if (large) return largeCharWidth(c, bold);
  return charWidth(c, bold);
}

export function measureRichSpans(spans: RichSpan[], micro: boolean, large: boolean): number {
  let total = 0;
  for (const s of spans) total += measureSpan(s.text, s.bold, micro, large);
  return total;
}

export function truncateRichSpans(
  spans: RichSpan[],
  maxWidth: number,
  baseRgb: number,
  baseBold: boolean,
  micro: boolean,
  large: boolean
): RichSpan[] {
  if (!spans.length || maxWidth <= 0) return [];
  const norm = normalizeRichSpans(spans, micro);
  if (!norm.length) return [];
  if (measureRichSpans(norm, micro, large) <= maxWidth) return norm;

  const ellipW = measureSpan('...', !micro && baseBold, micro, large);
  if (ellipW > maxWidth) return [];
  const budget = maxWidth - ellipW;
  const out: RichSpan[] = [];
  let used = 0;
  let lastColor = baseRgb & 0xffffff;
  let lastBold = !micro && baseBold;

  outer: for (const s of norm) {
    let kept = '';
    for (let i = 0; i < s.text.length; i++) {
      const c = s.text.charAt(i);
      const cw = advanceOfChar(c, s.bold, micro, large);
      if (used + cw > budget) {
        if (kept) appendSpan(out, kept, s.colorRgb, s.bold);
        lastColor = s.colorRgb;
        lastBold = s.bold;
        break outer;
      }
      kept += c;
      used += cw;
      lastColor = s.colorRgb;
      lastBold = s.bold;
    }
    if (kept) appendSpan(out, kept, s.colorRgb, s.bold);
  }
  appendSpan(out, '...', lastColor, lastBold);
  return out;
}

function trimTrailingSpaces(line: RichSpan[]): void {
  while (line.length > 0) {
    const last = line[line.length - 1];
    let end = last.text.length;
    while (end > 0 && last.text.charAt(end - 1) === ' ') end--;
    if (end === last.text.length) break;
    if (end === 0) line.pop();
    else {
      last.text = last.text.slice(0, end);
      break;
    }
  }
}

function tokenizeForWrap(spans: RichSpan[], micro: boolean): RichSpan[] {
  const out: RichSpan[] = [];
  for (const s of spans) {
    const bold = !micro && s.bold;
    let word = '';
    const flushWord = () => {
      if (!word) return;
      const norm = micro ? normalizeMicroText(word) : normalizeText(word);
      word = '';
      if (norm) out.push({ text: norm, colorRgb: s.colorRgb, bold });
    };
    for (let i = 0; i < s.text.length; i++) {
      const c = s.text.charAt(i);
      if (c === '\r') continue;
      if (c === '\n') {
        flushWord();
        out.push({ text: '\n', colorRgb: s.colorRgb, bold });
      } else if (c === ' ') {
        flushWord();
        out.push({ text: ' ', colorRgb: s.colorRgb, bold });
      } else {
        word += c;
      }
    }
    flushWord();
  }
  return out;
}

export function wrapRichSpans(spans: RichSpan[], maxWidth: number, micro: boolean, large: boolean): RichSpan[][] {
  if (!spans.length || maxWidth <= 0) return [];
  const lines: RichSpan[][] = [];
  let currentLine: RichSpan[] = [];
  let lineWidth = 0;
  const tokens = tokenizeForWrap(spans, micro);

  for (const tok of tokens) {
    const t = tok.text;
    if (t === '\n') {
      trimTrailingSpaces(currentLine);
      lines.push(currentLine);
      currentLine = [];
      lineWidth = 0;
      continue;
    }
    const isSpace = t === ' ';
    const tw = measureSpan(t, tok.bold, micro, large);
    if (isSpace) {
      if (currentLine.length === 0) continue;
      if (lineWidth + tw <= maxWidth) {
        appendSpan(currentLine, t, tok.colorRgb, tok.bold);
        lineWidth += tw;
      } else {
        trimTrailingSpaces(currentLine);
        lines.push(currentLine);
        currentLine = [];
        lineWidth = 0;
      }
      continue;
    }
    if (lineWidth + tw <= maxWidth) {
      appendSpan(currentLine, t, tok.colorRgb, tok.bold);
      lineWidth += tw;
    } else if (tw <= maxWidth) {
      if (currentLine.length > 0) {
        trimTrailingSpaces(currentLine);
        lines.push(currentLine);
        currentLine = [];
        lineWidth = 0;
      }
      appendSpan(currentLine, t, tok.colorRgb, tok.bold);
      lineWidth = tw;
    } else {
      if (currentLine.length > 0) {
        trimTrailingSpaces(currentLine);
        lines.push(currentLine);
        currentLine = [];
        lineWidth = 0;
      }
      let chunk = '';
      let chunkW = 0;
      for (let i = 0; i < t.length; i++) {
        const ch = t.charAt(i);
        const cw = advanceOfChar(ch, tok.bold, micro, large);
        if (chunkW > 0 && chunkW + cw > maxWidth) {
          appendSpan(currentLine, chunk, tok.colorRgb, tok.bold);
          lines.push(currentLine);
          currentLine = [];
          chunk = '';
          chunkW = 0;
        }
        chunk += ch;
        chunkW += cw;
      }
      if (chunk) {
        appendSpan(currentLine, chunk, tok.colorRgb, tok.bold);
        lineWidth = chunkW;
      }
    }
  }
  trimTrailingSpaces(currentLine);
  if (currentLine.length > 0 || lines.length === 0) {
    lines.push(currentLine);
  }
  return lines;
}
