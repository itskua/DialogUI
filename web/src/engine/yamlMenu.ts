import yaml from 'js-yaml';
import type {
  Align,
  CompiledFrame,
  DialogAfterAction,
  DialogButtonSpec,
  DialogInputSpec,
  DialogTypeName,
  DialogTypeSpec,
  ItemBodySpec,
  LoopMode,
  PixelBuffer,
  StateMap,
  ThemePalette,
  ViewportId,
} from './types';
import {
  cycleColor,
  frameIndex,
  isEntered,
  parseLoopMode,
  typewriter,
  typewriterFrames,
} from './animations';
import {
  MAX_CANVAS_HEIGHT,
  MAX_CANVAS_WIDTH,
  PixelCanvas,
  SubCanvas,
  validateHttpUrl,
} from './canvas';
import { Condition, type PapiResolver } from './condition';
import type { MenuFunctionDef } from './actions';
import { compileOnClick } from './actionRules';
import { measure, measureLarge, measureMicro, truncate, truncateLarge, truncateMicro } from './fonts';
import {
  hasRichMarkup,
  parseRichSpans,
  sliceRichVisibleChars,
  truncateRichSpans,
} from './richText';
import { compileLayout } from './layout';
import {
  expandPartials,
  parseLocalTemplates,
  type RawElementMap,
  type TemplateMap,
} from './partials';
import { applyPapi, resolvePlaceholders, resolvePreservingInputs, Val } from './placeholders';
import { resolveMockDataSource } from './dataSources';
import { encodeShaderEffect, parseShaderEffect, type ShaderEffectName } from './shaderEffects';
import { makeNineSlice, makeRoundedBox, makeSolidRect, SpriteAtlas } from './sprites';
import {
  lookupTheme,
  normalizeThemeId,
  parseColorInt,
  THEME_STATE_KEY,
  themeFromState,
  themeTextShadow,
} from './themes';
import {
  parseAccordionWidget,
  parseBoxWidget,
  parseButtonWidget,
  parseCheckboxWidget,
  parseDividerWidget,
  parseDropdownWidget,
  parseGraphWidget,
  parseItemGridWidgets,
  parseItemSlotWidget,
  parseMapViewWidget,
  parseModalWidget,
  parsePagerWidget,
  parseRadarChartWidget,
  parseRadialRingWidget,
  parseRadioWidget,
  parseScrollListWidget,
  parseSegmentedWidget,
  parseSliderWidget,
  parseSparklineWidget,
  parseStepperWidget,
  parseTabsWidget,
  parseToastWidget,
  parseToggleWidget,
  type Widget,
  type WidgetChildHost,
} from './widgets';

export const MAX_REPEAT_ITEMS = 128;
const MAX_REPEAT_DEPTH = 4;
const COMPACT_WIDTH = 348;
const COMPACT_HEIGHT = 224;
const WIDE_WIDTH = 552;
const WIDE_HEIGHT = 288;

interface InlineSpriteSpec {
  id: string;
  buffer: PixelBuffer;
  displayHeight: number;
  nineSlice: boolean;
  source: string | null;
  borderL: number;
  borderT: number;
  borderR: number;
  borderB: number;
  bakeWidth: number;
  bakeHeight: number;
  registerSlices: boolean;
}

type MenuElement =
  | {
      kind: 'sprite';
      sprite: Val;
      x: Val;
      y: Val;
      tint: Val;
      when: Condition | null;
      frames: string[];
      tintFrames: number[];
      frameTicks: number;
      loop: LoopMode;
      effect: ShaderEffectName;
    }
  | {
      kind: 'text';
      text: Val;
      x: Val;
      y: Val;
      color: Val;
      align: Align;
      micro: boolean;
      bold: Val;
      shadow: Val;
      maxW: number;
      when: Condition | null;
      tintFrames: number[];
      frameTicks: number;
      loop: LoopMode;
      wrap: boolean;
      lineHeight: number;
      maxLines: number;
      shadowExplicit: boolean;
      large: boolean;
      typewriterChars: number;
      customFont: string | null;
      id: string | null;
      effect: ShaderEffectName;
    }
  | { kind: 'bar'; x: Val; y: Val; value: Val; total: Val; tint: Val; when: Condition | null }
  | {
      kind: 'smooth_bar';
      x: Val;
      y: Val;
      width: Val;
      height: Val;
      value: Val;
      total: Val;
      fill: Val;
      bg: Val | null;
      hasBg: boolean;
      when: Condition | null;
    }
  | { kind: 'nine_slice'; sprite: Val; x: Val; y: Val; width: Val; height: Val; tint: Val; when: Condition | null }
  | {
      kind: 'hitbox';
      w: number;
      h: number;
      x: Val;
      y: Val;
      action: Val;
      when: Condition | null;
      tooltip: Val | null;
    }
  | { kind: 'player_head'; player: Val; uuid: Val; hat: Val; x: Val; y: Val; when: Condition | null }
  | { kind: 'atlas_sprite'; atlas: Val; sprite: Val; x: Val; y: Val; when: Condition | null }
  | {
      kind: 'repeat';
      items: Val | null;
      source: Val | null;
      count: Val;
      as: string;
      indexAs: string;
      columns: number;
      dx: number;
      dy: number;
      offsetX: number;
      offsetY: number;
      offset: Val;
      limit: Val;
      when: Condition | null;
      elements: MenuElement[];
    }
  | { kind: 'widget'; widget: Widget; when: Condition | null }
  | { kind: 'delayed'; enterDelay: number; inner: MenuElement; when: Condition | null };

interface InputDef {
  when: Condition | null;
  build(state: StateMap, papi?: PapiResolver): DialogInputSpec;
}

interface ItemBodyDef {
  when: Condition | null;
  build(state: StateMap, papi?: PapiResolver): ItemBodySpec;
}

interface ButtonDef {
  when: Condition | null;
  build(state: StateMap, papi?: PapiResolver): DialogButtonSpec;
}

interface DialogTypeDef {
  type: DialogTypeName;
  title: Val | null;
  externalTitle: Val | null;
  submitColumns: number;
  exitLabel: Val | null;
  exitWidth: number;
  yes: ButtonDef;
  no: ButtonDef;
  dialogs: string[];
  buttonWidth: number;
  canCloseWithEscape: boolean;
  pause: boolean;
  afterAction: DialogAfterAction;
}

interface BreakpointPlan {
  width: number;
  height: number;
  hideFooter: boolean;
  elements: MenuElement[];
  inputDefs: InputDef[];
  itemDefs: ItemBodyDef[];
  buttonDefs: ButtonDef[];
  dialogType: DialogTypeDef;
}

function asMap(raw: unknown): RawElementMap {
  return raw && typeof raw === 'object' && !Array.isArray(raw) ? (raw as RawElementMap) : {};
}

function asMapList(raw: unknown): RawElementMap[] {
  if (!Array.isArray(raw)) return [];
  return raw.filter((x): x is RawElementMap => Boolean(x && typeof x === 'object' && !Array.isArray(x)));
}

function str(m: RawElementMap, k: string, def: string | null): string | null {
  const v = m[k];
  return v == null ? def : String(v);
}

function num(m: RawElementMap, k: string, def: number): number {
  const v = m[k];
  if (typeof v === 'number' && Number.isFinite(v)) return Math.trunc(v);
  if (v == null) return def;
  const n = parseInt(String(v).trim(), 10);
  return Number.isFinite(n) ? n : def;
}

function bool(m: RawElementMap, k: string, def: boolean): boolean {
  const v = m[k];
  if (typeof v === 'boolean') return v;
  if (v == null) return def;
  const s = String(v).trim().toLowerCase();
  if (s === 'true') return true;
  if (s === 'false') return false;
  return def;
}

function stringList(m: RawElementMap, key: string): string[] {
  const raw = m[key];
  if (raw == null) return [];
  if (Array.isArray(raw)) {
    return raw.map((o) => String(o ?? '').trim()).filter(Boolean);
  }
  return String(raw)
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean);
}

function colorList(m: RawElementMap, k1: string, k2: string): number[] {
  const list = stringList(m, k1);
  const src = list.length > 0 ? list : stringList(m, k2);
  return src.map((s) => parseColorInt(s, 0xffffff, false));
}

function parseTypewriterChars(raw: unknown): number {
  if (raw == null) return 0;
  if (typeof raw === 'boolean') return raw ? 2 : 0;
  if (typeof raw === 'number' && Number.isFinite(raw)) return Math.max(0, Math.trunc(raw));
  const s = String(raw).trim().toLowerCase();
  if (!s || s === 'false' || s === '0') return 0;
  if (s === 'true') return 2;
  const n = parseInt(s, 10);
  return Number.isFinite(n) ? Math.max(0, n) : 0;
}

function parseAlign(raw: string | null): Align {
  const s = (raw ?? 'left').trim().toUpperCase();
  if (s === 'CENTER') return 'CENTER';
  if (s === 'RIGHT') return 'RIGHT';
  return 'LEFT';
}

