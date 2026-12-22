import type { StateMap, ThemePalette } from '../types';
import { PixelCanvas, SubCanvas } from '../canvas';
import { Condition, type PapiResolver } from '../condition';
import { compileOnClick } from '../actionRules';
import { measure, measureMicro, truncate, truncateMicro } from '../fonts';
import { Val } from '../placeholders';
import { blendRgb, themeTextShadow } from '../themes';
import { encodeShaderEffect, parseShaderEffect } from '../shaderEffects';
import {
  drawIcon,
  drawThemedBox,
  drawThemedRule,
  resolveText,
  resolveThemeColor,
  resolveTooltip,
  themeFromState,
  tonePalette,
  wBool,
  wNum,
  wStr,
  type Widget,
} from './support';

export function parseBoxWidget(m: Record<string, unknown>): Widget {
  const x = wNum(m, 'x', 0);
  const y = wNum(m, 'y', 0);
  const width = Math.max(1, wNum(m, 'width', 100));
  const height = Math.max(1, wNum(m, 'height', 20));
  const toneRaw = wStr(m, 'tone', null);
  const tone = toneRaw && toneRaw.trim() ? toneRaw.trim().toLowerCase() : null;
  const fillRaw = wStr(m, 'fill', null);
  const borderRaw = wStr(m, 'border', null);
  const sheenRaw = wStr(m, 'sheen', null);
  const fillSpec = fillRaw && fillRaw.trim() ? fillRaw.trim() : null;
  const borderSpec = borderRaw && borderRaw.trim() ? borderRaw.trim() : null;
  const sheenSpec = sheenRaw && sheenRaw.trim() ? sheenRaw.trim() : null;
  const compiledBoxAct = compileOnClick(m['on-click'], m.action == null ? null : String(m.action), `box_${x}_${y}`);
  const action = compiledBoxAct == null ? null : Val.str(compiledBoxAct);
  const tooltip = m.tooltip == null ? null : Val.str(m.tooltip);
  const when = Condition.parse(wStr(m, 'when', null));
  const effect = parseShaderEffect(wStr(m, 'effect', null));

  return {
    when,
    renderBase(root, target, state, _tick, _host, papi, customThemes) {
      if (when && !when.test(state, papi)) return;
      const theme = themeFromState(state, customThemes);
      let baseFill = theme.surface;
      let baseBorder = theme.border;
      let baseSheen = theme.sheen;
      if (tone) {
        if (tone === 'surface' || tone === 'default') {
          // defaults
        } else if (tone === 'surface_alt' || tone === 'alt') {
          baseFill = theme.surfaceAlt;
        } else if (tone === 'elevated') {
          baseFill = theme.elevated;
          baseBorder = theme.borderStrong;
        } else if (tone === 'recess' || tone === 'recessed' || tone === 'inset') {
          baseFill = theme.recess;
          baseSheen = theme.surface;
        } else if (tone === 'epic' || tone === 'purple') {
          const fillMix = theme.light ? 0.14 : 0.16;
          const sheenMix = theme.light ? 0.2 : 0.22;
          baseFill = blendRgb(theme.recess, theme.epic, fillMix);
          baseBorder = theme.epic;
          baseSheen = blendRgb(theme.recess, theme.epic, sheenMix);
        } else {
          const tp = tonePalette(theme, tone);
          baseFill = tp.fill;
          baseBorder = tp.border;
          baseSheen = tp.sheen;
        }
      }
      const fillRgb = fillSpec ? resolveThemeColor(theme, fillSpec, baseFill) : baseFill;
      let borderRgb = borderSpec ? resolveThemeColor(theme, borderSpec, baseBorder) : baseBorder;
      let sheenRgb = sheenSpec ? resolveThemeColor(theme, sheenSpec, baseSheen) : baseSheen;
      if (effect !== 'none') {
        borderRgb = encodeShaderEffect(borderRgb, effect);
        if (effect === 'shimmer' || effect === 'pulse') {
          sheenRgb = encodeShaderEffect(sheenRgb, effect);
        }
      }
      drawThemedBox(root, target, x, y, width, height, fillRgb, borderRgb, sheenRgb);
      if (action) {
        const actionId = resolveText(action, state, papi);
        const tip = resolveTooltip(tooltip, state, papi);
        target.addCustomHitbox(x, y, width, height, actionId, tip);
      }
    },
  };
}

