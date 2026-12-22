import type { NineSliceDef, PixelBuffer, SpriteDef } from './types';

export function createPixelBuffer(width: number, height: number): PixelBuffer {
  return { width, height, data: new Uint8ClampedArray(width * height * 4) };
}

export function setPixelArgb(buf: PixelBuffer, x: number, y: number, argb: number): void {
  if (x < 0 || y < 0 || x >= buf.width || y >= buf.height) return;
  const idx = (y * buf.width + x) * 4;
  buf.data[idx] = (argb >>> 16) & 0xff;
  buf.data[idx + 1] = (argb >>> 8) & 0xff;
  buf.data[idx + 2] = argb & 0xff;
  buf.data[idx + 3] = (argb >>> 24) & 0xff;
}

export function getPixelArgb(buf: PixelBuffer, x: number, y: number): number {
  if (x < 0 || y < 0 || x >= buf.width || y >= buf.height) return 0;
  const idx = (y * buf.width + x) * 4;
  return (
    ((buf.data[idx + 3] << 24) |
      (buf.data[idx] << 16) |
      (buf.data[idx + 1] << 8) |
      buf.data[idx + 2]) >>>
    0
  );
}

export function makeSolidRect(w: number, h: number, argb: number): PixelBuffer {
  const buf = createPixelBuffer(w, h);
  const r = (argb >>> 16) & 0xff;
  const g = (argb >>> 8) & 0xff;
  const b = argb & 0xff;
  const a = (argb >>> 24) & 0xff;
  for (let i = 0; i < buf.data.length; i += 4) {
    buf.data[i] = r;
    buf.data[i + 1] = g;
    buf.data[i + 2] = b;
    buf.data[i + 3] = a;
  }
  return buf;
}

/** Exact port of PackIO.roundedBox(w, h, fill, border, sheen). */
export function makeRoundedBox(w: number, h: number, fill: number, border: number, sheen: number): PixelBuffer {
  const buf = createPixelBuffer(w, h);
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      if ((x === 0 || x === w - 1) && (y === 0 || y === h - 1)) continue;
      const isBorder =
        x === 0 ||
        x === w - 1 ||
        y === 0 ||
        y === h - 1 ||
        ((x === 1 || x === w - 2) && (y === 1 || y === h - 2));
      setPixelArgb(buf, x, y, isBorder ? border : y === 1 ? sheen : fill);
    }
  }
  return buf;
}

/** Exact port of PackIO.roundedBoxFillMask(w, h). */
export function makeRoundedBoxFillMask(w: number, h: number): PixelBuffer {
  const buf = makeSolidRect(w, h, 0xffffffff);
  if (w >= 4 && h >= 4) {
    setPixelArgb(buf, 0, 0, 0);
    setPixelArgb(buf, w - 1, 0, 0);
    setPixelArgb(buf, 0, h - 1, 0);
    setPixelArgb(buf, w - 1, h - 1, 0);
  }
  return buf;
}

/** Exact port of PackIO.roundedBoxBorderMask(w, h). */
export function makeRoundedBoxBorderMask(w: number, h: number): PixelBuffer {
  const buf = createPixelBuffer(w, h);
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      if ((x === 0 || x === w - 1) && (y === 0 || y === h - 1)) continue;
      const isBorder =
        x === 0 ||
        x === w - 1 ||
        y === 0 ||
        y === h - 1 ||
        ((x === 1 || x === w - 2) && (y === 1 || y === h - 2));
      if (isBorder) setPixelArgb(buf, x, y, 0xffffffff);
    }
  }
  return buf;
}

/** Exact port of PackIO.roundedBoxSheenMask(w). */
export function makeRoundedBoxSheenMask(w: number): PixelBuffer {
  const buf = createPixelBuffer(w, 8);
  for (let x = 1; x <= w - 2; x++) {
    setPixelArgb(buf, x, 1, 0xffffffff);
  }
  return buf;
}

export function makeThemedRuleMask(w: number): PixelBuffer {
  const buf = createPixelBuffer(w, 8);
  for (let x = 0; x < w; x++) {
    setPixelArgb(buf, x, 0, 0xffffffff);
  }
  return buf;
}

export function subBuffer(src: PixelBuffer, sx: number, sy: number, w: number, h: number): PixelBuffer {
  const out = createPixelBuffer(w, h);
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      const argb = getPixelArgb(src, sx + x, sy + y);
      if (argb !== 0) setPixelArgb(out, x, y, argb);
    }
  }
  return out;
}

