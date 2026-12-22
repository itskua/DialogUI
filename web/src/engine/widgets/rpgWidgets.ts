import { CanvasViewport, OBJECT_ADVANCE } from '../canvas';
import { Condition, type PapiResolver } from '../condition';
import { compileOnClick } from '../actionRules';
import { measureMicro, truncate, truncateMicro } from '../fonts';
import { Val } from '../placeholders';
import { isCustomItemSpec, prettyCustomItemName, resolveMockDataSource } from '../dataSources';
import { blendRgb, themeTextShadow } from '../themes';
import type { StateMap, ThemePalette } from '../types';
import {
  clamp,
  drawIcon,
  drawThemedBox,
  drawThemedRule,
  formatNumber,
  rarityBorder,
  resolveText,
  resolveThemeColor,
  resolveTooltip,
  stateDouble,
  stateStr,
  themeFromState,
  wBool,
  wColorSpec,
  wDbl,
  wNum,
  wStr,
  type Widget,
} from './support';

// ---- Item Slot & Item Grid ----

const COMMON_BLOCKS = new Set([
  'stone', 'cobblestone', 'dirt', 'grass_block', 'oak_planks', 'diamond_block', 'gold_block',
  'iron_block', 'emerald_block', 'netherite_block', 'obsidian', 'crying_obsidian', 'beacon',
  'chest', 'ender_chest', 'crafting_table', 'furnace', 'anvil', 'enchanting_table', 'bookshelf',
  'lantern', 'soul_lantern', 'amethyst_block', 'redstone_block', 'lapis_block', 'quartz_block',
]);

export function prettifyMaterial(raw: string): string {
  const clean = raw.replace(/^minecraft:/i, '').trim().toLowerCase();
  return clean
    .split('_')
    .filter(Boolean)
    .map((w) => w.charAt(0).toUpperCase() + w.slice(1))
    .join(' ');
}

function normalizeKey(raw: string): string {
  const t = raw.trim().toLowerCase();
  return t.includes(':') ? t : `minecraft:${t}`;
}

function normalizeSlotSpec(raw: string | null): string | null {
  if (!raw || !raw.trim()) return null;
  const s = raw.trim().toLowerCase();
  if (s === 'mainhand' || s === 'main_hand' || s === 'main-hand' || s === 'hand') return 'mainhand';
  if (s === 'offhand' || s === 'off_hand' || s === 'off-hand') return 'offhand';
  if (s === 'helmet' || s === 'head') return 'helmet';
  if (s === 'chestplate' || s === 'chest') return 'chestplate';
  if (s === 'leggings' || s === 'legs') return 'leggings';
  if (s === 'boots' || s === 'feet') return 'boots';
  const idx = Number.parseInt(s, 10);
  if (/^\d+$/.test(s) && idx >= 0 && idx <= 107) return String(idx);
  throw new Error(`Invalid item_slot 'slot': ${raw} (expected mainhand, offhand, helmet, chestplate, leggings, boots, or 0..107)`);
}

interface MockSlotItem {
  material: string;
  amount?: number;
  name?: string;
  lore?: string[];
  durability?: number;
}

function resolveMockSlotItem(state: StateMap, slotSpec: string): MockSlotItem | null {
  const equip = state.__equipment as Record<string, MockSlotItem> | undefined;
  const item = equip?.[slotSpec];
  if (!item || !item.material || item.material.toLowerCase() === 'air') return null;
  return item;
}