function parseSmoothBar(m: RawElementMap, x: Val, y: Val, when: Condition | null, barAlias: boolean): MenuElement {
  const width = Val.of(str(m, 'width', '80'), 1, 80, false);
  const height = Val.of(str(m, 'height', '6'), 1, 6, false);
  if (!width.dyn && width.intVal < 1) throw new Error(`Invalid smooth bar width: ${width.raw}`);
  if (!height.dyn && height.intVal < 1) throw new Error(`Invalid smooth bar height: ${height.raw}`);
  const value = Val.of(str(m, 'value', '0'), 1, 0, false);
  const defTotal = barAlias ? 10 : 100;
  const total = Val.of(str(m, 'total', String(defTotal)), 1, defTotal, false);
  if (!total.dyn && total.intVal < 1) throw new Error(`Invalid bar total: ${total.raw}`);
  const fillRaw = barAlias
    ? m.tint != null
      ? str(m, 'tint', '#FFFFFF')
      : m.fill != null
        ? str(m, 'fill', '#FFFFFF')
        : '#FFFFFF'
    : m.fill != null
      ? str(m, 'fill', '#52D17B')
      : m.tint != null
        ? str(m, 'tint', '#52D17B')
        : '#52D17B';
  const fill = Val.of(fillRaw, 2, barAlias ? 0xffffff : 0x52d17b, false);
  const bgRaw = m.bg !== undefined ? m.bg : m.background;
  let hasBg = false;
  let bg: Val | null = null;
  if (bgRaw != null) {
    const s = String(bgRaw).trim();
    if (s && s.toLowerCase() !== 'none' && s.toLowerCase() !== 'transparent') {
      hasBg = true;
      bg = Val.of(s, 2, 0, false);
    }
  }
  return { kind: 'smooth_bar', x, y, width, height, value, total, fill, bg, hasBg, when };
}

function parseElements(list: RawElementMap[], mh: number, depth: number): MenuElement[] {
  if (depth > MAX_REPEAT_DEPTH) {
    throw new Error(`repeat nesting exceeds max depth ${MAX_REPEAT_DEPTH}`);
  }
  const elems: MenuElement[] = [];
  for (const m of list) {
    const c = Condition.parse(str(m, 'when', null));
    const xVal = Val.of(str(m, 'x', '0'), 1, 0, false);
    const yVal = Val.of(str(m, 'y', '0'), 1, 0, false);
    if (!yVal.dyn && (yVal.intVal < 0 || yVal.intVal >= mh)) {
      throw new Error(`Element Y out of range: ${yVal.intVal} (canvas height ${mh})`);
    }
    const enterDelay = Math.max(0, num(m, 'enter-delay', 0));
    const beforeCount = elems.length;
    const type = (str(m, 'type', 'sprite') ?? 'sprite').trim().toLowerCase();

    switch (type) {
      case 'sprite': {
        elems.push({
          kind: 'sprite',
          sprite: Val.str(str(m, 'sprite', '') ?? ''),
          x: xVal,
          y: yVal,
          tint: Val.of(str(m, 'tint', '#FFFFFF'), 2, 0xffffff, false),
          when: c,
          frames: stringList(m, 'frames'),
          tintFrames: colorList(m, 'tint-frames', 'color-frames'),
          frameTicks: Math.max(1, num(m, 'frame-ticks', 10)),
          loop: parseLoopMode(str(m, 'loop', 'loop')),
          effect: parseShaderEffect(str(m, 'effect', null)),
        });
        break;
      }
      case 'text': {
        const micro = bool(m, 'micro', false);
        const large =
          !micro &&
          (bool(m, 'large', false) ||
            (str(m, 'size', '') ?? '').toLowerCase() === 'large' ||
            num(m, 'scale', 1) >= 2);
        const lineHeight = num(m, 'line-height', micro ? 7 : large ? 18 : 10);
        if (lineHeight < 1) throw new Error(`Text line-height must be >= 1: ${lineHeight}`);
        const maxLines = num(m, 'max-lines', 0);
        if (maxLines < 0) throw new Error(`Text max-lines must be >= 0: ${maxLines}`);
        const shadowExplicit = Object.prototype.hasOwnProperty.call(m, 'shadow') && m.shadow != null;
        elems.push({
          kind: 'text',
          text: Val.str(str(m, 'text', '') ?? ''),
          x: xVal,
          y: yVal,
          color: Val.of(str(m, 'color', '#F4F6FA'), 2, 0xf4f6fa, false),
          align: parseAlign(str(m, 'align', 'left')),
          micro,
          bold: Val.of(str(m, 'bold', 'false'), 3, 0, false),
          shadow: Val.of(str(m, 'shadow', 'true'), 3, 0, true),
          maxW: num(m, 'max-width', 0),
          when: c,
          tintFrames: colorList(m, 'tint-frames', 'color-frames'),
          frameTicks: Math.max(1, num(m, 'frame-ticks', 10)),
          loop: parseLoopMode(str(m, 'loop', 'loop')),
          wrap: bool(m, 'wrap', false),
          lineHeight,
          maxLines,
          shadowExplicit,
          large,
          typewriterChars: parseTypewriterChars(m.typewriter),
          customFont: (str(m, 'font', null) ?? '').trim() || null,
          id: (str(m, 'id', null) ?? '').trim() || null,
          effect: parseShaderEffect(str(m, 'effect', null)),
        });
        break;
      }
      case 'bar': {
        if (m.width != null) {
          elems.push(parseSmoothBar(m, xVal, yVal, c, true));
        } else {
          const total = Val.of(str(m, 'total', '10'), 1, 10, false);
          if (!total.dyn && total.intVal < 1) throw new Error(`Invalid bar total: ${total.raw}`);
          elems.push({
            kind: 'bar',
            x: xVal,
            y: yVal,
            value: Val.of(str(m, 'value', '0'), 1, 0, false),
            total,
            tint: Val.of(str(m, 'tint', '#FFFFFF'), 2, 0xffffff, false),
            when: c,
          });
        }
        break;
      }
      case 'smooth_bar': {
        elems.push(parseSmoothBar(m, xVal, yVal, c, false));
        break;
      }
      case 'nine_slice':
      case 'nineslice': {
        const spriteRaw =
          (str(m, 'sprite', null) ?? '').trim() ||
          (str(m, 'nine-slice', null) ?? '').trim() ||
          (str(m, 'nine_slice', null) ?? '').trim() ||
          (str(m, 'id', '') ?? '').trim();
        const nsW = Val.of(str(m, 'width', '16'), 1, 16, false);
        const nsH = Val.of(str(m, 'height', '16'), 1, 16, false);
        if (!nsW.dyn && nsW.intVal < 1) throw new Error(`Invalid nine-slice width: ${nsW.raw}`);
        if (!nsH.dyn && nsH.intVal < 1) throw new Error(`Invalid nine-slice height: ${nsH.raw}`);
        elems.push({
          kind: 'nine_slice',
          sprite: Val.str(spriteRaw),
          x: xVal,
          y: yVal,
          width: nsW,
          height: nsH,
          tint: Val.of(str(m, 'tint', '#FFFFFF'), 2, 0xffffff, false),
          when: c,
        });
        break;
      }
      case 'hitbox': {
        const hw = num(m, 'width', 0);
        const hh = num(m, 'height', 0);
        if (hw < 0 || hh < 0) throw new Error(`Invalid hitbox: ${hw}x${hh}`);
        const compiledHit = compileOnClick(
          m['on-click'],
          str(m, 'action', 'noop') ?? 'noop',
          `hit_${str(m, 'x', '0')}_${str(m, 'y', '0')}`
        );
        const action = Val.str(compiledHit ?? 'noop');
        if (!action.dyn && action.raw.toLowerCase().startsWith('open_url:')) {
          validateHttpUrl(action.raw.slice(9));
        }
        const tooltip = m.tooltip == null ? null : Val.str(m.tooltip);
        elems.push({ kind: 'hitbox', w: hw, h: hh, x: xVal, y: yVal, action, when: c, tooltip });
        break;
      }
      case 'player_head': {
        elems.push({
          kind: 'player_head',
          player: Val.str(str(m, 'player', '{player}') ?? '{player}'),
          uuid: Val.str(str(m, 'uuid', '') ?? ''),
          hat: Val.of(str(m, 'hat', 'true'), 3, 0, true),
          x: xVal,
          y: yVal,
          when: c,
        });
        break;
      }
      case 'atlas_sprite': {
        const sprite = Val.str(str(m, 'sprite', '') ?? '');
        if (!sprite.dyn && !sprite.raw.trim()) {
          throw new Error("Atlas sprite element requires a non-blank 'sprite'");
        }
        elems.push({
          kind: 'atlas_sprite',
          atlas: Val.str(str(m, 'atlas', '') ?? ''),
          sprite,
          x: xVal,
          y: yVal,
          when: c,
        });
        break;
      }
      case 'repeat': {
        let items: Val | null = null;
        if (m.items != null) {
          if (Array.isArray(m.items)) {
            items = Val.str(m.items.filter((o) => o != null).join(','));
          } else {
            items = Val.str(m.items);
          }
        }
        const sourceRaw = (str(m, 'source', '') ?? '').trim();
        const source = sourceRaw ? Val.str(sourceRaw) : null;
        const columns = num(m, 'columns', 1);
        if (columns < 1) throw new Error(`repeat columns must be >= 1: ${columns}`);
        const childMaps = asMapList(m.elements);
        const childEls = parseElements(childMaps, mh, depth + 1);
        elems.push({
          kind: 'repeat',
          items,
          source,
          count: Val.of(str(m, 'count', '0'), 1, 0, false),
          as: (str(m, 'as', 'item') ?? 'item').trim() || 'item',
          indexAs: (str(m, 'index-as', 'index') ?? 'index').trim() || 'index',
          columns,
          dx: num(m, 'dx', 0),
          dy: num(m, 'dy', 0),
          offsetX: num(m, 'offset-x', 0),
          offsetY: num(m, 'offset-y', 0),
          offset: Val.of(str(m, 'offset', '0'), 1, 0, false),
          limit: Val.of(str(m, 'limit', String(MAX_REPEAT_ITEMS)), 1, MAX_REPEAT_ITEMS, false),
          when: c,
          elements: childEls,
        });
        break;
      }
      case 'box': {
        const w = parseBoxWidget(m);
        elems.push({ kind: 'widget', widget: w, when: w.when });
        break;
      }
      case 'button': {
        const w = parseButtonWidget(m);
        elems.push({ kind: 'widget', widget: w, when: w.when });
        break;
      }
      case 'divider': {
        const w = parseDividerWidget(m);
        elems.push({ kind: 'widget', widget: w, when: w.when });
        break;
      }
      case 'dropdown': {
        const w = parseDropdownWidget(m);
        elems.push({ kind: 'widget', widget: w, when: w.when });
        break;
      }
      case 'toggle': {
        const w = parseToggleWidget(m);
        elems.push({ kind: 'widget', widget: w, when: w.when });
        break;
      }
      case 'stepper': {
        const w = parseStepperWidget(m);
        elems.push({ kind: 'widget', widget: w, when: w.when });
        break;
      }
      case 'slider': {
        const w = parseSliderWidget(m);
        elems.push({ kind: 'widget', widget: w, when: w.when });
        break;
      }
      case 'graph':
      case 'skill_tree': {
        const w = parseGraphWidget(m);
        elems.push({ kind: 'widget', widget: w, when: w.when });
        break;
      }
      case 'segmented': {
        const w = parseSegmentedWidget(m);
        elems.push({ kind: 'widget', widget: w, when: w.when });
        break;
      }
      case 'checkbox': {
        const w = parseCheckboxWidget(m);
        elems.push({ kind: 'widget', widget: w, when: w.when });
        break;
      }
      case 'radio': {
        const w = parseRadioWidget(m);
        elems.push({ kind: 'widget', widget: w, when: w.when });
        break;
      }
      case 'tabs': {
        const w = parseTabsWidget(m);
        elems.push({ kind: 'widget', widget: w, when: w.when });
        break;
      }
      case 'accordion': {
        const childEls = parseElements(asMapList(m.elements), mh, depth + 1);
        const w = parseAccordionWidget(m, childEls);
        elems.push({ kind: 'widget', widget: w, when: w.when });
        break;
      }
      case 'pager': {
        const w = parsePagerWidget(m);
        elems.push({ kind: 'widget', widget: w, when: w.when });
        break;
      }
      case 'modal': {
        const w = parseModalWidget(m);
        elems.push({ kind: 'widget', widget: w, when: w.when });
        break;
      }
      case 'toast': {
        const w = parseToastWidget(m);
        elems.push({ kind: 'widget', widget: w, when: w.when });
        break;
      }
      case 'item_slot': {
        const w = parseItemSlotWidget(m);
        elems.push({ kind: 'widget', widget: w, when: w.when });
        break;
      }
      case 'item_grid': {
        for (const slot of parseItemGridWidgets(m)) {
          elems.push({ kind: 'widget', widget: slot, when: slot.when });
        }
        break;
      }
      case 'scroll_list': {
        const w = parseScrollListWidget(m);
        elems.push({ kind: 'widget', widget: w, when: w.when });
        break;
      }
      case 'radial_ring': {
        const w = parseRadialRingWidget(m);
        elems.push({ kind: 'widget', widget: w, when: w.when });
        break;
      }
      case 'sparkline': {
        const w = parseSparklineWidget(m);
        elems.push({ kind: 'widget', widget: w, when: w.when });
        break;
      }
      case 'radar_chart': {
        const w = parseRadarChartWidget(m);
        elems.push({ kind: 'widget', widget: w, when: w.when });
        break;
      }
      case 'map_view': {
        const w = parseMapViewWidget(m);
        elems.push({ kind: 'widget', widget: w, when: w.when });
        break;
      }
    }

    if (enterDelay > 0) {
      for (let k = beforeCount; k < elems.length; k++) {
        elems[k] = { kind: 'delayed', enterDelay, inner: elems[k], when: elems[k].when };
      }
    }
  }
  return elems;
}

