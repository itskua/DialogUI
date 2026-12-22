import React, { useState } from 'react';
import { Check, Copy, Download, Palette, X } from 'lucide-react';
import type { ThemePalette } from '../engine/types';
import { BUILT_IN_THEMES, parseColorInt, rgbToHex } from '../engine/themes';
import { exportThemePaletteYaml } from '../engine/visualBuilder';

interface ThemeBuilderModalProps {
  open: boolean;
  initialBase: ThemePalette;
  onClose: () => void;
  onApplyLive: (theme: ThemePalette) => void;
}

type ColorFieldKey = Exclude<keyof ThemePalette, 'id' | 'displayName' | 'light'>;

const TOKEN_GROUPS: { title: string; fields: { key: ColorFieldKey; token: string }[] }[] = [
  {
    title: 'Surfaces',
    fields: [
      { key: 'bg', token: '$bg' },
      { key: 'surface', token: '$surface' },
      { key: 'surfaceAlt', token: '$surface_alt' },
      { key: 'elevated', token: '$elevated' },
      { key: 'recess', token: '$recess' },
      { key: 'sheen', token: '$sheen' },
    ],
  },
  {
    title: 'Borders & Text',
    fields: [
      { key: 'border', token: '$border' },
      { key: 'borderStrong', token: '$border_strong' },
      { key: 'borderActive', token: '$border_active' },
      { key: 'divider', token: '$divider' },
      { key: 'text', token: '$text' },
      { key: 'textSecondary', token: '$text_secondary' },
      { key: 'textMuted', token: '$text_muted' },
      { key: 'textDim', token: '$text_dim' },
      { key: 'onAccent', token: '$on_accent' },
    ],
  },
  {
    title: 'Accents',
    fields: [
      { key: 'primary', token: '$primary' },
      { key: 'primarySoft', token: '$primary_soft' },
      { key: 'success', token: '$success' },
      { key: 'gold', token: '$gold' },
      { key: 'epic', token: '$epic' },
      { key: 'danger', token: '$danger' },
    ],
  },
];

export const ThemeBuilderModal: React.FC<ThemeBuilderModalProps> = ({
  open,
  initialBase,
  onClose,
  onApplyLive,
}) => {
  const [draft, setDraft] = useState<ThemePalette>(() => ({
    ...initialBase,
    id: initialBase.id.startsWith('custom_') ? initialBase.id : `custom_${initialBase.id}`,
    displayName: `${initialBase.displayName} Custom`,
  }));
  const [copied, setCopied] = useState(false);

  if (!open) return null;

  const updateDraft = (patch: Partial<ThemePalette>) => {
    const next = { ...draft, ...patch };
    setDraft(next);
    onApplyLive(next);
  };

  const handleLoadPreset = (presetId: string) => {
    const found = BUILT_IN_THEMES.find((t) => t.id === presetId);
    if (!found) return;
    const next: ThemePalette = {
      ...found,
      id: draft.id,
      displayName: draft.displayName,
    };
    setDraft(next);
    onApplyLive(next);
  };

  const yamlOut = exportThemePaletteYaml(draft);

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(yamlOut);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1800);
    } catch {
      // ignore
    }
  };

  const handleDownload = () => {
    const safeId = draft.id.trim().toLowerCase().replace(/[^a-z0-9_-]/g, '_') || 'custom_theme';
    const blob = new Blob([yamlOut], { type: 'text/yaml;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `${safeId}.yml`;
    a.click();
    URL.revokeObjectURL(url);
  };

  return (
    <div className="studio-modal-backdrop" onClick={onClose}>
      <div className="studio-modal theme-builder-modal" role="dialog" aria-modal="true" aria-label="Visual Theme Builder" onClick={(e) => e.stopPropagation()}>
        <div className="studio-modal-header">
          <div className="studio-modal-title">
            <Palette size={15} /> Visual Theme Builder
          </div>
          <button type="button" className="icon-btn" onClick={onClose} title="Close">
            <X size={15} />
          </button>
        </div>

        <div className="theme-builder-meta">
          <label className="tb-field">
            <span>Theme ID</span>
            <input
              type="text"
              value={draft.id}
              onChange={(e) => updateDraft({ id: e.target.value.toLowerCase().replace(/[^a-z0-9_-]/g, '_') })}
            />
          </label>
          <label className="tb-field">
            <span>Display Name</span>
            <input
              type="text"
              value={draft.displayName}
              onChange={(e) => updateDraft({ displayName: e.target.value })}
            />
          </label>
          <label className="tb-field">
            <span>Clone Preset</span>
            <select defaultValue="" onChange={(e) => handleLoadPreset(e.target.value)}>
              <option value="" disabled>
                Load built-in...
              </option>
              {BUILT_IN_THEMES.map((t) => (
                <option key={t.id} value={t.id}>
                  {t.displayName}
                </option>
              ))}
            </select>
          </label>
          <label className="tb-checkbox">
            <input
              type="checkbox"
              checked={draft.light}
              onChange={(e) => updateDraft({ light: e.target.checked })}
            />
            <span>Light Theme (no text shadow)</span>
          </label>
        </div>

        <div className="theme-builder-grid">
          {TOKEN_GROUPS.map((group) => (
            <div key={group.title} className="tb-group">
              <div className="tb-group-title">{group.title}</div>
              <div className="tb-token-list">
                {group.fields.map(({ key, token }) => {
                  const hex = rgbToHex(draft[key]);
                  return (
                    <label key={key} className="tb-token-row">
                      <input
                        type="color"
                        value={hex}
                        onChange={(e) => updateDraft({ [key]: parseColorInt(e.target.value, draft[key], false) })}
                      />
                      <span className="tb-token-name">{token}</span>
                      <span className="tb-token-hex">{hex}</span>
                    </label>
                  );
                })}
              </div>
            </div>
          ))}
        </div>

        <div className="studio-modal-footer">
          <span className="tb-hint">
            Saves to <code>plugins/DialogUI/themes/{draft.id || 'custom'}.yml</code> — previews live!
          </span>
          <div className="tb-actions">
            <button type="button" className="tool-btn" onClick={handleCopy}>
              {copied ? <Check size={13} /> : <Copy size={13} />} {copied ? 'Copied YAML' : 'Copy YAML'}
            </button>
            <button type="button" className="tool-btn accent-btn" onClick={handleDownload}>
              <Download size={13} /> Download .yml
            </button>
          </div>
        </div>
      </div>
    </div>
  );
};
