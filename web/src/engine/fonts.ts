export const LINE_HEIGHT = 9;
export const MICRO_SPACE = 3;
export const LARGE_HEIGHT = 16;
export const LARGE_SPACE = 8;

const ASCII_ADV = [
  4, 2, 4, 6, 6, 6, 6, 2, 4, 4, 4, 6, 2, 6, 2, 6,
  6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 2, 2, 5, 6, 5, 6,
  7, 6, 6, 6, 6, 6, 6, 6, 6, 4, 6, 6, 6, 6, 6, 6,
  6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 4, 6, 4, 6, 6,
  3, 6, 6, 6, 6, 6, 5, 6, 6, 2, 6, 5, 3, 6, 6, 6,
  6, 6, 6, 6, 4, 6, 6, 6, 6, 6, 6, 4, 2, 4, 7,
];

export const MICRO_CHARS = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789+-/%:.,!?()[]|\'"&·★☆◀▶<>';

/** Exact per-glyph pixel advances extracted from dialogui/src/main/resources/assets/micro_caps.png. */
const MICRO_ADV: Record<string, number> = {
  ' ': MICRO_SPACE,
  '0': 5, '1': 4, '2': 5, '3': 5, '4': 5, '5': 5, '6': 5, '7': 5, '8': 5, '9': 5,
  A: 5, B: 5, C: 5, D: 5, E: 5, F: 5, G: 5, H: 5, I: 4, J: 5, K: 5, L: 5, M: 6,
  N: 5, O: 5, P: 5, Q: 5, R: 5, S: 5, T: 4, U: 5, V: 5, W: 6, X: 5, Y: 6, Z: 5,
  '+': 4, '-': 4, '/': 5, '%': 5, ':': 2, '.': 2, ',': 3, '!': 2, '?': 4,
  '(': 3, ')': 3, '[': 3, ']': 3, '|': 2, "'": 2, '"': 4, '&': 5,
  '·': 2, '★': 6, '☆': 6, '◀': 4, '▶': 4, '<': 4, '>': 4,
};

/** Exact extended symbol and Latin-1 advances matching ExtendedGlyphSheet.java. */
const EXT_SYMBOL_ADV: Record<string, number> = {
  '★': 8, '☆': 8, '♥': 8, '⚡': 7, '✓': 8, '✗': 8,
  '→': 8, '←': 8, '▲': 8, '▼': 8, '♦': 8, '⚔': 8,
  '⚙': 8, '⛨': 8, '◀': 6, '▶': 6, '€': 7, '™': 8,
  '¡': 4, '¢': 6, '£': 6, '¥': 6, '©': 7, '®': 7, '°': 4, '±': 6, '¿': 6,
};

export function isExtendedGlyph(ch: string): boolean {
  if (!ch) return false;
  if (ch in EXT_SYMBOL_ADV) return true;
  const code = ch.charCodeAt(0);
  return code >= 0x00c0 && code <= 0x00ff;
}

export function extendedGlyphAdvance(ch: string): number {
  if (ch in EXT_SYMBOL_ADV) return EXT_SYMBOL_ADV[ch];
  const code = ch.charCodeAt(0);
  if (code >= 0x00c0 && code <= 0x00ff) {
    if ('ÌÍÎÏìíîï'.includes(ch)) return 4;
    if (ch === 'Æ' || ch === 'æ') return 7;
    return 6;
  }
  return 6;
}

export function normalizeTextChar(ch: string): string {
  const code = ch.charCodeAt(0);
  if ((code >= 32 && code <= 126) || code === 0x2219) return ch;
  if (code < 32 || code === 127) return '';
  if (code === 0x00b7 || code === 0x2022) return '\u2219';
  if (isExtendedGlyph(ch)) return ch;
  switch (code) {
    case 0x2014:
    case 0x2013:
      return '-';
    case 0x2018:
    case 0x2019:
      return "'";
    case 0x201c:
    case 0x201d:
      return '"';
    default:
      return '?';
  }
}

export function normalizeText(text: string | null | undefined): string {
  if (!text) return '';
  const src = text.includes('\uD83D\uDEE1') ? text.replace(/\uD83D\uDEE1/g, '\u26E8') : text;
  let out = '';
  for (let i = 0; i < src.length; i++) {
    out += normalizeTextChar(src.charAt(i));
  }
  return out;
}

export function normalizeMicroChar(ch: string): string {
  let code = ch.charCodeAt(0);
  if (code < 32 || code === 127) return '';
  if (code >= 97 && code <= 122) {
    code -= 32;
    ch = String.fromCharCode(code);
  }
  if (code < 128) {
    return MICRO_ADV[ch] ? ch : ' ';
  }
  switch (code) {
    case 0x00b7:
    case 0x2022:
    case 0x2219:
      return '\u00b7';
    case 0x2014:
    case 0x2013:
      return '-';
    case 0x2605:
    case 0x2606:
    case 0x25c0:
    case 0x25b6:
      return ch;
    default:
      return ' ';
  }
}

export function normalizeMicroText(text: string | null | undefined): string {
  if (!text) return '';
  let out = '';
  for (let i = 0; i < text.length; i++) {
    out += normalizeMicroChar(text.charAt(i));
  }
  return out;
}

export function charWidth(ch: string, bold: boolean): number {
  const m = normalizeTextChar(ch);
  if (!m) return 0;
  const code = m.charCodeAt(0);
  const base =
    code >= 32 && code <= 126
      ? ASCII_ADV[code - 32]
      : isExtendedGlyph(m)
        ? extendedGlyphAdvance(m)
        : 2;
  return bold && m !== ' ' ? base + 1 : base;
}