function parseInputDefs(cfg: RawElementMap): InputDef[] {
  const defs: InputDef[] = [];
  for (const m of asMapList(cfg.inputs)) {
    const type = (str(m, 'type', '') ?? '').trim().toLowerCase();
    const key = (str(m, 'key', '') ?? '').trim();
    if (!key || !/^[A-Za-z0-9_]+$/.test(key) || key === 'action') {
      throw new Error(`Invalid input key: '${key}'`);
    }
    const when = Condition.parse(str(m, 'when', null));
    const label = Val.str(str(m, 'label', key) ?? key);

    switch (type) {
      case 'text': {
        const width = num(m, 'width', 200);
        if (width < 1 || width > 1024) throw new Error(`TextInput width out of range: ${width}`);
        const initial = Val.str(str(m, 'initial', '') ?? '');
        const maxLength = Math.max(1, 'max-length' in m ? num(m, 'max-length', 32) : num(m, 'max_length', 32));
        const labelVisible = 'label-visible' in m ? bool(m, 'label-visible', true) : bool(m, 'label_visible', true);
        let mlMax: number | null = null;
        let mlH: number | null = null;
        if ('multiline' in m) {
          const mv = m.multiline;
          if (typeof mv === 'boolean') {
            if (mv) mlH = 64;
          } else if (mv && typeof mv === 'object' && !Array.isArray(mv)) {
            const mm = mv as RawElementMap;
            if (mm['max-lines'] != null) mlMax = num(mm, 'max-lines', 4);
            else if (mm.max_lines != null) mlMax = num(mm, 'max_lines', 4);
            if (mm.height != null) mlH = num(mm, 'height', 64);
          } else if (String(mv).trim().toLowerCase() === 'true') {
            mlH = 64;
          }
        } else {
          if (m['multiline-max-lines'] != null) mlMax = num(m, 'multiline-max-lines', 4);
          if (m['multiline-height'] != null) mlH = num(m, 'multiline-height', 64);
        }
        defs.push({
          when,
          build: (st, papi) => ({
            kind: 'text',
            key,
            label: applyPapi(label.asStr(st), papi),
            width,
            initial: applyPapi(initial.asStr(st), papi),
            maxLength,
            labelVisible,
            multilineMaxLines: mlMax,
            multilineHeight: mlH,
          }),
        });
        break;
      }
      case 'range':
      case 'slider':
      case 'number_range': {
        const width = num(m, 'width', 200);
        const start = Number(m.min ?? m.start ?? 0);
        const end = Number(m.max ?? m.end ?? 100);
        if (!Number.isFinite(start) || !Number.isFinite(end) || start > end) {
          throw new Error(`Invalid range input bounds: ${start}..${end}`);
        }
        const step = m.step != null ? Number(m.step) : null;
        const initial = m.initial == null ? null : Val.str(m.initial);
        const labelFormat = (
          ('label-format' in m ? str(m, 'label-format', 'options.generic_value') : str(m, 'label_format', 'options.generic_value')) ??
          'options.generic_value'
        ).trim();
        defs.push({
          when,
          build: (st, papi) => {
            let initVal: number | null = null;
            if (initial) {
              const n = Number(applyPapi(initial.asStr(st), papi).trim());
              if (Number.isFinite(n)) initVal = n;
            }
            return {
              kind: 'range',
              key,
              label: applyPapi(label.asStr(st), papi),
              width,
              start,
              end,
              step: step !== null && Number.isFinite(step) ? step : null,
              initial: initVal,
              labelFormat,
            };
          },
        });
        break;
      }
      case 'boolean':
      case 'toggle': {
        const initial = Val.of(str(m, 'initial', 'false'), 3, 0, false);
        const onTrue = ('on-true' in m ? str(m, 'on-true', 'true') : str(m, 'on_true', 'true')) ?? 'true';
        const onFalse = ('on-false' in m ? str(m, 'on-false', 'false') : str(m, 'on_false', 'false')) ?? 'false';
        defs.push({
          when,
          build: (st, papi) => ({
            kind: 'boolean',
            key,
            label: applyPapi(label.asStr(st), papi),
            initial: initial.asBool(st, papi),
            onTrue,
            onFalse,
          }),
        });
        break;
      }
      case 'select':
      case 'option':
      case 'single_option': {
        const width = num(m, 'width', 200);
        const labelVisible = 'label-visible' in m ? bool(m, 'label-visible', true) : bool(m, 'label_visible', true);
        if (!Array.isArray(m.options) || m.options.length === 0) {
          throw new Error(`Select input '${key}' requires non-empty 'options'`);
        }
        const options = m.options.map((o) => {
          if (typeof o === 'string') {
            return { id: o, display: Val.str(o), initial: false };
          }
          const om = asMap(o);
          const id = (str(om, 'id', '') ?? '').trim();
          if (!id) throw new Error("Select input option requires non-blank 'id'");
          const dispRaw = om.display !== undefined ? om.display : om.label;
          return { id, display: Val.str(dispRaw ?? id), initial: bool(om, 'initial', false) };
        });
        defs.push({
          when,
          build: (st, papi) => ({
            kind: 'select',
            key,
            label: applyPapi(label.asStr(st), papi),
            width,
            labelVisible,
            options: options.map((o) => ({
              id: o.id,
              display: applyPapi(o.display.asStr(st), papi),
              initial: o.initial,
            })),
          }),
        });
        break;
      }
      default:
        throw new Error(`Unknown input type: ${type}`);
    }
  }
  return defs;
}

