import type { ThemePalette } from './types';
import { rgbToHex } from './themes';

export interface EditableElementNode {
  id: string;
  index: number;
  type: string;
  label: string;
  x: number;
  y: number;
  width: number;
  height: number;
  resizable: boolean;
  isFlow: boolean;
  startLine: number;
  endLine: number;
  fromOffset: number;
  toOffset: number;
}

const DEFAULT_SIZE_BY_TYPE: Record<string, [number, number, boolean]> = {
  text: [96, 10, false],
  button: [96, 20, true],
  box: [120, 48, true],
  sprite: [48, 24, false],
  hitbox: [80, 20, true],
  smooth_bar: [100, 8, true],
  bar: [80, 8, true],
  nine_slice: [100, 40, true],
  divider: [120, 4, true],
  toggle: [120, 18, true],
  checkbox: [120, 16, true],
  stepper: [120, 18, true],
  slider: [140, 18, true],
  dropdown: [120, 18, true],
  segmented: [160, 18, true],
  tabs: [200, 18, true],
  pager: [180, 20, true],
  toast: [180, 20, true],
  item_slot: [36, 36, true],
  item_grid: [160, 80, false],
  graph: [220, 140, true],
  skill_tree: [220, 140, true],
  scroll_list: [200, 104, true],
  radial_ring: [48, 48, true],
  sparkline: [140, 36, true],
  radar_chart: [110, 110, true],
  player_head: [12, 12, false],
  atlas_sprite: [12, 12, false],
};

export function snapCoord(value: number, snapGrid: number): number {
  const g = Math.max(1, Math.trunc(snapGrid));
  return Math.round(value / g) * g;
}

function parseIntField(block: string, key: string): number | null {
  const flowRe = new RegExp(`(?:^|[,{\\s])${key}\\s*:\\s*(-?\\d+)\\b`, 'm');
  const m = flowRe.exec(block);
  if (!m) return null;
  const n = Number.parseInt(m[1], 10);
  return Number.isFinite(n) ? n : null;
}

function parseStrField(block: string, key: string): string | null {
  const re = new RegExp(`(?:^|[,{\\s])${key}\\s*:\\s*(?:"([^"]*)"|'([^']*)'|([^,}\\n#]+))`, 'm');
  const m = re.exec(block);
  if (!m) return null;
  return (m[1] ?? m[2] ?? m[3] ?? '').trim();
}

/**
 * Extracts YAML element nodes for the active viewport/breakpoint with exact source character offsets
 * so the Visual Builder can highlight, click-select, drag-move, and resize elements two-way.
 */
