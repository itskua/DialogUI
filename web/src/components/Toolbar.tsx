import React from 'react';
import {
  Grid,
  Monitor,
  Smartphone,
  Play,
  Pause,
  RotateCcw,
  Camera,
  Share2,
  Palette,
  Layers,
  Check,
  Download,
  Loader2,
  MousePointer2,
  Sliders,
  Radio,
  GitBranch,
  FolderOpen,
  Save,
  Gamepad2,
} from 'lucide-react';
import type { BridgeStatus } from './LiveBridgePopover';
import type { ThemePalette, ViewportId } from '../engine/types';
import { rgbToHex } from '../engine/themes';
import type { ExampleMenuEntry } from '../data/repoAssets';
import type { VanillaLoadProgress } from '../data/vanillaAssets';
import type { BackdropMode } from './PreviewStage';

interface ToolbarProps {
  examples: ExampleMenuEntry[];
  activeMenuId: string;
  onSelectExample: (id: string) => void;
  viewport: ViewportId;
  onViewportChange: (vp: ViewportId) => void;
  themes: ThemePalette[];
  activeThemeId: string;
  themeLocked: boolean;
  onThemeChange: (id: string) => void;
  scale: number;
  fitMode: boolean;
  onScaleChange: (s: number, fit: boolean) => void;
  wireframe: boolean;
  onWireframeToggle: () => void;
  bedrockMode: boolean;
  onBedrockModeToggle: () => void;
  backdrop: BackdropMode;
  onBackdropChange: (b: BackdropMode) => void;
  playing: boolean;
  tick: number;
  hasAnimation: boolean;
  onTogglePlay: () => void;
  onReplayEnter: () => void;
  onExportPng: () => void;
  onCopyShareLink: () => void;
  copiedShare: boolean;
  vanillaVersion: string | null;
  vanillaProgress: VanillaLoadProgress | null;
  onVanillaAction: () => void;
  builderMode: boolean;
  onBuilderModeToggle: () => void;
  snapGrid: number;
  onSnapGridChange: (snap: number) => void;
  onOpenThemeBuilder: () => void;
  bridgeStatus: BridgeStatus;
  onOpenLiveBridge: () => void;
  flowView: boolean;
  onToggleFlowView: () => void;
  localFolderName: string | null;
  canSaveLocalFile: boolean;
  onOpenLocalFolder: () => void;
  onSaveLocalFile: () => void;
  localMenuOptions?: { id: string; filename: string }[];
}

const CATEGORIES: ExampleMenuEntry['category'][] = [
  'Showcases',
  'Widgets & Overlays',
  'Layout & Themes',
  'RPG & Skill Trees',
  'Native Dialogs',
];

