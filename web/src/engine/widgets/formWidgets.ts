import { Condition } from '../condition';
import { truncate, truncateMicro } from '../fonts';
import { Val } from '../placeholders';
import { blendRgb, themeTextShadow } from '../themes';
import {
  clamp,
  combineActions,
  drawIcon,
  drawThemedBox,
  emitBackdropHitboxes,
  formatNumber,
  isTruthy,
  isWhole,
  resolveText,
  resolveThemeColor,
  resolveTooltip,
  stateDouble,
  themeFromState,
  wBool,
  wColorSpec,
  wDbl,
  wNum,
  wStr,
  type Widget,
} from './support';

// ---- Dropdown ----

interface DropdownOption {
  id: string;
  label: Val;
  colorSpec: string | null;
  iconId: string | null;
  tooltip: Val | null;
}

export function parseDropdownWidget(m: Record<string, unknown>): Widget {
  const key = (wStr(m, 'key', '') ?? '').trim();
  if (!key) throw new Error("Dropdown widget requires a non-blank 'key'");

  const labelRaw = m.label;
  const hasLabel = labelRaw != null && String(labelRaw).trim().length > 0;
  const label = labelRaw == null ? null : Val.str(labelRaw);
  const x = wNum(m, 'x', 0);
  const y = wNum(m, 'y', 0);
  const width = Math.max(48, wNum(m, 'width', 140));
  const height = Math.max(16, wNum(m, 'height', hasLabel ? 28 : 20));
  const accentSpec = wColorSpec(m, 'accent');
  const placeholder = Val.str(wStr(m, 'placeholder', 'Select...') ?? 'Select...');

  const rawOptions = m.options;
  if (!Array.isArray(rawOptions) || rawOptions.length === 0) {
    throw new Error(`Dropdown widget '${key}' requires a non-empty 'options' list`);
  }
  const options: DropdownOption[] = rawOptions.map((o, idx) => {
    if (o == null) throw new Error(`Dropdown option #${idx} must not be null`);
    if (typeof o === 'string') {
      const id = o.trim();
      if (!id) throw new Error(`Dropdown option #${idx} id must not be blank`);
      return { id, label: Val.str(o), colorSpec: null, iconId: null, tooltip: null };
    }
    if (typeof o === 'object' && !Array.isArray(o)) {
      const om = o as Record<string, unknown>;
      const id = (wStr(om, 'id', '') ?? '').trim();
      if (!id) throw new Error(`Dropdown option #${idx} requires a non-blank 'id'`);
      const labelValRaw = om.label !== undefined ? om.label : om.display;
      const optLabel = Val.str(labelValRaw ?? id);
      const iconRaw = wStr(om, 'icon', null);
      const tipRaw = wStr(om, 'tooltip', null);
      return {
        id,
        label: optLabel,
        colorSpec: wColorSpec(om, 'color'),
        iconId: iconRaw && iconRaw.trim() ? iconRaw.trim() : null,
        tooltip: tipRaw && tipRaw.trim() ? Val.str(tipRaw) : null,
      };
    }
    throw new Error(`Dropdown option must be a map or string`);
  });

  let direction = (wStr(m, 'direction', 'auto') ?? 'auto').trim().toLowerCase();
  if (direction !== 'up' && direction !== 'down') direction = 'auto';
  const onChange = m['on-change'] == null ? null : Val.str(m['on-change']);
  const tooltip = m.tooltip == null ? null : Val.str(m.tooltip);
  const when = Condition.parse(wStr(m, 'when', null));

  const ROW_H = 16;
  const PANEL_PAD = 3;
  const openKey = `__dd_${key}`;
  const boxY = hasLabel ? y + 8 : y;
  const boxH = hasLabel ? Math.max(8, height - 8) : height;
  const panelH = options.length * ROW_H + PANEL_PAD * 2;

  const computePanelY = (triggerY: number, canvasH: number): number => {
    const upY = triggerY - 2 - panelH;
    const downY = Math.min(canvasH - panelH - 2, triggerY + boxH + 2);
    const openUp =
      direction === 'up' || (direction === 'auto' && triggerY + boxH + 2 + panelH > canvasH - 4 && upY >= 4);
    return Math.max(2, openUp ? upY : downY);
  };

  return {
    when,
    overlayPriority: 10,
    renderBase(root, target, state, _tick, _host, papi, customThemes) {
      const theme = themeFromState(state, customThemes);
      const open = isTruthy(state[openKey]);
      const shadow = themeTextShadow(theme);
      const accent = accentSpec ? resolveThemeColor(theme, accentSpec, theme.borderActive) : theme.borderActive;

      if (hasLabel && label) {
        const labelText = truncateMicro(resolveText(label, state, papi), width);
        if (labelText && target.yInBounds(y)) {
          target.drawMicro(labelText, x, y, theme.textMuted, shadow, 'LEFT');
        }
      }

      drawThemedBox(root, target, x, boxY, width, boxH, theme.elevated, open ? accent : theme.borderStrong, theme.sheen);

      let selected: DropdownOption | null = null;
      const rawCurrent = state[key];
      if (rawCurrent != null) {
        const current = String(rawCurrent);
        selected = options.find((o) => o.id === current) ?? null;
      }

      const selectedColor =
        selected && selected.colorSpec ? resolveThemeColor(theme, selected.colorSpec, accent) : 0;
      const display = selected ? resolveText(selected.label, state, papi) : resolveText(placeholder, state, papi);
      const textColor = selected ? (selected.colorSpec ? selectedColor : theme.text) : theme.textMuted;
      const triggerIcon = selected ? selected.iconId : null;

      const textY = boxY + Math.trunc((boxH - 8) / 2);
      let textX = x + 8;
      let maxW = Math.max(0, width - 24);
      if (triggerIcon) {
        drawIcon(root, target, triggerIcon, x + 6, textY, selected?.colorSpec ? selectedColor : theme.textSecondary);
        textX = x + 17;
        maxW = Math.max(0, width - 33);
      }
      const shown = truncate(display, maxW, false);
      if (shown && target.yInBounds(textY)) {
        target.drawText(shown, textX, textY, textColor, false, shadow, 'LEFT');
      }

      drawIcon(root, target, open ? 'ico_chev_up' : 'ico_chev_down', x + width - 13, textY, open ? accent : theme.textMuted);

      if (!open) {
        const tip = resolveTooltip(tooltip, state, papi);
        target.addCustomHitbox(x, boxY, width, boxH, `set_state:${openKey}=true`, tip);
      }
    },
    renderOverlay(root, target, state, _tick, _host, papi, customThemes) {
      if (!isTruthy(state[openKey])) return;
      const theme = themeFromState(state, customThemes);
      const shadow = themeTextShadow(theme);
      const accent = accentSpec ? resolveThemeColor(theme, accentSpec, theme.borderActive) : theme.borderActive;
      const absPanelY = computePanelY(target.offsetY + boxY, root.height);
      const pY = absPanelY - target.offsetY;
      const absPanelX = target.offsetX + x;

      root.occludeRegion(absPanelX, absPanelY, width, panelH);
      root.clearHitboxes();
      emitBackdropHitboxes(root, absPanelX, absPanelY, width, panelH, `set_state:${openKey}=false`, null);

      drawThemedBox(root, target, x, pY, width, panelH, theme.elevated, accent, theme.sheen);

      const resolvedOnChange = resolveText(onChange, state, papi);
      const current = state[key] != null ? String(state[key]) : null;
      const hlW = Math.max(1, width - 6);
      const hlH = Math.max(1, ROW_H - 2);
      const rowHitW = Math.max(1, width - 4);

      for (let i = 0; i < options.length; i++) {
        const opt = options[i];
        const rowY = pY + PANEL_PAD + i * ROW_H;
        const selected = current !== null && opt.id === current;
        const optColor = opt.colorSpec ? resolveThemeColor(theme, opt.colorSpec, accent) : 0;

        if (selected) {
          const rowFill = blendRgb(theme.recess, accent, theme.light ? 0.16 : 0.22);
          const rowSheen = blendRgb(theme.recess, accent, theme.light ? 0.2 : 0.22);
          drawThemedBox(root, target, x + 3, rowY + 1, hlW, hlH, rowFill, theme.borderStrong, rowSheen);
          drawIcon(root, target, 'ico_check', x + 6, rowY + 4, accent);
        } else if (opt.iconId) {
          drawIcon(root, target, opt.iconId, x + 6, rowY + 4, opt.colorSpec ? optColor : theme.textSecondary);
        }

        const shown = truncate(resolveText(opt.label, state, papi), Math.max(0, width - 22), false);
        const textColor = opt.colorSpec ? optColor : selected ? theme.text : theme.textSecondary;
        if (shown && target.yInBounds(rowY + 4)) {
          target.drawText(shown, x + 17, rowY + 4, textColor, false, shadow, 'LEFT');
        }

        const action = combineActions(`set_state:${key}=${opt.id};set_state:${openKey}=false`, resolvedOnChange);
        const tip = resolveTooltip(opt.tooltip, state, papi);
        target.addCustomHitbox(x + 2, rowY, rowHitW, ROW_H, action, tip);
      }
    },
  };
}