function parseItemDefs(cfg: RawElementMap): ItemBodyDef[] {
  const defs: ItemBodyDef[] = [];
  for (const m of asMapList(cfg.items)) {
    const rawMaterial = ((str(m, 'material', '') ?? '').trim() || (str(m, 'item', '') ?? '').trim());
    if (!rawMaterial) throw new Error("Item body requires a non-blank 'material'");
    const amount = Math.max(1, num(m, 'amount', 1));
    const name = m.name == null ? null : Val.str(m.name);
    const lore: Val[] = [];
    if (m.lore != null) {
      if (Array.isArray(m.lore)) {
        for (const l of m.lore) if (l != null) lore.push(Val.str(l));
      } else {
        lore.push(Val.str(m.lore));
      }
    }
    const description = m.description == null ? null : Val.str(m.description);
    const descriptionWidth = Math.max(
      1,
      Math.min(1024, 'description-width' in m ? num(m, 'description-width', 200) : num(m, 'description_width', 200))
    );
    const showTooltip = 'show-tooltip' in m ? bool(m, 'show-tooltip', true) : bool(m, 'show_tooltip', true);
    const showDecorations =
      'show-decorations' in m
        ? bool(m, 'show-decorations', true)
        : 'show_decorations' in m
          ? bool(m, 'show_decorations', true)
          : bool(m, 'show_decoration', true);
    const width = Math.max(1, Math.min(256, num(m, 'width', 16)));
    const height = Math.max(1, Math.min(256, num(m, 'height', 16)));
    const when = Condition.parse(str(m, 'when', null));
    defs.push({
      when,
      build: (st, papi) => ({
        material: rawMaterial.replace(/^minecraft:/i, '').toLowerCase(),
        amount,
        name: name ? applyPapi(name.asStr(st), papi) : null,
        lore: lore.map((l) => applyPapi(l.asStr(st), papi)),
        description: description ? applyPapi(description.asStr(st), papi) : null,
        descriptionWidth,
        showTooltip,
        showDecorations,
        width,
        height,
      }),
    });
  }
  return defs;
}

function parseButtonDefs(cfg: RawElementMap, section: string): ButtonDef[] {
  return asMapList(cfg[section]).map((m, idx) => {
    const label = Val.str(str(m, 'label', 'Submit') ?? 'Submit');
    const width = Math.max(1, Math.min(1024, num(m, 'width', 150)));
    const compiledAction = compileOnClick(m['on-click'], str(m, 'action', 'submit') ?? 'submit', `${section}_${idx}`);
    const action = Val.str(compiledAction ?? 'submit');
    const tooltip = m.tooltip == null ? null : Val.str(m.tooltip);
    const when = Condition.parse(str(m, 'when', null));
    return {
      when,
      build: (st, papi) => ({
        label: applyPapi(label.asStr(st), papi),
        tooltip: tooltip ? applyPapi(tooltip.asStr(st), papi) : null,
        width,
        actionId: applyPapi(resolvePreservingInputs(action.raw, st), papi),
      }),
    };
  });
}

function parseDialogButton(raw: unknown, defaultLabel: string): ButtonDef {
  const m = asMap(raw);
  const label = Val.str((str(m, 'label', defaultLabel) ?? defaultLabel).trim() || defaultLabel);
  const width = Math.max(1, Math.min(1024, num(m, 'width', 120)));
  const action = Val.str(str(m, 'action', 'close') ?? 'close');
  const tooltip = m.tooltip == null ? null : Val.str(m.tooltip);
  return {
    when: null,
    build: (st, papi) => ({
      label: applyPapi(label.asStr(st), papi),
      tooltip: tooltip ? applyPapi(tooltip.asStr(st), papi) : null,
      width,
      actionId: applyPapi(resolvePreservingInputs(action.raw, st), papi),
    }),
  };
}

function normalizeDialogType(raw: unknown): DialogTypeName {
  if (raw == null) return 'notice';
  const s = String(raw).trim().toLowerCase().replace(/-/g, '_');
  if (!s || s === 'notice') return 'notice';
  if (s === 'multi_action') return 'multi_action';
  if (s === 'confirmation' || s === 'confirm') return 'confirmation';
  if (s === 'dialog_list') return 'dialog_list';
  if (s === 'server_links') return 'server_links';
  throw new Error(`Unknown dialog-type: ${raw}`);
}

function parseAfterAction(raw: unknown): DialogAfterAction {
  if (raw == null) return 'none';
  const norm = String(raw).trim().toLowerCase().replace(/-/g, '_');
  if (!norm || norm === 'none') return 'none';
  if (norm === 'close') return 'close';
  if (norm === 'wait_for_response' || norm === 'wait') return 'wait_for_response';
  throw new Error(`Unknown after-action '${raw}' (expected: none, close, wait_for_response)`);
}

function parseBoolRaw(raw: unknown, def: boolean): boolean {
  if (raw == null) return def;
  if (typeof raw === 'boolean') return raw;
  const s = String(raw).trim().toLowerCase();
  if (s === 'true' || s === 'yes' || s === '1') return true;
  if (s === 'false' || s === 'no' || s === '0') return false;
  return def;
}

function parseDialogTypeDef(sec: RawElementMap, fallback: RawElementMap | null): DialogTypeDef {
  const field = (...keys: string[]) => {
    for (const k of keys) if (k in sec && sec[k] !== undefined) return sec[k];
    for (const k of keys) if (fallback && k in fallback && fallback[k] !== undefined) return fallback[k];
    return undefined;
  };
  const type = normalizeDialogType(field('dialog-type', 'dialog_type'));
  const columnsAlias = type === 'multi_action' || type === 'dialog_list' || type === 'server_links';
  const titleRaw = field('title');
  const extRaw = field('external-title', 'external_title');
  const defCols = type === 'dialog_list' || type === 'server_links' ? 2 : 0;
  let colsRaw = field('submit-columns', 'submit_columns');
  if (colsRaw == null && columnsAlias) colsRaw = field('columns');
  const submitColumns = colsRaw == null ? defCols : Math.max(0, parseInt(String(colsRaw), 10) || defCols);
  const exitLabelRaw = field('exit-label', 'exit_label');
  const exitWidth = parseInt(String(field('exit-width', 'exit_width') ?? 90), 10) || 90;
  const buttonWidth = parseInt(String(field('button-width', 'button_width') ?? 150), 10) || 150;
  const yesRaw = field('yes', 'true', 'confirm');
  const noRaw = field('no', 'false', 'cancel');
  const dialogsRaw = field('dialogs');
  const dialogs = Array.isArray(dialogsRaw)
    ? dialogsRaw.map((d) => String(d ?? '').trim()).filter(Boolean)
    : dialogsRaw != null
      ? String(dialogsRaw)
          .split(',')
          .map((s) => s.trim())
          .filter(Boolean)
      : [];

  const canCloseWithEscape = parseBoolRaw(field('can-close-with-escape', 'can_close_with_escape'), true);
  const pause = parseBoolRaw(field('pause'), false);
  const afterRaw = field('after-action', 'after_action');
  let afterAction: DialogAfterAction;
  if (afterRaw == null) {
    afterAction = pause ? 'close' : 'none';
  } else {
    afterAction = parseAfterAction(afterRaw);
    if (pause && afterAction === 'none') {
      throw new Error('Dialog cannot combine pause: true with after-action: none (Minecraft client forbids it)');
    }
  }

  return {
    type,
    title: titleRaw == null ? null : Val.str(titleRaw),
    externalTitle: extRaw == null ? null : Val.str(extRaw),
    submitColumns,
    exitLabel: exitLabelRaw == null ? null : Val.str(exitLabelRaw),
    exitWidth,
    yes: parseDialogButton(yesRaw, 'Yes'),
    no: parseDialogButton(noRaw, 'No'),
    dialogs,
    buttonWidth,
    canCloseWithEscape,
    pause,
    afterAction,
  };
}

