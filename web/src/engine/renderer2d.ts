import type { CompiledFrame, ObjectDraw, PixelBuffer, TextDraw } from './types';
import type { VanillaAssetPack } from '../data/vanillaAssets';
import { getBitmapGlyph8x8 } from './bitmapFont8x8';
import {
  applyShaderEffectColor,
  decodeShaderBaseRgb,
  decodeShaderEffect,
  shaderWaveOffsetY,
} from './shaderEffects';
import {
  charWidth,
  largeCharWidth,
  MICRO_CHARS,
  microCharAdvance,
  normalizeMicroChar,
  normalizeTextChar,
} from './fonts';

const WIREFRAME_COLORS = [0x4cc9f0, 0xe8a855, 0x52d17b, 0xe879f9, 0xe06c75];
const SHADOW_R = 5;
const SHADOW_G = 6;
const SHADOW_B = 10;
const SHADOW_A = 0xa8 / 255;

export interface RendererAssets {
  microCaps: PixelBuffer | null;
  customAscii: PixelBuffer | null;
  vanillaPack?: VanillaAssetPack | null;
  onAssetDecoded?: () => void;
}

const MICRO_CHAR_INDEX = new Map<string, number>();
for (let i = 0; i < MICRO_CHARS.length; i++) {
  MICRO_CHAR_INDEX.set(MICRO_CHARS.charAt(i), i);
}

function alphaBlendPixel(
  dst: Uint8ClampedArray,
  idx: number,
  sr: number,
  sg: number,
  sb: number,
  sa: number
): void {
  if (sa <= 0) return;
  if (sa >= 1) {
    dst[idx] = sr;
    dst[idx + 1] = sg;
    dst[idx + 2] = sb;
    dst[idx + 3] = 255;
    return;
  }
  const da = dst[idx + 3] / 255;
  const outA = sa + da * (1 - sa);
  if (outA <= 0) return;
  dst[idx] = Math.round((sr * sa + dst[idx] * da * (1 - sa)) / outA);
  dst[idx + 1] = Math.round((sg * sa + dst[idx + 1] * da * (1 - sa)) / outA);
  dst[idx + 2] = Math.round((sb * sa + dst[idx + 2] * da * (1 - sa)) / outA);
  dst[idx + 3] = Math.round(outA * 255);
}

function putPixel(
  dst: Uint8ClampedArray,
  w: number,
  h: number,
  x: number,
  y: number,
  r: number,
  g: number,
  b: number,
  a: number
): void {
  if (x < 0 || y < 0 || x >= w || y >= h) return;
  alphaBlendPixel(dst, (y * w + x) * 4, r, g, b, a);
}

function blitSpriteBuffer(
  dst: Uint8ClampedArray,
  dstW: number,
  dstH: number,
  src: PixelBuffer,
  dx: number,
  dy: number,
  targetW: number,
  targetH: number,
  tintRgb: number,
  animTimeSec = 0
): void {
  const effect = decodeShaderEffect(tintRgb);
  const baseRgb = effect === 'none' ? tintRgb : decodeShaderBaseRgb(tintRgb);
  const baseR = (baseRgb >>> 16) & 0xff;
  const baseG = (baseRgb >>> 8) & 0xff;
  const baseB = baseRgb & 0xff;
  const tr = baseR / 255;
  const tg = baseG / 255;
  const tb = baseB / 255;
  const scaleX = src.width / Math.max(1, targetW);
  const scaleY = src.height / Math.max(1, targetH);

  for (let py = 0; py < targetH; py++) {
    const sy = Math.min(src.height - 1, Math.floor(py * scaleY));
    for (let px = 0; px < targetW; px++) {
      const outX = dx + px;
      const outY = dy + py + (effect === 'wave' ? shaderWaveOffsetY(effect, outX, animTimeSec) : 0);
      if (outX < 0 || outX >= dstW || outY < 0 || outY >= dstH) continue;
      const sx = Math.min(src.width - 1, Math.floor(px * scaleX));
      const si = (sy * src.width + sx) * 4;
      const a = src.data[si + 3] / 255;
      if (a <= 0) continue;
      let r: number;
      let g: number;
      let b: number;
      if (effect === 'none' || effect === 'wave') {
        r = Math.round(src.data[si] * tr);
        g = Math.round(src.data[si + 1] * tg);
        b = Math.round(src.data[si + 2] * tb);
      } else {
        const [er, eg, eb] = applyShaderEffectColor(effect, baseR, baseG, baseB, outX, outY, animTimeSec);
        r = Math.round((src.data[si] / 255) * er);
        g = Math.round((src.data[si + 1] / 255) * eg);
        b = Math.round((src.data[si + 2] / 255) * eb);
      }
      alphaBlendPixel(dst, (outY * dstW + outX) * 4, r, g, b, a);
    }
  }
}

