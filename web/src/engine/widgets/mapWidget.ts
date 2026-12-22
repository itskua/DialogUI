import type { StateMap } from '../types';
import { Condition } from '../condition';
import { compileOnClick } from '../actionRules';
import { Val } from '../placeholders';
import {
  drawIcon,
  drawThemedBox,
  resolveText,
  resolveThemeColor,
  themeFromState,
  wBool,
  wNum,
  wStr,
  type Widget,
} from './support';

const CONTROL_BTN_SIZE = 12;

function scaleRgb(rgb: number, factor: number): number {
  const r = Math.max(0, Math.min(255, Math.round(((rgb >>> 16) & 0xff) * factor)));
  const g = Math.max(0, Math.min(255, Math.round(((rgb >>> 8) & 0xff) * factor)));
  const b = Math.max(0, Math.min(255, Math.round((rgb & 0xff) * factor)));
  return (r << 16) | (g << 8) | b;
}

function javaStringHash(s: string): number {
  let h = 0;
  for (let i = 0; i < s.length; i++) {
    h = (Math.imul(31, h) + s.charCodeAt(i)) | 0;
  }
  return h;
}

/** Deterministic procedural terrain matching WorldMapRenderer.proceduralTerrainColor 1:1. */
export function proceduralTerrainColor(worldName: string, bx: number, bz: number, mode: string): number {
  const seed = javaStringHash(worldName || 'world');
  const nx = (bx + (seed & 0xff)) * 0.035;
  const nz = (bz + ((seed >> 8) & 0xff)) * 0.035;
  const elev =
    Math.sin(nx) * Math.cos(nz) * 0.5 +
    Math.sin(nx * 2.1 + 1.3) * Math.cos(nz * 1.9 - 0.7) * 0.3 +
    Math.sin((nx + nz) * 0.7) * 0.2;
  const detail = Math.sin(bx * 0.23) * Math.cos(bz * 0.23) * 0.08;

  if (mode === 'nether') {
    if (elev < -0.25) return scaleRgb(0xe65a1e, 0.92 + detail);
    if (elev < 0.05) return scaleRgb(0x4e3c32, 0.95 + detail);
    if (elev > 0.45) return scaleRgb(0x247b73, 0.95 + detail);
    return scaleRgb(0x7a2b2b, 0.92 + elev * 0.25 + detail);
  }
  if (mode === 'end') {
    if (elev < -0.15) return 0x0b0814;
    if (elev > 0.52) return 0x3d2558;
    return scaleRgb(0xd7d29b, 0.9 + elev * 0.22 + detail);
  }
  if (mode === 'cave') {
    if (elev < -0.3) return 0x1e232e;
    if (elev > 0.55) return 0x4cc9f0;
    return scaleRgb(0x5b6270, 0.85 + elev * 0.25 + detail);
  }
  if (elev < -0.32) return scaleRgb(0x245199, 0.95 + detail);
  if (elev < -0.12) return scaleRgb(0x2f66b8, 0.98 + detail);
  if (elev < -0.02) return scaleRgb(0xd8c98f, 0.96 + detail);
  if (elev < 0.32) return scaleRgb(0x529944, 0.9 + elev * 0.35 + detail);
  if (elev < 0.52) return scaleRgb(0x3a7835, 0.92 + detail);
  if (elev < 0.68) return scaleRgb(0x7c848f, 0.96 + detail);
  return scaleRgb(0xdceaf5, 0.98 + detail);
}

function stateNum(state: StateMap, key: string, def: number): number {
  const raw = state[key];
  if (typeof raw === 'number' && Number.isFinite(raw)) return raw;
  if (raw == null) return def;
  const parsed = Number(String(raw).trim());
  return Number.isFinite(parsed) ? parsed : def;
}

