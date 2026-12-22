import type { CompiledFrame, SpriteDraw, ThemePalette } from './types';
import { decodeShaderBaseRgb, decodeShaderEffect, type ShaderEffectName } from './shaderEffects';

/** Hidden section-code marker prefix routed by ui/server_form.json (matches BedrockMenuJsonGenerator.java 1:1). */
export const TITLE_MARKER_PREFIX = '\u00A7d\u00A7u\u00A7i\u00A7';
export const TITLE_MARKER_SUFFIX = '\u00A7r';
export const CUSTOM_FORM_MARKER = `${TITLE_MARKER_PREFIX}form${TITLE_MARKER_SUFFIX}`;

export type BedrockParityMode =
  | 'json_ui'
  | 'custom_form'
  | 'modal_form'
  | 'fallback'
  | 'command'
  | 'disabled';

export interface BedrockButtonSlot {
  index: number;
  x: number;
  y: number;
  w: number;
  h: number;
  defaultLabel: string;
  actionId: string;
  tooltip: string;
  tintRgb: number;
  effect: ShaderEffectName;
}

export interface BedrockCompiledPreview {
  menuId: string;
  safeId: string;
  namespace: string;
  titleMarker: string;
  width: number;
  height: number;
  mode: BedrockParityMode;
  modeLabel: string;
  jsonUiEligible: boolean;
  buttonSlots: BedrockButtonSlot[];
  menuJson: string;
  serverFormJson: string;
  animationsJson: string;
  warnings: string[];
  referencedTextures: string[];
}

export interface BedrockCompileOptions {
  bedrockMode?: string;
  refreshTicks?: number;
}

export function sanitizeBedrockId(raw: string | null | undefined): string {
  if (!raw || !raw.trim()) return 'menu';
  let clean = raw
    .trim()
    .toLowerCase()
    .replace(/[^a-z0-9_]/g, '_');
  if (!clean) return 'menu';
  if (/^[0-9]/.test(clean)) clean = `m_${clean}`;
  return clean;
}

export function titleMarkerFor(menuId: string): string {
  return `${TITLE_MARKER_PREFIX}${sanitizeBedrockId(menuId)}${TITLE_MARKER_SUFFIX}`;
}

function rgbFloats(rgb: number): [number, number, number] {
  const r = Math.round((((rgb >>> 16) & 0xff) / 255) * 1000) / 1000;
  const g = Math.round((((rgb >>> 8) & 0xff) / 255) * 1000) / 1000;
  const b = Math.round(((rgb & 0xff) / 255) * 1000) / 1000;
  return [r, g, b];
}

function prettifyAction(action: string): string {
  if (!action || !action.trim()) return 'Select';
  const first = action.split(';')[0].trim();
  const colon = first.indexOf(':');
  const raw = colon > 0 && colon < first.length - 1 ? first.substring(colon + 1) : first;
  const parts = raw.replace(/[-_]/g, ' ').trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) return 'Select';
  return parts.map((p) => p.charAt(0).toUpperCase() + p.slice(1)).join(' ');
}

interface CoalescedSprite {
  spriteId: string;
  x: number;
  y: number;
  w: number;
  h: number;
  tintRgb: number;
}

function coalesceSprites(draws: SpriteDraw[]): CoalescedSprite[] {
  const out: CoalescedSprite[] = [];
  for (const d of draws) {
    if (!d || !d.sprite) continue;
    const id = d.spriteId || d.sprite.id || '';
    if (id.startsWith('hit_')) continue;
    const w = Math.max(1, d.sprite.width);
    const h = Math.max(1, d.sprite.height);
    const isSolid = id.startsWith('px_') || id.startsWith('wt_r_');
    if (isSolid && out.length > 0) {
      const prev = out[out.length - 1];
      if (
        (prev.spriteId.startsWith('px_') || prev.spriteId.startsWith('wt_r_')) &&
        prev.y === d.y &&
        prev.h === h &&
        prev.tintRgb === d.tintRgb &&
        prev.x + prev.w === d.x
      ) {
        out[out.length - 1] = {
          spriteId: 'px_solid',
          x: prev.x,
          y: prev.y,
          w: prev.w + w,
          h: prev.h,
          tintRgb: prev.tintRgb,
        };
        continue;
      }
    }
    out.push({ spriteId: id, x: d.x, y: d.y, w, h, tintRgb: d.tintRgb });
  }
  return out;
}