function drawMicroText(
  dst: Uint8ClampedArray,
  dstW: number,
  dstH: number,
  td: TextDraw,
  microCaps: PixelBuffer | null,
  animTimeSec = 0
): void {
  const effect = decodeShaderEffect(td.colorRgb);
  const baseRgb = effect === 'none' ? td.colorRgb : decodeShaderBaseRgb(td.colorRgb);
  const baseR = (baseRgb >>> 16) & 0xff;
  const baseG = (baseRgb >>> 8) & 0xff;
  const baseB = baseRgb & 0xff;
  let cx = td.x;

  for (let i = 0; i < td.text.length; i++) {
    const ch = normalizeMicroChar(td.text.charAt(i));
    if (!ch) continue;
    const adv = microCharAdvance(ch);
    const waveY = shaderWaveOffsetY(effect, cx, animTimeSec);
    const [r, g, b] =
      effect === 'none' || effect === 'wave'
        ? [baseR, baseG, baseB]
        : applyShaderEffectColor(effect, baseR, baseG, baseB, cx, td.y, animTimeSec);
    if (ch !== ' ' && microCaps) {
      const idx = MICRO_CHAR_INDEX.get(ch);
      if (idx !== undefined) {
        const ox = (idx % 16) * 8;
        const oy = Math.floor(idx / 16) * 8;
        if (td.shadow) {
          for (let py = 0; py < 8; py++) {
            for (let px = 0; px < 8; px++) {
              const si = ((oy + py) * microCaps.width + (ox + px)) * 4;
              const a = microCaps.data[si + 3] / 255;
              if (a > 0) putPixel(dst, dstW, dstH, cx + px + 1, td.y + waveY + py + 1, SHADOW_R, SHADOW_G, SHADOW_B, a * SHADOW_A);
            }
          }
        }
        for (let py = 0; py < 8; py++) {
          for (let px = 0; px < 8; px++) {
            const si = ((oy + py) * microCaps.width + (ox + px)) * 4;
            const a = microCaps.data[si + 3] / 255;
            if (a > 0) {
              const pr = Math.round((microCaps.data[si] / 255) * r);
              const pg = Math.round((microCaps.data[si + 1] / 255) * g);
              const pb = Math.round((microCaps.data[si + 2] / 255) * b);
              putPixel(dst, dstW, dstH, cx + px, td.y + waveY + py, pr, pg, pb, a);
            }
          }
        }
      }
    } else if (ch !== ' ') {
      const maskRows = getBitmapGlyph8x8(ch.charCodeAt(0));
      for (let py = 0; py < 6; py++) {
        const rowBits = maskRows[Math.min(7, Math.floor((py * 8) / 6))];
        if (!rowBits) continue;
        for (let px = 0; px < Math.max(1, adv - 1); px++) {
          const sx = Math.min(7, Math.floor((px * 6) / Math.max(1, adv - 1)));
          if ((rowBits & (1 << (7 - sx))) === 0) continue;
          if (td.shadow) putPixel(dst, dstW, dstH, cx + px + 1, td.y + waveY + py + 1, SHADOW_R, SHADOW_G, SHADOW_B, SHADOW_A);
          putPixel(dst, dstW, dstH, cx + px, td.y + waveY + py, r, g, b, 1);
        }
      }
    }
    cx += adv;
  }
}