function usesLayoutContainers(elements: RawElementMap[]): boolean {
  for (const el of elements) {
    const t = (str(el, 'type', 'sprite') ?? 'sprite').trim().toLowerCase();
    if (['spacer', 'column', 'vstack', 'stack', 'row', 'hstack', 'grid', 'card'].includes(t)) return true;
  }
  return false;
}

function minAnimatedFrameTicks(elements: MenuElement[]): number {
  let min = Infinity;
  for (const el of elements) {
    if (el.kind === 'delayed') min = Math.min(min, minAnimatedFrameTicks([el.inner]));
    else if (el.kind === 'sprite' && (el.frames.length > 0 || el.tintFrames.length > 0)) {
      min = Math.min(min, el.frameTicks);
    } else if (el.kind === 'text' && el.tintFrames.length > 0) {
      min = Math.min(min, el.frameTicks);
    } else if (el.kind === 'repeat') {
      min = Math.min(min, minAnimatedFrameTicks(el.elements));
    } else if (el.kind === 'widget' && el.widget.children) {
      min = Math.min(min, minAnimatedFrameTicks(el.widget.children as MenuElement[]));
    }
  }
  return min;
}

function maxEnterFrameTick(elements: MenuElement[], inheritedDelay: number): number {
  let max = 0;
  for (const el of elements) {
    if (el.kind === 'delayed') {
      const combined = inheritedDelay + el.enterDelay;
      max = Math.max(max, combined, maxEnterFrameTick([el.inner], combined));
    } else if (el.kind === 'text' && el.typewriterChars > 0) {
      const raw = el.text.raw;
      const estLen = el.text.dyn ? Math.max(raw.length, 48) : raw.length;
      max = Math.max(max, typewriterFrames(estLen, inheritedDelay, el.typewriterChars));
    } else if (el.kind === 'repeat') {
      max = Math.max(max, maxEnterFrameTick(el.elements, inheritedDelay));
    } else if (el.kind === 'widget' && el.widget.children) {
      max = Math.max(max, maxEnterFrameTick(el.widget.children as MenuElement[], inheritedDelay));
    }
  }
  return max;
}

export class YamlMenu {
  readonly id: string;
  readonly width: number;
  readonly height: number;
  readonly hideFooter: boolean;
  readonly refreshTicks: number;
  readonly enterTicks: number;
  readonly enterDurationTicks: number;
  readonly themeId: string | null;
  readonly themeLocked: boolean;
  readonly bedrockMode: string;
  readonly persistKeys: string[];
  readonly functions: Map<string, MenuFunctionDef>;
  readonly stateDefaults: StateMap;
  readonly inlineSprites: InlineSpriteSpec[];
  readonly breakpoints: Map<string, BreakpointPlan>;
  readonly rootPlan: BreakpointPlan;

  private constructor(init: {
    id: string;
    width: number;
    height: number;
    hideFooter: boolean;
    refreshTicks: number;
    enterTicks: number;
    enterDurationTicks: number;
    themeId: string | null;
    themeLocked: boolean;
    bedrockMode: string;
    persistKeys: string[];
    functions: Map<string, MenuFunctionDef>;
    stateDefaults: StateMap;
    inlineSprites: InlineSpriteSpec[];
    breakpoints: Map<string, BreakpointPlan>;
    rootPlan: BreakpointPlan;
  }) {
    this.id = init.id;
    this.width = init.width;
    this.height = init.height;
    this.hideFooter = init.hideFooter;
    this.refreshTicks = init.refreshTicks;
    this.enterTicks = init.enterTicks;
    this.enterDurationTicks = init.enterDurationTicks;
    this.themeId = init.themeId;
    this.themeLocked = init.themeLocked;
    this.bedrockMode = init.bedrockMode;
    this.persistKeys = init.persistKeys;
    this.functions = init.functions;
    this.stateDefaults = init.stateDefaults;
    this.inlineSprites = init.inlineSprites;
    this.breakpoints = init.breakpoints;
    this.rootPlan = init.rootPlan;
  }