// ---- Toggle ----

export function parseToggleWidget(m: Record<string, unknown>): Widget {
  const key = (wStr(m, 'key', '') ?? '').trim();
  if (!key) throw new Error("Toggle widget requires a non-blank 'key'");

  const labelRaw = m.label;
  const hasLabel = labelRaw != null && String(labelRaw).trim().length > 0;
  const label = labelRaw == null ? null : Val.str(labelRaw);
  const x = wNum(m, 'x', 0);
  const y = wNum(m, 'y', 0);
  const width = Math.max(32, wNum(m, 'width', 128));
  const height = Math.max(14, wNum(m, 'height', 18));
  const onLabel = Val.str((wStr(m, 'on-label', 'ON') ?? 'ON').trim() || 'ON');
  const offLabel = Val.str((wStr(m, 'off-label', 'OFF') ?? 'OFF').trim() || 'OFF');
  const onColorSpec = wColorSpec(m, 'on-color');
  const offColorSpec = wColorSpec(m, 'off-color');
  const onChange = m['on-change'] == null ? null : Val.str(m['on-change']);
  const tooltip = m.tooltip == null ? null : Val.str(m.tooltip);
  const when = Condition.parse(wStr(m, 'when', null));

  const pillW = Math.min(44, Math.max(32, width));

  return {
    when,
    renderBase(root, target, state, _tick, _host, papi, customThemes) {
      const theme = themeFromState(state, customThemes);
      const on = isTruthy(state[key]);
      const shadow = themeTextShadow(theme);
      const onColor = onColorSpec ? resolveThemeColor(theme, onColorSpec, theme.success) : theme.success;
      const offColor = offColorSpec ? resolveThemeColor(theme, offColorSpec, theme.textDim) : theme.textDim;
      const pillX = x + width - pillW;
      const centerY = y + Math.trunc((height - 8) / 2);

      if (hasLabel && label) {
        const labelText = truncateMicro(resolveText(label, state, papi), Math.max(0, width - pillW - 8));
        if (labelText && target.yInBounds(centerY)) {
          target.drawMicro(labelText, x, centerY, on ? theme.text : theme.textSecondary, shadow, 'LEFT');
        }
      }

      if (on) {
        drawThemedBox(root, target, pillX, y, pillW, height, onColor, onColor, onColor);
        drawIcon(root, target, 'ico_dot', pillX + pillW - 12, centerY, theme.onAccent);
        const text = truncateMicro(resolveText(onLabel, state, papi), Math.max(0, pillW - 22));
        if (text && target.yInBounds(centerY)) {
          target.drawMicro(text, pillX + 5, centerY, theme.onAccent, false, 'LEFT');
        }
      } else {
        drawThemedBox(root, target, pillX, y, pillW, height, theme.recess, theme.borderStrong, theme.surfaceAlt);
        drawIcon(root, target, 'ico_dot', pillX + 4, centerY, offColor);
        const text = truncateMicro(resolveText(offLabel, state, papi), Math.max(0, pillW - 22));
        if (text && target.yInBounds(centerY)) {
          target.drawMicro(text, pillX + pillW - 5, centerY, theme.textMuted, shadow, 'RIGHT');
        }
      }

      const action = combineActions(`toggle_state:${key}`, resolveText(onChange, state, papi));
      const tip = resolveTooltip(tooltip, state, papi);
      target.addCustomHitbox(x, y, width, height, action, tip);
    },
  };
}