function copyBox(
  src: PixelBuffer,
  dst: PixelBuffer,
  sx: number,
  sy: number,
  w: number,
  h: number,
  dx: number,
  dy: number
): void {
  if (w <= 0 || h <= 0) return;
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      setPixelArgb(dst, dx + x, dy + y, getPixelArgb(src, sx + x, sy + y));
    }
  }
}

/** Exact port of PackIO.nineSlice. */
export function makeNineSlice(
  src: PixelBuffer,
  targetW: number,
  targetH: number,
  borderL: number,
  borderT: number,
  borderR: number,
  borderB: number
): PixelBuffer {
  const sw = src.width;
  const sh = src.height;
  const out = createPixelBuffer(targetW, targetH);
  const dl = Math.min(borderL, targetW);
  const dr = Math.min(borderR, targetW - dl);
  const dt = Math.min(borderT, targetH);
  const db = Math.min(borderB, targetH - dt);
  const midDstW = targetW - dl - dr;
  const midDstH = targetH - dt - db;
  const srcMidW = sw - borderL - borderR;
  const srcMidH = sh - borderT - borderB;

  copyBox(src, out, 0, 0, dl, dt, 0, 0);
  copyBox(src, out, sw - dr, 0, dr, dt, targetW - dr, 0);
  copyBox(src, out, 0, sh - db, dl, db, 0, targetH - db);
  copyBox(src, out, sw - dr, sh - db, dr, db, targetW - dr, targetH - db);

  if (midDstW > 0 && dt > 0 && srcMidW > 0) {
    for (let dy = 0; dy < dt; dy++)
      for (let dx = 0; dx < midDstW; dx++)
        setPixelArgb(out, dl + dx, dy, getPixelArgb(src, borderL + (dx % srcMidW), dy));
  }
  if (midDstW > 0 && db > 0 && srcMidW > 0) {
    for (let dy = 0; dy < db; dy++)
      for (let dx = 0; dx < midDstW; dx++)
        setPixelArgb(out, dl + dx, targetH - db + dy, getPixelArgb(src, borderL + (dx % srcMidW), sh - db + dy));
  }
  if (midDstH > 0 && dl > 0 && srcMidH > 0) {
    for (let dy = 0; dy < midDstH; dy++)
      for (let dx = 0; dx < dl; dx++)
        setPixelArgb(out, dx, dt + dy, getPixelArgb(src, dx, borderT + (dy % srcMidH)));
  }
  if (midDstH > 0 && dr > 0 && srcMidH > 0) {
    for (let dy = 0; dy < midDstH; dy++)
      for (let dx = 0; dx < dr; dx++)
        setPixelArgb(out, targetW - dr + dx, dt + dy, getPixelArgb(src, sw - dr + dx, borderT + (dy % srcMidH)));
  }
  if (midDstW > 0 && midDstH > 0 && srcMidW > 0 && srcMidH > 0) {
    for (let dy = 0; dy < midDstH; dy++)
      for (let dx = 0; dx < midDstW; dx++)
        setPixelArgb(out, dl + dx, dt + dy, getPixelArgb(src, borderL + (dx % srcMidW), borderT + (dy % srcMidH)));
  }
  return out;
}

function pixelArt(rows: string[]): PixelBuffer {
  const h = rows.length;
  let w = 0;
  for (const r of rows) w = Math.max(w, r.length);
  const buf = createPixelBuffer(w, h);
  for (let y = 0; y < h; y++) {
    const row = rows[y];
    for (let x = 0; x < row.length; x++) {
      const c = row.charAt(x);
      let argb = 0;
      if (c === '#') argb = 0xffffffff;
      else if (c === '+') argb = 0xb3ffffff;
      else if (c === '-') argb = 0x80ffffff;
      else if (c === 'o') argb = 0x66ffffff;
      if (argb !== 0) setPixelArgb(buf, x, y, argb);
    }
  }
  return buf;
}

function rotateCW(rows: string[]): string[] {
  const n = rows.length;
  const m = rows[0].length;
  const out: string[] = [];
  for (let c = 0; c < m; c++) {
    let line = '';
    for (let r = n - 1; r >= 0; r--) line += rows[r].charAt(c);
    out.push(line);
  }
  return out;
}

export class SpriteAtlas {
  private readonly sprites = new Map<string, SpriteDef>();
  private readonly nineSlices = new Map<string, NineSliceDef>();

  constructor(microIconsSheet?: PixelBuffer | null) {
    this.registerBuiltIns(microIconsSheet);
  }