  static parse(yamlText: string, fallbackId = 'preview', globalPartials?: TemplateMap): YamlMenu {
    const loaded = yaml.load(yamlText);
    if (loaded != null && (typeof loaded !== 'object' || Array.isArray(loaded))) {
      throw new Error('Menu YAML root must be a mapping');
    }
    const cfg = asMap(loaded);
    const rawId = str(cfg, 'id', fallbackId);
    const menuId = (rawId && rawId.trim() ? rawId.trim() : fallbackId).toLowerCase();

    const rawTheme = str(cfg, 'theme', null);
    const themeId = rawTheme ? normalizeThemeId(rawTheme) || null : null;
    const themeLocked = bool(cfg, 'theme-locked', false);
    const bedrockMode = (str(cfg, 'bedrock', 'auto') ?? 'auto').trim() || 'auto';
    const responsive = bool(cfg, 'responsive', false);
    const autoHeight = bool(cfg, 'auto-height', false);

    const localTemplates = parseLocalTemplates(cfg.templates);
    const partials = globalPartials ?? new Map();

    const bpMap = new Map<string, RawElementMap>();
    if (cfg.breakpoints && typeof cfg.breakpoints === 'object' && !Array.isArray(cfg.breakpoints)) {
      for (const [k, v] of Object.entries(cfg.breakpoints as RawElementMap)) {
        const key = k.trim().toLowerCase();
        if (!key) continue;
        if (!v || typeof v !== 'object' || Array.isArray(v)) {
          throw new Error(`Breakpoint '${k}' must be a YAML mapping`);
        }
        bpMap.set(key, v as RawElementMap);
      }
    }

    const bpWidth = (key: string, sec: RawElementMap) =>
      num(sec, 'width', key === 'compact' ? COMPACT_WIDTH : key === 'wide' ? WIDE_WIDTH : 680);
    const bpHeight = (key: string, sec: RawElementMap) =>
      num(sec, 'height', key === 'compact' ? COMPACT_HEIGHT : key === 'wide' ? WIDE_HEIGHT : 340);

    let mw: number;
    let mh: number;
    if (bpMap.size === 0) {
      mw = num(cfg, 'width', 680);
      mh = num(cfg, 'height', 340);
    } else {
      const refKey = bpMap.has('compact') ? 'compact' : Array.from(bpMap.keys())[0];
      const refSec = bpMap.get(refKey)!;
      mw = cfg.width != null ? num(cfg, 'width', 680) : bpWidth(refKey, refSec);
      mh = cfg.height != null ? num(cfg, 'height', 340) : bpHeight(refKey, refSec);
    }
    if (mw < 1 || mw > MAX_CANVAS_WIDTH || mh < 1 || mh > MAX_CANVAS_HEIGHT) {
      throw new Error(`Invalid menu size: ${mw}x${mh}`);
    }

    const stateDefaults: StateMap = {};
    const persistKeySet = new Set<string>();
    const rawPersist = cfg['persist-keys'] ?? cfg.persist_keys;
    if (Array.isArray(rawPersist)) {
      for (const o of rawPersist) if (o != null && String(o).trim()) persistKeySet.add(String(o).trim());
    } else if (rawPersist != null) {
      for (const p of String(rawPersist).split(',')) if (p.trim()) persistKeySet.add(p.trim());
    }
    if (cfg['state-defaults'] && typeof cfg['state-defaults'] === 'object' && !Array.isArray(cfg['state-defaults'])) {
      for (const [k, v] of Object.entries(cfg['state-defaults'] as Record<string, unknown>)) {
        if (v && typeof v === 'object' && !Array.isArray(v) && ('value' in v || 'persist' in v)) {
          const obj = v as Record<string, unknown>;
          if (obj.persist === true || String(obj.persist).toLowerCase() === 'true') persistKeySet.add(k);
          stateDefaults[k] = obj.value;
        } else {
          stateDefaults[k] = v;
        }
      }
    }

    const inlineSprites: InlineSpriteSpec[] = [];
    for (const m of asMapList(cfg.sprites)) {
      const spriteId = (str(m, 'id', '') ?? '').trim();
      if (!spriteId) continue;
      const shape = (str(m, 'shape', 'rounded_box') ?? 'rounded_box').trim().toLowerCase();
      const isNine = shape === 'nine_slice' || shape === 'nineslice';

      const parseDisplayH = (baseH: number): number => {
        if (m['display-height'] != null) {
          const dh = num(m, 'display-height', 0);
          if (dh < 1 || dh > MAX_CANVAS_HEIGHT) throw new Error(`Invalid sprite display-height: ${dh}`);
          return dh;
        }
        if (m.scale != null) {
          const sc = Number(m.scale);
          if (!Number.isFinite(sc) || sc <= 0) throw new Error(`Invalid sprite scale: ${m.scale}`);
          return Math.max(1, Math.min(MAX_CANVAS_HEIGHT, Math.round(baseH * sc)));
        }
        return 0;
      };

      if (isNine) {
        const bw = num(m, 'width', 16);
        const bh = num(m, 'height', 16);
        const borderRaw = m.border == null ? null : String(m.border).trim();
        const borderIsColor =
          borderRaw !== null &&
          (borderRaw.startsWith('#') || borderRaw.startsWith('0x') || borderRaw.startsWith('0X'));
        let borderColorStr = m['border-color'] == null ? null : String(m['border-color']).trim();
        let uniform = 4;
        if (borderRaw) {
          if (borderIsColor) {
            if (!borderColorStr) borderColorStr = borderRaw;
          } else {
            uniform = parseInt(borderRaw, 10) || 4;
          }
        }
        if (m['slice-border'] != null) uniform = num(m, 'slice-border', uniform);
        const fill = parseColorInt(str(m, 'fill', '#11141C'), 0xff11141c, true);
        const sheen = parseColorInt(str(m, 'sheen', '#161A26'), 0xff161a26, true);
        const borderColor = parseColorInt(borderColorStr || '#1F2534', 0xff1f2534, true);
        const bl = m['border-left'] != null ? num(m, 'border-left', uniform) : uniform;
        const bt = m['border-top'] != null ? num(m, 'border-top', uniform) : uniform;
        const br = m['border-right'] != null ? num(m, 'border-right', uniform) : uniform;
        const bb = m['border-bottom'] != null ? num(m, 'border-bottom', uniform) : uniform;
        const sourceRaw = str(m, 'source', null);
        const source = sourceRaw && sourceRaw.trim() ? sourceRaw.trim() : null;
        const base = makeRoundedBox(16, 16, fill, borderColor, sheen);
        const widthSpecified = m.width != null;
        const heightSpecified = m.height != null;
        const registerSlices = bool(m, 'register-slices', false) || !(widthSpecified && heightSpecified);
        inlineSprites.push({
          id: spriteId,
          buffer: base,
          displayHeight: parseDisplayH(bh),
          nineSlice: true,
          source,
          borderL: bl,
          borderT: bt,
          borderR: br,
          borderB: bb,
          bakeWidth: bw,
          bakeHeight: bh,
          registerSlices,
        });
      } else {
        const w = num(m, 'width', 16);
        const h = num(m, 'height', 16);
        if (w < 1 || w > MAX_CANVAS_WIDTH || h < 1 || h > MAX_CANVAS_HEIGHT) {
          throw new Error(`Invalid sprite size: ${w}x${h}`);
        }
        const buf =
          shape === 'solid_rect'
            ? makeSolidRect(w, h, parseColorInt(str(m, 'fill', '#11141C'), 0xff11141c, true))
            : makeRoundedBox(
                w,
                h,
                parseColorInt(str(m, 'fill', '#11141C'), 0xff11141c, true),
                parseColorInt(str(m, 'border', '#1F2534'), 0xff1f2534, true),
                parseColorInt(str(m, 'sheen', '#161A26'), 0xff161a26, true)
              );
        inlineSprites.push({
          id: spriteId,
          buffer: buf,
          displayHeight: parseDisplayH(Math.max(8, h)),
          nineSlice: false,
          source: null,
          borderL: 0,
          borderT: 0,
          borderR: 0,
          borderB: 0,
          bakeWidth: w,
          bakeHeight: h,
          registerSlices: false,
        });
      }
    }

    const inputDefs = parseInputDefs(cfg);
    const itemDefs = parseItemDefs(cfg);
    const submitDefs = parseButtonDefs(cfg, 'submit');
    const buttonsDefs = parseButtonDefs(cfg, 'buttons');
    const buttonDefs = [...submitDefs, ...buttonsDefs];
    const rootDialogType = parseDialogTypeDef(cfg, null);
    const rootHideFooter = bool(cfg, 'hide-footer', true);

    const expandedRoot = expandPartials(asMapList(cfg.elements), localTemplates, partials);
    const rootVp: ViewportId = mw <= COMPACT_WIDTH ? 'compact' : 'wide';
    let rootElems: MenuElement[];
    const breakpoints = new Map<string, BreakpointPlan>();

    if (bpMap.size > 0) {
      const rootCompiled = compileLayout(expandedRoot, mw, mh, rootVp);
      rootElems = parseElements(rootCompiled.elements, mh, 0);
      for (const [bpKey, bp] of bpMap.entries()) {
        const bw = bpWidth(bpKey, bp);
        const bpVp: ViewportId =
          bpKey === 'compact' ? 'compact' : bpKey === 'wide' ? 'wide' : bw <= COMPACT_WIDTH ? 'compact' : 'wide';
        const bpHasHeight = bp.height != null;
        const provisionalBh = bpHeight(bpKey, bp);
        const bpExpanded = expandPartials(asMapList(bp.elements), localTemplates, partials);
        let bpCompiled = compileLayout(bpExpanded, bw, provisionalBh, bpVp);
        let bh = provisionalBh;
        if (autoHeight || (!bpHasHeight && usesLayoutContainers(bpExpanded))) {
          const upper = bpVp === 'wide' ? WIDE_HEIGHT : 248;
          bh = Math.max(40, Math.min(upper, bpCompiled.contentBottomY + 8));
          bpCompiled = compileLayout(bpExpanded, bw, bh, bpVp);
        }
        const bpHideFooter = bp['hide-footer'] != null ? bool(bp, 'hide-footer', rootHideFooter) : rootHideFooter;
        const bpElems = parseElements(bpCompiled.elements, bh, 0);
        const bpInputs = 'inputs' in bp ? parseInputDefs(bp) : inputDefs;
        const bpItems = 'items' in bp ? parseItemDefs(bp) : itemDefs;
        const hasSubmit = 'submit' in bp;
        const hasButtons = 'buttons' in bp;
        const bpButtons =
          hasSubmit || hasButtons
            ? [
                ...(hasSubmit ? parseButtonDefs(bp, 'submit') : submitDefs),
                ...(hasButtons ? parseButtonDefs(bp, 'buttons') : buttonsDefs),
              ]
            : buttonDefs;
        const bpDialogType = parseDialogTypeDef(bp, cfg);
        breakpoints.set(bpKey, {
          width: bw,
          height: bh,
          hideFooter: bpHideFooter,
          elements: bpElems,
          inputDefs: bpInputs,
          itemDefs: bpItems,
          buttonDefs: bpButtons,
          dialogType: bpDialogType,
        });
      }
    } else if (responsive) {
      const resolveRespH = (heightKey: string, w: number, vp: ViewportId, defH: number, maxH: number) => {
        const provisional = compileLayout(expandedRoot, w, defH, vp);
        return cfg[heightKey] != null
          ? num(cfg, heightKey, defH)
          : Math.max(48, Math.min(maxH, provisional.contentBottomY + 6));
      };
      const compactH = resolveRespH('compact-height', COMPACT_WIDTH, 'compact', COMPACT_HEIGHT, 264);
      const wideH = resolveRespH('wide-height', WIDE_WIDTH, 'wide', WIDE_HEIGHT, 288);
      const compactCompiled = compileLayout(expandedRoot, COMPACT_WIDTH, compactH, 'compact');
      const wideCompiled = compileLayout(expandedRoot, WIDE_WIDTH, wideH, 'wide');
      const compactElems = parseElements(compactCompiled.elements, compactH, 0);
      const wideElems = parseElements(wideCompiled.elements, wideH, 0);
      breakpoints.set('compact', {
        width: COMPACT_WIDTH,
        height: compactH,
        hideFooter: rootHideFooter,
        elements: compactElems,
        inputDefs,
        itemDefs,
        buttonDefs,
        dialogType: rootDialogType,
      });
      breakpoints.set('wide', {
        width: WIDE_WIDTH,
        height: wideH,
        hideFooter: rootHideFooter,
        elements: wideElems,
        inputDefs,
        itemDefs,
        buttonDefs,
        dialogType: rootDialogType,
      });
      rootElems = compactElems;
      if (cfg.width == null) mw = COMPACT_WIDTH;
      if (cfg.height == null) mh = compactH;
    } else {
      const rootCompiled = compileLayout(expandedRoot, mw, mh, rootVp);
      rootElems = parseElements(rootCompiled.elements, mh, 0);
    }

    let refresh = num(cfg, 'refresh-ticks', 0);
    refresh = refresh > 0 ? Math.max(5, refresh) : 0;
    if (refresh === 0) {
      let minFt = minAnimatedFrameTicks(rootElems);
      for (const plan of breakpoints.values()) {
        minFt = Math.min(minFt, minAnimatedFrameTicks(plan.elements));
      }
      if (Number.isFinite(minFt)) refresh = Math.max(5, minFt);
    }

    let computedEnterDur = maxEnterFrameTick(rootElems, 0);
    for (const plan of breakpoints.values()) {
      computedEnterDur = Math.max(computedEnterDur, maxEnterFrameTick(plan.elements, 0));
    }
    const rawEnterDur = num(cfg, 'enter-duration', 0);
    const enterDurationTicks = Math.min(120, rawEnterDur > 0 ? rawEnterDur : computedEnterDur);
    const rawEnterTicks = num(cfg, 'enter-ticks', 0);
    const enterTicks = enterDurationTicks > 0 ? (rawEnterTicks > 0 ? Math.max(2, Math.min(20, rawEnterTicks)) : 2) : 0;

    const functions = new Map<string, MenuFunctionDef>();
    const rawFns = asMap(cfg.functions);
    for (const [fnKey, fnVal] of Object.entries(rawFns)) {
      const cleanName = fnKey.trim().toLowerCase();
      if (!cleanName) continue;
      if (fnVal && typeof fnVal === 'object' && !Array.isArray(fnVal)) {
        const sub = fnVal as RawElementMap;
        const params: string[] = [];
        if (Array.isArray(sub.params)) {
          for (const p of sub.params) if (p != null && String(p).trim()) params.push(String(p).trim());
        } else if (sub.params != null) {
          for (const p of String(sub.params).split(',')) if (p.trim()) params.push(p.trim());
        }
        const rawAct = sub.actions ?? sub.action;
        const actions = Array.isArray(rawAct)
          ? rawAct.filter((a) => a != null && String(a).trim()).map((a) => String(a).trim()).join(';')
          : rawAct == null
            ? ''
            : String(rawAct).trim();
        functions.set(cleanName, { name: cleanName, params, actions });
      } else if (fnVal != null) {
        functions.set(cleanName, { name: cleanName, params: [], actions: String(fnVal).trim() });
      }
    }

    return new YamlMenu({
      id: menuId,
      width: mw,
      height: mh,
      hideFooter: rootHideFooter,
      refreshTicks: refresh,
      enterTicks,
      enterDurationTicks,
      themeId,
      themeLocked,
      bedrockMode,
      persistKeys: Array.from(persistKeySet),
      functions,
      stateDefaults,
      inlineSprites,
      breakpoints,
      rootPlan: {
        width: mw,
        height: mh,
        hideFooter: rootHideFooter,
        elements: rootElems,
        inputDefs,
        itemDefs,
        buttonDefs,
        dialogType: rootDialogType,
      },
    });
  }