// ---- Stepper ----

export function parseStepperWidget(m: Record<string, unknown>): Widget {
  const key = (wStr(m, 'key', '') ?? '').trim();
  if (!key) throw new Error("Stepper widget requires a non-blank 'key'");

  const labelRaw = m.label;
  const hasLabel = labelRaw != null && String(labelRaw).trim().length > 0;
  const label = labelRaw == null ? null : Val.str(labelRaw);
  const x = wNum(m, 'x', 0);
  const y = wNum(m, 'y', 0);
  const width = Math.max(1, wNum(m, 'width', 120));
  const height = Math.max(16, wNum(m, 'height', 20));
  const min = wDbl(m, 'min', 0);
  const max = wDbl(m, 'max', 100);
  if (min > max) throw new Error(`Stepper widget '${key}' min must be <= max`);
  const step = wDbl(m, 'step', 1);
  if (!Number.isFinite(step) || step <= 0) throw new Error(`Stepper widget '${key}' step must be > 0`);
  const integerMode = isWhole(min) && isWhole(max) && isWhole(step);
  const suffix = Val.str(wStr(m, 'suffix', '') ?? '');
  const onChange = m['on-change'] == null ? null : Val.str(m['on-change']);
  const accentSpec = wColorSpec(m, 'accent');
  const when = Condition.parse(wStr(m, 'when', null));

  const inlineLabel = hasLabel && width >= 110;
  const ctrlW = inlineLabel ? Math.min(width, Math.max(76, Math.trunc(width / 2))) : width;
  const ctrlX = inlineLabel ? x + width - ctrlW : x;
  const btnW = Math.min(20, Math.max(16, height));
  const valueW = ctrlW - btnW * 2 - 4;

  return {
    when,
    renderBase(root, target, state, _tick, _host, papi, customThemes) {
      const theme = themeFromState(state, customThemes);
      const accent = accentSpec ? resolveThemeColor(theme, accentSpec, theme.primary) : theme.primary;
      const shadow = themeTextShadow(theme);
      const current = clamp(stateDouble(state, key, min), min, max);
      const atMin = current <= min + 1e-9;
      const atMax = current >= max - 1e-9;

      const valueX = ctrlX + btnW + 2;
      const rightX = ctrlX + ctrlW - btnW;
      const textY = y + Math.trunc((height - 8) / 2);

      if (inlineLabel && label) {
        const labelW = Math.max(0, ctrlX - x - 6);
        const labelText = truncateMicro(resolveText(label, state, papi), labelW);
        if (labelText && target.yInBounds(textY)) {
          target.drawMicro(labelText, x, textY, theme.textSecondary, shadow, 'LEFT');
        }
      }

      if (valueW >= 1) {
        drawThemedBox(root, target, valueX, y, valueW, height, theme.recess, theme.border, theme.surfaceAlt);
        const valueText = formatNumber(current, integerMode) + resolveText(suffix, state, papi);
        const shown = truncate(valueText, Math.max(0, valueW - 6), false);
        if (shown && target.yInBounds(textY)) {
          target.drawText(shown, valueX + Math.trunc(valueW / 2), textY, accent, false, shadow, 'CENTER');
        }
      }

      const leftEnabled = !atMin;
      drawThemedBox(
        root,
        target,
        ctrlX,
        y,
        btnW,
        height,
        leftEnabled ? theme.elevated : theme.recess,
        leftEnabled ? theme.borderStrong : theme.border,
        leftEnabled ? theme.sheen : theme.surfaceAlt
      );
      if (target.yInBounds(textY)) {
        target.drawText('-', ctrlX + Math.trunc(btnW / 2), textY, leftEnabled ? theme.text : theme.textDim, true, shadow, 'CENTER');
      }

      const rightEnabled = !atMax;
      drawThemedBox(
        root,
        target,
        rightX,
        y,
        btnW,
        height,
        rightEnabled ? theme.elevated : theme.recess,
        rightEnabled ? theme.borderStrong : theme.border,
        rightEnabled ? theme.sheen : theme.surfaceAlt
      );
      if (target.yInBounds(textY)) {
        target.drawText('+', rightX + Math.trunc(btnW / 2), textY, rightEnabled ? theme.text : theme.textDim, true, shadow, 'CENTER');
      }

      const resolvedOnChange = resolveText(onChange, state, papi);
      const stepStr = formatNumber(step, integerMode);
      const minStr = formatNumber(min, integerMode);
      const maxStr = formatNumber(max, integerMode);
      target.addCustomHitbox(
        ctrlX,
        y,
        btnW,
        height,
        leftEnabled ? combineActions(`step_state:${key}:-${stepStr}:${minStr}:${maxStr}`, resolvedOnChange) : 'noop'
      );
      target.addCustomHitbox(
        rightX,
        y,
        btnW,
        height,
        rightEnabled ? combineActions(`step_state:${key}:${stepStr}:${minStr}:${maxStr}`, resolvedOnChange) : 'noop'
      );
    },
  };
}