function drawStandardOrLargeText(
  dst: Uint8ClampedArray,
  dstW: number,
  dstH: number,
  td: TextDraw,
  customAscii: PixelBuffer | null,
  animTimeSec = 0
): void {
  const effect = decodeShaderEffect(td.colorRgb);
  const baseRgb = effect === 'none' ? td.colorRgb : decodeShaderBaseRgb(td.colorRgb);
  const baseR = (baseRgb >>> 16) & 0xff;
  const baseG = (baseRgb >>> 8) & 0xff;
  const baseB = baseRgb & 0xff;
  const scale = td.large ? 2 : 1;
  let cx = td.x;

  const drawGlyphPixels = (
    code: number,
    gx: number,
    gy: number,
    pr: number,
    pg: number,
    pb: number,
    pa: number
  ) => {
    if (customAscii && code >= 32 && code <= 126) {
      const cellW = Math.floor(customAscii.width / 16);
      const cellH = Math.floor(customAscii.height / 16);
      const col = code % 16;
      const row = Math.floor(code / 16);
      const ox = col * cellW;
      const oy = row * cellH;
      for (let py = 0; py < 8; py++) {
        const sy = oy + Math.floor((py * cellH) / 8);
        for (let px = 0; px < 8; px++) {
          const sx = ox + Math.floor((px * cellW) / 8);
          const si = (sy * customAscii.width + sx) * 4;
          const a = customAscii.data[si + 3] / 255;
          if (a <= 0) continue;
          for (let dy = 0; dy < scale; dy++) {
            for (let dx = 0; dx < scale; dx++) {
              putPixel(dst, dstW, dstH, gx + px * scale + dx, gy + py * scale + dy, pr, pg, pb, pa * a);
            }
          }
        }
      }
      return;
    }

    const maskRows = getBitmapGlyph8x8(code);
    for (let py = 0; py < 8; py++) {
      const rowBits = maskRows[py];
      if (!rowBits) continue;
      for (let px = 0; px < 8; px++) {
        if ((rowBits & (1 << (7 - px))) === 0) continue;
        for (let dy = 0; dy < scale; dy++) {
          for (let dx = 0; dx < scale; dx++) {
            putPixel(dst, dstW, dstH, gx + px * scale + dx, gy + py * scale + dy, pr, pg, pb, pa);
          }
        }
      }
    }
  };

  for (let i = 0; i < td.text.length; i++) {
    const ch = normalizeTextChar(td.text.charAt(i));
    if (!ch) continue;
    const code = ch.charCodeAt(0);
    const adv = td.large ? largeCharWidth(ch, td.bold) : charWidth(ch, td.bold);
    if (ch !== ' ') {
      const waveY = shaderWaveOffsetY(effect, cx, animTimeSec);
      const [r, g, b] =
        effect === 'none' || effect === 'wave'
          ? [baseR, baseG, baseB]
          : applyShaderEffectColor(effect, baseR, baseG, baseB, cx, td.y, animTimeSec);
      if (td.shadow) {
        drawGlyphPixels(code, cx + 1, td.y + waveY + 1, SHADOW_R, SHADOW_G, SHADOW_B, SHADOW_A);
        if (td.bold) drawGlyphPixels(code, cx + 2, td.y + waveY + 1, SHADOW_R, SHADOW_G, SHADOW_B, SHADOW_A);
      }
      drawGlyphPixels(code, cx, td.y + waveY, r, g, b, 1);
      if (td.bold) drawGlyphPixels(code, cx + 1, td.y + waveY, r, g, b, 1);
    }
    cx += adv;
  }
}