export function parseMapViewWidget(m: Record<string, unknown>): Widget {
  const x = wNum(m, 'x', 0);
  const y = wNum(m, 'y', 0);
  const width = Math.max(32, wNum(m, 'width', 140));
  const height = Math.max(32, wNum(m, 'height', 100));
  const mode = (wStr(m, 'mode', 'auto') ?? 'auto').trim().toLowerCase();
  const radius = Math.max(8, wNum(m, 'radius', 64));
  const shape = (wStr(m, 'shape', 'square') ?? 'square').trim().toLowerCase();
  const round = shape === 'round' || shape === 'circle';
  const rawTile = m['tile-size'] != null ? wNum(m, 'tile-size', 4) : wNum(m, 'tile_size', 4);
  const tileSize = rawTile >= 8 ? 8 : rawTile >= 6 ? 6 : 4;
  const camXKey = (wStr(m, 'cam-x-key', 'map_cam_x') ?? 'map_cam_x').trim();
  const camZKey = (wStr(m, 'cam-z-key', 'map_cam_z') ?? 'map_cam_z').trim();
  const zoomKey = (wStr(m, 'zoom-key', 'map_zoom') ?? 'map_zoom').trim();
  const panStep = Math.max(4, wNum(m, 'pan-step', 32));
  const showControls = wBool(m, 'show-controls', true);
  const showPlayer = wBool(m, 'show-player', true);
  const worldOverride = (wStr(m, 'world', null) ?? '').trim() || null;
  const bgSpec = (wStr(m, 'bg', null) ?? '').trim() || null;
  const borderSpec = (wStr(m, 'border', null) ?? '').trim() || null;
  const compiledAction = compileOnClick(
    m['on-click'],
    m.action == null ? null : String(m.action),
    `map_${x}_${y}`
  );
  const clickAction = compiledAction ? Val.str(compiledAction) : null;
  const when = Condition.parse(wStr(m, 'when', null));

  const cellSize = Math.max(16, Math.min(32, Math.floor(Math.max(16, Math.max(width - 4, height - 4) / 5) / 4) * 4));

  return {
    when,
    renderBase(root, target, state, _tick, _host, papi, customThemes) {
      if (when && !when.test(state, papi)) return;
      const theme = themeFromState(state, customThemes);
      const bgRgb = bgSpec ? resolveThemeColor(theme, bgSpec, theme.recess) : theme.recess;
      const borderRgb = borderSpec ? resolveThemeColor(theme, borderSpec, theme.borderStrong) : theme.borderStrong;

      drawThemedBox(root, target, x, y, width, height, bgRgb, borderRgb, theme.sheen);

      const innerX = x + 2;
      const innerY = y + 2;
      const innerW = Math.max(tileSize, width - 4);
      const innerH = Math.max(tileSize, height - 4);
      const cols = Math.max(1, Math.floor(innerW / tileSize));
      const rows = Math.max(1, Math.floor(innerH / tileSize));
      const gridX = innerX + Math.floor((innerW - cols * tileSize) / 2);
      const gridY = innerY + Math.floor((innerH - rows * tileSize) / 2);

      const worldName = worldOverride ?? (state.world != null ? String(state.world) : 'world');
      const playerX = stateNum(state, 'x', 128);
      const playerZ = stateNum(state, 'z', -256);
      const camOffX = stateNum(state, camXKey, 0);
      const camOffZ = stateNum(state, camZKey, 0);
      const zoom = Math.max(0.25, Math.min(4, stateNum(state, zoomKey, 1)));
      const centerX = playerX + camOffX;
      const centerZ = playerZ + camOffZ;
      const effectiveRadius = Math.max(8, radius / zoom);
      const blocksPerTile = (effectiveRadius * 2) / Math.max(1, Math.min(cols, rows));
      const resolvedMode =
        mode === 'surface' || mode === 'cave' || mode === 'nether' || mode === 'end'
          ? mode
          : worldName.includes('nether')
            ? 'nether'
            : worldName.includes('end')
              ? 'end'
              : 'surface';

      const halfCols = cols * 0.5;
      const halfRows = rows * 0.5;
      const radSq = Math.min(halfCols, halfRows) * Math.min(halfCols, halfRows);
      const colors = new Array<number>(cols * rows);
      for (let r = 0; r < rows; r++) {
        const dy = r + 0.5 - halfRows;
        for (let c = 0; c < cols; c++) {
          const dx = c + 0.5 - halfCols;
          if (round && dx * dx + dy * dy > radSq) {
            colors[r * cols + c] = -1;
            continue;
          }
          const bx = Math.floor(centerX + dx * blocksPerTile);
          const bz = Math.floor(centerZ + dy * blocksPerTile);
          colors[r * cols + c] = proceduralTerrainColor(worldName, bx, bz, resolvedMode);
        }
      }

      const tileSprite = root.atlas.get(`px_${tileSize}`);
      if (tileSprite) {
        for (let r = 0; r < rows; r++) {
          const cy = gridY + r * tileSize;
          if (!target.yInBounds(cy)) continue;
          for (let c = 0; c < cols; c++) {
            const rgb = colors[r * cols + c];
            if (rgb < 0) continue;
            target.drawSprite(tileSprite, gridX + c * tileSize, cy, rgb);
          }
        }
      }

      const gridCenterPxX = gridX + cols * tileSize * 0.5;
      const gridCenterPxY = gridY + rows * tileSize * 0.5;
      const pxPerBlock = tileSize / blocksPerTile;
      const maxR = Math.min(cols, rows) * tileSize * 0.5 - 4;

      if (clickAction) {
        const gCols = Math.max(1, Math.floor(innerW / cellSize));
        const gRows = Math.max(1, Math.floor(innerH / cellSize));
        const blocksPerPx = blocksPerTile / tileSize;
        for (let r = 0; r < gRows; r++) {
          const hy = innerY + r * cellSize;
          if (!target.yInBounds(hy)) continue;
          for (let c = 0; c < gCols; c++) {
            const hx = innerX + c * cellSize;
            if (
              showControls &&
              hy + cellSize > y + height - CONTROL_BTN_SIZE * 2 - 8 &&
              (hx < x + CONTROL_BTN_SIZE * 3 + 8 || hx + cellSize > x + width - CONTROL_BTN_SIZE * 3 - 8)
            ) {
              continue;
            }
            const wx = Math.round(centerX + (hx + cellSize * 0.5 - gridCenterPxX) * blocksPerPx);
            const wz = Math.round(centerZ + (hy + cellSize * 0.5 - gridCenterPxY) * blocksPerPx);
            const expanded = resolveText(clickAction, { ...state, map_x: wx, map_z: wz, map_world: worldName }, papi);
            target.addCustomHitbox(hx, hy, cellSize, cellSize, expanded, `${worldName} (${wx}, ${wz})`);
          }
        }
      }

      if (showPlayer) {
        const relX = (playerX - centerX) * pxPerBlock;
        const relY = (playerZ - centerZ) * pxPerBlock;
        if (!round || relX * relX + relY * relY <= maxR * maxR) {
          const px = Math.round(gridCenterPxX + relX);
          const py = Math.round(gridCenterPxY + relY);
          if (px >= innerX + 2 && px <= innerX + innerW - 6 && py >= innerY + 2 && py <= innerY + innerH - 6) {
            drawIcon(root, target, 'ico_player', px - 4, py - 4, theme.primary);
          }
        }
      }

      // HUD coords
      const hud = `${Math.round(centerX)}, ${Math.round(centerZ)}`;
      if (target.yInBounds(innerY + 2)) {
        target.drawMicro(hud, innerX + 3, innerY + 2, theme.text, true, 'LEFT');
      }

      if (showControls && width >= 84 && height >= 48) {
        const ctrlY = y + height - CONTROL_BTN_SIZE - 4;
        const stepBlocks = Math.max(4, Math.round(panStep / zoom));
        const curCamX = Math.round(camOffX);
        const curCamZ = Math.round(camOffZ);

        const drawCtrl = (bx: number, by: number, iconId: string, act: string, tip: string) => {
          if (!target.yInBounds(by)) return;
          drawThemedBox(root, target, bx, by, CONTROL_BTN_SIZE, CONTROL_BTN_SIZE, theme.elevated, theme.borderStrong, theme.sheen);
          drawIcon(root, target, iconId, bx + 2, by + 2, theme.text);
          target.addCustomHitbox(bx, by, CONTROL_BTN_SIZE, CONTROL_BTN_SIZE, act, tip);
        };

        const bx = x + 4;
        drawCtrl(bx, ctrlY, 'ico_chev_left', `set:${camXKey}=${curCamX - stepBlocks}`, 'Pan West');
        drawCtrl(bx + CONTROL_BTN_SIZE + 2, ctrlY - CONTROL_BTN_SIZE - 2, 'ico_chev_up', `set:${camZKey}=${curCamZ - stepBlocks}`, 'Pan North');
        drawCtrl(bx + CONTROL_BTN_SIZE + 2, ctrlY, 'ico_chev_down', `set:${camZKey}=${curCamZ + stepBlocks}`, 'Pan South');
        drawCtrl(bx + (CONTROL_BTN_SIZE + 2) * 2, ctrlY, 'ico_chev_right', `set:${camXKey}=${curCamX + stepBlocks}`, 'Pan East');

        const rx = x + width - CONTROL_BTN_SIZE - 4;
        const zoomInVal = Math.min(4, zoom * 2);
        const zoomOutVal = Math.max(0.25, zoom * 0.5);
        drawCtrl(rx, ctrlY, 'ico_zoom_in', `set:${zoomKey}=${zoomInVal}`, 'Zoom In');
        drawCtrl(rx - (CONTROL_BTN_SIZE + 2), ctrlY, 'ico_target', `set:${camXKey}=0;set:${camZKey}=0;set:${zoomKey}=1`, 'Recenter');
        drawCtrl(rx - (CONTROL_BTN_SIZE + 2) * 2, ctrlY, 'ico_zoom_out', `set:${zoomKey}=${zoomOutVal}`, 'Zoom Out');
      }
    },
  };
}
