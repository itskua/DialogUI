import React, { useState } from 'react';
import type {
  CompiledFrame,
  DialogButtonSpec,
  DialogInputSpec,
  ItemBodySpec,
} from '../engine/types';
import { materialColors } from '../engine/renderer2d';
import { prettifyMaterial } from '../engine/widgets/rpgWidgets';
import { rgbToHex } from '../engine/themes';
import type { VanillaAssetPack } from '../data/vanillaAssets';

interface NativeDialogChromeProps {
  frame: CompiledFrame;
  scale: number;
  vanillaPack?: VanillaAssetPack | null;
  inputValues: Record<string, string>;
  onInputChange: (key: string, value: string) => void;
  onAction: (actionId: string) => void;
  onOpenDialog: (menuId: string) => void;
  resolveExternalTitle: (menuId: string) => string;
}

const MOCK_SERVER_LINKS = [
  { label: 'Website', url: 'https://example.com' },
  { label: 'Discord Community', url: 'https://discord.gg/example' },
  { label: 'Store & Ranks', url: 'https://store.example.com' },
  { label: 'Documentation', url: 'https://itskua.gitbook.io/dialogui/' },
];

function formatRangeNumber(n: number): string {
  if (!Number.isFinite(n)) return '0';
  if (Math.abs(n - Math.round(n)) < 1e-6) return String(Math.round(n));
  return String(Number(n.toFixed(3)));
}

function formatRangeLabel(label: string, val: number, labelFormat: string): string {
  const numStr = formatRangeNumber(val);
  if (!labelFormat || labelFormat === 'options.generic_value') {
    return `${label}: ${numStr}`;
  }
  if (labelFormat.includes('%s')) {
    let idx = 0;
    return labelFormat.replace(/%s/g, () => (idx++ === 0 ? label : numStr));
  }
  return `${label}: ${numStr}`;
}

function ItemBodyIcon({
  material,
  amount,
  size,
  showDecorations,
  vanillaPack,
}: {
  material: string;
  amount: number;
  size: number;
  showDecorations: boolean;
  vanillaPack?: VanillaAssetPack | null;
}) {
  const spriteUrl = vanillaPack?.getSpriteUrl(material) ?? null;
  if (spriteUrl) {
    return (
      <div className="mc-item-icon mc-item-icon-vanilla" style={{ width: size, height: size }}>
        <img src={spriteUrl} alt={prettifyMaterial(material)} className="mc-item-img" />
        {showDecorations && amount > 1 && <span className="mc-item-count">{amount}</span>}
      </div>
    );
  }
  const { main, highlight, dark } = materialColors(material);
  return (
    <div
      className="mc-item-icon"
      style={{
        width: size,
        height: size,
        background: `linear-gradient(135deg, ${rgbToHex(highlight)} 0%, ${rgbToHex(main)} 55%, ${rgbToHex(dark)} 100%)`,
        borderColor: rgbToHex(highlight),
      }}
    >
      {showDecorations && amount > 1 && <span className="mc-item-count">{amount}</span>}
    </div>
  );
}

