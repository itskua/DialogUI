export type ViewportId = 'compact' | 'wide';
export type Align = 'LEFT' | 'CENTER' | 'RIGHT';
export type LoopMode = 'LOOP' | 'PING_PONG' | 'ONCE';
export type DialogTypeName = 'notice' | 'multi_action' | 'confirmation' | 'dialog_list' | 'server_links';

export interface ThemePalette {
  id: string;
  displayName: string;
  light: boolean;
  bg: number;
  surface: number;
  surfaceAlt: number;
  elevated: number;
  recess: number;
  sheen: number;
  border: number;
  borderStrong: number;
  borderActive: number;
  divider: number;
  text: number;
  textSecondary: number;
  textMuted: number;
  textDim: number;
  onAccent: number;
  primary: number;
  primarySoft: number;
  success: number;
  gold: number;
  epic: number;
  danger: number;
}

export interface PixelBuffer {
  width: number;
  height: number;
  /** RGBA byte array, length = width * height * 4 */
  data: Uint8ClampedArray;
}

export interface SpriteDef {
  id: string;
  width: number;
  height: number;
  displayHeight: number;
  buffer: PixelBuffer;
}

export interface NineSliceDef {
  id: string;
  borderL: number;
  borderT: number;
  borderR: number;
  borderB: number;
  tl: SpriteDef | null;
  t: SpriteDef | null;
  tr: SpriteDef | null;
  l: SpriteDef | null;
  c: SpriteDef | null;
  r: SpriteDef | null;
  bl: SpriteDef | null;
  b: SpriteDef | null;
  br: SpriteDef | null;
}

export interface SpriteDraw {
  spriteId: string;
  sprite: SpriteDef;
  x: number;
  y: number;
  tintRgb: number;
}

export interface TextDraw {
  text: string;
  x: number;
  y: number;
  colorRgb: number;
  micro: boolean;
  bold: boolean;
  shadow: boolean;
  large: boolean;
  customFont?: string | null;
}

export interface ItemHoverInfo {
  material: string;
  amount: number;
  name: string;
  lore: string[];
  rarity?: string;
}

export type HitClick =
  | { kind: 'custom'; actionId: string }
  | { kind: 'open_url'; url: string }
  | { kind: 'copy'; text: string }
  | { kind: 'suggest'; command: string };

export interface HitRegion {
  x: number;
  y: number;
  w: number;
  h: number;
  click: HitClick;
  tooltip: string | null;
  itemHover: ItemHoverInfo | null;
}

export type ObjectDraw =
  | { kind: 'player_head'; player: string; uuid: string; hat: boolean; x: number; y: number }
  | { kind: 'atlas_sprite'; atlas: string; sprite: string; x: number; y: number };

export type DialogInputSpec =
  | {
      kind: 'text';
      key: string;
      label: string;
      width: number;
      initial: string;
      maxLength: number;
      labelVisible: boolean;
      multilineMaxLines: number | null;
      multilineHeight: number | null;
    }
  | {
      kind: 'range';
      key: string;
      label: string;
      width: number;
      start: number;
      end: number;
      step: number | null;
      initial: number | null;
      labelFormat: string;
    }
  | {
      kind: 'boolean';
      key: string;
      label: string;
      initial: boolean;
      onTrue: string;
      onFalse: string;
    }
  | {
      kind: 'select';
      key: string;
      label: string;
      width: number;
      labelVisible: boolean;
      options: { id: string; display: string; initial: boolean }[];
    };

export interface ItemBodySpec {
  material: string;
  amount: number;
  name: string | null;
  lore: string[];
  description: string | null;
  descriptionWidth: number;
  showTooltip: boolean;
  showDecorations: boolean;
  width: number;
  height: number;
}

export interface DialogButtonSpec {
  label: string;
  tooltip: string | null;
  width: number;
  actionId: string;
}

export type DialogTypeSpec =
  | { kind: 'notice' }
  | { kind: 'multi_action'; columns: number; exitLabel: string | null; exitWidth: number }
  | { kind: 'confirmation'; yes: DialogButtonSpec; no: DialogButtonSpec }
  | {
      kind: 'dialog_list';
      dialogs: string[];
      columns: number;
      buttonWidth: number;
      exitLabel: string | null;
      exitWidth: number;
    }
  | {
      kind: 'server_links';
      columns: number;
      buttonWidth: number;
      exitLabel: string | null;
      exitWidth: number;
    };

export type DialogAfterAction = 'none' | 'close' | 'wait_for_response';

export interface CompiledFrame {
  menuId: string;
  width: number;
  height: number;
  hideFooter: boolean;
  title: string;
  externalTitle: string | null;
  dialogType: DialogTypeSpec;
  submitColumns: number;
  canCloseWithEscape: boolean;
  pause: boolean;
  afterAction: DialogAfterAction;
  spriteDraws: SpriteDraw[];
  textDraws: TextDraw[];
  objectDraws: ObjectDraw[];
  hitRegions: HitRegion[];
  inputs: DialogInputSpec[];
  itemBodies: ItemBodySpec[];
  submitButtons: DialogButtonSpec[];
  debugWireframe: boolean;
  theme: ThemePalette;
}

export type StateMap = Record<string, unknown>;

export interface LiveMockContext {
  player: string;
  ping: number;
  online: number;
  world: string;
  x: number;
  y: number;
  z: number;
  biome: string;
  facing: string;
  balance?: number;
  permissions?: string;
  inventory?: string;
  locale?: string;
  lang?: Record<string, Record<string, string>>;
  equipment?: Record<string, { material: string; amount?: number; name?: string; lore?: string[]; durability?: number }>;
  papi: Record<string, string>;
}

export interface ActionLogEntry {
  id: number;
  timestamp: string;
  kind: 'action' | 'state' | 'chat' | 'actionbar' | 'sound' | 'command' | 'console' | 'callback' | 'nav' | 'native' | 'error';
  message: string;
}