export function materialColors(name: string): { main: number; highlight: number; dark: number; kind: 'sword' | 'gem' | 'ingot' | 'shield' | 'armor' | 'apple' | 'feather' | 'pearl' | 'block' | 'item' } {
  const n = name.toLowerCase();
  let main = 0x9aa4b8;
  let highlight = 0xdbe3f2;
  let dark = 0x525b70;

  if (n.includes('diamond')) { main = 0x4ae8e0; highlight = 0xa9fff9; dark = 0x1d8f96; }
  else if (n.includes('emerald')) { main = 0x41d86b; highlight = 0xa4f9ba; dark = 0x197f3b; }
  else if (n.includes('netherite')) { main = 0x534c54; highlight = 0x847a86; dark = 0x2b262c; }
  else if (n.includes('gold') || n.includes('blaze') || n.includes('sun')) { main = 0xf0be3e; highlight = 0xffe88e; dark = 0x9e6c14; }
  else if (n.includes('iron') || n.includes('chain')) { main = 0xc8ced6; highlight = 0xffffff; dark = 0x737b86; }
  else if (n.includes('amethyst') || n.includes('ender') || n.includes('dragon') || n.includes('chorus')) { main = 0xb16ef5; highlight = 0xdfb8ff; dark = 0x5f2d99; }
  else if (n.includes('redstone') || n.includes('crimson') || n.includes('ruby') || n.includes('apple') || n.includes('heart')) { main = 0xe34c58; highlight = 0xff9aa3; dark = 0x8a1e29; }
  else if (n.includes('lapis') || n.includes('water') || n.includes('trident')) { main = 0x3b76e8; highlight = 0x8fb5ff; dark = 0x1e408c; }
  else if (n.includes('copper') || n.includes('leather') || n.includes('wood') || n.includes('oak') || n.includes('bow')) { main = 0xc97b49; highlight = 0xeeb082; dark = 0x784220; }
  else if (n.includes('obsidian')) { main = 0x3a2b52; highlight = 0x674e8a; dark = 0x181024; }
  else if (n.includes('feather') || n.includes('bone') || n.includes('quartz') || n.includes('paper')) { main = 0xebeef5; highlight = 0xffffff; dark = 0x9ba3b5; }
  else if (n.includes('book') || n.includes('enchant')) { main = 0x8e5ce6; highlight = 0xcaa8ff; dark = 0x4c288f; }
  else if (n.includes('compass') || n.includes('clock')) { main = 0x4cc9f0; highlight = 0xa8e8ff; dark = 0x246787; }

  let kind: 'sword' | 'gem' | 'ingot' | 'shield' | 'armor' | 'apple' | 'feather' | 'pearl' | 'block' | 'item' = 'item';
  if (n.includes('sword') || n.includes('axe') || n.includes('blade') || n.includes('trident')) kind = 'sword';
  else if (n.includes('diamond') && !n.includes('block') || n.includes('emerald') && !n.includes('block') || n.includes('shard') || n.includes('crystal')) kind = 'gem';
  else if (n.includes('ingot') || n.includes('brick')) kind = 'ingot';
  else if (n.includes('shield')) kind = 'shield';
  else if (n.includes('chestplate') || n.includes('helmet') || n.includes('boots') || n.includes('leggings')) kind = 'armor';
  else if (n.includes('apple') || n.includes('potion') || n.includes('bottle')) kind = 'apple';
  else if (n.includes('feather')) kind = 'feather';
  else if (n.includes('pearl') || n.includes('eye') || n.includes('orb')) kind = 'pearl';
  else if (n.includes('block') || n.includes('stone') || n.includes('planks') || n.includes('chest') || n.includes('obsidian')) kind = 'block';

  return { main, highlight, dark, kind };
}

const ITEM_SILHOUETTES: Record<string, string[]> = {
  sword: ['......##', '.....#H#', '....#H#.', '...#H#..', '.D#H#...', '..DD....', '.D.D....', 'D.......'],
  gem: ['..####..', '.#HHH##.', '#HH####D', '######DD', '#####DDD', '.###DDD.', '..#DDD..', '........'],
  ingot: ['........', '..####..', '.#HHH##.', '#HH####D', '######DD', 'D####DD.', '.DDDDD..', '........'],
  shield: ['.DDDDDD.', 'DHHHHHHD', 'DH####HD', 'DH####HD', 'DH####HD', '.D####D.', '..D##D..', '...DD...'],
  armor: ['.##..##.', '#HH##HH#', '########', '.######.', '.##HH##.', '.######.', '.#DDDD#.', '........'],
  apple: ['...DD...', '..#HH#..', '.#HHH##.', '.#####D.', '.#####D.', '..###D..', '...DD...', '........'],
  feather: ['....###.', '...#HH#.', '..#HH#..', '.#HH#...', '.#H#....', '#D#.....', 'D.......', '........'],
  pearl: ['..####..', '.#HHH##.', '#HH####D', '######DD', '######DD', '.####DD.', '..DDDD..', '........'],
  block: ['########', '#HHHHHH#', '#H####D#', '#H####D#', '#H####D#', '#H####D#', '#DDDDDD#', '########'],
  item: ['..####..', '.#HHHH#.', '#H####D#', '######D#', '#####DD#', '.####DD.', '..DDDD..', '........'],
};