export const Toolbar: React.FC<ToolbarProps> = ({
  examples,
  activeMenuId,
  onSelectExample,
  viewport,
  onViewportChange,
  themes,
  activeThemeId,
  themeLocked,
  onThemeChange,
  scale,
  fitMode,
  onScaleChange,
  wireframe,
  onWireframeToggle,
  bedrockMode,
  onBedrockModeToggle,
  backdrop,
  onBackdropChange,
  playing,
  tick,
  hasAnimation,
  onTogglePlay,
  onReplayEnter,
  onExportPng,
  onCopyShareLink,
  copiedShare,
  vanillaVersion,
  vanillaProgress,
  onVanillaAction,
  builderMode,
  onBuilderModeToggle,
  snapGrid,
  onSnapGridChange,
  onOpenThemeBuilder,
  bridgeStatus,
  onOpenLiveBridge,
  flowView,
  onToggleFlowView,
  localFolderName,
  canSaveLocalFile,
  onOpenLocalFolder,
  onSaveLocalFile,
  localMenuOptions,
}) => {
  const activeTheme = themes.find((t) => t.id === activeThemeId) ?? themes[0];
  const isVanillaLoading = Boolean(
    vanillaProgress &&
      (vanillaProgress.phase === 'manifest' ||
        vanillaProgress.phase === 'downloading' ||
        vanillaProgress.phase === 'extracting' ||
        vanillaProgress.phase === 'caching')
  );

  return (
    <header className="studio-toolbar">
      <div className="toolbar-left">
        <div className="brand-mark">
          <span className="brand-diamond" />
          <span className="brand-title">DialogUI</span>
          <span className="brand-tag">STUDIO</span>
        </div>

        <div className="toolbar-sep" />

        <div className="control-group">
          <label className="sr-only" htmlFor="example-select">
            Example Menu
          </label>
          <select
            id="example-select"
            className="studio-select example-select"
            value={activeMenuId}
            onChange={(e) => onSelectExample(e.target.value)}
          >
            {localMenuOptions && localMenuOptions.length > 0 && (
              <optgroup label={`Local Folder (${localFolderName ?? 'Disk'})`}>
                {localMenuOptions.map((lm) => (
                  <option key={`local:${lm.id}`} value={lm.id}>
                    {lm.id} ({lm.filename})
                  </option>
                ))}
              </optgroup>
            )}
            {CATEGORIES.map((cat) => {
              const items = examples.filter((ex) => ex.category === cat);
              if (items.length === 0) return null;
              return (
                <optgroup key={cat} label={cat}>
                  {items.map((ex) => (
                    <option key={ex.id} value={ex.id}>
                      {ex.label} ({ex.filename})
                    </option>
                  ))}
                </optgroup>
              );
            })}
          </select>
        </div>

        <div className="segmented-ctrl" role="group" aria-label="Viewport">
          <button
            type="button"
            className={`seg-btn ${viewport === 'compact' ? 'active' : ''}`}
            onClick={() => onViewportChange('compact')}
            title="Compact viewport (348px)"
          >
            <Smartphone size={13} /> Compact
          </button>
          <button
            type="button"
            className={`seg-btn ${viewport === 'wide' ? 'active' : ''}`}
            onClick={() => onViewportChange('wide')}
            title="Wide viewport (552px)"
          >
            <Monitor size={13} /> Wide
          </button>
        </div>

        <div className="control-group theme-picker-wrap">
          <Palette size={13} className="ctrl-icon" />
          <span
            className="theme-dot"
            style={{
              backgroundColor: activeTheme ? rgbToHex(activeTheme.primary) : '#4CC9F0',
              borderColor: activeTheme ? rgbToHex(activeTheme.surface) : '#11141C',
            }}
          />
          <select
            className="studio-select theme-select"
            value={activeThemeId}
            disabled={themeLocked}
            title={themeLocked ? 'Theme is locked by this menu (theme-locked: true)' : 'Select preview theme'}
            onChange={(e) => onThemeChange(e.target.value)}
          >
            {themes.map((t) => (
              <option key={t.id} value={t.id}>
                {t.displayName}
              </option>
            ))}
          </select>
        </div>
      </div>

      <div className="toolbar-right">
        <div className="segmented-ctrl" role="group" aria-label="GUI Scale">
          <button
            type="button"
            className={`seg-btn seg-compact ${fitMode ? 'active' : ''}`}
            onClick={() => onScaleChange(scale, true)}
            title="Auto-fit dialog to preview pane"
          >
            Fit
          </button>
          {[1, 2, 3].map((s) => (
            <button
              key={s}
              type="button"
              className={`seg-btn seg-compact ${!fitMode && scale === s ? 'active' : ''}`}
              onClick={() => onScaleChange(s, false)}
              title={`GUI Scale ${s}x`}
            >
              {s}x
            </button>
          ))}
        </div>

        <button
          type="button"
          className={`tool-btn ${builderMode ? 'active' : ''}`}
          onClick={onBuilderModeToggle}
          title="Toggle Two-Way Visual Canvas Builder (click-to-select, drag-move, resize)"
        >
          <MousePointer2 size={13} /> {builderMode ? 'Build ON' : 'Build'}
        </button>

        {builderMode && (
          <select
            className="studio-select snap-select"
            value={snapGrid}
            onChange={(e) => onSnapGridChange(Number(e.target.value))}
            title="Visual builder pixel snap grid"
          >
            <option value={1}>Snap 1px</option>
            <option value={4}>Snap 4px</option>
            <option value={8}>Snap 8px</option>
          </select>
        )}

        <button
          type="button"
          className={`tool-btn ${flowView ? 'active' : ''}`}
          onClick={onToggleFlowView}
          title="Toggle interactive Screen Flow Graph across all loaded menus"
        >
          <GitBranch size={13} /> Flow
        </button>

        <button
          type="button"
          className={`tool-btn ${localFolderName ? 'active-mc' : ''}`}
          onClick={onOpenLocalFolder}
          title={
            localFolderName
              ? `Synced to local folder '${localFolderName}' (click to open another folder)`
              : 'Open local plugins/DialogUI/ folder (Chrome/Edge File System Access API)'
          }
        >
          <FolderOpen size={13} /> {localFolderName ? localFolderName : 'Folder'}
        </button>

        {canSaveLocalFile && (
          <button
            type="button"
            className="tool-btn active"
            onClick={onSaveLocalFile}
            title="Save current YAML edits directly back to disk"
          >
            <Save size={13} /> Save
          </button>
        )}

        <button
          type="button"
          className={`tool-btn ${wireframe ? 'active-warn' : ''}`}
          onClick={onWireframeToggle}
          title="Toggle /dialogui debug hitbox wireframe"
        >
          <Grid size={13} /> Wireframe
        </button>

        <button
          type="button"
          className={`tool-btn ${bedrockMode ? 'active-bedrock' : ''}`}
          onClick={onBedrockModeToggle}
          title="Toggle Bedrock (Geyser JSON UI) parity preview, touch/controller focus rings & JSON inspector"
        >
          <Gamepad2 size={13} /> Bedrock
        </button>

        <button
          type="button"
          className="tool-btn"
          onClick={onOpenThemeBuilder}
          title="Open Visual $token Theme Builder & YAML exporter"
        >
          <Sliders size={13} /> Theme
        </button>

        <button
          type="button"
          className={`tool-btn ${bridgeStatus === 'connected' ? 'active-mc' : ''}`}
          onClick={onOpenLiveBridge}
          title="Connect to /dialogui dev live hot-reload server bridge"
        >
          <Radio size={13} /> {bridgeStatus === 'connected' ? 'Live' : 'Bridge'}
        </button>

        <div className="control-group">
          <Layers size={13} className="ctrl-icon" />
          <select
            className="studio-select backdrop-select"
            value={backdrop}
            onChange={(e) => onBackdropChange(e.target.value as BackdropMode)}
            title="Stage backdrop"
          >
            <option value="minecraft">MC Backdrop</option>
            <option value="studio">Studio Dark</option>
            <option value="checker">Transparent</option>
          </select>
        </div>

        <div className="toolbar-sep" />

        <div className="anim-controls">
          <button
            type="button"
            className={`tool-btn icon-only ${playing ? 'active' : ''}`}
            onClick={onTogglePlay}
            title={playing ? 'Pause live tick / animations' : 'Play live tick / animations'}
          >
            {playing ? <Pause size={13} /> : <Play size={13} />}
          </button>
          <button
            type="button"
            className="tool-btn icon-only"
            onClick={onReplayEnter}
            title="Replay opening reveal / reset tick to 0"
          >
            <RotateCcw size={13} />
          </button>
          <span className={`tick-pill ${hasAnimation ? 'is-live' : ''}`} title="Current frame tick">
            t={tick}
          </span>
        </div>

        <div className="toolbar-sep" />

        <button
          type="button"
          className={`tool-btn ${vanillaVersion ? 'active-mc' : ''} ${isVanillaLoading ? 'is-loading' : ''}`}
          disabled={isVanillaLoading}
          onClick={onVanillaAction}
          title={
            vanillaVersion
              ? `Vanilla MC ${vanillaVersion} textures & ascii.png loaded (click to manage)`
              : 'Download real Minecraft ascii.png, item/block textures & GUI sprites from Mojang CDN (cached locally)'
          }
        >
          {isVanillaLoading ? (
            <>
              <Loader2 size={13} className="spin" />
              {vanillaProgress?.percent != null ? `MC ${vanillaProgress.percent}%` : 'Loading MC…'}
            </>
          ) : vanillaVersion ? (
            <>
              <Check size={13} /> MC {vanillaVersion}
            </>
          ) : (
            <>
              <Download size={13} /> MC Assets
            </>
          )}
        </button>

        <button type="button" className="tool-btn" onClick={onExportPng} title="Export rendered dialog as PNG">
          <Camera size={13} /> PNG
        </button>
        <button type="button" className="tool-btn" onClick={onCopyShareLink} title="Copy shareable playground URL">
          {copiedShare ? <Check size={13} /> : <Share2 size={13} />}
          {copiedShare ? 'Copied' : 'Share'}
        </button>
      </div>
    </header>
  );
};