  private registerBuiltIns(microIconsSheet?: PixelBuffer | null): void {
    // micro_icons.png (4x 8x8 icons: ico_close, ico_check, ico_dot, ico_diamond)
    if (microIconsSheet && microIconsSheet.width >= 32 && microIconsSheet.height >= 8) {
      const names = ['ico_close', 'ico_check', 'ico_dot', 'ico_diamond'];
      for (let i = 0; i < names.length; i++) {
        this.register(names[i], subBuffer(microIconsSheet, i * 8, 0, 8, 8));
      }
    } else {
      // Crisp fallbacks for Node/Vitest environments without DOM image decoding
      this.register('ico_close', pixelArt([
        '........', '.#....#.', '..#..#..', '...##...', '...##...', '..#..#..', '.#....#.', '........',
      ]));
      this.register('ico_check', pixelArt([
        '........', '......#.', '.....##.', '....##..', '.#.##...', '..##....', '...#....', '........',
      ]));
      this.register('ico_dot', pixelArt([
        '........', '........', '..####..', '..####..', '..####..', '..####..', '........', '........',
      ]));
      this.register('ico_diamond', pixelArt([
        '...##...', '..####..', '.######.', '########', '########', '.######.', '..####..', '...##...',
      ]));
    }

    // Smooth strip & tile solid pixels
    const widths = [1, 2, 4, 8, 16];
    const heights = [1, 2, 4, 6, 8];
    this.register('px_1', makeSolidRect(1, 1, 0xffffffff));
    this.register('px_2', makeSolidRect(2, 2, 0xffffffff));
    this.register('px_4', makeSolidRect(4, 4, 0xffffffff));
    this.register('px_6', makeSolidRect(6, 6, 0xffffffff));
    this.register('px_8', makeSolidRect(8, 8, 0xffffffff));
    for (const w of widths) {
      for (const h of heights) {
        if (w === h) continue;
        this.register(`px_${w}x${h}`, makeSolidRect(w, h, 0xffffffff));
      }
    }

    // Classic 10-segment bars bar_1..bar_10
    for (let lvl = 1; lvl <= 10; lvl++) {
      const buf = createPixelBuffer(lvl * 8 - 1, 8);
      for (let i = 0; i < lvl; i++) {
        for (let y = 2; y <= 5; y++) {
          for (let x = i * 8; x <= i * 8 + 6; x++) {
            setPixelArgb(buf, x, y, 0xffffffff);
          }
        }
      }
      this.register(`bar_${lvl}`, buf);
    }

    // Programmatic pixel-art icons from ResourcePackBuilder.java
    const arrowN = [
      '...##...',
      '..####..',
      '.######.',
      '##.##.##',
      '...##...',
      '...##...',
      '...##...',
      '........',
    ];
    const arrowNE = [
      '....####',
      '.....###',
      '....####',
      '...#.##.',
      '..#.....',
      '.#......',
      '#.......',
      '........',
    ];
    this.register('ico_arrow_n', pixelArt(arrowN));
    this.register('ico_arrow_ne', pixelArt(arrowNE));
    this.register('ico_arrow_e', pixelArt(rotateCW(arrowN)));
    this.register('ico_arrow_se', pixelArt(rotateCW(arrowNE)));
    this.register('ico_arrow_s', pixelArt(rotateCW(rotateCW(arrowN))));
    this.register('ico_arrow_sw', pixelArt(rotateCW(rotateCW(arrowNE))));
    this.register('ico_arrow_w', pixelArt(rotateCW(rotateCW(rotateCW(arrowN)))));
    this.register('ico_arrow_nw', pixelArt(rotateCW(rotateCW(rotateCW(arrowNE)))));
    this.register('ico_pin', pixelArt([
      '..####..', '.######.', '.##..##.', '.##..##.', '.######.', '..####..', '...##...', '...##...',
    ]));
    this.register('ico_player', pixelArt([
      '..####..', '..#..#..', '..####..', '...##...', '.######.', '#..##..#', '...##...', '...##...',
    ]));
    this.register('ico_compass_tick', pixelArt([
      '...##...', '...##...', '...##...', '...##...', '...##...', '...##...', '........', '........',
    ]));
    this.register('ico_pulse_0', pixelArt([
      '........', '........', '...##...', '..####..', '..####..', '...##...', '........', '........',
    ]));
    this.register('ico_pulse_1', pixelArt([
      '..####..', '.#....#.', '#......#', '#......#', '#......#', '#......#', '.#....#.', '..####..',
    ]));
    this.register('ico_pulse_2', pixelArt([
      '++....++', '+......+', '........', '........', '........', '........', '+......+', '++....++',
    ]));
    this.register('ico_zoom_in', pixelArt([
      '..###...', '.#...#..', '#..#..#.', '#.###.#.', '#..#..#.', '.#...#..', '..###.##', '.......#',
    ]));
    this.register('ico_zoom_out', pixelArt([
      '..###...', '.#...#..', '#.....#.', '#.###.#.', '#.....#.', '.#...#..', '..###.##', '.......#',
    ]));
    this.register('ico_target', pixelArt([
      '...##...', '...##...', '.#....#.', '#..##..#', '#..##..#', '.#....#.', '...##...', '...##...',
    ]));
    this.register('ico_chev_down', pixelArt([
      '........', '........', '##....##', '.##..##.', '..####..', '...##...', '........', '........',
    ]));
    this.register('ico_chev_up', pixelArt([
      '........', '........', '...##...', '..####..', '.##..##.', '##....##', '........', '........',
    ]));
    this.register('ico_chev_right', pixelArt([
      '........', '##......', '.##.....', '..##....', '...##...', '..##....', '.##.....', '##......',
    ]));
    this.register('ico_chev_left', pixelArt([
      '........', '......##', '.....##.', '....##..', '...##...', '....##..', '.....##.', '......##',
    ]));
    this.register('ico_warn', pixelArt([
      '........', '...##...', '...##...', '...##...', '...##...', '........', '...##...', '........',
    ]));
    this.register('ico_info', pixelArt([
      '........', '...##...', '........', '..####..', '...##...', '...##...', '..####..', '........',
    ]));
    this.register('ico_lock', pixelArt([
      '..####..', '.#....#.', '.#....#.', '########', '###..###', '###..###', '########', '........',
    ]));
    this.register('ico_star', pixelArt([
      '...##...', '...##...', '.######.', '..####..', '..####..', '.##..##.', '#......#', '........',
    ]));
  }