// ---- Slider ----

export function parseSliderWidget(m: Record<string, unknown>): Widget {
  const key = (wStr(m, 'key', '') ?? '').trim();
  if (!key) throw new Error("Slider widget requires a non-blank 'key'");

  const labelRaw = m.label;
  const hasLabel = labelRaw != null && String(labelRaw).trim().length > 0;
  const label = labelRaw == null ? null : Val.str(labelRaw);
  const x = wNum(m, 'x', 0);
  const y = wNum(m, 'y', 0);
  const width = Math.max(32, wNum(m, 'width', 140));
  const height = Math.max(14, wNum(m, 'height', 18));
  const min = wDbl(m, 'min', 0);
  const max = wDbl(m, 'max', 100);
  if (min >= max) throw new Error(`Slider widget '${key}' min must be < max`);
  const step = wDbl(m, 'step', 10);
  if (!Number.isFinite(step) || step <= 0) throw new Error(`Slider widget '${key}' step must be > 0`);
  const integerMode = isWhole(min) && isWhole(max) && isWhole(step);
  const autoSegments = clamp(Math.round((max - min) / step) + 1, 2, 16);
  const segments = m.segments == null ? autoSegments : clamp(wNum(m, 'segments', autoSegments), 2, 20);
  const showValue = wBool(m, 'show-value', true);
  const suffix = Val.str(wStr(m, 'suffix', '') ?? '');
  const onChange = m['on-change'] == null ? null : Val.str(m['on-change']);
  const accentSpec = wColorSpec(m, 'accent', 'fill');
  const trackBgSpec = wColorSpec(m, 'track-bg', 'bg');
  const when = Condition.parse(wStr(m, 'when', null));

  const TRACK_INNER_H = 6;
  const TRACK_OUTER_H = TRACK_INNER_H + 2;
  const KNOB_W = 6;
  const inlineLabel = hasLabel && width >= 110;
  const labelAreaW = inlineLabel ? Math.min(84, Math.max(44, Math.round(width * 0.36))) : 0;
  const valueAreaW = showValue && width - labelAreaW >= 68 ? 32 : 0;
  const trackX = x + labelAreaW;
  const trackW = Math.max(16, width - labelAreaW - valueAreaW);
  const trackOuterY = y + Math.trunc((height - TRACK_OUTER_H) / 2);
  const knobH = Math.min(height - 2, 12);
  const knobY = y + Math.trunc((height - knobH) / 2);
  const segCount = Math.max(2, Math.min(segments, Math.max(2, Math.trunc(trackW / 4))));

  const valueForSegment = (idx: number): number => {
    if (idx <= 0) return min;
    if (idx >= segCount - 1) return max;
    const raw = min + ((max - min) * idx) / (segCount - 1);
    const snapped = min + Math.round((raw - min) / step) * step;
    return clamp(snapped, min, max);
  };

  return {
    when,
    renderBase(root, target, state, _tick, _host, papi, customThemes) {
      const theme = themeFromState(state, customThemes);
      const shadow = themeTextShadow(theme);
      const accent = accentSpec ? resolveThemeColor(theme, accentSpec, theme.primary) : theme.primary;
      const trackBg = trackBgSpec ? resolveThemeColor(theme, trackBgSpec, theme.recess) : theme.recess;
      const current = clamp(stateDouble(state, key, min), min, max);
      const ratio = clamp((current - min) / (max - min), 0, 1);
      const innerY = trackOuterY + 1;
      const textY = y + Math.trunc((height - 8) / 2);

      if (inlineLabel && label) {
        const labelText = truncateMicro(resolveText(label, state, papi), Math.max(0, labelAreaW - 6));
        if (labelText && target.yInBounds(textY + 1)) {
          target.drawMicro(labelText, x, textY + 1, theme.textSecondary, shadow, 'LEFT');
        }
      }

      drawThemedBox(root, target, trackX, trackOuterY, trackW, TRACK_OUTER_H, trackBg, theme.borderStrong, trackBg);
      const innerW = Math.max(1, trackW - 2);
      if (target.yInBounds(innerY)) {
        target.drawSmoothBar(trackX + 1, innerY, innerW, TRACK_INNER_H, ratio, accent, trackBg);
      }

      const knobRange = Math.max(0, trackW - KNOB_W);
      const knobX = trackX + Math.round(ratio * knobRange);
      drawThemedBox(root, target, knobX, knobY, KNOB_W, knobH, theme.elevated, accent, theme.sheen);

      const suffixText = resolveText(suffix, state, papi);
      if (valueAreaW > 0 && target.yInBounds(textY)) {
        const shown = truncateMicro(formatNumber(current, integerMode) + suffixText, Math.max(0, valueAreaW - 4));
        if (shown) {
          target.drawMicro(shown, x + width, textY + 1, accent, shadow, 'RIGHT');
        }
      }

      const resolvedOnChange = resolveText(onChange, state, papi);
      let prevEnd = 0;
      for (let i = 0; i < segCount; i++) {
        const nextEnd = Math.round(((i + 1) * trackW) / segCount);
        const sw = Math.max(1, nextEnd - prevEnd);
        const valStr = formatNumber(valueForSegment(i), integerMode);
        const action = combineActions(`set_state:${key}=${valStr}`, resolvedOnChange);
        target.addCustomHitbox(trackX + prevEnd, y, sw, height, action, valStr + suffixText);
        prevEnd = nextEnd;
      }
    },
  };
}