  getExternalTitle(state: StateMap, papi?: PapiResolver): string {
    const dt = this.rootPlan.dialogType;
    if (dt.externalTitle) return applyPapi(dt.externalTitle.asStr(state), papi);
    if (dt.title) {
      const t = applyPapi(dt.title.asStr(state), papi);
      if (t) return t;
    }
    return this.id
      .split('_')
      .filter(Boolean)
      .map((w) => w.charAt(0).toUpperCase() + w.slice(1))
      .join(' ');
  }

  contributeSprites(atlas: SpriteAtlas): void {
    for (const sp of this.inlineSprites) {
      if (sp.nineSlice) {
        const src = sp.source ? atlas.get(sp.source)?.buffer ?? sp.buffer : sp.buffer;
        const baked = makeNineSlice(src, sp.bakeWidth, sp.bakeHeight, sp.borderL, sp.borderT, sp.borderR, sp.borderB);
        atlas.register(sp.id, baked, sp.displayHeight);
        if (sp.registerSlices) {
          atlas.registerNineSlice(sp.id, src, sp.borderL, sp.borderT, sp.borderR, sp.borderB);
        }
      } else {
        atlas.register(sp.id, sp.buffer, sp.displayHeight);
      }
    }
  }

  planFor(viewport: ViewportId): BreakpointPlan {
    if (this.breakpoints.size > 0) {
      return this.breakpoints.get(viewport) ?? this.breakpoints.get('compact') ?? this.rootPlan;
    }
    return this.rootPlan;
  }