export function parseButtonWidget(m: Record<string, unknown>): Widget {
  const x = wNum(m, 'x', 0);
  const y = wNum(m, 'y', 0);
  const width = Math.max(1, wNum(m, 'width', 100));
  const height = Math.max(1, wNum(m, 'height', 20));
  const labelRaw = m.label !== undefined ? m.label : m.text;
  const label = Val.str(labelRaw ?? '');
  const compiledBtnAct = compileOnClick(m['on-click'], wStr(m, 'action', 'noop') ?? 'noop', `btn_${x}_${y}`);
  const action = Val.str(compiledBtnAct ?? 'noop');
  const rawVariant = ((wStr(m, 'variant', null) ?? '').trim() || (wStr(m, 'tone', 'secondary') ?? 'secondary').trim()).toLowerCase();
  const variant =
    rawVariant === 'primary' || rawVariant === 'accent' || rawVariant === 'info'
      ? 'primary'
      : rawVariant === 'gold' || rawVariant === 'warn' || rawVariant === 'warning'
        ? 'gold'
        : rawVariant === 'success' || rawVariant === 'ok' || rawVariant === 'green'
          ? 'success'
          : rawVariant === 'danger' || rawVariant === 'error' || rawVariant === 'red'
            ? 'danger'
            : 'secondary';
  const activeCond = Condition.parse(wStr(m, 'active', null));
  const iconRaw = wStr(m, 'icon', null);
  const icon = iconRaw && iconRaw.trim() ? iconRaw.trim() : null;
  const micro = m.micro != null ? wBool(m, 'micro', height <= 18) : height <= 18;
  const tooltip = m.tooltip == null ? null : Val.str(m.tooltip);
  const when = Condition.parse(wStr(m, 'when', null));
  const effect = parseShaderEffect(wStr(m, 'effect', null));

  return {
    when,
    renderBase(root, target, state, _tick, _host, papi, customThemes) {
      if (when && !when.test(state, papi)) return;
      const theme = themeFromState(state, customThemes);
      const active = activeCond != null && activeCond.test(state, papi);

      let fillRgb: number;
      let borderRgb: number;
      let sheenRgb: number;
      let textRgb: number;
      let bold: boolean;
      let shadow: boolean;

      switch (variant) {
        case 'primary':
          fillRgb = theme.primary;
          borderRgb = theme.primary;
          sheenRgb = theme.primarySoft;
          textRgb = theme.onAccent;
          bold = true;
          shadow = false;
          break;
        case 'gold':
          fillRgb = theme.gold;
          borderRgb = theme.gold;
          sheenRgb = theme.gold;
          textRgb = theme.onAccent;
          bold = true;
          shadow = false;
          break;
        case 'success':
          fillRgb = theme.success;
          borderRgb = theme.success;
          sheenRgb = theme.success;
          textRgb = theme.onAccent;
          bold = true;
          shadow = false;
          break;
        case 'danger':
          fillRgb = blendRgb(theme.recess, theme.danger, theme.light ? 0.14 : 0.22);
          borderRgb = theme.danger;
          sheenRgb = theme.danger;
          textRgb = theme.danger;
          bold = true;
          shadow = themeTextShadow(theme);
          break;
        default:
          fillRgb = active
            ? blendRgb(theme.elevated, theme.primary, theme.light ? 0.14 : 0.2)
            : theme.elevated;
          borderRgb = active ? theme.borderActive : theme.borderStrong;
          sheenRgb = theme.sheen;
          textRgb = active ? theme.primary : theme.text;
          bold = active;
          shadow = themeTextShadow(theme);
          break;
      }

      if (effect !== 'none') {
        borderRgb = encodeShaderEffect(borderRgb, effect);
        if (effect === 'wave' || effect === 'rainbow') {
          textRgb = encodeShaderEffect(textRgb, effect);
        }
      }

      drawThemedBox(root, target, x, y, width, height, fillRgb, borderRgb, sheenRgb);

      const textY = y + Math.trunc((height - 8) / 2);
      const iconY = textY;
      const labelText = resolveText(label, state, papi);

      if (icon === null) {
        if (labelText) {
          const maxWidth = Math.max(0, width - 8);
          const fitted = micro ? truncateMicro(labelText, maxWidth) : truncate(labelText, maxWidth, bold);
          if (fitted && target.yInBounds(textY)) {
            if (micro) {
              target.drawMicro(fitted, x + Math.trunc(width / 2), textY, textRgb, shadow, 'CENTER');
            } else {
              target.drawText(fitted, x + Math.trunc(width / 2), textY, textRgb, bold, shadow, 'CENTER');
            }
          }
        }
      } else {
        const maxTextWidth = Math.max(0, width - 20);
        const fitted = labelText
          ? micro
            ? truncateMicro(labelText, maxTextWidth)
            : truncate(labelText, maxTextWidth, bold)
          : '';
        const textWidth = fitted ? (micro ? measureMicro(fitted) : measure(fitted, bold)) : 0;
        const iconGap = fitted ? 4 : 0;
        const contentWidth = 8 + iconGap + textWidth;
        const startX = x + Math.trunc((width - contentWidth) / 2);
        drawIcon(root, target, icon, startX, iconY, textRgb);
        if (fitted && target.yInBounds(textY)) {
          const labelX = startX + 8 + iconGap;
          if (micro) target.drawMicro(fitted, labelX, textY, textRgb, shadow, 'LEFT');
          else target.drawText(fitted, labelX, textY, textRgb, bold, shadow, 'LEFT');
        }
      }

      const actionId = resolveText(action, state, papi);
      const tip = resolveTooltip(tooltip, state, papi);
      target.addCustomHitbox(x, y, width, height, actionId, tip);
    },
  };
}

export function parseDividerWidget(m: Record<string, unknown>): Widget {
  const x = wNum(m, 'x', 0);
  const y = wNum(m, 'y', 0);
  const width = Math.max(1, wNum(m, 'width', 320));
  const colorSpec = (wStr(m, 'color', '$divider') ?? '$divider').trim() || '$divider';
  const when = Condition.parse(wStr(m, 'when', null));

  return {
    when,
    renderBase(root, target, state, _tick, _host, papi, customThemes) {
      if (when && !when.test(state, papi)) return;
      const theme = themeFromState(state, customThemes);
      const colorRgb = resolveThemeColor(theme, colorSpec, theme.divider);
      drawThemedRule(root, target, x, y, width, colorRgb);
    },
  };
}
