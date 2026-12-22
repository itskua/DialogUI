import { Condition } from '../condition';
import { measureMicro, truncate, truncateMicro } from '../fonts';
import { Val } from '../placeholders';
import { themeTextShadow } from '../themes';
import {
  clamp,
  drawIcon,
  drawThemedBox,
  emitBackdropHitboxes,
  isTruthy,
  resolveText,
  resolveThemeColor,
  resolveTooltip,
  stateDouble,
  stateStr,
  themeFromState,
  tonePalette,
  wNum,
  wStr,
  type Widget,
} from './support';

// ---- Tabs ----

interface TabDef {
  id: string;
  label: Val;
  colorSpec: string | null;
  tooltip: Val | null;
}

export function parseTabsWidget(m: Record<string, unknown>): Widget {
  const key = (wStr(m, 'key', '') ?? '').trim();
  if (!key) throw new Error("tabs widget requires a non-blank 'key'");

  const x = wNum(m, 'x', 0);
  const y = wNum(m, 'y', 0);
  const width = Math.max(1, wNum(m, 'width', 320));
  const height = Math.max(16, wNum(m, 'height', 20));
  const gap = Math.max(0, wNum(m, 'gap', 4));

  const rawTabs = m.tabs;
  if (!Array.isArray(rawTabs) || rawTabs.length === 0) {
    throw new Error("tabs widget requires a non-empty 'tabs' list");
  }
  const seen = new Set<string>();
  const tabs: TabDef[] = rawTabs.map((entry) => {
    if (entry == null) throw new Error('tabs entries must not be null');
    let id: string;
    let labelRaw: string;
    let colorSpec: string | null = null;
    let tooltip: Val | null = null;
    if (typeof entry === 'object' && !Array.isArray(entry)) {
      const tm = entry as Record<string, unknown>;
      id = (wStr(tm, 'id', '') ?? '').trim();
      if (!id) throw new Error("tabs entry requires a non-blank 'id'");
      labelRaw = wStr(tm, 'label', id) ?? id;
      if (tm.color != null) colorSpec = String(tm.color);
      if (tm.tooltip != null) tooltip = Val.str(tm.tooltip);
    } else {
      id = String(entry).trim();
      if (!id) throw new Error('tabs entry id must not be blank');
      labelRaw = id;
    }
    if (!labelRaw.trim()) labelRaw = id;
    if (seen.has(id)) throw new Error(`Duplicate tab id: ${id}`);
    seen.add(id);
    return { id, label: Val.str(labelRaw), colorSpec, tooltip };
  });

  const accentSpec = m.accent == null ? null : String(m.accent);
  const onChange = m['on-change'] == null ? null : Val.str(m['on-change']);
  const when = Condition.parse(wStr(m, 'when', null));

  const n = tabs.length;
  const tabW = Math.max(1, Math.trunc((width - gap * (n - 1)) / n));

  return {
    when,
    renderBase(root, target, state, _tick, _host, papi, customThemes) {
      if (when && !when.test(state, papi)) return;
      const theme = themeFromState(state, customThemes);
      const activeId = stateStr(state, key, tabs[0].id);
      const accentRgb = resolveThemeColor(theme, accentSpec, theme.borderActive);
      const shadow = themeTextShadow(theme);
      const textY = y + Math.trunc((height - 8) / 2);

      for (let i = 0; i < n; i++) {
        const tab = tabs[i];
        const tx = x + i * (tabW + gap);
        const tw = i === n - 1 ? Math.max(1, x + width - tx) : tabW;
        const activeAccent = tab.colorSpec ? resolveThemeColor(theme, tab.colorSpec, accentRgb) : accentRgb;
        const active = tab.id === activeId;
        const extra = onChange ? resolveText(onChange, state, papi).trim() : '';
        const action = extra ? `set_state:${key}=${tab.id};${extra}` : `set_state:${key}=${tab.id}`;
        const tooltip = resolveTooltip(tab.tooltip, state, papi);
        const label = resolveText(tab.label, state, papi);

        if (active) {
          drawThemedBox(root, target, tx, y, tw, height, theme.elevated, activeAccent, theme.sheen);
          drawIcon(root, target, 'ico_chev_right', tx + 4, textY, activeAccent);
          const maxW = tw - 18;
          if (maxW > 0 && target.yInBounds(textY)) {
            const fitted = truncate(label, maxW, true);
            if (fitted) target.drawText(fitted, tx + 14, textY, theme.text, true, shadow, 'LEFT');
          }
        } else {
          drawThemedBox(root, target, tx, y, tw, height, theme.surfaceAlt, theme.border, theme.sheen);
          const maxW = tw - 8;
          if (maxW > 0 && target.yInBounds(textY)) {
            const fitted = truncate(label, maxW, false);
            if (fitted) target.drawText(fitted, tx + Math.trunc(tw / 2), textY, theme.textMuted, false, shadow, 'CENTER');
          }
        }
        target.addCustomHitbox(tx, y, tw, height, action, tooltip);
      }
    },
  };
}