function NativeItemRow({
  item,
  scale,
  vanillaPack,
}: {
  item: ItemBodySpec;
  scale: number;
  vanillaPack?: VanillaAssetPack | null;
}) {
  const [hovered, setHovered] = useState(false);
  const iconSize = Math.max(16, Math.round(Math.min(item.width, item.height) * Math.min(scale, 2)));
  return (
    <div className="mc-item-body">
      <div
        className={`mc-item-slot-hover-wrap ${item.showTooltip ? 'has-tooltip' : ''}`}
        onMouseEnter={() => setHovered(true)}
        onMouseLeave={() => setHovered(false)}
      >
        <ItemBodyIcon
          material={item.material}
          amount={item.amount}
          size={iconSize}
          showDecorations={item.showDecorations}
          vanillaPack={vanillaPack}
        />
        {hovered && item.showTooltip && (
          <div className="mc-tooltip mc-item-inline-tooltip">
            <div className="mc-tooltip-item-name" style={{ color: '#55FFFF' }}>
              {item.name || prettifyMaterial(item.material)}
              {item.amount > 1 ? ` ×${item.amount}` : ''}
            </div>
            {item.lore.map((line, i) => (
              <div key={i} className="mc-tooltip-lore">
                {line}
              </div>
            ))}
            <div className="mc-tooltip-meta">minecraft:{item.material}</div>
          </div>
        )}
      </div>
      <div className="mc-item-body-text">
        {item.name && <div className="mc-item-body-name">{item.name}</div>}
        {item.description && (
          <div className="mc-item-body-desc" style={{ maxWidth: item.descriptionWidth * Math.min(scale, 1.5) }}>
            {item.description}
          </div>
        )}
        {item.lore.length > 0 && (
          <div className="mc-item-body-lore">
            {item.lore.map((l, idx) => (
              <div key={idx}>{l}</div>
            ))}
          </div>
        )}
      </div>
    </div>
  );
}

function NativeInputControl({
  spec,
  value,
  onChange,
  scale,
}: {
  spec: DialogInputSpec;
  value: string;
  onChange: (val: string) => void;
  scale: number;
}) {
  const s = Math.max(1, Math.min(scale, 2));
  switch (spec.kind) {
    case 'text': {
      const isMultiline = spec.multilineHeight !== null || spec.multilineMaxLines !== null;
      const w = Math.min(540, Math.round(spec.width * s * 0.72));
      return (
        <div className="mc-input-group" style={{ width: w }}>
          {spec.labelVisible && <label className="mc-input-label">{spec.label}</label>}
          {isMultiline ? (
            <textarea
              className="mc-input-field mc-input-textarea"
              value={value}
              maxLength={spec.maxLength}
              rows={spec.multilineMaxLines ?? 3}
              style={{ height: spec.multilineHeight ? Math.min(180, spec.multilineHeight * 1.4) : undefined }}
              onChange={(e) => onChange(e.target.value)}
            />
          ) : (
            <input
              type="text"
              className="mc-input-field"
              value={value}
              maxLength={spec.maxLength}
              onChange={(e) => onChange(e.target.value)}
            />
          )}
        </div>
      );
    }
    case 'range': {
      const w = Math.min(540, Math.round(spec.width * s * 0.72));
      const defaultMid = (spec.start + spec.end) / 2;
      const numVal = value !== '' && Number.isFinite(Number(value)) ? Number(value) : spec.initial ?? defaultMid;
      return (
        <div className="mc-input-group" style={{ width: w }}>
          <div className="mc-range-wrap">
            <span className="mc-range-label">
              {formatRangeLabel(spec.label, numVal, spec.labelFormat)}
            </span>
            <input
              type="range"
              className="mc-range-slider"
              min={spec.start}
              max={spec.end}
              step={spec.step ?? 'any'}
              value={numVal}
              onChange={(e) => onChange(formatRangeNumber(Number(e.target.value)))}
            />
          </div>
        </div>
      );
    }
    case 'boolean': {
      const checked = value === spec.onTrue || value === 'true';
      return (
        <div className="mc-input-group mc-input-bool">
          <button
            type="button"
            className={`mc-checkbox ${checked ? 'checked' : ''}`}
            onClick={() => onChange(checked ? spec.onFalse : spec.onTrue)}
          >
            {checked ? '✓' : ''}
          </button>
          <span className="mc-input-label">{spec.label}</span>
          <span className="mc-bool-badge">{checked ? spec.onTrue : spec.onFalse}</span>
        </div>
      );
    }
    case 'select': {
      const w = Math.min(540, Math.round(spec.width * s * 0.72));
      const idx = Math.max(
        0,
        spec.options.findIndex((o) => o.id === value)
      );
      const current = spec.options[idx] ?? spec.options[0];
      const cycle = () => {
        const next = spec.options[(idx + 1) % spec.options.length];
        if (next) onChange(next.id);
      };
      return (
        <div className="mc-input-group" style={{ width: w }}>
          <button type="button" className="mc-btn mc-select-btn" onClick={cycle}>
            {spec.labelVisible ? `${spec.label}: ${current?.display ?? ''}` : (current?.display ?? '')}
          </button>
        </div>
      );
    }
  }
}