export function largeCharWidth(ch: string, bold: boolean): number {
  const m = normalizeTextChar(ch);
  if (!m) return 0;
  if (m === ' ') return LARGE_SPACE;
  const code = m.charCodeAt(0);
  const base =
    code >= 32 && code <= 126
      ? (ASCII_ADV[code - 32] - 1) * 2 + 1
      : isExtendedGlyph(m)
        ? (extendedGlyphAdvance(m) - 1) * 2 + 1
        : 3;
  return bold ? base + 1 : base;
}

export function microCharAdvance(ch: string): number {
  const n = normalizeMicroChar(ch);
  if (!n) return 0;
  const code = n.charCodeAt(0);
  if (code < 128) return MICRO_ADV[n] ?? MICRO_SPACE;
  if (n === '\u00b7') return 2;
  if (n === '\u2605' || n === '\u2606') return 6;
  return 4;
}

export function measure(text: string | null | undefined, bold: boolean): number {
  if (!text) return 0;
  let w = 0;
  for (let i = 0; i < text.length; i++) w += charWidth(text.charAt(i), bold);
  return w;
}

export function measureLarge(text: string | null | undefined, bold: boolean): number {
  if (!text) return 0;
  let w = 0;
  for (let i = 0; i < text.length; i++) w += largeCharWidth(text.charAt(i), bold);
  return w;
}

export function measureMicro(text: string | null | undefined): number {
  if (!text) return 0;
  let w = 0;
  for (let i = 0; i < text.length; i++) w += microCharAdvance(text.charAt(i));
  return w;
}

export function truncate(text: string | null | undefined, maxWidth: number, bold: boolean): string {
  if (maxWidth <= 0) return '';
  const s = normalizeText(text);
  if (measure(s, bold) <= maxWidth) return s;
  const ell = measure('..', bold);
  const limit = ell <= maxWidth ? maxWidth - ell : maxWidth;
  let w = 0;
  let out = '';
  for (let i = 0; i < s.length; i++) {
    const cw = charWidth(s.charAt(i), bold);
    if (w + cw > limit) break;
    out += s.charAt(i);
    w += cw;
  }
  return ell <= maxWidth ? out + '..' : out;
}

export function truncateLarge(text: string | null | undefined, maxWidth: number, bold: boolean): string {
  if (maxWidth <= 0) return '';
  const s = normalizeText(text);
  if (measureLarge(s, bold) <= maxWidth) return s;
  const ell = measureLarge('..', bold);
  const limit = ell <= maxWidth ? maxWidth - ell : maxWidth;
  let w = 0;
  let out = '';
  for (let i = 0; i < s.length; i++) {
    const cw = largeCharWidth(s.charAt(i), bold);
    if (w + cw > limit) break;
    out += s.charAt(i);
    w += cw;
  }
  return ell <= maxWidth ? out + '..' : out;
}

export function truncateMicro(text: string | null | undefined, maxWidth: number): string {
  if (maxWidth <= 0) return '';
  const s = normalizeMicroText(text);
  if (measureMicro(s) <= maxWidth) return s;
  const ell = measureMicro('..');
  const limit = ell <= maxWidth ? maxWidth - ell : maxWidth;
  let w = 0;
  let out = '';
  for (let i = 0; i < s.length; i++) {
    const cw = microCharAdvance(s.charAt(i));
    if (w + cw > limit) break;
    out += s.charAt(i);
    w += cw;
  }
  return ell <= maxWidth ? out + '..' : out;
}

function wrapGeneric(
  text: string | null | undefined,
  maxWidth: number,
  spaceW: number,
  normalizeFn: (s: string) => string,
  measureFn: (s: string) => number,
  charWFn: (c: string) => number
): string[] {
  if (maxWidth <= 0 || text == null) return [];
  const lines: string[] = [];
  const paragraphs = text.split('\n');
  for (const rawP of paragraphs) {
    const p = normalizeFn(rawP).trim();
    if (!p) {
      lines.push('');
      continue;
    }
    let cur = '';
    let curW = 0;
    const plen = p.length;
    let wi = 0;
    while (wi < plen) {
      while (wi < plen && p.charAt(wi) === ' ') wi++;
      if (wi >= plen) break;
      let wend = wi;
      while (wend < plen && p.charAt(wend) !== ' ') wend++;
      const word = p.slice(wi, wend);
      wi = wend;
      const ww = measureFn(word);
      if (cur && curW + spaceW + ww <= maxWidth) {
        cur += ' ' + word;
        curW += spaceW + ww;
        continue;
      }
      if (cur) {
        lines.push(cur);
        cur = '';
        curW = 0;
      }
      if (ww <= maxWidth) {
        cur = word;
        curW = ww;
        continue;
      }
      for (let i = 0; i < word.length; i++) {
        const ch = word.charAt(i);
        const cw = charWFn(ch);
        if (cur && curW + cw > maxWidth) {
          lines.push(cur);
          cur = '';
          curW = 0;
        }
        cur += ch;
        curW += cw;
      }
    }
    if (cur) lines.push(cur);
  }
  return lines;
}

export function wrap(text: string | null | undefined, maxWidth: number, bold: boolean): string[] {
  return wrapGeneric(
    text,
    maxWidth,
    4,
    normalizeText,
    (s) => measure(s, bold),
    (c) => charWidth(c, bold)
  );
}

export function wrapLarge(text: string | null | undefined, maxWidth: number, bold: boolean): string[] {
  return wrapGeneric(
    text,
    maxWidth,
    LARGE_SPACE,
    normalizeText,
    (s) => measureLarge(s, bold),
    (c) => largeCharWidth(c, bold)
  );
}

export function wrapMicro(text: string | null | undefined, maxWidth: number): string[] {
  return wrapGeneric(
    text,
    maxWidth,
    MICRO_SPACE,
    normalizeMicroText,
    measureMicro,
    microCharAdvance
  );
}