export function parseItemSlotWidget(m: Record<string, unknown>): Widget {
  const x = wNum(m, 'x', 0);
  const y = wNum(m, 'y', 0);
  const width = Math.max(24, wNum(m, 'width', 36));
  const height = Math.max(24, wNum(m, 'height', 36));
  const slotSpec = normalizeSlotSpec(wStr(m, 'slot', null));
  const vaultRaw = wStr(m, 'vault', wStr(m, 'storage', null));
  const rawMaterial = ((wStr(m, 'material', '') ?? '').trim() || (wStr(m, 'item', '') ?? '').trim());
  const hasExplicitMaterial = rawMaterial.length > 0;
  if (!hasExplicitMaterial && !slotSpec && !(vaultRaw && vaultRaw.trim())) {
    throw new Error("item_slot widget requires a non-blank 'material' (or 'slot')");
  }
  const customSpec = hasExplicitMaterial && isCustomItemSpec(rawMaterial) ? rawMaterial.trim() : null;
  const fallbackRaw = (wStr(m, 'fallback-material', '') ?? '').trim();
  const materialKey = customSpec
    ? (fallbackRaw ? fallbackRaw.replace(/^minecraft:/i, '').toLowerCase() : 'paper')
    : (hasExplicitMaterial ? rawMaterial : 'gray_stained_glass_pane').replace(/^minecraft:/i, '').toLowerCase();
  const amount = Val.int(wStr(m, 'amount', '1') ?? '1', 1);
  const prettyName = customSpec ? prettyCustomItemName(customSpec) : prettifyMaterial(materialKey);
  const hasExplicitName = m.name != null;
  const name = !hasExplicitName ? Val.str(prettyName) : Val.str(m.name);

  const lore: Val[] = [];
  const hasExplicitLore = m.lore != null;
  if (m.lore != null) {
    if (Array.isArray(m.lore)) {
      for (const l of m.lore) if (l != null) lore.push(Val.str(l));
    } else {
      lore.push(Val.str(m.lore));
    }
  }

  const rarity = (wStr(m, 'rarity', 'common') ?? 'common').trim().toLowerCase() || 'common';
  if (!['common', 'uncommon', 'rare', 'epic', 'legendary'].includes(rarity)) {
    throw new Error(`Unknown item_slot rarity: ${rarity}`);
  }
  const badge = m.badge == null ? null : Val.str(m.badge);
  const resolveMatAtlas = (mk: string, rawAtlas: string | null) => {
    const isBlock = COMMON_BLOCKS.has(mk);
    const defAtlas = isBlock ? 'minecraft:blocks' : 'minecraft:items';
    return rawAtlas && rawAtlas.trim() ? normalizeKey(rawAtlas) : defAtlas;
  };
  const resolveMatSprite = (mk: string, rawSprite: string | null) => {
    const isBlock = COMMON_BLOCKS.has(mk);
    const defSprite = (isBlock ? 'minecraft:block/' : 'minecraft:item/') + mk;
    return rawSprite && rawSprite.trim() ? normalizeKey(rawSprite) : defSprite;
  };
  const atlasKey = resolveMatAtlas(materialKey, wStr(m, 'atlas', null));
  const spriteKey = resolveMatSprite(materialKey, wStr(m, 'sprite', null));
  const compiledSlotAct = compileOnClick(m['on-click'], wStr(m, 'action', 'noop') ?? 'noop', `slot_${x}_${y}`);
  const action = Val.str(compiledSlotAct ?? 'noop');
  const when = Condition.parse(wStr(m, 'when', null));
  const emptyName = Val.str((wStr(m, 'empty-name', wStr(m, 'empty_name', 'Empty')) ?? 'Empty').trim() || 'Empty');
  const showDurability = wBool(m, 'show-durability', true);

  return {
    when,
    renderBase(root, target, state, _tick, _host, papi, customThemes) {
      if (when && !when.test(state, papi)) return;
      const theme = themeFromState(state, customThemes);
      const rarityColor = rarityBorder(theme, rarity);
      const shadow = themeTextShadow(theme);
      const actionStr = resolveText(action, state, papi).trim() || 'noop';

      let effMatKey = materialKey;
      let effAtlas = atlasKey;
      let effSprite = spriteKey;
      let resolvedAmount = Math.max(1, amount.asInt(state));
      let resolvedName = resolveText(name, state, papi).trim();
      let resolvedLore = lore.map((l) => resolveText(l, state, papi));
      let durabilityFrac: number | null = null;

      if (slotSpec) {
        const live = resolveMockSlotItem(state, slotSpec);
        if (!live) {
          drawThemedBox(root, target, x, y, width, height, theme.recess, theme.border, theme.recess);
          const spriteY = y + Math.trunc((height - 8) / 2);
          if (hasExplicitMaterial && target.yInBounds(spriteY)) {
            const spriteX = width < 72 ? x + Math.trunc((width - 8) / 2) : x + 8;
            target.drawAtlasSprite(atlasKey, spriteKey, spriteX, spriteY);
          }
          const emptyTxt = resolveText(emptyName, state, papi).trim() || 'Empty';
          if (width >= 72) {
            const nameY = y + Math.trunc((height - 8) / 2);
            if (target.yInBounds(nameY)) {
              const tx = hasExplicitMaterial ? x + 22 : x + 8;
              const fitted = truncateMicro(emptyTxt, Math.max(0, width - (tx - x) - 8));
              if (fitted) target.drawMicro(fitted, tx, nameY, theme.textDim, shadow, 'LEFT');
            }
          }
          target.addCustomHitbox(x, y, width, height, actionStr, emptyTxt);
          return;
        }
        effMatKey = live.material.replace(/^minecraft:/i, '').toLowerCase();
        effAtlas = resolveMatAtlas(effMatKey, null);
        effSprite = resolveMatSprite(effMatKey, null);
        resolvedAmount = Math.max(1, Math.trunc(live.amount ?? 1));
        if (!hasExplicitName) {
          resolvedName = live.name && live.name.trim() ? live.name.trim() : prettifyMaterial(effMatKey);
        }
        if (!hasExplicitLore && Array.isArray(live.lore) && live.lore.length > 0) {
          resolvedLore = live.lore;
        }
        if (showDurability && typeof live.durability === 'number' && Number.isFinite(live.durability) && live.durability < 1) {
          durabilityFrac = clamp(live.durability, 0, 1);
        }
      }

      drawThemedBox(root, target, x, y, width, height, theme.recess, rarityColor, theme.sheen);
      if (!resolvedName) resolvedName = prettifyMaterial(effMatKey);
      const badgeText = badge ? resolveText(badge, state, papi).trim() : '';

      const spriteY = y + Math.trunc((height - 8) / 2);
      if (width < 72) {
        const spriteX = x + Math.trunc((width - 8) / 2);
        if (target.yInBounds(spriteY)) {
          target.drawAtlasSprite(effAtlas, effSprite, spriteX, spriteY);
        }
        if (badgeText) {
          const badgeY = y + 3;
          if (target.yInBounds(badgeY)) {
            const fitted = truncateMicro(badgeText, Math.max(0, width - 6));
            if (fitted) target.drawMicro(fitted, x + width - 3, badgeY, rarityColor, shadow, 'RIGHT');
          }
        }
        if (resolvedAmount > 1) {
          const amountY = y + height - 8;
          if (target.yInBounds(amountY)) {
            const fitted = truncateMicro(`x${resolvedAmount}`, Math.max(0, width - 6));
            if (fitted) target.drawMicro(fitted, x + width - 3, amountY, theme.textMuted, shadow, 'RIGHT');
          }
        }
      } else {
        const spriteX = x + 8;
        if (target.yInBounds(spriteY)) {
          target.drawAtlasSprite(effAtlas, effSprite, spriteX, spriteY);
        }

        let badgeReserve = 0;
        const nameY = y + 6;
        if (badgeText) {
          const fittedBadge = truncateMicro(badgeText, Math.max(0, width - 30));
          const badgeW = measureMicro(fittedBadge);
          if (badgeW > 0 && target.yInBounds(nameY)) {
            target.drawMicro(fittedBadge, x + width - 8, nameY, rarityColor, shadow, 'RIGHT');
            badgeReserve = badgeW + 6;
          }
        }

        const nameMaxW = width - 22 - 8 - badgeReserve;
        if (nameMaxW > 0 && target.yInBounds(nameY)) {
          const fittedName = truncate(resolvedName, nameMaxW, true);
          if (fittedName) target.drawText(fittedName, x + 22, nameY, theme.text, true, shadow, 'LEFT');
        }

        let subtitle = resolvedLore.find((l) => l.trim().length > 0)?.trim() ?? '';
        if (!subtitle) subtitle = rarity;
        const stackText = resolvedAmount > 1 ? `x${resolvedAmount}` : '';
        const stackW = stackText ? measureMicro(truncateMicro(stackText, Math.max(0, width - 30))) + 4 : 0;
        const subY = y + 18;
        if (target.yInBounds(subY)) {
          const subMaxW = width - 22 - 8 - stackW;
          if (subMaxW > 0) {
            const fittedSub = truncateMicro(subtitle, subMaxW);
            if (fittedSub) target.drawMicro(fittedSub, x + 22, subY, theme.textMuted, shadow, 'LEFT');
          }
          if (stackText) {
            const fittedStack = truncateMicro(stackText, Math.max(0, width - 30));
            if (fittedStack) target.drawMicro(fittedStack, x + width - 8, subY, theme.textMuted, shadow, 'RIGHT');
          }
        }
      }

      if (durabilityFrac !== null && width >= 20) {
        const barX = x + 4;
        const barY = y + height - 4;
        const barW = width - 8;
        const fillW = Math.max(2, Math.round(barW * durabilityFrac));
        const durCol = durabilityFrac > 0.5 ? theme.success : durabilityFrac > 0.2 ? theme.gold : theme.danger;
        for (let dx = 0; dx < barW; dx += 2) {
          drawIcon(root, target, 'px_2', barX + dx, barY, dx < fillW ? durCol : theme.border);
        }
      }

      target.addItemHitbox(x, y, width, height, actionStr, {
        material: effMatKey,
        amount: resolvedAmount,
        name: resolvedName,
        lore: resolvedLore,
        rarity,
      });
    },
  };
}