function McButton({
  btn,
  scale,
  onClick,
}: {
  btn: DialogButtonSpec;
  scale: number;
  onClick: () => void;
}) {
  const s = Math.max(1, Math.min(scale, 2));
  const w = Math.min(480, Math.max(72, Math.round(btn.width * s * 0.72)));
  return (
    <button
      type="button"
      className="mc-btn"
      style={{ width: w }}
      title={btn.tooltip ?? undefined}
      onClick={onClick}
    >
      {btn.label}
    </button>
  );
}

export const NativeDialogChrome: React.FC<NativeDialogChromeProps> = ({
  frame,
  scale,
  vanillaPack,
  inputValues,
  onInputChange,
  onAction,
  onOpenDialog,
  resolveExternalTitle,
}) => {
  const { dialogType, itemBodies, inputs, submitButtons, hideFooter, submitColumns } = frame;

  const renderFooter = () => {
    if (dialogType.kind === 'confirmation') {
      return (
        <div className="mc-footer-row">
          <McButton btn={dialogType.yes} scale={scale} onClick={() => onAction(dialogType.yes.actionId)} />
          <McButton btn={dialogType.no} scale={scale} onClick={() => onAction(dialogType.no.actionId)} />
        </div>
      );
    }

    if (dialogType.kind === 'dialog_list') {
      const cols = Math.max(1, Math.min(8, dialogType.columns || 2));
      return (
        <div className="mc-footer-stack">
          <div
            className="mc-dialog-grid"
            style={{ gridTemplateColumns: `repeat(${cols}, minmax(0, auto))` }}
          >
            {dialogType.dialogs.map((childId) => (
              <McButton
                key={childId}
                btn={{
                  label: resolveExternalTitle(childId),
                  tooltip: `Open menu '${childId}'`,
                  width: dialogType.buttonWidth,
                  actionId: `push_menu:${childId}`,
                }}
                scale={scale}
                onClick={() => onOpenDialog(childId)}
              />
            ))}
          </div>
          {(dialogType.exitLabel || !hideFooter) && (
            <div className="mc-footer-row">
              <McButton
                btn={{
                  label: dialogType.exitLabel ?? 'Close',
                  tooltip: null,
                  width: dialogType.exitLabel ? dialogType.exitWidth : 90,
                  actionId: 'close',
                }}
                scale={scale}
                onClick={() => onAction('close')}
              />
            </div>
          )}
        </div>
      );
    }

    if (dialogType.kind === 'server_links') {
      const cols = Math.max(1, Math.min(8, dialogType.columns || 2));
      return (
        <div className="mc-footer-stack">
          <div
            className="mc-dialog-grid"
            style={{ gridTemplateColumns: `repeat(${cols}, minmax(0, auto))` }}
          >
            {MOCK_SERVER_LINKS.map((link) => (
              <McButton
                key={link.label}
                btn={{
                  label: link.label,
                  tooltip: link.url,
                  width: dialogType.buttonWidth,
                  actionId: `open_url:${link.url}`,
                }}
                scale={scale}
                onClick={() => onAction(`open_url:${link.url}`)}
              />
            ))}
          </div>
          {(dialogType.exitLabel || !hideFooter) && (
            <div className="mc-footer-row">
              <McButton
                btn={{
                  label: dialogType.exitLabel ?? 'Close',
                  tooltip: null,
                  width: dialogType.exitLabel ? dialogType.exitWidth : 90,
                  actionId: 'close',
                }}
                scale={scale}
                onClick={() => onAction('close')}
              />
            </div>
          )}
        </div>
      );
    }

    if (submitButtons.length > 0) {
      const cols =
        dialogType.kind === 'multi_action' && dialogType.columns > 0
          ? dialogType.columns
          : submitColumns > 0
            ? submitColumns
            : Math.min(submitButtons.length, 4);
      return (
        <div className="mc-footer-stack">
          <div
            className="mc-dialog-grid"
            style={{ gridTemplateColumns: `repeat(${Math.max(1, cols)}, minmax(0, auto))` }}
          >
            {submitButtons.map((btn, idx) => (
              <McButton
                key={idx}
                btn={btn}
                scale={scale}
                onClick={() => onAction(btn.actionId)}
              />
            ))}
          </div>
          {!hideFooter && (
            <div className="mc-footer-row">
              <McButton
                btn={{ label: 'Close', tooltip: null, width: 90, actionId: 'close' }}
                scale={scale}
                onClick={() => onAction('close')}
              />
            </div>
          )}
        </div>
      );
    }

    if (!hideFooter) {
      return (
        <div className="mc-footer-row">
          <McButton
            btn={{ label: 'Close', tooltip: null, width: 90, actionId: 'close' }}
            scale={scale}
            onClick={() => onAction('close')}
          />
        </div>
      );
    }

    return null;
  };

  const footer = renderFooter();
  if (itemBodies.length === 0 && inputs.length === 0 && !footer) return null;

  const guiStyle: React.CSSProperties & Record<string, string | undefined> = vanillaPack?.guiUrls
    ? {
        '--mc-gui-btn': vanillaPack.guiUrls.button ? `url("${vanillaPack.guiUrls.button}")` : undefined,
        '--mc-gui-btn-hover': vanillaPack.guiUrls.buttonHighlighted
          ? `url("${vanillaPack.guiUrls.buttonHighlighted}")`
          : undefined,
        '--mc-gui-checkbox': vanillaPack.guiUrls.checkbox ? `url("${vanillaPack.guiUrls.checkbox}")` : undefined,
        '--mc-gui-checkbox-checked': vanillaPack.guiUrls.checkboxSelected
          ? `url("${vanillaPack.guiUrls.checkboxSelected}")`
          : undefined,
        '--mc-gui-slider': vanillaPack.guiUrls.slider ? `url("${vanillaPack.guiUrls.slider}")` : undefined,
        '--mc-gui-slider-handle': vanillaPack.guiUrls.sliderHandle
          ? `url("${vanillaPack.guiUrls.sliderHandle}")`
          : undefined,
        '--mc-gui-textfield': vanillaPack.guiUrls.textField ? `url("${vanillaPack.guiUrls.textField}")` : undefined,
        '--mc-gui-textfield-focus': vanillaPack.guiUrls.textFieldHighlighted
          ? `url("${vanillaPack.guiUrls.textFieldHighlighted}")`
          : undefined,
      }
    : {};

  return (
    <div className={`mc-native-section ${vanillaPack?.guiUrls.button ? 'has-vanilla-gui' : ''}`} style={guiStyle}>
      {itemBodies.length > 0 && (
        <div className="mc-items-list">
          {itemBodies.map((item, idx) => (
            <NativeItemRow key={idx} item={item} scale={scale} vanillaPack={vanillaPack} />
          ))}
        </div>
      )}
      {inputs.length > 0 && (
        <div className="mc-inputs-list">
          {inputs.map((spec) => (
            <NativeInputControl
              key={spec.key}
              spec={spec}
              value={inputValues[spec.key] ?? ''}
              onChange={(v) => onInputChange(spec.key, v)}
              scale={scale}
            />
          ))}
        </div>
      )}
      {footer}
    </div>
  );
};
