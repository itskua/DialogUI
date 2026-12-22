import React, { useState } from 'react';
import {
  Database,
  User,
  Upload,
  Terminal,
  ChevronDown,
  ChevronUp,
  RotateCcw,
  Trash2,
  Plus,
  Download,
  Loader2,
  CheckCircle2,
  Gamepad2,
  Copy,
  Check,
} from 'lucide-react';
import type { ActionLogEntry, LiveMockContext, StateMap } from '../engine/types';
import type { BedrockCompiledPreview } from '../engine/bedrockJsonUi';
import { DEFAULT_MOCK_LANG, normalizeLocale } from '../engine/dataSources';
import type { MojangVersionEntry, VanillaAssetPack, VanillaLoadProgress } from '../data/vanillaAssets';

export type InspectorTab = 'state' | 'placeholders' | 'assets' | 'bedrock' | 'console';

interface InspectorDrawerProps {
  open: boolean;
  onToggleOpen: () => void;
  activeTab: InspectorTab;
  onTabChange: (tab: InspectorTab) => void;
  sessionState: StateMap;
  onSetStateKey: (key: string, value: unknown) => void;
  onDeleteStateKey: (key: string) => void;
  onResetState: () => void;
  persistKeys?: string[];
  onResetPersistedState?: () => void;
  mockContext: LiveMockContext;
  onMockContextChange: (next: LiveMockContext) => void;
  customSpriteIds: string[];
  customThemeIds: string[];
  customPartialIds: string[];
  hasCustomAscii: boolean;
  vanillaPack: VanillaAssetPack | null;
  vanillaProgress: VanillaLoadProgress | null;
  mojangVersions: MojangVersionEntry[];
  selectedMcVersion: string;
  onSelectMcVersion: (ver: string) => void;
  onFetchVanillaAssets: (version?: string) => void;
  onClearVanillaAssets: () => void;
  onUploadFiles: (files: FileList) => void;
  onUploadAsciiFont: (file: File) => void;
  onClearCustomAssets: () => void;
  logs: ActionLogEntry[];
  onClearLogs: () => void;
  bedrockPreview?: BedrockCompiledPreview | null;
}