export function parseItemGridWidgets(m: Record<string, unknown>): Widget[] {
  const gridX = wNum(m, 'x', 0);
  const gridY = wNum(m, 'y', 0);
  const columns = wNum(m, 'columns', 4);
  if (columns < 1) throw new Error(`item_grid columns must be >= 1: ${columns}`);
  const slotWidth = Math.max(24, wNum(m, 'slot-width', 36));
  const slotHeight = Math.max(24, wNum(m, 'slot-height', 36));
  const gapX = Math.max(0, wNum(m, 'gap-x', 6));
  const gapY = Math.max(0, wNum(m, 'gap-y', 6));
  const sourceRaw = (wStr(m, 'source', '') ?? '').trim();
  if (sourceRaw) {
    const source = Val.str(sourceRaw);
    const defaultSlots = sourceRaw.toLowerCase().startsWith('player_inventory') ? 36 : 27;
    const rowsNum = wNum(m, 'rows', 0);
    const maxSlots = clamp(wNum(m, 'limit', wNum(m, 'size', rowsNum > 0 ? rowsNum * columns : defaultSlots)), 1, 108);
    const offset = Val.int(wStr(m, 'offset', '0') ?? '0', 0);
    const rarity = (wStr(m, 'rarity', 'common') ?? 'common').trim().toLowerCase() || 'common';
    const mode = (wStr(m, 'mode', 'display') ?? 'display').trim().toLowerCase() || 'display';
    const quickMove = wBool(m, 'quick-move', wBool(m, 'quick_move', false));
    const emptyName = Val.str((wStr(m, 'empty-name', wStr(m, 'empty_name', 'Empty')) ?? 'Empty').trim() || 'Empty');
    const actionRaw = compileOnClick(
      m['on-click'],
      wStr(m, 'action', wStr(m, 'item-action', wStr(m, 'on-select', ''))) ?? '',
      `grid_${gridX}_${gridY}`
    );
    const actionTpl = actionRaw && actionRaw.trim() ? Val.str(actionRaw) : null;
    const when = Condition.parse(wStr(m, 'when', null));

    return [{
      when,
      renderBase(root, target, state, _tick, _host, papi, customThemes) {
        if (when && !when.test(state, papi)) return;
        const theme = themeFromState(state, customThemes);
        const shadow = themeTextShadow(theme);
        const rarityColor = rarityBorder(theme, rarity);
        const srcSpec = resolveText(source, state, papi).trim();
        const rows = resolveMockDataSource(srcSpec, state);
        const start = Math.max(0, offset.asInt(state));
        const isVaultLike =
          srcSpec.toLowerCase().startsWith('storage:') ||
          srcSpec.toLowerCase() === 'player_inventory' ||
          srcSpec.toLowerCase() === 'ender_chest';
        const renderCount = isVaultLike ? maxSlots : Math.min(maxSlots, Math.max(0, rows.length - start));
        const emptyTxt = resolveText(emptyName, state, papi).trim() || 'Empty';

        for (let cell = 0; cell < renderCount; cell++) {
          const dataIdx = start + cell;
          const col = cell % columns;
          const row = Math.trunc(cell / columns);
          const sx = gridX + col * (slotWidth + gapX);
          const sy = gridY + row * (slotHeight + gapY);
          if (!target.yInBounds(sy)) continue;
          const entry = dataIdx < rows.length ? rows[dataIdx] : {};
          const slotNum = typeof entry.slot === 'number' ? entry.slot : dataIdx;
          let act = 'noop';
          if (mode !== 'display' && isVaultLike) {
            act = `slot_interact:${srcSpec}|${slotNum}|${mode}|${quickMove ? '1' : '0'}||`;
          } else if (actionTpl) {
            let pre = actionTpl.raw
              .replaceAll('{slot}', String(slotNum))
              .replaceAll('{item_slot}', String(slotNum))
              .replaceAll('{item_index}', String(dataIdx))
              .replaceAll('{item_id}', String(entry.id ?? slotNum))
              .replaceAll('{item_label}', String(entry.label ?? ''));
            for (const [k, v] of Object.entries(entry)) {
              if (v != null) pre = pre.replaceAll(`{item.${k}}`, String(v));
            }
            act = resolveText(Val.str(pre), state, papi).trim() || 'noop';
          }
          const rawMat = typeof entry.material === 'string' ? entry.material : '';
          const isEmpty = !rawMat || rawMat.toLowerCase() === 'air' || Boolean(entry.empty);
          if (isEmpty) {
            drawThemedBox(root, target, sx, sy, slotWidth, slotHeight, theme.recess, theme.border, theme.recess);
            target.addCustomHitbox(sx, sy, slotWidth, slotHeight, act, emptyTxt);
            continue;
          }
          const mk = isCustomItemSpec(rawMat) ? 'paper' : rawMat.replace(/^minecraft:/i, '').toLowerCase();
          const isBlock = COMMON_BLOCKS.has(mk);
          const effAtlas = isBlock ? 'minecraft:blocks' : 'minecraft:items';
          const effSprite = (isBlock ? 'minecraft:block/' : 'minecraft:item/') + mk;
          const amt = typeof entry.amount === 'number' ? Math.max(1, Math.trunc(entry.amount)) : 1;
          const itemName = typeof entry.name === 'string' && entry.name.trim() ? entry.name.trim() : prettifyMaterial(mk);
          drawThemedBox(root, target, sx, sy, slotWidth, slotHeight, theme.recess, rarityColor, theme.sheen);
          const spriteY = sy + Math.trunc((slotHeight - 8) / 2);
          const spriteX = slotWidth < 72 ? sx + Math.trunc((slotWidth - 8) / 2) : sx + 8;
          if (target.yInBounds(spriteY)) target.drawAtlasSprite(effAtlas, effSprite, spriteX, spriteY);
          if (amt > 1) {
            const ay = sy + slotHeight - 8;
            if (target.yInBounds(ay)) {
              target.drawMicro(`x${amt}`, sx + slotWidth - 3, ay, theme.textMuted, shadow, 'RIGHT');
            }
          }
          target.addItemHitbox(sx, sy, slotWidth, slotHeight, act, {
            material: mk,
            amount: amt,
            name: itemName,
            lore: [],
            rarity,
          });
        }
      },
    }];
  }
  const slots = m.slots;
  if (!Array.isArray(slots) || slots.length === 0) {
    throw new Error("item_grid widget requires a non-empty 'slots' list (or a 'source')");
  }
  const gridWhen = wStr(m, 'when', null);
  return slots.map((entry, i) => {
    if (!entry || typeof entry !== 'object' || Array.isArray(entry)) {
      throw new Error('item_grid slots must be mappings');
    }
    const copy: Record<string, unknown> = { ...(entry as Record<string, unknown>) };
    const col = i % columns;
    const row = Math.trunc(i / columns);
    copy.x = gridX + col * (slotWidth + gapX);
    copy.y = gridY + row * (slotHeight + gapY);
    if (copy.width == null) copy.width = slotWidth;
    if (copy.height == null) copy.height = slotHeight;
    const slotWhen = copy.when != null ? String(copy.when) : null;
    const hasOuter = Boolean(gridWhen && gridWhen.trim());
    const hasInner = Boolean(slotWhen && slotWhen.trim());
    if (hasOuter && hasInner) copy.when = `(${gridWhen}) && (${slotWhen})`;
    else if (hasOuter) copy.when = gridWhen;
    else if (hasInner) copy.when = slotWhen;
    else delete copy.when;
    return parseItemSlotWidget(copy);
  });
}