// ---- Accordion ----

export function parseAccordionWidget(m: Record<string, unknown>, children: unknown[]): Widget {
  const key = (wStr(m, 'key', '') ?? '').trim();
  if (!key) throw new Error("accordion widget requires a non-blank 'key'");

  const title = Val.str(wStr(m, 'title', 'Section') ?? 'Section');
  const subtitle = m.subtitle == null ? null : Val.str(m.subtitle);
  const x = wNum(m, 'x', 0);
  const y = wNum(m, 'y', 0);
  const width = Math.max(16, wNum(m, 'width', 320));
  const headerHeight = Math.max(16, wNum(m, 'header-height', 20));
  const bodyHeight = Math.max(16, wNum(m, 'body-height', 56));
  const accentSpec = m.accent == null ? null : String(m.accent);
  const onChange = m['on-change'] == null ? null : Val.str(m['on-change']);
  const when = Condition.parse(wStr(m, 'when', null));

  return {
    when,
    children,
    renderBase(root, target, state, tick, host, papi, customThemes) {
      if (when && !when.test(state, papi)) return;
      const theme = themeFromState(state, customThemes);
      const accentRgb = resolveThemeColor(theme, accentSpec, theme.borderActive);
      const shadow = themeTextShadow(theme);
      const expanded = isTruthy(state[key]);

      drawThemedBox(
        root,
        target,
        x,
        y,
        width,
        headerHeight,
        expanded ? theme.elevated : theme.surface,
        expanded ? accentRgb : theme.border,
        theme.sheen
      );

      const iconY = y + Math.trunc((headerHeight - 8) / 2);
      drawIcon(root, target, expanded ? 'ico_chev_down' : 'ico_chev_right', x + 6, iconY, expanded ? accentRgb : theme.textMuted);

      const indicator = expanded ? 'OPEN' : 'CLOSED';
      const indicatorY = y + Math.trunc((headerHeight - 6) / 2);
      const indicatorColor = expanded ? accentRgb : theme.textDim;
      const indicatorW = measureMicro(indicator);
      if (target.yInBounds(indicatorY)) {
        target.drawMicro(indicator, x + width - 8, indicatorY, indicatorColor, shadow, 'RIGHT');
      }

      const titleText = resolveText(title, state, papi);
      const subText = subtitle ? resolveText(subtitle, state, papi).trim() : '';
      const titleY = y + Math.trunc((headerHeight - 8) / 2);
      const maxContent = Math.max(0, width - 26 - indicatorW - 14);
      let subW = 0;
      if (subText && maxContent > 24) {
        subW = Math.min(measureMicro(subText), Math.max(0, Math.trunc(maxContent / 2)));
        if (subW < 4) subW = 0;
      }
      const titleMaxW = Math.max(0, maxContent - (subW > 0 ? subW + 6 : 0));
      if (titleMaxW > 0 && target.yInBounds(titleY)) {
        const fittedTitle = truncate(titleText, titleMaxW, true);
        if (fittedTitle) target.drawText(fittedTitle, x + 18, titleY, theme.text, true, shadow, 'LEFT');
      }
      if (subW > 0 && target.yInBounds(indicatorY)) {
        const fittedSub = truncateMicro(subText, subW);
        if (fittedSub) {
          target.drawMicro(fittedSub, x + width - 8 - indicatorW - 6, indicatorY, theme.textMuted, shadow, 'RIGHT');
        }
      }

      const extra = onChange ? resolveText(onChange, state, papi).trim() : '';
      const toggleAct = extra ? `toggle_state:${key};${extra}` : `toggle_state:${key}`;
      target.addCustomHitbox(x, y, width, headerHeight, toggleAct, null);

      if (expanded) {
        drawThemedBox(root, target, x, y + headerHeight, width, bodyHeight, theme.surfaceAlt, theme.border, theme.sheen);
        const bodyTarget = target.subCanvas(x, y + headerHeight);
        for (const child of children) {
          host.renderChild(root, bodyTarget, state, tick, child);
        }
      }
    },
  };
}