function drawObject(
  dst: Uint8ClampedArray,
  dstW: number,
  dstH: number,
  od: ObjectDraw,
  assets: RendererAssets
): void {
  const vanilla = assets.vanillaPack ?? null;

  if (od.kind === 'player_head') {
    if (vanilla?.steveFace) {
      blitSpriteBuffer(dst, dstW, dstH, vanilla.steveFace, od.x, od.y, 8, 8, 0xffffff);
      if (od.hat && vanilla.steveHat) {
        blitSpriteBuffer(dst, dstW, dstH, vanilla.steveHat, od.x, od.y, 8, 8, 0xffffff);
      }
      return;
    }

    // Crisp 8x8 stylized Steve/player head with optional hat layer
    const seed = Array.from(od.player || od.uuid || 'Player').reduce((a, c) => (a * 31 + c.charCodeAt(0)) & 0xffffff, 7);
    const hair = (seed & 1) ? 0x3b2a1e : 0x2a2433;
    const skin = 0xd8a684;
    const skinDark = 0xb98262;
    const eye = 0x3b5dc9;
    const hatCol = 0x4cc9f0;
    const pattern = [
      'HHHHHHHH',
      'HHHHHHHH',
      'HSSSSSSH',
      'SWESSESW',
      'SSSSSSSS',
      'SSSDDSSS',
      'SSDDDDSS',
      'SSSSSSSS',
    ];
    for (let y = 0; y < 8; y++) {
      for (let x = 0; x < 8; x++) {
        const ch = pattern[y].charAt(x);
        let col = skin;
        if (ch === 'H') col = hair;
        else if (ch === 'W') col = 0xffffff;
        else if (ch === 'E') col = eye;
        else if (ch === 'D') col = skinDark;
        if (od.hat && (y === 0 || (y === 1 && (x === 0 || x === 7)))) col = hatCol;
        putPixel(dst, dstW, dstH, od.x + x, od.y + y, (col >>> 16) & 0xff, (col >>> 8) & 0xff, col & 0xff, 1);
      }
    }
    return;
  }

  if (vanilla) {
    const tex = vanilla.getSpriteBuffer(od.sprite, assets.onAssetDecoded);
    if (tex) {
      blitSpriteBuffer(dst, dstW, dstH, tex, od.x, od.y, 8, 8, 0xffffff);
      return;
    }
  }

  // Stylized 8x8 pixel-art atlas sprite fallback
  const { main, highlight, dark, kind } = materialColors(od.sprite);
  const rows = ITEM_SILHOUETTES[kind] ?? ITEM_SILHOUETTES.item;
  for (let y = 0; y < 8; y++) {
    for (let x = 0; x < 8; x++) {
      const ch = rows[y].charAt(x);
      if (ch === '.') continue;
      const col = ch === 'H' ? highlight : ch === 'D' ? dark : main;
      putPixel(dst, dstW, dstH, od.x + x, od.y + y, (col >>> 16) & 0xff, (col >>> 8) & 0xff, col & 0xff, 1);
    }
  }
}