  render(
    atlas: SpriteAtlas,
    state: StateMap,
    options?: {
      viewport?: ViewportId;
      tick?: number;
      debugWireframe?: boolean;
      papi?: PapiResolver;
      customThemes?: Map<string, ThemePalette>;
      playerThemeId?: string | null;
    }
  ): CompiledFrame {
    this.contributeSprites(atlas);
    const viewport: ViewportId =
      options?.viewport ??
      (state.viewport === 'wide' ? 'wide' : 'compact');
    const plan = this.planFor(viewport);
    const customThemes = options?.customThemes;
    const papi = options?.papi;

    // Resolve active theme: theme-locked wins -> player theme -> menu default -> obsidian_cyan
    let resolvedThemeId: string;
    if (this.themeLocked) {
      resolvedThemeId = this.themeId ?? 'obsidian_cyan';
    } else if (options?.playerThemeId) {
      resolvedThemeId = options.playerThemeId;
    } else if (typeof state.theme === 'string' && state.theme.trim()) {
      resolvedThemeId = state.theme;
    } else if (this.themeId) {
      resolvedThemeId = this.themeId;
    } else {
      resolvedThemeId = 'obsidian_cyan';
    }
    const theme = lookupTheme(resolvedThemeId, customThemes) ?? themeFromState(state, customThemes);

    const effectiveState: StateMap = {
      ...state,
      viewport,
      theme: theme.id,
      [THEME_STATE_KEY]: theme,
    };
    const tick = options?.tick ?? (typeof effectiveState.tick === 'number' ? effectiveState.tick : 0);
    effectiveState.tick = tick;

    const canvas = new PixelCanvas(atlas, plan.width, plan.height);
    canvas.debugWireframe = Boolean(options?.debugWireframe);

    // Apply dialog type metadata
    const dt = plan.dialogType;
    if (dt.title) canvas.title = applyPapi(dt.title.asStr(effectiveState), papi);
    if (dt.externalTitle) canvas.externalTitle = applyPapi(dt.externalTitle.asStr(effectiveState), papi);
    if (dt.submitColumns > 0) canvas.submitColumns = dt.submitColumns;
    canvas.canCloseWithEscape = dt.canCloseWithEscape;
    canvas.pause = dt.pause;
    canvas.afterAction = dt.afterAction;
    const exitLabel = dt.exitLabel ? applyPapi(dt.exitLabel.asStr(effectiveState), papi) : null;
    switch (dt.type) {
      case 'multi_action':
        canvas.dialogType = { kind: 'multi_action', columns: dt.submitColumns, exitLabel, exitWidth: dt.exitWidth };
        break;
      case 'confirmation':
        canvas.dialogType = {
          kind: 'confirmation',
          yes: dt.yes.build(effectiveState, papi),
          no: dt.no.build(effectiveState, papi),
        };
        break;
      case 'dialog_list':
        canvas.dialogType = {
          kind: 'dialog_list',
          dialogs: dt.dialogs,
          columns: dt.submitColumns || 2,
          buttonWidth: dt.buttonWidth,
          exitLabel,
          exitWidth: dt.exitWidth,
        };
        break;
      case 'server_links':
        canvas.dialogType = {
          kind: 'server_links',
          columns: dt.submitColumns || 2,
          buttonWidth: dt.buttonWidth,
          exitLabel,
          exitWidth: dt.exitWidth,
        };
        break;
      default:
        canvas.dialogType = { kind: 'notice' };
    }

    const rootView = canvas.subCanvas(0, 0);
    const overlays: { widget: Widget; target: SubCanvas; state: StateMap }[] = [];

    const host: WidgetChildHost = {
      renderChild: (root, target, st, tk, child) => {
        renderElement(root, target, st, tk, child as MenuElement);
      },
    };

    const renderElement = (
      root: PixelCanvas,
      target: SubCanvas,
      st: StateMap,
      tk: number,
      el: MenuElement
    ): void => {
      if (!el) return;
      if (el.when && !el.when.test(st, papi)) return;

      switch (el.kind) {
        case 'sprite': {
          let spriteId: string;
          if (el.frames.length > 0) {
            const idx = frameIndex(tk, el.frames.length, el.frameTicks, el.loop);
            spriteId = el.frames[idx];
            if (spriteId.includes('{')) spriteId = resolvePlaceholders(spriteId, st);
          } else {
            spriteId = el.sprite.asStr(st);
          }
          spriteId = applyPapi(spriteId, papi);
          const sp = root.atlas.get(spriteId);
          if (sp) {
            const sy = el.y.asInt(st);
            if (!target.yInBounds(sy)) return;
            const tint = encodeShaderEffect(
              el.tintFrames.length > 0
                ? cycleColor(el.tintFrames, tk, el.frameTicks, el.loop)
                : el.tint.asCol(st, customThemes),
              el.effect
            );
            target.drawSprite(sp, el.x.asInt(st), sy, tint);
          }
          break;
        }
        case 'bar': {
          const by = el.y.asInt(st);
          if (!target.yInBounds(by)) return;
          target.drawBar(
            el.x.asInt(st),
            by,
            el.value.asInt(st),
            Math.max(1, el.total.asInt(st)),
            el.tint.asCol(st, customThemes)
          );
          break;
        }
        case 'smooth_bar': {
          const sy = el.y.asInt(st);
          if (!target.yInBounds(sy)) return;
          const total = Math.max(1, el.total.asInt(st));
          const progress = el.value.asInt(st) / total;
          const bg = el.hasBg && el.bg ? el.bg.asCol(st, customThemes) : -1;
          target.drawSmoothBar(
            el.x.asInt(st),
            sy,
            el.width.asInt(st),
            el.height.asInt(st),
            progress,
            el.fill.asCol(st, customThemes),
            bg
          );
          break;
        }
        case 'nine_slice': {
          const nsId = applyPapi(el.sprite.asStr(st), papi).trim();
          if (!nsId) return;
          const ny = el.y.asInt(st);
          if (!target.yInBounds(ny)) return;
          target.drawNineSlice(
            nsId,
            el.x.asInt(st),
            ny,
            el.width.asInt(st),
            el.height.asInt(st),
            el.tint.asCol(st, customThemes)
          );
          break;
        }
        case 'hitbox': {
          if (el.w < 1 || el.h < 1) return;
          const hx = el.x.asInt(st);
          const hy = el.y.asInt(st);
          if (!target.yInBounds(hy)) return;
          const actionStr = applyPapi(resolvePreservingInputs(el.action.raw, st), papi);
          const tip = el.tooltip ? applyPapi(el.tooltip.asStr(st), papi) : null;
          const lower = actionStr.toLowerCase();
          if (lower.startsWith('open_url:')) {
            try {
              const valid = validateHttpUrl(actionStr.slice(9));
              target.addHitbox(hx, hy, el.w, el.h, { kind: 'open_url', url: valid }, tip);
            } catch {
              // ignore invalid dynamic URL
            }
          } else if (lower.startsWith('copy:')) {
            target.addHitbox(hx, hy, el.w, el.h, { kind: 'copy', text: actionStr.slice(5) }, tip);
          } else if (lower.startsWith('suggest:')) {
            target.addHitbox(hx, hy, el.w, el.h, { kind: 'suggest', command: actionStr.slice(8) }, tip);
          } else {
            target.addCustomHitbox(hx, hy, el.w, el.h, actionStr, tip);
          }
          break;
        }
        case 'text': {
          let txt = applyPapi(el.text.asStr(st), papi);
          if (!txt) return;
          const ty = el.y.asInt(st);
          if (!target.yInBounds(ty)) return;
          const bold = el.bold.asBool(st, papi);
          if (el.id) {
            st[`text_width:${el.id}`] = el.micro
              ? measureMicro(txt)
              : el.large
                ? measureLarge(txt, bold)
                : measure(txt, bold);
          }
          const activeTheme = themeFromState(st, customThemes);
          const shadow = el.shadowExplicit
            ? el.shadow.asBool(st, papi)
            : themeTextShadow(activeTheme);
          const color = encodeShaderEffect(
            el.tintFrames.length > 0
              ? cycleColor(el.tintFrames, tk, el.frameTicks, el.loop)
              : el.color.asCol(st, customThemes),
            el.effect
          );
          const tx = el.x.asInt(st);
          if (hasRichMarkup(txt)) {
            let spans = parseRichSpans(txt, color, bold, activeTheme);
            if (el.typewriterChars > 0) {
              if (tk < 0) return;
              const visible = (tk + 1) * Math.max(1, el.typewriterChars);
              spans = sliceRichVisibleChars(spans, visible);
            }
            if (!spans.length) return;
            if (el.wrap && el.maxW > 0) {
              const maxLines = el.maxLines > 0 ? el.maxLines : 1000;
              target.drawWrappedRichText(spans, tx, ty, el.maxW, el.lineHeight, maxLines, el.micro, shadow, el.large, el.align);
            } else {
              if (el.maxW > 0) {
                spans = truncateRichSpans(spans, el.maxW, color, bold, el.micro, el.large);
              }
              if (spans.length > 0) {
                target.drawRichSpans(spans, tx, ty, el.micro, shadow, el.large, el.align);
              }
            }
            break;
          }
          if (el.typewriterChars > 0) txt = typewriter(txt, tk, 0, el.typewriterChars);
          if (!txt) return;
          if (el.wrap && el.maxW > 0) {
            const maxLines = el.maxLines > 0 ? el.maxLines : 1000;
            if (el.micro) target.drawWrappedMicro(txt, tx, ty, el.maxW, el.lineHeight, maxLines, color, shadow, el.align);
            else if (el.large) target.drawWrappedLargeText(txt, tx, ty, el.maxW, el.lineHeight, maxLines, color, bold, shadow, el.align);
            else target.drawWrappedText(txt, tx, ty, el.maxW, el.lineHeight, maxLines, color, bold, shadow, el.align);
          } else {
            if (el.maxW > 0) {
              txt = el.micro
                ? truncateMicro(txt, el.maxW)
                : el.large
                  ? truncateLarge(txt, el.maxW, bold)
                  : truncate(txt, el.maxW, bold);
            }
            if (el.micro) target.drawMicro(txt, tx, ty, color, shadow, el.align);
            else if (el.large) target.drawLargeText(txt, tx, ty, color, bold, shadow, el.align);
            else if (el.customFont) target.drawCustomFontText(txt, el.customFont, tx, ty, color, bold, shadow, el.align);
            else target.drawText(txt, tx, ty, color, bold, shadow, el.align);
          }
          break;
        }
        case 'player_head': {
          const ry = el.y.asInt(st);
          if (!target.yInBounds(ry)) return;
          const rx = el.x.asInt(st);
          const hat = el.hat.asBool(st, papi);
          const uuid = applyPapi(el.uuid.asStr(st), papi).trim();
          const playerName = applyPapi(el.player.asStr(st), papi).trim();
          target.drawPlayerHead(playerName, uuid, rx, ry, hat);
          break;
        }
        case 'atlas_sprite': {
          const ay = el.y.asInt(st);
          if (!target.yInBounds(ay)) return;
          const spStr = applyPapi(el.sprite.asStr(st), papi).trim();
          if (!spStr) return;
          const atlasStr = applyPapi(el.atlas.asStr(st), papi).trim();
          target.drawAtlasSprite(atlasStr, spStr, el.x.asInt(st), ay);
          break;
        }
        case 'repeat': {
          const start = Math.max(0, el.offset.asInt(st));
          const max = Math.max(0, Math.min(MAX_REPEAT_ITEMS, el.limit.asInt(st)));
          if (max <= 0) return;
          let items: unknown[] | null = null;
          let total: number;
          if (el.source && el.source.raw) {
            const srcSpec = applyPapi(el.source.asStr(st), papi).trim();
            items = resolveMockDataSource(srcSpec, st);
            total = items.length;
          } else if (el.items && el.items.raw) {
            if (el.items.key && Array.isArray(st[el.items.key])) {
              items = st[el.items.key] as unknown[];
            } else {
              const rawStr = applyPapi(el.items.asStr(st), papi);
              items = rawStr
                .split(',')
                .map((s) => s.trim())
                .filter(Boolean);
            }
            total = items.length;
          } else {
            total = Math.max(0, el.count.asInt(st));
          }
          if (total <= 0 || start >= total) return;
          const visible = Math.min(max, total - start);
          for (let slot = 0; slot < visible; slot++) {
            const idx = start + slot;
            const item = items ? items[idx] : idx;
            const col = slot % el.columns;
            const row = Math.trunc(slot / el.columns);
            const childState: StateMap = { ...st, [el.as]: item, [el.indexAs]: idx };
            if (item && typeof item === 'object' && !Array.isArray(item)) {
              for (const [k, v] of Object.entries(item as Record<string, unknown>)) {
                childState[`${el.as}.${k}`] = v;
              }
            }
            const childTarget = target.subCanvas(el.offsetX + col * el.dx, el.offsetY + row * el.dy);
            for (const child of el.elements) renderElement(root, childTarget, childState, tk, child);
          }
          break;
        }
        case 'delayed': {
          if (isEntered(tk, el.enterDelay)) {
            renderElement(root, target, st, tk - el.enterDelay, el.inner);
          }
          break;
        }
        case 'widget': {
          el.widget.renderBase(root, target, st, tk, host, papi, customThemes);
          if (el.widget.overlayPriority != null && el.widget.renderOverlay) {
            overlays.push({ widget: el.widget, target, state: st });
          }
          break;
        }
      }
    };

    for (const el of plan.elements) {
      renderElement(canvas, rootView, effectiveState, tick, el);
    }

    if (overlays.length > 0) {
      overlays.sort((a, b) => (a.widget.overlayPriority ?? 0) - (b.widget.overlayPriority ?? 0));
      for (const ov of overlays) {
        ov.widget.renderOverlay?.(canvas, ov.target, ov.state, tick, host, papi, customThemes);
      }
    }

    for (const def of plan.inputDefs) {
      if (def.when && !def.when.test(effectiveState, papi)) continue;
      canvas.inputs.push(def.build(effectiveState, papi));
    }
    for (const def of plan.itemDefs) {
      if (def.when && !def.when.test(effectiveState, papi)) continue;
      canvas.itemBodies.push(def.build(effectiveState, papi));
    }
    for (const def of plan.buttonDefs) {
      if (def.when && !def.when.test(effectiveState, papi)) continue;
      canvas.submitButtons.push(def.build(effectiveState, papi));
    }

    return canvas.toCompiledFrame(this.id, plan.hideFooter, theme);
  }
}