// ---- Segmented ----

interface SegOption {
  id: string;
  label: Val;
  colorSpec: string | null;
  tooltip: Val | null;
}

export function parseSegmentedWidget(m: Record<string, unknown>): Widget {
  const key = (wStr(m, 'key', '') ?? '').trim();
  if (!key) throw new Error("Segmented widget requires a non-blank 'key'");

  const x = wNum(m, 'x', 0);
  const y = wNum(m, 'y', 0);
  const width = Math.max(1, wNum(m, 'width', 180));
  const height = Math.max(16, wNum(m, 'height', 20));
  const gap = Math.max(0, wNum(m, 'gap', 3));
  const accentSpec = wColorSpec(m, 'accent');

  const rawOptions = m.options;
  if (!Array.isArray(rawOptions) || rawOptions.length === 0) {
    throw new Error(`Segmented widget '${key}' requires a non-empty 'options' list`);
  }
  const options: SegOption[] = rawOptions.map((o, idx) => {
    if (o == null) throw new Error(`Segmented option #${idx} must not be null`);
    if (typeof o === 'string') {
      const id = o.trim();
      if (!id) throw new Error(`Segmented option #${idx} id must not be blank`);
      return { id, label: Val.str(o), colorSpec: null, tooltip: null };
    }
    if (typeof o === 'object' && !Array.isArray(o)) {
      const om = o as Record<string, unknown>;
      const id = (wStr(om, 'id', '') ?? '').trim();
      if (!id) throw new Error(`Segmented option #${idx} requires a non-blank 'id'`);
      const labelRaw = om.label !== undefined ? om.label : om.display;
      const tipRaw = wStr(om, 'tooltip', null);
      return {
        id,
        label: Val.str(labelRaw ?? id),
        colorSpec: wColorSpec(om, 'color'),
        tooltip: tipRaw && tipRaw.trim() ? Val.str(tipRaw) : null,
      };
    }
    throw new Error('Segmented option must be a map or string');
  });

  const onChange = m['on-change'] == null ? null : Val.str(m['on-change']);
  const when = Condition.parse(wStr(m, 'when', null));
  const n = options.length;
  const baseW = Math.max(0, Math.trunc((width - gap * (n - 1)) / n));

  return {
    when,
    renderBase(root, target, state, _tick, _host, papi, customThemes) {
      const theme = themeFromState(state, customThemes);
      const current = state[key] != null ? String(state[key]) : null;
      const accent = accentSpec ? resolveThemeColor(theme, accentSpec, theme.primary) : theme.primary;
      const shadow = themeTextShadow(theme);
      const resolvedOnChange = resolveText(onChange, state, papi);
      const textY = y + Math.trunc((height - 8) / 2);

      for (let i = 0; i < n; i++) {
        const w = i === n - 1 ? width - (n - 1) * (baseW + gap) : baseW;
        if (w < 1) continue;
        const sx = x + i * (baseW + gap);
        const opt = options[i];
        const active = current !== null && current.toLowerCase() === opt.id.toLowerCase();
        const hasColor = opt.colorSpec !== null;
        const optColor = hasColor ? resolveThemeColor(theme, opt.colorSpec, accent) : accent;
        const labelText = resolveText(opt.label, state, papi);

        if (active) {
          const activeFill = blendRgb(theme.recess, optColor, theme.light ? 0.16 : 0.22);
          const activeSheen = blendRgb(theme.recess, optColor, theme.light ? 0.2 : 0.22);
          drawThemedBox(root, target, sx, y, w, height, activeFill, optColor, activeSheen);
          let maxW: number;
          let centerX: number;
          if (w >= 24) {
            drawIcon(root, target, 'ico_chev_right', sx + 4, textY, optColor);
            const areaX = sx + 14;
            const areaW = Math.max(0, w - 18);
            maxW = areaW;
            centerX = areaX + Math.trunc(areaW / 2);
          } else {
            maxW = Math.max(0, w - 6);
            centerX = sx + Math.trunc(w / 2);
          }
          const shown = truncate(labelText, maxW, true);
          if (shown && target.yInBounds(textY)) {
            target.drawText(shown, centerX, textY, hasColor ? optColor : theme.text, true, shadow, 'CENTER');
          }
        } else {
          drawThemedBox(root, target, sx, y, w, height, theme.recess, theme.border, theme.surfaceAlt);
          const shown = truncate(labelText, Math.max(0, w - 6), false);
          if (shown && target.yInBounds(textY)) {
            target.drawText(shown, sx + Math.trunc(w / 2), textY, theme.textSecondary, false, shadow, 'CENTER');
          }
        }

        const action = combineActions(`set_state:${key}=${opt.id}`, resolvedOnChange);
        const tip = resolveTooltip(opt.tooltip, state, papi);
        target.addCustomHitbox(sx, y, w, height, action, tip);
      }
    },
  };
}