function drawWireframe(
  dst: Uint8ClampedArray,
  dstW: number,
  dstH: number,
  frame: CompiledFrame,
  microCaps: PixelBuffer | null
): void {
  for (let i = 0; i < frame.hitRegions.length; i++) {
    const hr = frame.hitRegions[i];
    const col = WIREFRAME_COLORS[i % WIREFRAME_COLORS.length];
    const r = (col >>> 16) & 0xff;
    const g = (col >>> 8) & 0xff;
    const b = col & 0xff;
    for (let x = hr.x; x < hr.x + hr.w; x++) {
      putPixel(dst, dstW, dstH, x, hr.y, r, g, b, 1);
      if (hr.h > 1) putPixel(dst, dstW, dstH, x, hr.y + hr.h - 1, r, g, b, 1);
    }
    for (let y = hr.y + 1; y < hr.y + hr.h - 1; y++) {
      putPixel(dst, dstW, dstH, hr.x, y, r, g, b, 1);
      if (hr.w > 1) putPixel(dst, dstW, dstH, hr.x + hr.w - 1, y, r, g, b, 1);
    }
    if (hr.w >= 18 && hr.h >= 10) {
      const tag = `${hr.x},${hr.y} ${hr.w}x${hr.h}`;
      drawMicroText(
        dst,
        dstW,
        dstH,
        { text: tag, x: hr.x + 2, y: hr.y + 2, colorRgb: col, micro: true, bold: false, shadow: true, large: false },
        microCaps
      );
    }
  }
}

/** Renders a CompiledFrame into a 1:1 GUI-pixel RGBA ImageData buffer. */
export function rasterizeFrame(frame: CompiledFrame, assets: RendererAssets, animTimeSec = 0): PixelBuffer {
  const { width, height } = frame;
  const data = new Uint8ClampedArray(width * height * 4);
  const effectiveAscii = assets.customAscii ?? assets.vanillaPack?.asciiFont ?? null;

  // Layer 1: Sprites (exact PixelCanvas.compile order)
  for (const sd of frame.spriteDraws) {
    blitSpriteBuffer(data, width, height, sd.sprite.buffer, sd.x, sd.y, sd.sprite.width, sd.sprite.height, sd.tintRgb, animTimeSec);
  }

  // Layer 2: ObjectComponents (player_head & atlas_sprite)
  for (const od of frame.objectDraws) {
    drawObject(data, width, height, od, assets);
  }

  // Layer 3: Text draws (standard, micro, large)
  for (const td of frame.textDraws) {
    if (td.micro) drawMicroText(data, width, height, td, assets.microCaps, animTimeSec);
    else drawStandardOrLargeText(data, width, height, td, effectiveAscii, animTimeSec);
  }

  // Layer 4: Debug wireframe overlay
  if (frame.debugWireframe) {
    drawWireframe(data, width, height, frame, assets.microCaps);
  }

  return { width, height, data };
}

function drawPixelBufferToCtx(
  ctx: CanvasRenderingContext2D,
  buf: PixelBuffer,
  dx: number,
  dy: number,
  dw: number,
  dh: number
): void {
  const off = document.createElement('canvas');
  off.width = buf.width;
  off.height = buf.height;
  const offCtx = off.getContext('2d');
  if (!offCtx) return;
  offCtx.putImageData(new ImageData(new Uint8ClampedArray(buf.data), buf.width, buf.height), 0, 0);
  ctx.imageSmoothingEnabled = false;
  ctx.drawImage(off, dx, dy, dw, dh);
}

function paintCustomFontText(
  ctx: CanvasRenderingContext2D,
  td: TextDraw,
  scale: number
): boolean {
  if (!td.customFont || typeof document === 'undefined' || !document.fonts) return false;
  const family = `dialogui_${td.customFont}`;
  let loaded = false;
  document.fonts.forEach((f) => {
    if (f.family === family && f.status === 'loaded') loaded = true;
  });
  if (!loaded) return false;
  ctx.save();
  ctx.font = `${td.bold ? 'bold ' : ''}${8 * scale}px "${family}", monospace`;
  ctx.textBaseline = 'top';
  if (td.shadow) {
    ctx.fillStyle = `rgba(${SHADOW_R},${SHADOW_G},${SHADOW_B},${SHADOW_A})`;
    ctx.fillText(td.text, (td.x + 1) * scale, (td.y + 1) * scale);
  }
  const r = (td.colorRgb >>> 16) & 0xff;
  const g = (td.colorRgb >>> 8) & 0xff;
  const b = td.colorRgb & 0xff;
  ctx.fillStyle = `rgb(${r},${g},${b})`;
  ctx.fillText(td.text, td.x * scale, td.y * scale);
  ctx.restore();
  return true;
}