// ---- Graph / Skill Tree ----

interface GraphNodeDef {
  id: string;
  worldX: number;
  worldY: number;
  label: Val | null;
  icon: Val | null;
  atlas: Val | null;
  atlasSprite: Val | null;
  status: Val;
  unlockedWhen: Condition | null;
  availableWhen: Condition | null;
  lockedWhen: Condition | null;
  colorSpec: string | null;
  borderSpec: string | null;
  tooltip: Val | null;
  action: Val | null;
  when: Condition | null;
}

interface GraphEdgeDef {
  fromId: string;
  toId: string;
  colorSpec: string | null;
  solid: boolean;
  dotSize: number;
  stepPx: number;
  when: Condition | null;
}

const TOOLBAR_HEIGHT = 16;
const CTRL_SIZE = 12;
const GRID_Y_STEP = 6;
const DEFAULT_ZOOMS = [0.72, 1.0, 1.35];
const DEFAULT_ZOOM_LABELS = ['OVERVIEW', 'STANDARD', 'DETAIL'];

function snapGridY(y: number): number {
  return Math.trunc((y + Math.trunc(GRID_Y_STEP / 2)) / GRID_Y_STEP) * GRID_Y_STEP;
}

function floorMod(a: number, b: number): number {
  return ((a % b) + b) % b;
}