function resolveBedrockTexture(spriteId: string, referenced: Set<string>): string {
  if (
    !spriteId ||
    spriteId.startsWith('px_') ||
    spriteId.startsWith('wt_r_') ||
    spriteId.startsWith('wt9_c') ||
    spriteId.startsWith('wt9_t') ||
    spriteId.startsWith('wt9_b') ||
    spriteId.startsWith('wt9_l') ||
    spriteId.startsWith('wt9_r')
  ) {
    return 'textures/dialogui/solid_white';
  }
  if (
    spriteId.startsWith('wt_f_') ||
    spriteId.startsWith('wt_b_') ||
    spriteId.startsWith('wt_s_') ||
    spriteId.startsWith('wb_')
  ) {
    return 'textures/dialogui/panel_9slice';
  }
  const path = `textures/dialogui/${spriteId}`;
  referenced.add(path);
  return path;
}

function buildSlotButtonControl(slot: BedrockButtonSlot, pal: ThemePalette): Record<string, unknown> {
  const iconSize = Math.min(16, Math.max(8, slot.h - 4));
  const labelCtrl: Record<string, unknown> = {
    type: 'label',
    text: '#form_button_text',
    color: rgbFloats(slot.tintRgb),
    shadow: true,
    anchor_from: 'center',
    anchor_to: 'center',
    text_alignment: 'center',
    font_scale_factor: slot.h <= 16 ? 0.82 : 0.95,
  };
  if (slot.effect !== 'none') {
    labelCtrl.anims = [`@dialogui_anims.fx_${slot.effect}`];
  }
  labelCtrl.bindings = [
    {
      binding_name: '#form_button_text',
      binding_type: 'collection',
      binding_collection_name: 'form_buttons',
    },
  ];

  return {
    type: 'button',
    collection_index: slot.index,
    anchor_from: 'top_left',
    anchor_to: 'top_left',
    offset: [slot.x, slot.y],
    size: [slot.w, slot.h],
    focus_enabled: true,
    default_control: 'default',
    hover_control: 'hover',
    pressed_control: 'pressed',
    button_mappings: [
      {
        from_button_id: 'button.menu_select',
        to_button_id: 'button.form_button_click',
        mapping_type: 'pressed',
      },
      {
        from_button_id: 'button.menu_ok',
        to_button_id: 'button.form_button_click',
        mapping_type: 'focused',
      },
    ],
    controls: [
      {
        default: {
          type: 'image',
          texture: 'textures/dialogui/panel_9slice',
          nineslice_size: [3, 3, 3, 3],
          color: rgbFloats(pal.border),
          alpha: 0.08,
          size: ['100%', '100%'],
        },
      },
      {
        hover: {
          type: 'image',
          texture: 'textures/dialogui/panel_9slice',
          nineslice_size: [3, 3, 3, 3],
          color: rgbFloats(pal.primary),
          alpha: 0.32,
          size: ['100%', '100%'],
        },
      },
      {
        pressed: {
          type: 'image',
          texture: 'textures/dialogui/panel_9slice',
          nineslice_size: [3, 3, 3, 3],
          color: rgbFloats(pal.primarySoft),
          alpha: 0.48,
          size: ['100%', '100%'],
        },
      },
      {
        btn_icon: {
          type: 'image',
          size: [iconSize, iconSize],
          anchor_from: 'left_middle',
          anchor_to: 'left_middle',
          offset: [3, 0],
          bindings: [
            {
              binding_name: '#form_button_texture',
              binding_name_override: '#texture',
              binding_type: 'collection',
              binding_collection_name: 'form_buttons',
            },
            {
              binding_name: '#form_button_texture_file_system',
              binding_name_override: '#texture_file_system',
              binding_type: 'collection',
              binding_collection_name: 'form_buttons',
            },
            {
              binding_type: 'view',
              source_property_name: "(not (#texture = ''))",
              target_property_name: '#visible',
            },
          ],
        },
      },
      { btn_label: labelCtrl },
    ],
  };
}