/** Paints a CompiledFrame onto an HTMLCanvasElement at crisp integer pixel scale. */
export function paintFrameToCanvas(
  canvas: HTMLCanvasElement,
  frame: CompiledFrame,
  assets: RendererAssets,
  scale: number,
  animTimeSec = 0
): void {
  const safeScale = Math.max(1, Math.round(scale));
  const { width, height } = frame;
  canvas.width = width * safeScale;
  canvas.height = height * safeScale;
  const ctx = canvas.getContext('2d');
  if (!ctx) return;
  ctx.imageSmoothingEnabled = false;
  ctx.clearRect(0, 0, canvas.width, canvas.height);

  // When rendering at >= 2x with vanilla textures loaded, composite Layer 2 (16x16 vanilla sprites)
  // at native texture resolution inside the 8*scale glyph box while preserving exact Layer 1 -> 2 -> 3 -> 4 order.
  const vanilla = assets.vanillaPack ?? null;
  if (safeScale >= 2 && vanilla && frame.objectDraws.length > 0) {
    const effectiveAscii = assets.customAscii ?? vanilla.asciiFont ?? null;

    // Layer 1: Sprites (1x -> scaled)
    const baseData = new Uint8ClampedArray(width * height * 4);
    for (const sd of frame.spriteDraws) {
      blitSpriteBuffer(baseData, width, height, sd.sprite.buffer, sd.x, sd.y, sd.sprite.width, sd.sprite.height, sd.tintRgb, animTimeSec);
    }
    drawPixelBufferToCtx(ctx, { width, height, data: baseData }, 0, 0, canvas.width, canvas.height);

    // Layer 2: ObjectComponents (full 16x16 vanilla textures or 8x8 fallback)
    for (const od of frame.objectDraws) {
      const box = 8 * safeScale;
      const dx = od.x * safeScale;
      const dy = od.y * safeScale;
      if (od.kind === 'player_head' && vanilla.steveFace) {
        drawPixelBufferToCtx(ctx, vanilla.steveFace, dx, dy, box, box);
        if (od.hat && vanilla.steveHat) {
          drawPixelBufferToCtx(ctx, vanilla.steveHat, dx, dy, box, box);
        }
        continue;
      }
      if (od.kind === 'atlas_sprite') {
        const tex = vanilla.getSpriteBuffer(od.sprite, assets.onAssetDecoded);
        if (tex) {
          drawPixelBufferToCtx(ctx, tex, dx, dy, box, box);
          continue;
        }
      }
      const fallbackBuf: PixelBuffer = { width: 8, height: 8, data: new Uint8ClampedArray(8 * 8 * 4) };
      drawObject(fallbackBuf.data, 8, 8, { ...od, x: 0, y: 0 }, { ...assets, vanillaPack: null });
      drawPixelBufferToCtx(ctx, fallbackBuf, dx, dy, box, box);
    }

    // Layer 3 & 4: Text + Wireframe on top
    const topData = new Uint8ClampedArray(width * height * 4);
    const customTexts: TextDraw[] = [];
    for (const td of frame.textDraws) {
      if (td.customFont && paintCustomFontText(ctx, td, safeScale)) {
        customTexts.push(td);
        continue;
      }
      if (td.micro) drawMicroText(topData, width, height, td, assets.microCaps, animTimeSec);
      else drawStandardOrLargeText(topData, width, height, td, effectiveAscii, animTimeSec);
    }
    if (frame.debugWireframe) {
      drawWireframe(topData, width, height, frame, assets.microCaps);
    }
    drawPixelBufferToCtx(ctx, { width, height, data: topData }, 0, 0, canvas.width, canvas.height);
    for (const td of customTexts) paintCustomFontText(ctx, td, safeScale);
    return;
  }

  const buf = rasterizeFrame(frame, assets, animTimeSec);
  drawPixelBufferToCtx(ctx, buf, 0, 0, canvas.width, canvas.height);
  for (const td of frame.textDraws) {
    if (td.customFont) paintCustomFontText(ctx, td, safeScale);
  }
}