function drawSnappedLine(
  vp: CanvasViewport,
  x0: number,
  y0: number,
  x1: number,
  y1: number,
  dotSize: number,
  stepPx: number,
  rgb: number
): void {
  const id = dotSize <= 1 ? 'px_1' : dotSize <= 2 ? 'px_2' : 'px_4';
  const step = Math.max(2, stepPx);
  const dx = x1 - x0;
  const dy = y1 - y0;
  const dist = Math.hypot(dx, dy);
  const segments = dist <= 0 ? 0 : Math.max(1, Math.round(dist / step));
  const color = rgb & 0xffffff;
  for (let i = 0; i <= segments; i++) {
    const t = segments === 0 ? 0 : i / segments;
    const px = Math.round(x0 + dx * t);
    const py = snapGridY(Math.round(y0 + dy * t));
    vp.drawClippedSprite(id, px, py, color);
  }
}

function drawSnappedRing(
  vp: CanvasViewport,
  cx: number,
  cy: number,
  worldRadius: number,
  stepPx: number,
  rgb: number
): void {
  if (worldRadius <= 0) return;
  const screenR = worldRadius * vp.zoom;
  if (screenR < 4) return;
  const scx = vp.screenX(cx);
  const scy = vp.screenY(cy);
  const count = clamp(Math.round((2 * Math.PI * screenR) / Math.max(3, stepPx)), 12, 64);
  const color = rgb & 0xffffff;
  for (let i = 0; i < count; i++) {
    const angle = (2 * Math.PI * i) / count;
    const px = scx + Math.round(Math.cos(angle) * screenR);
    const py = snapGridY(scy + Math.round(Math.sin(angle) * screenR));
    vp.drawClippedSprite('px_1', px, py, color);
  }
}

function renderStarfield(vp: CanvasViewport, theme: ThemePalette, camX: number, camY: number): void {
  const dim = blendRgb(theme.recess, theme.textDim, 0.28);
  const bright = blendRgb(theme.recess, theme.primary, 0.35);
  const pxOffX = Math.round(-camX * 0.35);
  const pxOffY = Math.round(-camY * 0.35);
  const w = vp.clipWidth;
  const h = vp.clipHeight;
  if (w < 8 || h < 8) return;
  const starCount = clamp(Math.trunc((w * h) / 750), 12, 40);
  for (let i = 0; i < starCount; i++) {
    let hash = Math.imul(i, 0x45d9f3b) ^ 0x27d4eb2d;
    hash = Math.imul((hash >>> 16) ^ hash, 0x45d9f3b);
    const rx = floorMod((hash & 0x7fff) + pxOffX, w - 2);
    const ry = floorMod(((hash >>> 15) & 0x7fff) + pxOffY, h - 2);
    const sx = vp.clipX + 1 + rx;
    const sy = snapGridY(vp.clipY + 1 + ry);
    vp.drawClippedSprite(i % 7 === 0 ? 'px_2' : 'px_1', sx, sy, i % 5 === 0 ? bright : dim);
  }
}