  register(id: string, buffer: PixelBuffer, displayHeight = 0): SpriteDef {
    const dh = displayHeight > 0 ? displayHeight : buffer.height;
    const width =
      displayHeight > 0 && buffer.height > 0
        ? Math.max(1, Math.round((buffer.width * displayHeight) / buffer.height))
        : buffer.width;
    const def: SpriteDef = {
      id,
      width,
      height: dh,
      displayHeight: dh,
      buffer,
    };
    this.sprites.set(id, def);
    return def;
  }

  registerIfAbsent(id: string, buffer: PixelBuffer, displayHeight = 0): SpriteDef {
    const existing = this.sprites.get(id);
    if (existing) return existing;
    return this.register(id, buffer, displayHeight);
  }

  get(id: string): SpriteDef | null {
    return this.sprites.get(id) ?? null;
  }

  ensureThemedFill(w: number, h: number): SpriteDef {
    const id = `wt_f_${w}x${h}`;
    return this.registerIfAbsent(id, makeRoundedBoxFillMask(w, h));
  }

  ensureThemedBorder(w: number, h: number): SpriteDef {
    const id = `wt_b_${w}x${h}`;
    return this.registerIfAbsent(id, makeRoundedBoxBorderMask(w, h));
  }

  ensureThemedSheen(w: number): SpriteDef {
    const id = `wt_s_${w}`;
    return this.registerIfAbsent(id, makeRoundedBoxSheenMask(w));
  }

  ensureThemedRule(w: number): SpriteDef {
    const id = `wt_r_${w}`;
    return this.registerIfAbsent(id, makeThemedRuleMask(w));
  }

  registerNineSlice(
    id: string,
    src: PixelBuffer,
    borderL: number,
    borderT: number,
    borderR: number,
    borderB: number
  ): NineSliceDef {
    const sw = src.width;
    const sh = src.height;
    const midW = sw - borderL - borderR;
    const midH = sh - borderT - borderB;

    const piece = (suffix: string, x: number, y: number, w: number, h: number): SpriteDef | null => {
      if (w <= 0 || h <= 0) return null;
      return this.register(`${id}__${suffix}`, subBuffer(src, x, y, w, h));
    };

    const ns: NineSliceDef = {
      id,
      borderL,
      borderT,
      borderR,
      borderB,
      tl: piece('tl', 0, 0, borderL, borderT),
      t: piece('t', borderL, 0, midW, borderT),
      tr: piece('tr', sw - borderR, 0, borderR, borderT),
      l: piece('l', 0, borderT, borderL, midH),
      c: piece('c', borderL, borderT, midW, midH),
      r: piece('r', sw - borderR, borderT, borderR, midH),
      bl: piece('bl', 0, sh - borderB, borderL, borderB),
      b: piece('b', borderL, sh - borderB, midW, borderB),
      br: piece('br', sw - borderR, sh - borderB, borderR, borderB),
    };
    this.nineSlices.set(id, ns);
    return ns;
  }

  getNineSlice(id: string): NineSliceDef | null {
    return this.nineSlices.get(id) ?? null;
  }

  listIds(): string[] {
    return Array.from(this.sprites.keys());
  }
}