export function extractEditableElements(yamlText: string, activeViewport?: 'compact' | 'wide'): EditableElementNode[] {
  const lines = yamlText.split('\n');
  const lineOffsets: number[] = [];
  let acc = 0;
  for (const line of lines) {
    lineOffsets.push(acc);
    acc += line.length + 1;
  }

  const hasBreakpoints = /^breakpoints\s*:/m.test(yamlText);
  let inBreakpoints = false;
  let currentBp: string | null = null;
  let bpIndent = -1;

  const results: EditableElementNode[] = [];
  let inElements = false;
  let elementsIndent = -1;
  let itemIndent = -1;

  for (let i = 0; i < lines.length; i++) {
    const line = lines[i];
    const trimmed = line.trim();
    if (!trimmed || trimmed.startsWith('#')) continue;
    const indent = line.length - line.trimStart().length;

    if (indent === 0) {
      inBreakpoints = /^breakpoints\s*:/.test(trimmed);
      currentBp = null;
      bpIndent = -1;
    } else if (inBreakpoints) {
      const bpMatch = /^([a-zA-Z0-9_-]+)\s*:\s*$/.exec(trimmed);
      if (bpMatch && (bpIndent < 0 || indent === bpIndent)) {
        bpIndent = indent;
        currentBp = bpMatch[1].toLowerCase();
        inElements = false;
        elementsIndent = -1;
        itemIndent = -1;
        continue;
      }
    }

    if (!inElements) {
      if (/^elements\s*:\s*$/.test(trimmed)) {
        if (hasBreakpoints && activeViewport && inBreakpoints && currentBp && currentBp !== activeViewport) {
          continue;
        }
        inElements = true;
        elementsIndent = indent;
        itemIndent = -1;
      }
      continue;
    }

    // Left elements: block
    if (indent <= elementsIndent && !trimmed.startsWith('-')) {
      inElements = false;
      elementsIndent = -1;
      itemIndent = -1;
      if (/^elements\s*:\s*$/.test(trimmed)) {
        if (!(hasBreakpoints && activeViewport && inBreakpoints && currentBp && currentBp !== activeViewport)) {
          inElements = true;
          elementsIndent = indent;
        }
      }
      continue;
    }

    if (trimmed.startsWith('-')) {
      if (itemIndent < 0) itemIndent = indent;
      if (indent !== itemIndent) continue;

      const startLine = i;
      let endLine = i;
      const isFlow = /^-\s*\{/.test(trimmed);
      if (!isFlow) {
        for (let j = i + 1; j < lines.length; j++) {
          const nextLine = lines[j];
          const nextTrim = nextLine.trim();
          if (!nextTrim || nextTrim.startsWith('#')) continue;
          const nextIndent = nextLine.length - nextLine.trimStart().length;
          if (nextIndent <= itemIndent) break;
          endLine = j;
        }
      }

      const fromOffset = lineOffsets[startLine];
      const toOffset = lineOffsets[endLine] + lines[endLine].length;
      const block = yamlText.slice(fromOffset, toOffset);
      const rawType = (parseStrField(block, 'type') ?? 'sprite').toLowerCase();
      // Skip pure layout containers without explicit coordinates
      const x = parseIntField(block, 'x');
      const y = parseIntField(block, 'y');
      if (x === null && y === null && ['column', 'vstack', 'stack', 'row', 'hstack', 'grid', 'card', 'spacer', 'repeat', 'use', 'include'].includes(rawType)) {
        i = endLine;
        continue;
      }

      const [defW, defH, resizable] = DEFAULT_SIZE_BY_TYPE[rawType] ?? [80, 20, true];
      const sizeVal = parseIntField(block, 'size');
      const w = parseIntField(block, 'width') ?? sizeVal ?? defW;
      const h = parseIntField(block, 'height') ?? sizeVal ?? defH;
      const caption = parseStrField(block, 'label') ?? parseStrField(block, 'text') ?? parseStrField(block, 'sprite') ?? parseStrField(block, 'id') ?? '';
      const shortCap = caption.length > 18 ? caption.slice(0, 17) + '…' : caption;
      const idx = results.length;

      results.push({
        id: `el_${idx}_${startLine}`,
        index: idx,
        type: rawType,
        label: shortCap ? `${rawType}: ${shortCap}` : rawType,
        x: x ?? 0,
        y: y ?? 0,
        width: Math.max(8, w),
        height: Math.max(8, h),
        resizable,
        isFlow,
        startLine,
        endLine,
        fromOffset,
        toOffset,
      });
      i = endLine;
    }
  }

  return results;
}

/**
 * Patches numeric geometry keys ({@code x}, {@code y}, {@code width}, {@code height}) inside a single
 * element's YAML source block without disturbing surrounding comments or indentation.
 */
export function patchElementGeometry(
  yamlText: string,
  node: EditableElementNode,
  patch: { x?: number; y?: number; width?: number; height?: number }
): string {
  const before = yamlText.slice(0, node.fromOffset);
  let block = yamlText.slice(node.fromOffset, node.toOffset);
  const after = yamlText.slice(node.toOffset);

  const updates: [string, number][] = [];
  if (patch.x !== undefined) updates.push(['x', Math.max(0, Math.round(patch.x))]);
  if (patch.y !== undefined) updates.push(['y', Math.max(0, Math.round(patch.y))]);
  if (patch.width !== undefined) {
    if ((node.type === 'radial_ring' || node.type === 'radar_chart') && /\bsize\s*:/.test(block)) {
      updates.push(['size', Math.max(24, Math.round(patch.width))]);
    } else {
      updates.push(['width', Math.max(8, Math.round(patch.width))]);
    }
  }
  if (patch.height !== undefined) {
    if ((node.type === 'radial_ring' || node.type === 'radar_chart') && /\bsize\s*:/.test(block)) {
      // already handled via size above
    } else {
      updates.push(['height', Math.max(8, Math.round(patch.height))]);
    }
  }

  for (const [key, val] of updates) {
    const keyRe = new RegExp(`((?:^|[,{\\s])${key}\\s*:\\s*)(-?\\d+)\\b`, 'm');
    if (keyRe.test(block)) {
      block = block.replace(keyRe, `$1${val}`);
    } else if (node.isFlow) {
      const closeBrace = block.lastIndexOf('}');
      if (closeBrace > 0) {
        const prefix = block.slice(0, closeBrace).trimEnd();
        const sep = prefix.endsWith('{') || prefix.endsWith(',') ? ' ' : ', ';
        block = `${prefix}${sep}${key}: ${val} ${block.slice(closeBrace)}`;
      }
    } else {
      const firstLine = block.split('\n')[0];
      const dashIdx = firstLine.indexOf('-');
      const propIndent = ' '.repeat(Math.max(2, dashIdx + 2));
      block = `${block}\n${propIndent}${key}: ${val}`;
    }
  }

  return before + block + after;
}

/** Exports a {@link ThemePalette} into a drop-in {@code plugins/DialogUI/themes/<id>.yml} file. */
export function exportThemePaletteYaml(theme: ThemePalette): string {
  const safeId = theme.id.trim().toLowerCase().replace(/[^a-z0-9_-]/g, '_') || 'custom_theme';
  const lines = [
    `# Drop into plugins/DialogUI/themes/${safeId}.yml and run /dialogui reload`,
    `id: ${safeId}`,
    `display-name: "${theme.displayName.replace(/"/g, '\\"')}"`,
    `light: ${theme.light ? 'true' : 'false'}`,
    `tokens:`,
    `  bg: "${rgbToHex(theme.bg)}"`,
    `  surface: "${rgbToHex(theme.surface)}"`,
    `  surface_alt: "${rgbToHex(theme.surfaceAlt)}"`,
    `  elevated: "${rgbToHex(theme.elevated)}"`,
    `  recess: "${rgbToHex(theme.recess)}"`,
    `  sheen: "${rgbToHex(theme.sheen)}"`,
    `  border: "${rgbToHex(theme.border)}"`,
    `  border_strong: "${rgbToHex(theme.borderStrong)}"`,
    `  border_active: "${rgbToHex(theme.borderActive)}"`,
    `  divider: "${rgbToHex(theme.divider)}"`,
    `  text: "${rgbToHex(theme.text)}"`,
    `  text_secondary: "${rgbToHex(theme.textSecondary)}"`,
    `  text_muted: "${rgbToHex(theme.textMuted)}"`,
    `  text_dim: "${rgbToHex(theme.textDim)}"`,
    `  on_accent: "${rgbToHex(theme.onAccent)}"`,
    `  primary: "${rgbToHex(theme.primary)}"`,
    `  primary_soft: "${rgbToHex(theme.primarySoft)}"`,
    `  success: "${rgbToHex(theme.success)}"`,
    `  gold: "${rgbToHex(theme.gold)}"`,
    `  epic: "${rgbToHex(theme.epic)}"`,
    `  danger: "${rgbToHex(theme.danger)}"`,
    '',
  ];
  return lines.join('\n');
}