// ---- Pager ----

export function parsePagerWidget(m: Record<string, unknown>): Widget {
  const key = (wStr(m, 'key', '') ?? '').trim();
  if (!key) throw new Error("pager widget requires a non-blank 'key'");

  const totalRaw = m['total-pages'] !== undefined ? m['total-pages'] : m.total;
  const totalPages = Val.int(totalRaw ?? '1', 1);
  const x = wNum(m, 'x', 0);
  const y = wNum(m, 'y', 0);
  const width = Math.max(16, wNum(m, 'width', 220));
  const height = Math.max(16, wNum(m, 'height', 20));
  const prevLabel = (wStr(m, 'prev-label', 'PREV') ?? 'PREV').trim() || 'PREV';
  const nextLabel = (wStr(m, 'next-label', 'NEXT') ?? 'NEXT').trim() || 'NEXT';
  const accentSpec = m.accent == null ? null : String(m.accent);
  const onChange = m['on-change'] == null ? null : Val.str(m['on-change']);
  const when = Condition.parse(wStr(m, 'when', null));

  const btnW = Math.min(64, Math.max(46, Math.trunc(width / 4)));

  return {
    when,
    renderBase(root, target, state, _tick, _host, papi, customThemes) {
      if (when && !when.test(state, papi)) return;
      const theme = themeFromState(state, customThemes);
      const accentRgb = resolveThemeColor(theme, accentSpec, theme.borderActive);
      const shadow = themeTextShadow(theme);
      const total = Math.max(1, totalPages.asInt(state));
      const page = clamp(Math.round(stateDouble(state, key, 1)), 1, total);
      const hasPrev = page > 1;
      const hasNext = page < total;
      const centerX = x + btnW + 4;
      const centerW = width - btnW * 2 - 8;
      const leftX = x;
      const rightX = x + width - btnW;
      const textY = y + Math.trunc((height - 8) / 2);

      if (centerW > 0) {
        drawThemedBox(root, target, centerX, y, centerW, height, theme.surfaceAlt, theme.border, theme.sheen);
        if (target.yInBounds(textY)) {
          const fitted = truncateMicro(`PAGE ${page} / ${total}`, Math.max(0, centerW - 6));
          if (fitted) {
            target.drawMicro(fitted, centerX + Math.trunc(centerW / 2), textY, theme.text, shadow, 'CENTER');
          }
        }
      }

      const extra = onChange ? resolveText(onChange, state, papi).trim() : '';
      const stepAct = (delta: number) => {
        const base = `step_state:${key}:${delta}:1:${total}`;
        return extra ? `${base};${extra}` : base;
      };

      const prevText = `◀ ${prevLabel}`;
      if (hasPrev) {
        drawThemedBox(root, target, leftX, y, btnW, height, theme.elevated, accentRgb, theme.sheen);
        if (target.yInBounds(textY)) {
          const fitted = truncateMicro(prevText, Math.max(0, btnW - 6));
          if (fitted) target.drawMicro(fitted, leftX + Math.trunc(btnW / 2), textY, theme.text, shadow, 'CENTER');
        }
        target.addCustomHitbox(leftX, y, btnW, height, stepAct(-1));
      } else {
        drawThemedBox(root, target, leftX, y, btnW, height, theme.recess, theme.border, theme.sheen);
        if (target.yInBounds(textY)) {
          const fitted = truncateMicro(prevText, Math.max(0, btnW - 6));
          if (fitted) target.drawMicro(fitted, leftX + Math.trunc(btnW / 2), textY, theme.textDim, shadow, 'CENTER');
        }
        target.addCustomHitbox(leftX, y, btnW, height, 'noop');
      }

      const nextText = `${nextLabel} ▶`;
      if (hasNext) {
        drawThemedBox(root, target, rightX, y, btnW, height, theme.elevated, accentRgb, theme.sheen);
        if (target.yInBounds(textY)) {
          const fitted = truncateMicro(nextText, Math.max(0, btnW - 6));
          if (fitted) target.drawMicro(fitted, rightX + Math.trunc(btnW / 2), textY, theme.text, shadow, 'CENTER');
        }
        target.addCustomHitbox(rightX, y, btnW, height, stepAct(1));
      } else {
        drawThemedBox(root, target, rightX, y, btnW, height, theme.recess, theme.border, theme.sheen);
        if (target.yInBounds(textY)) {
          const fitted = truncateMicro(nextText, Math.max(0, btnW - 6));
          if (fitted) target.drawMicro(fitted, rightX + Math.trunc(btnW / 2), textY, theme.textDim, shadow, 'CENTER');
        }
        target.addCustomHitbox(rightX, y, btnW, height, 'noop');
      }
    },
  };
}