/** Generates the shared 60 FPS Bedrock JSON UI animation library (ui/dialogui/_animations.json). */
export function generateBedrockAnimationsJson(): string {
  const doc = {
    namespace: 'dialogui_anims',
    fx_pulse: {
      anim_type: 'alpha',
      duration: 1.1,
      from: 0.65,
      to: 1.0,
      easing: 'in_out_sine',
      next: '@dialogui_anims.fx_pulse_back',
    },
    fx_pulse_back: {
      anim_type: 'alpha',
      duration: 1.1,
      from: 1.0,
      to: 0.65,
      easing: 'in_out_sine',
      next: '@dialogui_anims.fx_pulse',
    },
    fx_shimmer: {
      anim_type: 'alpha',
      duration: 0.85,
      from: 0.78,
      to: 1.0,
      easing: 'in_out_quad',
      next: '@dialogui_anims.fx_shimmer_back',
    },
    fx_shimmer_back: {
      anim_type: 'alpha',
      duration: 0.85,
      from: 1.0,
      to: 0.78,
      easing: 'in_out_quad',
      next: '@dialogui_anims.fx_shimmer',
    },
    fx_wave: {
      anim_type: 'offset',
      duration: 0.9,
      from: [0, -1],
      to: [0, 1],
      easing: 'in_out_sine',
      next: '@dialogui_anims.fx_wave_back',
    },
    fx_wave_back: {
      anim_type: 'offset',
      duration: 0.9,
      from: [0, 1],
      to: [0, -1],
      easing: 'in_out_sine',
      next: '@dialogui_anims.fx_wave',
    },
    fx_rainbow: {
      anim_type: 'color',
      duration: 1.2,
      from: [0.3, 0.79, 0.94],
      to: [0.96, 0.77, 0.32],
      easing: 'linear',
      next: '@dialogui_anims.fx_rainbow_2',
    },
    fx_rainbow_2: {
      anim_type: 'color',
      duration: 1.2,
      from: [0.96, 0.77, 0.32],
      to: [0.69, 0.43, 0.96],
      easing: 'linear',
      next: '@dialogui_anims.fx_rainbow_3',
    },
    fx_rainbow_3: {
      anim_type: 'color',
      duration: 1.2,
      from: [0.69, 0.43, 0.96],
      to: [0.3, 0.79, 0.94],
      easing: 'linear',
      next: '@dialogui_anims.fx_rainbow',
    },
  };
  return JSON.stringify(doc, null, 2);
}