// ---- Checkbox ----

export function parseCheckboxWidget(m: Record<string, unknown>): Widget {
  const key = (wStr(m, 'key', '') ?? '').trim();
  if (!key) throw new Error("Checkbox widget requires a non-blank 'key'");

  const label = m.label == null ? null : Val.str(m.label);
  const x = wNum(m, 'x', 0);
  const y = wNum(m, 'y', 0);
  const width = Math.max(1, wNum(m, 'width', 140));
  const height = Math.max(12, wNum(m, 'height', 16));
  const colorSpec = wColorSpec(m, 'color');
  const onChange = m['on-change'] == null ? null : Val.str(m['on-change']);
  const tooltip = m.tooltip == null ? null : Val.str(m.tooltip);
  const when = Condition.parse(wStr(m, 'when', null));

  return {
    when,
    renderBase(root, target, state, _tick, _host, papi, customThemes) {
      const theme = themeFromState(state, customThemes);
      const checked = isTruthy(state[key]);
      const shadow = themeTextShadow(theme);
      const color = colorSpec ? resolveThemeColor(theme, colorSpec, theme.primary) : theme.primary;
      const boxY = y + Math.trunc((height - 12) / 2);

      if (checked) {
        const fill = blendRgb(theme.recess, color, theme.light ? 0.16 : 0.22);
        const sheen = blendRgb(theme.recess, color, theme.light ? 0.2 : 0.22);
        drawThemedBox(root, target, x, boxY, 12, 12, fill, color, sheen);
        drawIcon(root, target, 'ico_check', x + 2, boxY + 2, color);
      } else {
        drawThemedBox(root, target, x, boxY, 12, 12, theme.recess, theme.borderStrong, theme.surfaceAlt);
      }

      if (label) {
        const labelText = truncate(resolveText(label, state, papi), Math.max(0, width - 18), false);
        const textY = y + Math.trunc((height - 8) / 2);
        if (labelText && target.yInBounds(textY)) {
          target.drawText(labelText, x + 17, textY, checked ? theme.text : theme.textSecondary, false, shadow, 'LEFT');
        }
      }

      const action = combineActions(`toggle_state:${key}`, resolveText(onChange, state, papi));
      const tip = resolveTooltip(tooltip, state, papi);
      target.addCustomHitbox(x, y, width, height, action, tip);
    },
  };
}