// ---- Modal ----

export function parseModalWidget(m: Record<string, unknown>): Widget {
  const when = Condition.parse(wStr(m, 'when', null));
  const title = Val.str(wStr(m, 'title', 'CONFIRM ACTION') ?? 'CONFIRM ACTION');
  const message = Val.str(wStr(m, 'message', '') ?? '');
  const rawTone = (wStr(m, 'tone', 'info') ?? 'info').trim().toLowerCase();
  const tone =
    rawTone === 'warn' || rawTone === 'warning' || rawTone === 'gold'
      ? 'warn'
      : rawTone === 'danger' || rawTone === 'error' || rawTone === 'red'
        ? 'danger'
        : rawTone === 'success' || rawTone === 'ok' || rawTone === 'green'
          ? 'success'
          : 'info';
  const configuredWidth = Math.max(0, wNum(m, 'width', 0));
  let configuredHeight = wNum(m, 'height', 112);
  if (configuredHeight <= 0) configuredHeight = 112;
  const confirmLabel = Val.str(wStr(m, 'confirm-label', 'CONFIRM') ?? 'CONFIRM');
  const confirmAction = Val.str(wStr(m, 'confirm-action', 'close') ?? 'close');
  const cancelLabel = Val.str(wStr(m, 'cancel-label', 'CANCEL') ?? 'CANCEL');
  const cancelAction = Val.str(wStr(m, 'cancel-action', 'close') ?? 'close');

  const toneIcon = tone === 'warn' || tone === 'danger' ? 'ico_warn' : tone === 'success' ? 'ico_check' : 'ico_info';

  return {
    when,
    overlayPriority: 20,
    renderBase() {
      // Pure overlay widget.
    },
    renderOverlay(root, target, state, _tick, _host, papi, customThemes) {
      if (when && !when.test(state, papi)) return;
      const theme = themeFromState(state, customThemes);
      const palette = tonePalette(theme, tone);
      const shadow = themeTextShadow(theme);
      const canvasW = root.width;
      const canvasH = root.height;
      const maxW = Math.max(1, canvasW - 8);
      const mw =
        configuredWidth > 0
          ? Math.min(configuredWidth, canvasW)
          : Math.min(maxW, Math.min(canvasW >= 480 ? 336 : 284, Math.max(180, canvasW - 32)));
      const maxH = Math.max(1, Math.min(140, canvasH - 24));
      const mh = Math.max(1, Math.min(configuredHeight, maxH));
      const mx = Math.max(0, Math.trunc((canvasW - mw) / 2));
      const my = Math.max(0, Math.trunc((canvasH - mh) / 2));
      const view = target.offsetX === 0 && target.offsetY === 0 ? target : root.subCanvas(0, 0);

      root.occludeRegion(mx, my, mw, mh);
      root.clearHitboxes();

      const cancelAct = resolveText(cancelAction, state, papi).trim() || 'noop';
      const confirmAct = resolveText(confirmAction, state, papi).trim() || 'noop';
      emitBackdropHitboxes(root, mx, my, mw, mh, cancelAct, null);

      drawThemedBox(root, view, mx, my, mw, mh, theme.elevated, palette.border, theme.sheen);
      const headerW = Math.max(0, mw - 8);
      if (headerW > 0) {
        drawThemedBox(root, view, mx + 4, my + 4, headerW, 20, palette.fill, palette.border, palette.sheen);
      }
      drawIcon(root, view, toneIcon, mx + 12, my + 10, palette.accent);

      const titleMaxW = Math.max(0, mw - 40);
      if (titleMaxW > 0 && view.yInBounds(my + 10)) {
        const fitted = truncate(resolveText(title, state, papi), titleMaxW, true);
        if (fitted) root.drawText(fitted, mx + 28, my + 10, theme.text, true, shadow, 'LEFT');
      }

      const messageText = resolveText(message, state, papi);
      if (messageText) {
        const messageW = mw - 24;
        const messageY = my + 32;
        const maxLines = Math.max(1, Math.trunc((mh - 68) / 10));
        if (messageW > 0 && messageY >= 0 && messageY < root.height) {
          root.drawWrappedText(messageText, mx + 12, messageY, messageW, 10, maxLines, theme.textSecondary, false, shadow, 'LEFT');
        }
      }

      const btnGap = 10;
      const btnW = Math.trunc((mw - 24 - btnGap) / 2);
      const btnH = 20;
      const btnY = my + mh - btnH - 10;
      if (btnW > 0) {
        const cancelX = mx + 12;
        const confirmX = cancelX + btnW + btnGap;
        drawThemedBox(root, view, cancelX, btnY, btnW, btnH, theme.surfaceAlt, theme.borderStrong, theme.sheen);
        drawThemedBox(root, view, confirmX, btnY, btnW, btnH, palette.accent, palette.accent, palette.accent);

        const labelY = btnY + Math.trunc((btnH - 8) / 2);
        const labelMaxW = Math.max(0, btnW - 6);
        if (labelMaxW > 0 && view.yInBounds(labelY)) {
          const cancelText = truncate(resolveText(cancelLabel, state, papi), labelMaxW, false);
          if (cancelText) {
            root.drawText(cancelText, cancelX + Math.trunc(btnW / 2), labelY, theme.textSecondary, false, shadow, 'CENTER');
          }
          const confirmText = truncate(resolveText(confirmLabel, state, papi), labelMaxW, true);
          if (confirmText) {
            root.drawText(confirmText, confirmX + Math.trunc(btnW / 2), labelY, theme.onAccent, true, false, 'CENTER');
          }
        }
        root.addCustomHitbox(cancelX, btnY, btnW, btnH, cancelAct, null);
        root.addCustomHitbox(confirmX, btnY, btnW, btnH, confirmAct, null);
      }
    },
  };
}