export const InspectorDrawer: React.FC<InspectorDrawerProps> = ({
  open,
  onToggleOpen,
  activeTab,
  onTabChange,
  sessionState,
  onSetStateKey,
  onDeleteStateKey,
  onResetState,
  persistKeys = [],
  onResetPersistedState,
  mockContext,
  onMockContextChange,
  customSpriteIds,
  customThemeIds,
  customPartialIds,
  hasCustomAscii,
  vanillaPack,
  vanillaProgress,
  mojangVersions,
  selectedMcVersion,
  onSelectMcVersion,
  onFetchVanillaAssets,
  onClearVanillaAssets,
  onUploadFiles,
  onUploadAsciiFont,
  onClearCustomAssets,
  logs,
  onClearLogs,
  bedrockPreview = null,
}) => {
  const [newKey, setNewKey] = useState('');
  const [newVal, setNewVal] = useState('');
  const [newLangKey, setNewLangKey] = useState('');
  const [newLangVal, setNewLangVal] = useState('');
  const [dragOver, setDragOver] = useState(false);
  const [bedrockFile, setBedrockFile] = useState<'menu' | 'server_form' | 'animations'>('menu');
  const [copiedBedrock, setCopiedBedrock] = useState(false);

  const activeLocale = normalizeLocale(mockContext.locale ?? 'en_us');
  const activeLangBundles = mockContext.lang ?? DEFAULT_MOCK_LANG;
  const activeLocaleEntries = activeLangBundles[activeLocale] ?? {};

  const handleSetLangEntry = (k: string, v: string) => {
    const key = k.trim();
    if (!key) return;
    const nextBundles: Record<string, Record<string, string>> = {
      ...activeLangBundles,
      [activeLocale]: { ...activeLocaleEntries, [key]: v },
    };
    onMockContextChange({ ...mockContext, lang: nextBundles });
  };

  const visibleEntries = Object.entries(sessionState).filter(([k]) => !k.startsWith('_'));

  const parseValueInput = (raw: string): unknown => {
    const trimmed = raw.trim();
    if (trimmed === 'true') return true;
    if (trimmed === 'false') return false;
    if (/^-?\d+$/.test(trimmed)) return parseInt(trimmed, 10);
    if (/^-?\d+\.\d+$/.test(trimmed)) return parseFloat(trimmed);
    return raw;
  };

  const handleAddState = (e: React.FormEvent) => {
    e.preventDefault();
    const k = newKey.trim();
    if (!k) return;
    onSetStateKey(k, parseValueInput(newVal));
    setNewKey('');
    setNewVal('');
  };

  return (
    <section className={`inspector-drawer ${open ? 'is-open' : 'is-collapsed'}`}>
      <div className="inspector-bar">
        <div className="inspector-tabs">
          <button
            type="button"
            className={`insp-tab ${activeTab === 'state' && open ? 'active' : ''}`}
            onClick={() => {
              onTabChange('state');
              if (!open) onToggleOpen();
            }}
          >
            <Database size={12} /> Session State <span className="tab-count">{visibleEntries.length}</span>
          </button>
          <button
            type="button"
            className={`insp-tab ${activeTab === 'placeholders' && open ? 'active' : ''}`}
            onClick={() => {
              onTabChange('placeholders');
              if (!open) onToggleOpen();
            }}
          >
            <User size={12} /> Live Placeholders
          </button>
          <button
            type="button"
            className={`insp-tab ${activeTab === 'assets' && open ? 'active' : ''}`}
            onClick={() => {
              onTabChange('assets');
              if (!open) onToggleOpen();
            }}
          >
            <Upload size={12} /> Custom Assets
            {customSpriteIds.length + customThemeIds.length + customPartialIds.length > 0 && (
              <span className="tab-count">
                {customSpriteIds.length + customThemeIds.length + customPartialIds.length}
              </span>
            )}
          </button>
          <button
            type="button"
            className={`insp-tab ${activeTab === 'bedrock' && open ? 'active' : ''}`}
            onClick={() => {
              onTabChange('bedrock');
              if (!open) onToggleOpen();
            }}
          >
            <Gamepad2 size={12} /> Bedrock JSON
            {bedrockPreview && <span className="tab-count">{bedrockPreview.modeLabel}</span>}
          </button>
          <button
            type="button"
            className={`insp-tab ${activeTab === 'console' && open ? 'active' : ''}`}
            onClick={() => {
              onTabChange('console');
              if (!open) onToggleOpen();
            }}
          >
            <Terminal size={12} /> Action Console <span className="tab-count">{logs.length}</span>
          </button>
        </div>

        <button type="button" className="icon-btn" onClick={onToggleOpen} title={open ? 'Collapse inspector' : 'Expand inspector'}>
          {open ? <ChevronDown size={14} /> : <ChevronUp size={14} />}
        </button>
      </div>

      {open && (
        <div className="inspector-body">
          {activeTab === 'state' && (
            <div className="insp-panel">
              <div className="insp-panel-actions">
                <form className="state-add-form" onSubmit={handleAddState}>
                  <input
                    className="studio-input"
                    placeholder="state key"
                    value={newKey}
                    onChange={(e) => setNewKey(e.target.value)}
                  />
                  <input
                    className="studio-input"
                    placeholder="value (string, number, true/false)"
                    value={newVal}
                    onChange={(e) => setNewVal(e.target.value)}
                  />
                  <button type="submit" className="tool-btn">
                    <Plus size={12} /> Set
                  </button>
                </form>
                <button type="button" className="tool-btn" onClick={onResetState}>
                  <RotateCcw size={12} /> Reset Defaults
                </button>
                {persistKeys.length > 0 && onResetPersistedState && (
                  <button
                    type="button"
                    className="tool-btn"
                    title={`Clear localStorage keys: ${persistKeys.join(', ')}`}
                    onClick={onResetPersistedState}
                  >
                    <Trash2 size={12} /> Reset Persisted ({persistKeys.length})
                  </button>
                )}
              </div>

              <div className="state-grid">
                {visibleEntries.length === 0 ? (
                  <div className="insp-empty">No session state keys set. Click interactive widgets or add a key above.</div>
                ) : (
                  visibleEntries.map(([k, v]) => (
                    <div key={k} className="state-row">
                      <span className="state-key">{k}</span>
                      <input
                        className="studio-input state-val-input"
                        value={v == null ? '' : String(v)}
                        onChange={(e) => onSetStateKey(k, parseValueInput(e.target.value))}
                      />
                      <button
                        type="button"
                        className="icon-btn"
                        title={`Delete ${k}`}
                        onClick={() => onDeleteStateKey(k)}
                      >
                        <Trash2 size={12} />
                      </button>
                    </div>
                  ))
                )}
              </div>
            </div>
          )}

          {activeTab === 'placeholders' && (
            <div className="insp-panel">
              <div className="placeholder-grid">
                <label className="ph-field">
                  <span>&#123;player&#125;</span>
                  <input
                    className="studio-input"
                    value={mockContext.player}
                    onChange={(e) => onMockContextChange({ ...mockContext, player: e.target.value })}
                  />
                </label>
                <label className="ph-field">
                  <span>&#123;world&#125;</span>
                  <input
                    className="studio-input"
                    value={mockContext.world}
                    onChange={(e) => onMockContextChange({ ...mockContext, world: e.target.value })}
                  />
                </label>
                <label className="ph-field">
                  <span>&#123;biome&#125;</span>
                  <input
                    className="studio-input"
                    value={mockContext.biome}
                    onChange={(e) => onMockContextChange({ ...mockContext, biome: e.target.value })}
                  />
                </label>
                <label className="ph-field">
                  <span>&#123;facing&#125;</span>
                  <select
                    className="studio-select"
                    value={mockContext.facing}
                    onChange={(e) => onMockContextChange({ ...mockContext, facing: e.target.value })}
                  >
                    {['N', 'NE', 'E', 'SE', 'S', 'SW', 'W', 'NW'].map((f) => (
                      <option key={f} value={f}>{f}</option>
                    ))}
                  </select>
                </label>
                <label className="ph-field">
                  <span>&#123;ping&#125;</span>
                  <input
                    type="number"
                    className="studio-input"
                    value={mockContext.ping}
                    onChange={(e) => onMockContextChange({ ...mockContext, ping: Number(e.target.value) || 0 })}
                  />
                </label>
                <label className="ph-field">
                  <span>&#123;online&#125;</span>
                  <input
                    type="number"
                    className="studio-input"
                    value={mockContext.online}
                    onChange={(e) => onMockContextChange({ ...mockContext, online: Number(e.target.value) || 0 })}
                  />
                </label>
                <label className="ph-field">
                  <span>&#123;x&#125;</span>
                  <input
                    type="number"
                    className="studio-input"
                    value={mockContext.x}
                    onChange={(e) => onMockContextChange({ ...mockContext, x: Number(e.target.value) || 0 })}
                  />
                </label>
                <label className="ph-field">
                  <span>&#123;y&#125;</span>
                  <input
                    type="number"
                    className="studio-input"
                    value={mockContext.y}
                    onChange={(e) => onMockContextChange({ ...mockContext, y: Number(e.target.value) || 0 })}
                  />
                </label>
                <label className="ph-field">
                  <span>&#123;z&#125;</span>
                  <input
                    type="number"
                    className="studio-input"
                    value={mockContext.z}
                    onChange={(e) => onMockContextChange({ ...mockContext, z: Number(e.target.value) || 0 })}
                  />
                </label>
                <label className="ph-field">
                  <span>&#123;balance&#125;</span>
                  <input
                    type="number"
                    className="studio-input"
                    value={mockContext.balance ?? 1250}
                    onChange={(e) => onMockContextChange({ ...mockContext, balance: Number(e.target.value) || 0 })}
                  />
                </label>
                <label className="ph-field">
                  <span>permissions</span>
                  <input
                    className="studio-input"
                    placeholder="dialogui.vip, shop.buy"
                    value={mockContext.permissions ?? ''}
                    onChange={(e) => onMockContextChange({ ...mockContext, permissions: e.target.value })}
                  />
                </label>
                <label className="ph-field">
                  <span>inventory</span>
                  <input
                    className="studio-input"
                    placeholder="diamond:16, emerald:32"
                    value={mockContext.inventory ?? ''}
                    onChange={(e) => onMockContextChange({ ...mockContext, inventory: e.target.value })}
                  />
                </label>
                <label className="ph-field">
                  <span>&#123;locale&#125;</span>
                  <select
                    className="studio-select"
                    value={activeLocale}
                    onChange={(e) => onMockContextChange({ ...mockContext, locale: e.target.value })}
                  >
                    {Array.from(new Set(['en_us', 'es_es', 'fr_fr', 'de_de', ...Object.keys(activeLangBundles)])).map((loc) => (
                      <option key={loc} value={loc}>{loc}</option>
                    ))}
                  </select>
                </label>
              </div>
              <div className="insp-panel-actions" style={{ marginTop: 8 }}>
                <form
                  className="state-add-form"
                  onSubmit={(e) => {
                    e.preventDefault();
                    if (!newLangKey.trim()) return;
                    handleSetLangEntry(newLangKey, newLangVal);
                    setNewLangKey('');
                    setNewLangVal('');
                  }}
                >
                  <input
                    className="studio-input"
                    placeholder="lang key (e.g. shop.title)"
                    value={newLangKey}
                    onChange={(e) => setNewLangKey(e.target.value)}
                  />
                  <input
                    className="studio-input"
                    placeholder={`{lang.*} value (${activeLocale})`}
                    value={newLangVal}
                    onChange={(e) => setNewLangVal(e.target.value)}
                  />
                  <button type="submit" className="tool-btn">
                    <Plus size={12} /> Set i18n
                  </button>
                </form>
              </div>
            </div>
          )}

          {activeTab === 'assets' && (
            <div className="insp-panel">
              <div className="vanilla-card">
                <div className="vanilla-card-info">
                  <div className="vanilla-card-title">
                    {vanillaPack ? (
                      <>
                        <CheckCircle2 size={14} className="vanilla-ok-icon" />
                        <strong>Vanilla Minecraft Assets · MC {vanillaPack.version}</strong>
                      </>
                    ) : (
                      <>
                        <Download size={14} className="vanilla-dl-icon" />
                        <strong>Vanilla Minecraft Assets (Mojang CDN)</strong>
                      </>
                    )}
                  </div>
                  <div className="vanilla-card-sub">
                    {vanillaProgress &&
                    vanillaProgress.phase !== 'idle' &&
                    vanillaProgress.phase !== 'ready' ? (
                      <span className={vanillaProgress.phase === 'error' ? 'vanilla-err' : ''}>
                        {vanillaProgress.message}
                      </span>
                    ) : vanillaPack ? (
                      <span>
                        Loaded <strong>{vanillaPack.textureCount}</strong> item/block textures
                        {vanillaPack.asciiFont ? ' · ascii.png' : ''}
                        {vanillaPack.steveFace ? ' · Steve head' : ''}
                        {vanillaPack.guiUrls.button ? ' · GUI sprites' : ''} (cached in IndexedDB)
                      </span>
                    ) : (
                      <span>
                        Fetches official <code>version_manifest_v2.json</code> → <code>client.jar</code> directly in your browser for real <code>ascii.png</code>, item/block textures &amp; GUI buttons (or drop a local <code>.jar</code>/<code>.zip</code> below).
                      </span>
                    )}
                  </div>
                  {vanillaProgress &&
                    (vanillaProgress.phase === 'manifest' ||
                      vanillaProgress.phase === 'downloading' ||
                      vanillaProgress.phase === 'extracting' ||
                      vanillaProgress.phase === 'caching') && (
                      <div className="vanilla-progress-bar">
                        <div
                          className="vanilla-progress-fill"
                          style={{ width: `${Math.max(4, vanillaProgress.percent ?? 10)}%` }}
                        />
                      </div>
                    )}
                </div>
                <div className="vanilla-card-actions">
                  {mojangVersions.length > 0 && (
                    <select
                      className="studio-select mc-version-select"
                      value={selectedMcVersion}
                      onChange={(e) => onSelectMcVersion(e.target.value)}
                      title="Select Minecraft release from Mojang version_manifest_v2.json"
                    >
                      {mojangVersions.map((v) => (
                        <option key={v.id} value={v.id}>
                          MC {v.id}
                        </option>
                      ))}
                    </select>
                  )}
                  <button
                    type="button"
                    className="tool-btn active"
                    disabled={Boolean(
                      vanillaProgress &&
                        (vanillaProgress.phase === 'manifest' ||
                          vanillaProgress.phase === 'downloading' ||
                          vanillaProgress.phase === 'extracting' ||
                          vanillaProgress.phase === 'caching')
                    )}
                    onClick={() => onFetchVanillaAssets(selectedMcVersion || undefined)}
                  >
                    {vanillaProgress &&
                    (vanillaProgress.phase === 'manifest' ||
                      vanillaProgress.phase === 'downloading' ||
                      vanillaProgress.phase === 'extracting' ||
                      vanillaProgress.phase === 'caching') ? (
                      <>
                        <Loader2 size={12} className="spin" /> Loading…
                      </>
                    ) : (
                      <>
                        <Download size={12} /> {vanillaPack ? 'Fetch Selected' : 'Fetch from Mojang'}
                      </>
                    )}
                  </button>
                  {vanillaPack && (
                    <button type="button" className="tool-btn" onClick={onClearVanillaAssets}>
                      <Trash2 size={12} /> Clear Cache
                    </button>
                  )}
                </div>
              </div>

              <div className="assets-layout">
                <div
                  className={`dropzone ${dragOver ? 'is-dragover' : ''}`}
                  onDragOver={(e) => {
                    e.preventDefault();
                    setDragOver(true);
                  }}
                  onDragLeave={() => setDragOver(false)}
                  onDrop={(e) => {
                    e.preventDefault();
                    setDragOver(false);
                    if (e.dataTransfer.files.length > 0) onUploadFiles(e.dataTransfer.files);
                  }}
                >
                  <Upload size={16} />
                  <div>
                    <strong>Drop PNG sprites, theme/partial .yml, or client.jar / resource pack .zip</strong>
                    <div className="dropzone-sub">
                      PNGs register by filename stem · <code>.jar</code>/<code>.zip</code> loads vanilla or pack textures
                    </div>
                  </div>
                  <label className="tool-btn upload-label">
                    Browse Files
                    <input
                      type="file"
                      multiple
                      accept=".png,.yml,.yaml,.jar,.zip"
                      hidden
                      onChange={(e) => {
                        if (e.target.files && e.target.files.length > 0) onUploadFiles(e.target.files);
                        e.target.value = '';
                      }}
                    />
                  </label>
                </div>

                <div className="asset-side">
                  <div className="asset-side-row">
                    <span>Override <code>ascii.png</code>:</span>
                    <label className="tool-btn upload-label">
                      {hasCustomAscii ? 'Custom ✓ (Replace)' : vanillaPack?.asciiFont ? 'Mojang ✓ (Override)' : 'Load ascii.png'}
                      <input
                        type="file"
                        accept=".png"
                        hidden
                        onChange={(e) => {
                          const f = e.target.files?.[0];
                          if (f) onUploadAsciiFont(f);
                          e.target.value = '';
                        }}
                      />
                    </label>
                    <button type="button" className="tool-btn" onClick={onClearCustomAssets}>
                      <Trash2 size={12} /> Clear
                    </button>
                  </div>
                  <div className="asset-tags">
                    {customSpriteIds.map((id) => (
                      <span key={`sp-${id}`} className="asset-tag tag-sprite">sprite:{id}</span>
                    ))}
                    {customThemeIds.map((id) => (
                      <span key={`th-${id}`} className="asset-tag tag-theme">theme:{id}</span>
                    ))}
                    {customPartialIds.map((id) => (
                      <span key={`pa-${id}`} className="asset-tag tag-partial">partial:{id}</span>
                    ))}
                    {customSpriteIds.length + customThemeIds.length + customPartialIds.length === 0 && (
                      <span className="insp-empty">No custom files uploaded yet.</span>
                    )}
                  </div>
                </div>
              </div>
            </div>
          )}

          {activeTab === 'bedrock' && (
            <div className="insp-panel bedrock-insp-panel">
              {!bedrockPreview ? (
                <div className="insp-empty">Fix YAML compilation errors to inspect live Bedrock JSON UI output.</div>
              ) : (
                <>
                  <div className="insp-panel-actions bedrock-insp-toolbar">
                    <div className="segmented-ctrl" role="group" aria-label="Bedrock JSON file">
                      <button
                        type="button"
                        className={`seg-btn seg-compact ${bedrockFile === 'menu' ? 'active' : ''}`}
                        onClick={() => setBedrockFile('menu')}
                      >
                        ui/dialogui/{bedrockPreview.safeId}.json
                      </button>
                      <button
                        type="button"
                        className={`seg-btn seg-compact ${bedrockFile === 'server_form' ? 'active' : ''}`}
                        onClick={() => setBedrockFile('server_form')}
                      >
                        ui/server_form.json
                      </button>
                      <button
                        type="button"
                        className={`seg-btn seg-compact ${bedrockFile === 'animations' ? 'active' : ''}`}
                        onClick={() => setBedrockFile('animations')}
                      >
                        _animations.json
                      </button>
                    </div>
                    <span className={`bedrock-mode-chip mode-${bedrockPreview.mode}`}>
                      {bedrockPreview.modeLabel} · {bedrockPreview.buttonSlots.length} slot(s)
                    </span>
                    <button
                      type="button"
                      className="tool-btn"
                      onClick={() => {
                        const text =
                          bedrockFile === 'menu'
                            ? bedrockPreview.menuJson
                            : bedrockFile === 'server_form'
                              ? bedrockPreview.serverFormJson
                              : bedrockPreview.animationsJson;
                        navigator.clipboard?.writeText(text);
                        setCopiedBedrock(true);
                        window.setTimeout(() => setCopiedBedrock(false), 1600);
                      }}
                    >
                      {copiedBedrock ? <Check size={12} /> : <Copy size={12} />}
                      {copiedBedrock ? 'Copied' : 'Copy JSON'}
                    </button>
                  </div>
                  <pre className="bedrock-json-pre">
                    {bedrockFile === 'menu'
                      ? bedrockPreview.menuJson
                      : bedrockFile === 'server_form'
                        ? bedrockPreview.serverFormJson
                        : bedrockPreview.animationsJson}
                  </pre>
                </>
              )}
            </div>
          )}

          {activeTab === 'console' && (
            <div className="insp-panel">
              <div className="insp-panel-actions">
                <span className="console-hint">Clicks, state updates, sounds, commands, chat/actionbar, and native actions log here.</span>
                <button type="button" className="tool-btn" onClick={onClearLogs}>
                  <Trash2 size={12} /> Clear
                </button>
              </div>
              <div className="console-list">
                {logs.length === 0 ? (
                  <div className="insp-empty">Click any button, tab, dropdown, or widget on the preview canvas to test actions.</div>
                ) : (
                  logs.map((entry) => (
                    <div key={entry.id} className={`console-row log-${entry.kind}`}>
                      <span className="log-time">{entry.timestamp}</span>
                      <span className="log-badge">{entry.kind}</span>
                      <span className="log-msg">{entry.message}</span>
                    </div>
                  ))
                )}
              </div>
            </div>
          )}
        </div>
      )}
    </section>
  );
};