// ---- Radio ----

export function parseRadioWidget(m: Record<string, unknown>): Widget {
  const key = (wStr(m, 'key', '') ?? '').trim();
  if (!key) throw new Error("Radio widget requires a non-blank 'key'");

  const x = wNum(m, 'x', 0);
  const y = wNum(m, 'y', 0);
  const width = Math.max(1, wNum(m, 'width', 140));
  const accentSpec = wColorSpec(m, 'color');
  const topTooltip = m.tooltip == null ? null : Val.str(m.tooltip);
  const rawOptions = m.options;
  const multi = rawOptions != null;

  let itemHeight: number;
  let gap: number;
  let columns: number;
  let options: SegOption[];

  if (multi) {
    if (!Array.isArray(rawOptions) || rawOptions.length === 0) {
      throw new Error(`Radio widget '${key}' requires a non-empty 'options' list`);
    }
    itemHeight = Math.max(12, wNum(m, 'item-height', 16));
    gap = Math.max(0, wNum(m, 'gap', 4));
    columns = Math.max(1, wNum(m, 'columns', 1));
    options = rawOptions.map((o, idx) => {
      if (o == null) throw new Error(`Radio option #${idx} must not be null`);
      if (typeof o === 'string') {
        const id = o.trim();
        if (!id) throw new Error(`Radio option #${idx} id must not be blank`);
        return { id, label: Val.str(o), colorSpec: null, tooltip: topTooltip };
      }
      if (typeof o === 'object' && !Array.isArray(o)) {
        const om = o as Record<string, unknown>;
        const id = (wStr(om, 'id', '') ?? '').trim();
        if (!id) throw new Error(`Radio option #${idx} requires a non-blank 'id'`);
        const labelRaw = om.label !== undefined ? om.label : om.display;
        const tipRaw = wStr(om, 'tooltip', null);
        return {
          id,
          label: Val.str(labelRaw ?? id),
          colorSpec: wColorSpec(om, 'color'),
          tooltip: tipRaw && tipRaw.trim() ? Val.str(tipRaw) : topTooltip,
        };
      }
      throw new Error('Radio option must be a map or string');
    });
  } else {
    const value = (wStr(m, 'value', '') ?? '').trim();
    if (!value) throw new Error(`Radio widget '${key}' requires a non-blank 'value' or 'options'`);
    itemHeight = Math.max(12, wNum(m, 'height', 16));
    gap = 0;
    columns = 1;
    options = [{ id: value, label: Val.str(m.label ?? value), colorSpec: null, tooltip: topTooltip }];
  }

  const onChange = m['on-change'] == null ? null : Val.str(m['on-change']);
  const when = Condition.parse(wStr(m, 'when', null));

  const colBaseW = Math.max(0, Math.trunc((width - gap * (columns - 1)) / columns));
  const colWidth = (col: number) => (col === columns - 1 ? width - (columns - 1) * (colBaseW + gap) : colBaseW);

  return {
    when,
    renderBase(root, target, state, _tick, _host, papi, customThemes) {
      const theme = themeFromState(state, customThemes);
      const current = state[key] != null ? String(state[key]) : null;
      const accent = accentSpec ? resolveThemeColor(theme, accentSpec, theme.primary) : theme.primary;
      const shadow = themeTextShadow(theme);
      const resolvedOnChange = resolveText(onChange, state, papi);

      for (let i = 0; i < options.length; i++) {
        const opt = options[i];
        const col = multi ? i % columns : 0;
        const row = multi ? Math.trunc(i / columns) : 0;
        const ix = multi ? x + col * (colBaseW + gap) : x;
        const iy = y + row * (itemHeight + gap);
        const iw = multi ? colWidth(col) : width;
        if (iw < 1) continue;

        const selected = current !== null && current.toLowerCase() === opt.id.toLowerCase();
        const optColor = opt.colorSpec ? resolveThemeColor(theme, opt.colorSpec, accent) : accent;
        const boxY = iy + Math.trunc((itemHeight - 12) / 2);

        if (selected) {
          const fill = blendRgb(theme.recess, optColor, theme.light ? 0.16 : 0.22);
          const sheen = blendRgb(theme.recess, optColor, theme.light ? 0.2 : 0.22);
          drawThemedBox(root, target, ix, boxY, 12, 12, fill, optColor, sheen);
          drawIcon(root, target, 'ico_dot', ix + 2, boxY + 2, optColor);
        } else {
          drawThemedBox(root, target, ix, boxY, 12, 12, theme.recess, theme.borderStrong, theme.surfaceAlt);
        }

        const labelText = truncate(resolveText(opt.label, state, papi), Math.max(0, iw - 18), false);
        const textY = iy + Math.trunc((itemHeight - 8) / 2);
        if (labelText && target.yInBounds(textY)) {
          target.drawText(labelText, ix + 17, textY, selected ? theme.text : theme.textSecondary, false, shadow, 'LEFT');
        }

        const action = combineActions(`set_state:${key}=${opt.id}`, resolvedOnChange);
        const tip = resolveTooltip(opt.tooltip, state, papi);
        target.addCustomHitbox(ix, iy, iw, itemHeight, action, tip);
      }
    },
  };
}