/** Compiles a rendered Studio CompiledFrame into Bedrock JSON UI artifacts, slots, and parity diagnostics. */
export function compileBedrockJsonUi(
  frame: CompiledFrame,
  options?: BedrockCompileOptions
): BedrockCompiledPreview {
  const pal = frame.theme;
  const safeId = sanitizeBedrockId(frame.menuId);
  const namespace = `dialogui_${safeId}`;
  const titleMarker = titleMarkerFor(safeId);
  const rawBedrockMode = (options?.bedrockMode ?? 'auto').trim();
  const lowerMode = rawBedrockMode.toLowerCase();
  const refreshTicks = options?.refreshTicks ?? 0;

  let mode: BedrockParityMode;
  let modeLabel: string;
  if (lowerMode === 'none') {
    mode = 'disabled';
    modeLabel = 'Disabled';
  } else if (lowerMode.startsWith('command:')) {
    mode = 'command';
    modeLabel = 'Command Override';
  } else if (lowerMode === 'fallback') {
    mode = 'fallback';
    modeLabel = 'Cumulus Fallback';
  } else if (frame.dialogType.kind === 'confirmation') {
    mode = 'modal_form';
    modeLabel = 'ModalForm';
  } else if (frame.inputs.length > 0) {
    mode = 'custom_form';
    modeLabel = 'Themed CustomForm';
  } else {
    mode = 'json_ui';
    modeLabel = 'JSON UI 1:1';
  }

  const jsonUiEligible = mode === 'json_ui';

  // 1. Collect deterministic button slots matching BedrockMenuJsonGenerator.java
  const texts = [...frame.textDraws].sort((a, b) => a.y - b.y || a.x - b.x);
  const consumedTextIndices = new Set<number>();
  const buttonSlots: BedrockButtonSlot[] = [];
  const seenButtons = new Set<string>();

  for (const hit of frame.hitRegions) {
    const actionId =
      hit.click.kind === 'custom'
        ? hit.click.actionId
        : hit.click.kind === 'open_url'
          ? `open_url:${hit.click.url}`
          : hit.click.kind === 'copy'
            ? `copy:${hit.click.text}`
            : `suggest:${hit.click.command}`;
    if (!actionId || !actionId.trim() || actionId.toLowerCase() === 'noop') continue;

    const labelParts: string[] = [];
    let textColor = pal.text;
    let textFx: ShaderEffectName = 'none';
    for (let i = 0; i < texts.length; i++) {
      const td = texts[i];
      if (td.x >= hit.x - 2 && td.x < hit.x + hit.w + 2 && td.y >= hit.y - 2 && td.y < hit.y + hit.h + 2) {
        consumedTextIndices.add(i);
        const piece = (td.text ?? '').trim();
        if (piece) {
          labelParts.push(piece);
          const fx = decodeShaderEffect(td.colorRgb);
          if (fx !== 'none') textFx = fx;
          textColor = decodeShaderBaseRgb(td.colorRgb);
        }
      }
    }
    let label = labelParts.join(' ').trim();
    const tip = (hit.tooltip ?? '').trim();
    if (!label && tip) {
      const nl = tip.indexOf('\n');
      label = (nl > 0 ? tip.slice(0, nl) : tip).trim();
    }
    if (!label) label = prettifyAction(actionId);
    const dedupKey = `${label}\0${actionId}`;
    if (!seenButtons.has(dedupKey)) {
      seenButtons.add(dedupKey);
      buttonSlots.push({
        index: buttonSlots.length,
        x: hit.x,
        y: hit.y,
        w: Math.max(8, hit.w),
        h: Math.max(8, hit.h),
        defaultLabel: label,
        actionId,
        tooltip: tip,
        tintRgb: textColor,
        effect: textFx,
      });
    }
  }

  // Append native submit buttons along the bottom row
  const submitY = Math.max(4, frame.height - 22);
  const submitCount = frame.submitButtons.length;
  let submitIdx = 0;
  for (const btn of frame.submitButtons) {
    if (!btn.actionId || !btn.actionId.trim()) continue;
    const label = btn.label.trim() || prettifyAction(btn.actionId);
    const dedupKey = `${label}\0${btn.actionId}`;
    if (!seenButtons.has(dedupKey)) {
      seenButtons.add(dedupKey);
      const bw = Math.min(Math.max(48, btn.width), Math.max(48, frame.width - 16));
      const spacing = submitCount > 1 ? Math.floor((frame.width - 16) / submitCount) : frame.width;
      const bx =
        submitCount > 1
          ? 8 + submitIdx * spacing + Math.max(0, Math.floor((spacing - bw) / 2))
          : Math.floor((frame.width - bw) / 2);
      buttonSlots.push({
        index: buttonSlots.length,
        x: bx,
        y: submitY,
        w: bw,
        h: 18,
        defaultLabel: label,
        actionId: btn.actionId,
        tooltip: btn.tooltip ?? '',
        tintRgb: pal.onAccent,
        effect: 'none',
      });
      submitIdx++;
    }
  }

  // 2. Build ui/dialogui/<safeId>.json
  const referenced = new Set<string>(['textures/dialogui/panel_9slice', 'textures/dialogui/solid_white']);
  const canvasControls: Record<string, unknown>[] = [];

  canvasControls.push({
    canvas_bg: {
      type: 'image',
      texture: 'textures/dialogui/panel_9slice',
      nineslice_size: [3, 3, 3, 3],
      color: rgbFloats(pal.bg),
      alpha: 0.96,
      size: ['100%', '100%'],
      layer: 1,
    },
  });

  const sprites = coalesceSprites(frame.spriteDraws);
  let spriteIndex = 0;
  for (const cs of sprites) {
    if (spriteIndex >= 220) break;
    const texPath = resolveBedrockTexture(cs.spriteId, referenced);
    const img: Record<string, unknown> = {
      type: 'image',
      texture: texPath,
    };
    if (texPath === 'textures/dialogui/panel_9slice') {
      img.nineslice_size = [3, 3, 3, 3];
    }
    img.anchor_from = 'top_left';
    img.anchor_to = 'top_left';
    img.offset = [cs.x, cs.y];
    img.size = [cs.w, cs.h];
    const fx = decodeShaderEffect(cs.tintRgb);
    img.color = rgbFloats(decodeShaderBaseRgb(cs.tintRgb));
    img.layer = 2;
    if (fx !== 'none') img.anims = [`@dialogui_anims.fx_${fx}`];
    canvasControls.push({ [`sp_${spriteIndex++}`]: img });
  }

  let textIndex = 0;
  for (let i = 0; i < texts.length; i++) {
    if (consumedTextIndices.has(i)) continue;
    const td = texts[i];
    if (!td.text) continue;
    const fx = decodeShaderEffect(td.colorRgb);
    const lbl: Record<string, unknown> = {
      type: 'label',
      text: td.text,
      anchor_from: 'top_left',
      anchor_to: 'top_left',
      offset: [td.x, td.y],
      color: rgbFloats(decodeShaderBaseRgb(td.colorRgb)),
      shadow: td.shadow,
    };
    if (td.large) lbl.font_scale_factor = 1.45;
    else if (td.micro) lbl.font_scale_factor = 0.78;
    lbl.layer = 6;
    if (fx !== 'none') lbl.anims = [`@dialogui_anims.fx_${fx}`];
    canvasControls.push({ [`txt_${textIndex++}`]: lbl });
  }

  if (buttonSlots.length > 0) {
    canvasControls.push({
      interactive_buttons: {
        type: 'collection_panel',
        collection_name: 'form_buttons',
        size: ['100%', '100%'],
        anchor_from: 'top_left',
        anchor_to: 'top_left',
        layer: 10,
        controls: buttonSlots.map((slot) => ({
          [`btn_${slot.index}`]: buildSlotButtonControl(slot, pal),
        })),
      },
    });
  }

  canvasControls.push({
    close_button: {
      type: 'button',
      anchor_from: 'top_right',
      anchor_to: 'top_right',
      offset: [-4, 4],
      size: [14, 14],
      layer: 20,
      focus_enabled: true,
      button_mappings: [
        { from_button_id: 'button.menu_select', to_button_id: 'button.menu_exit', mapping_type: 'pressed' },
        { from_button_id: 'button.menu_ok', to_button_id: 'button.menu_exit', mapping_type: 'focused' },
      ],
      controls: [
        {
          bg: {
            type: 'image',
            texture: 'textures/dialogui/panel_9slice',
            nineslice_size: [3, 3, 3, 3],
            color: rgbFloats(pal.danger),
            alpha: 0.85,
            size: ['100%', '100%'],
          },
        },
        {
          x_lbl: {
            type: 'label',
            text: '×',
            color: [1.0, 1.0, 1.0],
            anchor_from: 'center',
            anchor_to: 'center',
          },
        },
      ],
    },
  });

  const menuDoc = {
    namespace,
    root_panel: {
      type: 'panel',
      size: ['100%', '100%'],
      controls: [
        {
          scrim: {
            type: 'image',
            texture: 'textures/dialogui/solid_white',
            color: [0.03, 0.04, 0.06],
            alpha: 0.68,
            size: ['100%', '100%'],
            layer: 1,
          },
        },
        {
          canvas_frame: {
            type: 'panel',
            size: [frame.width, frame.height],
            anchor_from: 'center',
            anchor_to: 'center',
            layer: 2,
            controls: canvasControls,
          },
        },
      ],
    },
  };

  // 3. Build non-invasive ui/server_form.json router preview
  const longFormControls: Record<string, unknown>[] = [
    {
      'default_long_form@common_dialogs.main_panel_no_buttons': {
        $title_panel: 'common_dialogs.standard_title_label',
        $title_size: ['100% - 14px', 10],
        size: [225, 200],
        $text_name: '#title_text',
        $title_text_binding_type: 'none',
        $child_control: 'server_form.long_form_panel',
        layer: 2,
        bindings: [
          { binding_name: '#title_text' },
          {
            binding_type: 'view',
            source_property_name: `((#title_text - '${TITLE_MARKER_PREFIX}') = #title_text)`,
            target_property_name: '#visible',
          },
        ],
      },
    },
  ];
  if (jsonUiEligible) {
    longFormControls.push({
      [`dialogui_${safeId}@${namespace}.root_panel`]: {
        layer: 3,
        bindings: [
          { binding_name: '#title_text' },
          {
            binding_type: 'view',
            source_property_name: `(not ((#title_text - '${titleMarker}') = #title_text))`,
            target_property_name: '#visible',
          },
        ],
      },
    });
  }

  const serverFormDoc = {
    namespace: 'server_form',
    long_form: {
      type: 'panel',
      size: ['100%', '100%'],
      controls: longFormControls,
    },
    dialogui_custom_form_backdrop: {
      type: 'image',
      texture: 'textures/dialogui/panel_9slice',
      nineslice_size: [3, 3, 3, 3],
      color: rgbFloats(pal.surface),
      alpha: 0.94,
      size: [240, 214],
      anchor_from: 'center',
      anchor_to: 'center',
      layer: 1,
      bindings: [
        { binding_name: '#title_text' },
        {
          binding_type: 'view',
          source_property_name: `(not ((#title_text - '${CUSTOM_FORM_MARKER}') = #title_text))`,
          target_property_name: '#visible',
        },
      ],
    },
  };

  // 4. Actionable Bedrock parity warnings
  const warnings: string[] = [];
  if (mode === 'disabled') {
    warnings.push('bedrock: none disables Bedrock form translation for this menu.');
  } else if (mode === 'fallback') {
    warnings.push('bedrock: fallback forces zero-pack vertical Cumulus SimpleForm instead of JSON UI.');
  } else if (mode === 'command') {
    warnings.push(`bedrock: ${rawBedrockMode} delegates Bedrock clicks to a server command.`);
  } else if (mode === 'custom_form') {
    warnings.push(
      `Mixed canvas + ${frame.inputs.length} input(s): routes to Themed CustomForm (§d§u§i§form§r) on Bedrock instead of pixel-exact JSON UI.`
    );
  } else if (mode === 'modal_form') {
    warnings.push('dialog-type: confirmation maps to a native 2-button Bedrock ModalForm.');
  }

  if (refreshTicks > 0 && mode !== 'disabled') {
    warnings.push(
      `refresh-ticks: ${refreshTicks} periodic resends are paused on Bedrock to prevent form flicker (explicit clicks still refresh immediately).`
    );
  }
  if (jsonUiEligible && frame.width > 380) {
    warnings.push(
      `Previewing ${frame.width}px wide viewport — Bedrock .mcpack compiles compact (348px) layouts for phone/console safe-zone parity.`
    );
  }
  const smallTargets = buttonSlots.filter((s) => s.w < 24 || s.h < 16);
  if (jsonUiEligible && smallTargets.length > 0) {
    warnings.push(
      `${smallTargets.length} touch target(s) are smaller than 24×16px — consider larger buttons for mobile touch ergonomics.`
    );
  }

  return {
    menuId: frame.menuId,
    safeId,
    namespace,
    titleMarker,
    width: frame.width,
    height: frame.height,
    mode,
    modeLabel,
    jsonUiEligible,
    buttonSlots,
    menuJson: JSON.stringify(menuDoc, null, 2),
    serverFormJson: JSON.stringify(serverFormDoc, null, 2),
    animationsJson: generateBedrockAnimationsJson(),
    warnings,
    referencedTextures: Array.from(referenced),
  };
}