export function parseGraphWidget(m: Record<string, unknown>): Widget {
  const x = wNum(m, 'x', 0);
  const y = wNum(m, 'y', 0);
  const width = Math.max(40, wNum(m, 'width', 220));
  const height = Math.max(40, wNum(m, 'height', 140));
  const nodeSize = clamp(wNum(m, 'node-size', 18), 12, 24);
  const camXKey = (wStr(m, 'cam-x-key', 'graph_cam_x') ?? 'graph_cam_x').trim() || 'graph_cam_x';
  const camYKey = (wStr(m, 'cam-y-key', 'graph_cam_y') ?? 'graph_cam_y').trim() || 'graph_cam_y';
  const zoomKey = (wStr(m, 'zoom-key', 'graph_zoom') ?? 'graph_zoom').trim() || 'graph_zoom';
  const selectedKey = (wStr(m, 'selected-key', 'graph_selected') ?? 'graph_selected').trim() || 'graph_selected';

  let zoomLevels = [...DEFAULT_ZOOMS];
  if (Array.isArray(m['zoom-levels']) && m['zoom-levels'].length > 0) {
    const parsed = m['zoom-levels']
      .map((o) => Number(o))
      .filter((d) => Number.isFinite(d) && d > 0.1 && d <= 4.0);
    if (parsed.length > 0) zoomLevels = parsed;
  }
  let zoomLabels: string[];
  if (Array.isArray(m['zoom-labels']) && m['zoom-labels'].length > 0) {
    zoomLabels = zoomLevels.map((z, i) => {
      const raw = m['zoom-labels'] as unknown[];
      return i < raw.length && raw[i] != null && String(raw[i]).trim()
        ? String(raw[i]).trim()
        : `${Math.round(z * 100)}%`;
    });
  } else if (zoomLevels.length === DEFAULT_ZOOM_LABELS.length) {
    zoomLabels = [...DEFAULT_ZOOM_LABELS];
  } else {
    zoomLabels = zoomLevels.map((z) => `${Math.round(z * 100)}%`);
  }

  const defaultZoomIndex = clamp(wNum(m, 'default-zoom', zoomLevels.length > 1 ? 1 : 0), 0, zoomLevels.length - 1);
  const panStep = Math.max(4, wNum(m, 'pan-step', 28));
  const showControls = wBool(m, 'show-controls', true);
  const starfield = wBool(m, 'starfield', true);
  const focusOnClick = wBool(m, 'focus-on-click', false);

  let ringRadii: number[] = [32];
  if (m.rings === false) ringRadii = [];
  else if (Array.isArray(m.rings)) {
    ringRadii = m.rings.map((o) => Number(o)).filter((d) => Number.isFinite(d) && d > 0);
  }

  const bgSpec = wColorSpec(m, 'bg');
  const borderSpec = wColorSpec(m, 'border');
  const onSelect = m['on-select'] == null ? null : Val.str(m['on-select']);
  const when = Condition.parse(wStr(m, 'when', null));

  const rawNodes = m.nodes;
  if (!Array.isArray(rawNodes) || rawNodes.length === 0) {
    throw new Error("Graph widget requires a non-empty 'nodes' list");
  }
  const seen = new Set<string>();
  const nodes: GraphNodeDef[] = rawNodes.map((o) => {
    if (!o || typeof o !== 'object' || Array.isArray(o)) throw new Error('Graph node entries must be maps');
    const nm = o as Record<string, unknown>;
    const id = (wStr(nm, 'id', '') ?? '').trim();
    if (!id) throw new Error("Graph node requires a non-blank 'id'");
    if (seen.has(id)) throw new Error(`Duplicate graph node id: ${id}`);
    seen.add(id);
    return {
      id,
      worldX: wDbl(nm, 'x', 0),
      worldY: wDbl(nm, 'y', 0),
      label: nm.label == null ? null : Val.str(nm.label),
      icon: nm.icon == null ? null : Val.str(nm.icon),
      atlas: nm.atlas == null ? null : Val.str(nm.atlas),
      atlasSprite: nm['atlas-sprite'] == null ? null : Val.str(nm['atlas-sprite']),
      status: Val.str(wStr(nm, 'status', wStr(nm, 'state', 'available') ?? 'available') ?? 'available'),
      unlockedWhen: Condition.parse(wStr(nm, 'unlocked-when', null)),
      availableWhen: Condition.parse(wStr(nm, 'available-when', null)),
      lockedWhen: Condition.parse(wStr(nm, 'locked-when', null)),
      colorSpec: wColorSpec(nm, 'color'),
      borderSpec: wColorSpec(nm, 'border'),
      tooltip: nm.tooltip == null ? null : Val.str(nm.tooltip),
      action: nm.action == null ? null : Val.str(nm.action),
      when: Condition.parse(wStr(nm, 'when', null)),
    };
  });
  const nodeById = new Map(nodes.map((n) => [n.id, n]));

  const edges: GraphEdgeDef[] = Array.isArray(m.edges)
    ? m.edges.map((o) => {
        if (!o || typeof o !== 'object' || Array.isArray(o)) throw new Error('Graph edge entries must be maps');
        const em = o as Record<string, unknown>;
        const fromId = (wStr(em, 'from', '') ?? '').trim();
        const toId = (wStr(em, 'to', '') ?? '').trim();
        if (!fromId || !toId) throw new Error("Graph edge requires non-blank 'from' and 'to'");
        const solid = (wStr(em, 'style', 'dashed') ?? 'dashed').trim().toLowerCase() === 'solid';
        return {
          fromId,
          toId,
          colorSpec: wColorSpec(em, 'color'),
          solid,
          dotSize: clamp(wNum(em, 'dot-size', 2), 1, 6),
          stepPx: Math.max(1, wNum(em, 'step', solid ? 2 : 5)),
          when: Condition.parse(wStr(em, 'when', null)),
        };
      })
    : [];

  let maxAbsX = 48;
  let maxAbsY = 48;
  for (const n of nodes) {
    maxAbsX = Math.max(maxAbsX, Math.abs(n.worldX) + 24);
    maxAbsY = Math.max(maxAbsY, Math.abs(n.worldY) + 24);
  }
  const maxPanX = Math.max(panStep, wNum(m, 'max-pan-x', Math.ceil(maxAbsX)));
  const maxPanY = Math.max(panStep, wNum(m, 'max-pan-y', Math.ceil(maxAbsY)));

  const hasToolbar = showControls && width >= 116 && height >= 48;
  const vx = x + 2;
  const vy = y + (hasToolbar ? TOOLBAR_HEIGHT + 2 : 2);
  const vw = Math.max(1, width - 4);
  const vh = Math.max(1, height - (hasToolbar ? TOOLBAR_HEIGHT + 4 : 4));

  const resolveNodeStatus = (node: GraphNodeDef, state: StateMap, papi?: PapiResolver): string => {
    if (node.unlockedWhen?.test(state, papi)) return 'unlocked';
    if (node.availableWhen?.test(state, papi)) return 'available';
    if (node.lockedWhen?.test(state, papi)) return 'locked';
    const raw = resolveText(node.status, state, papi).trim().toLowerCase();
    return raw || 'available';
  };

  const isActiveStatus = (s: string) => s === 'unlocked' || s === 'mastered' || s === 'core';

  return {
    when,
    renderBase(root, target, state, _tick, _host, papi, customThemes) {
      const theme = themeFromState(state, customThemes);
      const shadow = themeTextShadow(theme);
      const outerBorder = borderSpec ? resolveThemeColor(theme, borderSpec, theme.borderStrong) : theme.borderStrong;
      const vpBg = bgSpec ? resolveThemeColor(theme, bgSpec, theme.recess) : theme.recess;

      drawThemedBox(root, target, x, y, width, height, vpBg, outerBorder, theme.surface);

      const zoomIdx = clamp(Math.round(stateDouble(state, zoomKey, defaultZoomIndex)), 0, zoomLevels.length - 1);
      const zoom = zoomLevels[zoomIdx];
      const camX = clamp(stateDouble(state, camXKey, 0), -maxPanX, maxPanX);
      const camY = clamp(stateDouble(state, camYKey, 0), -maxPanY, maxPanY);
      const selectedId = stateStr(state, selectedKey, '');

      if (hasToolbar) {
        const barY = y + 3;
        const labelY = barY + 3;
        const controlsW = CTRL_SIZE * 7 + 14;
        const maxLabelW = Math.max(0, width - controlsW - 14);
        const shown = truncateMicro(`VIEW: ${zoomLabels[zoomIdx]}`, maxLabelW);
        if (shown && target.yInBounds(labelY)) {
          target.drawMicro(shown, x + 6, labelY, theme.textSecondary, shadow, 'LEFT');
        }

        const right = x + width - 5;
        const resetX = right - CTRL_SIZE;
        const zoomInX = resetX - CTRL_SIZE - 4;
        const zoomOutX = zoomInX - CTRL_SIZE - 1;
        const panRightX = zoomOutX - CTRL_SIZE - 5;
        const panDownX = panRightX - CTRL_SIZE - 1;
        const panUpX = panDownX - CTRL_SIZE - 1;
        const panLeftX = panUpX - CTRL_SIZE - 1;

        const maxZoom = zoomLevels.length - 1;
        const drawCtrl = (
          bx: number,
          iconId: string | null,
          glyph: string | null,
          enabled: boolean,
          action: string,
          tip: string
        ) => {
          drawThemedBox(
            root,
            target,
            bx,
            barY,
            CTRL_SIZE,
            CTRL_SIZE,
            enabled ? theme.elevated : theme.recess,
            enabled ? theme.borderStrong : theme.border,
            enabled ? theme.sheen : theme.recess
          );
          const fg = enabled ? theme.text : theme.textDim;
          if (iconId) drawIcon(root, target, iconId, bx + 2, barY + 2, fg);
          else if (glyph && target.yInBounds(barY + 2)) {
            target.drawText(glyph, bx + Math.trunc(CTRL_SIZE / 2), barY + 2, fg, true, shadow, 'CENTER');
          }
          target.addCustomHitbox(bx, barY, CTRL_SIZE, CTRL_SIZE, enabled ? action : 'noop', tip);
        };

        drawCtrl(panLeftX, 'ico_chev_left', null, true, `step_state:${camXKey}:-${panStep}:-${maxPanX}:${maxPanX}`, 'PAN LEFT');
        drawCtrl(panUpX, 'ico_chev_up', null, true, `step_state:${camYKey}:-${panStep}:-${maxPanY}:${maxPanY}`, 'PAN UP');
        drawCtrl(panDownX, 'ico_chev_down', null, true, `step_state:${camYKey}:${panStep}:-${maxPanY}:${maxPanY}`, 'PAN DOWN');
        drawCtrl(panRightX, 'ico_chev_right', null, true, `step_state:${camXKey}:${panStep}:-${maxPanX}:${maxPanX}`, 'PAN RIGHT');
        drawCtrl(zoomOutX, null, '-', zoomIdx > 0, `step_state:${zoomKey}:-1:0:${maxZoom}`, 'ZOOM OUT');
        drawCtrl(zoomInX, null, '+', zoomIdx < maxZoom, `step_state:${zoomKey}:1:0:${maxZoom}`, 'ZOOM IN');
        drawCtrl(
          resetX,
          'ico_target',
          null,
          true,
          `set_state:${camXKey}=0;set_state:${camYKey}=0;set_state:${zoomKey}=${defaultZoomIndex}`,
          'RECENTER VIEW'
        );
        drawThemedRule(root, target, vx, vy - 1, vw, theme.border);
      }

      const vp = target.viewport(vx, vy, vw, vh, camX, camY, zoom);
      if (vp.isEmpty()) return;

      if (starfield) renderStarfield(vp, theme, camX, camY);
      const ringColor = blendRgb(vpBg, theme.borderStrong, 0.55);
      for (const radius of ringRadii) drawSnappedRing(vp, 0, 0, radius, 5, ringColor);

      const resolvedStatuses = new Map<string, string>();
      const visibleIds = new Set<string>();
      for (const node of nodes) {
        if (node.when && !node.when.test(state, papi)) continue;
        visibleIds.add(node.id);
        resolvedStatuses.set(node.id, resolveNodeStatus(node, state, papi));
      }

      // Pass 1: edges
      for (const edge of edges) {
        if (edge.when && !edge.when.test(state, papi)) continue;
        if (!visibleIds.has(edge.fromId) || !visibleIds.has(edge.toId)) continue;
        const a = nodeById.get(edge.fromId);
        const b = nodeById.get(edge.toId);
        if (!a || !b) continue;
        const stA = resolvedStatuses.get(a.id) ?? 'available';
        const stB = resolvedStatuses.get(b.id) ?? 'available';
        let edgeColor: number;
        if (edge.colorSpec) {
          edgeColor = resolveThemeColor(theme, edge.colorSpec, theme.borderStrong);
        } else if (isActiveStatus(stA) && isActiveStatus(stB)) {
          edgeColor = theme.gold;
        } else if (isActiveStatus(stA) || isActiveStatus(stB)) {
          edgeColor = stA === 'locked' || stB === 'locked' ? theme.borderStrong : theme.primary;
        } else {
          edgeColor = theme.border;
        }
        const step = edge.solid ? edge.stepPx : Math.max(3, Math.round(edge.stepPx * Math.max(0.7, zoom)));
        drawSnappedLine(vp, vp.screenX(a.worldX), vp.screenY(a.worldY), vp.screenX(b.worldX), vp.screenY(b.worldY), edge.dotSize, step, edgeColor);
      }

      // Pass 2: nodes
      const fillSp = root.atlas.ensureThemedFill(nodeSize, nodeSize);
      const borderSp = root.atlas.ensureThemedBorder(nodeSize, nodeSize);
      const resolvedOnSelect = resolveText(onSelect, state, papi).trim();
      const half = Math.trunc(nodeSize / 2);

      for (const node of nodes) {
        if (!visibleIds.has(node.id)) continue;
        const centerX = vp.screenX(node.worldX);
        const ny = snapGridY(vp.screenY(node.worldY) - half);
        const nx = centerX - half;
        if (!vp.containsRect(nx, ny, nodeSize, nodeSize)) continue;

        const status = resolvedStatuses.get(node.id) ?? 'available';
        const selected = node.id === selectedId;

        let nodeFill: number;
        if (node.colorSpec) {
          nodeFill = resolveThemeColor(theme, node.colorSpec, theme.elevated);
        } else {
          const base =
            status === 'locked'
              ? theme.recess
              : status === 'unlocked'
                ? blendRgb(theme.recess, theme.success, 0.24)
                : status === 'mastered'
                  ? blendRgb(theme.recess, theme.gold, 0.28)
                  : status === 'core'
                    ? blendRgb(theme.recess, theme.epic, 0.34)
                    : blendRgb(theme.recess, theme.primary, 0.18);
          nodeFill = selected ? blendRgb(base, theme.primary, 0.16) : base;
        }

        let nodeBorder: number;
        if (selected) nodeBorder = theme.borderActive;
        else if (node.borderSpec) nodeBorder = resolveThemeColor(theme, node.borderSpec, theme.borderStrong);
        else if (status === 'locked') nodeBorder = theme.border;
        else if (status === 'unlocked') nodeBorder = theme.success;
        else if (status === 'mastered') nodeBorder = theme.gold;
        else if (status === 'core') nodeBorder = theme.epic;
        else nodeBorder = theme.primary;

        vp.drawClippedSprite(fillSp, nx, ny, nodeFill);
        vp.drawClippedSprite(borderSp, nx, ny, nodeBorder);
        if (selected) {
          const markerY = ny + GRID_Y_STEP;
          vp.drawClippedSprite('px_2', nx - 2, markerY, theme.borderActive);
          vp.drawClippedSprite('px_2', nx + nodeSize, markerY, theme.borderActive);
        }

        // Node icon
        const iconY = ny + (nodeSize - 8 >= GRID_Y_STEP ? GRID_Y_STEP : 0);
        if (status === 'locked') {
          vp.drawClippedSprite('ico_lock', centerX - 4, iconY, theme.textDim);
        } else if (node.atlasSprite && resolveText(node.atlasSprite, state, papi).trim()) {
          const spStr = resolveText(node.atlasSprite, state, papi).trim();
          const atlasStr = node.atlas ? resolveText(node.atlas, state, papi).trim() : '';
          vp.drawClippedAtlasSprite(
            atlasStr,
            spStr,
            centerX - Math.trunc(OBJECT_ADVANCE / 2),
            ny + Math.trunc((nodeSize - OBJECT_ADVANCE) / 2)
          );
        } else {
          let iconId = node.icon ? resolveText(node.icon, state, papi).trim() : '';
          if (!iconId) {
            iconId = status === 'core' ? 'ico_star' : status === 'mastered' ? 'ico_check' : 'ico_diamond';
          }
          const sp = root.atlas.get(iconId);
          if (sp) {
            const tint =
              status === 'unlocked'
                ? theme.success
                : status === 'mastered'
                  ? theme.gold
                  : status === 'core'
                    ? theme.epic
                    : theme.text;
            vp.drawClippedSprite(sp, centerX - Math.trunc(sp.width / 2), iconY, tint);
          }
        }

        if (node.label) {
          const lbl = resolveText(node.label, state, papi);
          if (lbl) {
            const labelY = ny + nodeSize + 2;
            const labelCol = status === 'locked' ? theme.textDim : selected ? theme.text : theme.textSecondary;
            vp.drawClippedMicro(lbl, centerX, labelY, labelCol, shadow, 'CENTER');
          }
        }

        let combined = `set_state:${selectedKey}=${node.id}`;
        if (focusOnClick) {
          const cxStr = formatNumber(clamp(node.worldX, -maxPanX, maxPanX), true);
          const cyStr = formatNumber(clamp(node.worldY, -maxPanY, maxPanY), true);
          combined += `;set_state:${camXKey}=${cxStr};set_state:${camYKey}=${cyStr}`;
        }
        const nodeAct = node.action ? resolveText(node.action, state, papi).trim() : '';
        if (nodeAct) combined += `;${nodeAct}`;
        if (resolvedOnSelect) combined += `;${resolvedOnSelect}`;
        const tooltip = resolveTooltip(node.tooltip, state, papi);
        vp.addClippedHitbox(nx, ny, nodeSize, nodeSize, combined, tooltip);
      }
    },
  };
}