// ---- Toast ----

export function parseToastWidget(m: Record<string, unknown>): Widget {
  const when = Condition.parse(wStr(m, 'when', null));
  const x = wNum(m, 'x', 0);
  const y = wNum(m, 'y', 0);
  const width = Math.max(16, wNum(m, 'width', 320));
  const height = Math.max(16, wNum(m, 'height', 20));
  const text = Val.str(wStr(m, 'text', '') ?? '');
  const tone = (wStr(m, 'tone', 'info') ?? 'info').trim().toLowerCase() || 'info';
  const dismissAction = m['dismiss-action'] == null ? null : Val.str(m['dismiss-action']);

  const toneIcon =
    tone === 'success' || tone === 'ok' || tone === 'green'
      ? 'ico_check'
      : tone === 'warn' || tone === 'warning' || tone === 'danger' || tone === 'error' || tone === 'red'
        ? 'ico_warn'
        : 'ico_info';

  return {
    when,
    renderBase(root, target, state, _tick, _host, papi, customThemes) {
      if (when && !when.test(state, papi)) return;
      const theme = themeFromState(state, customThemes);
      const palette = tonePalette(theme, tone);
      const shadow = themeTextShadow(theme);

      drawThemedBox(root, target, x, y, width, height, palette.fill, palette.border, palette.sheen);
      const iconY = y + Math.trunc((height - 8) / 2);
      drawIcon(root, target, toneIcon, x + 6, iconY, palette.accent);

      const rightPad = dismissAction ? 18 : 8;
      const maxW = width - 18 - rightPad;
      if (maxW > 0 && target.yInBounds(iconY)) {
        const fitted = truncate(resolveText(text, state, papi), maxW, false);
        if (fitted) target.drawText(fitted, x + 18, iconY, palette.text, false, shadow, 'LEFT');
      }

      if (dismissAction) {
        drawIcon(root, target, 'ico_close', x + width - 14, iconY, theme.textMuted);
        const action = resolveText(dismissAction, state, papi).trim() || 'noop';
        target.addCustomHitbox(x + width - 16, y + Math.trunc((height - 16) / 2), 16, 16, action);
      }
    },
  };
}
