import React, { useEffect, useRef, useState } from 'react';
import { AlertTriangle, ArrowLeft, Gamepad2, Loader2, Lock, PauseCircle, RotateCcw } from 'lucide-react';
import type { CompiledFrame, HitRegion } from '../engine/types';
import type { BedrockCompiledPreview } from '../engine/bedrockJsonUi';
import { paintFrameToCanvas, type RendererAssets } from '../engine/renderer2d';
import { frameHasShaderEffects } from '../engine/shaderEffects';
import { snapCoord, type EditableElementNode } from '../engine/visualBuilder';
import { BUNDLED_ASSETS } from '../data/repoAssets';
import { NativeDialogChrome } from './NativeDialogChrome';

export type BackdropMode = 'minecraft' | 'studio' | 'checker';

interface PreviewStageProps {
  frame: CompiledFrame | null;
  parseError: string | null;
  assets: RendererAssets;
  assetRevision: number;
  scale: number;
  fitMode: boolean;
  backdrop: BackdropMode;
  closed: boolean;
  waitingForResponse: boolean;
  actionbarText: string | null;
  chatBanner: string | null;
  navHistoryDepth: number;
  inputValues: Record<string, string>;
  onInputChange: (key: string, value: string) => void;
  onHitClick: (hit: HitRegion) => void;
  onAction: (actionId: string, fromNativeButton?: boolean) => void;
  onOpenDialog: (menuId: string) => void;
  onBack: () => void;
  onReopen: () => void;
  onResumeFromWait: () => void;
  onWarningClick: () => void;
  resolveExternalTitle: (menuId: string) => string;
  canvasRefOut: React.RefObject<HTMLCanvasElement | null>;
  builderMode: boolean;
  snapGrid: number;
  editableElements: EditableElementNode[];
  selectedElementId: string | null;
  onSelectElement: (node: EditableElementNode | null) => void;
  onMoveResizeElement: (
    node: EditableElementNode,
    patch: { x?: number; y?: number; width?: number; height?: number }
  ) => void;
  bedrockMode?: boolean;
  bedrockPreview?: BedrockCompiledPreview | null;
  onOpenBedrockJson?: () => void;
}

const RARITY_HEX: Record<string, string> = {
  common: '#C4CCE0',
  uncommon: '#52D17B',
  rare: '#4CC9F0',
  epic: '#B987F5',
  legendary: '#E8A855',
};

export const PreviewStage: React.FC<PreviewStageProps> = ({
  frame,
  parseError,
  assets,
  assetRevision,
  scale,
  fitMode,
  backdrop,
  closed,
  waitingForResponse,
  actionbarText,
  chatBanner,
  navHistoryDepth,
  inputValues,
  onInputChange,
  onHitClick,
  onAction,
  onOpenDialog,
  onBack,
  onReopen,
  onResumeFromWait,
  onWarningClick,
  resolveExternalTitle,
  canvasRefOut,
  builderMode,
  snapGrid,
  editableElements,
  selectedElementId,
  onSelectElement,
  onMoveResizeElement,
  bedrockMode = false,
  bedrockPreview = null,
  onOpenBedrockJson,
}) => {
  const stageRef = useRef<HTMLDivElement>(null);
  const [hoveredHit, setHoveredHit] = useState<HitRegion | null>(null);
  const [cursorPx, setCursorPx] = useState<{ x: number; y: number } | null>(null);
  const [tooltipPos, setTooltipPos] = useState<{ x: number; y: number }>({ x: 0, y: 0 });
  const [sealHover, setSealHover] = useState(false);
  const [stageSize, setStageSize] = useState<{ w: number; h: number }>({ w: 800, h: 600 });
  const [dragState, setDragState] = useState<{
    mode: 'move' | 'resize';
    node: EditableElementNode;
    startClientX: number;
    startClientY: number;
    curX: number;
    curY: number;
    curW: number;
    curH: number;
  } | null>(null);

  useEffect(() => {
    const el = stageRef.current;
    if (!el || typeof ResizeObserver === 'undefined') return;
    const update = () => setStageSize({ w: el.clientWidth, h: el.clientHeight });
    update();
    const ro = new ResizeObserver(update);
    ro.observe(el);
    return () => ro.disconnect();
  }, []);

  const hasCanvasVisuals =
    frame != null &&
    (frame.spriteDraws.length > 0 ||
      frame.textDraws.length > 0 ||
      frame.objectDraws.length > 0 ||
      frame.hitRegions.length > 0);

  const renderScale = fitMode
    ? Math.max(1, Math.min(3, frame ? Math.ceil(Math.min((stageSize.w - 40) / frame.width, (stageSize.h - 90) / frame.height)) : 2))
    : scale;

  const fitDisplayDims =
    fitMode && frame
      ? (() => {
          const availW = Math.max(160, stageSize.w - 40);
          const availH = Math.max(120, stageSize.h - 96);
          const factor = Math.min(2.5, availW / frame.width, availH / frame.height);
          const snapped = factor >= 2 ? 2 : factor >= 1.5 ? 1.5 : factor >= 1 ? Math.floor(factor * 4) / 4 : factor;
          return {
            width: Math.round(frame.width * snapped),
            height: Math.round(frame.height * snapped),
          };
        })()
      : null;

  useEffect(() => {
    const canvas = canvasRefOut.current;
    if (!canvas || !frame || !hasCanvasVisuals) return;
    if (!frameHasShaderEffects(frame)) {
      paintFrameToCanvas(canvas, frame, assets, renderScale, 0);
      return;
    }
    let rafId = 0;
    const t0 = performance.now();
    let lastDraw = -100;
    const step = (now: number) => {
      if (now - lastDraw >= 33) {
        lastDraw = now;
        paintFrameToCanvas(canvas, frame, assets, renderScale, (now - t0) / 1000);
      }
      rafId = window.requestAnimationFrame(step);
    };
    paintFrameToCanvas(canvas, frame, assets, renderScale, 0);
    rafId = window.requestAnimationFrame(step);
    return () => window.cancelAnimationFrame(rafId);
  }, [frame, assets, assetRevision, renderScale, hasCanvasVisuals, canvasRefOut]);

  const hitTestFromEvent = (e: React.MouseEvent<HTMLCanvasElement>): { hit: HitRegion | null; gx: number; gy: number } => {
    const canvas = canvasRefOut.current;
    if (!canvas || !frame) return { hit: null, gx: 0, gy: 0 };
    const rect = canvas.getBoundingClientRect();
    const gx = Math.floor(((e.clientX - rect.left) / rect.width) * frame.width);
    const gy = Math.floor(((e.clientY - rect.top) / rect.height) * frame.height);
    for (let i = frame.hitRegions.length - 1; i >= 0; i--) {
      const hr = frame.hitRegions[i];
      if (gx >= hr.x && gx < hr.x + hr.w && gy >= hr.y && gy < hr.y + hr.h) {
        return { hit: hr, gx, gy };
      }
    }
    return { hit: null, gx, gy };
  };

  const handleMouseMove = (e: React.MouseEvent<HTMLCanvasElement>) => {
    const { hit, gx, gy } = hitTestFromEvent(e);
    setHoveredHit(hit);
    setCursorPx({ x: gx, y: gy });
    if (stageRef.current) {
      const stageRect = stageRef.current.getBoundingClientRect();
      setTooltipPos({
        x: e.clientX - stageRect.left + 14,
        y: e.clientY - stageRect.top + 14,
      });
    }
  };

  const handleMouseLeave = () => {
    setHoveredHit(null);
    setCursorPx(null);
  };

  useEffect(() => {
    if (!dragState || !frame) return;
    const canvas = canvasRefOut.current;
    if (!canvas) return;
    const rect = canvas.getBoundingClientRect();
    const pxPerGuiX = rect.width / frame.width;
    const pxPerGuiY = rect.height / frame.height;

    const handleMove = (ev: PointerEvent) => {
      const dx = (ev.clientX - dragState.startClientX) / pxPerGuiX;
      const dy = (ev.clientY - dragState.startClientY) / pxPerGuiY;
      if (dragState.mode === 'move') {
        const nx = Math.max(0, Math.min(frame.width - 4, snapCoord(dragState.node.x + dx, snapGrid)));
        const ny = Math.max(0, Math.min(frame.height - 4, snapCoord(dragState.node.y + dy, snapGrid)));
        setDragState((prev) => (prev ? { ...prev, curX: nx, curY: ny } : null));
      } else {
        const nw = Math.max(8, Math.min(frame.width - dragState.node.x, snapCoord(dragState.node.width + dx, snapGrid)));
        const nh = Math.max(8, Math.min(frame.height - dragState.node.y, snapCoord(dragState.node.height + dy, snapGrid)));
        setDragState((prev) => (prev ? { ...prev, curW: nw, curH: nh } : null));
      }
    };

    const handleUp = () => {
      setDragState((current) => {
        if (current) {
          if (current.mode === 'move' && (current.curX !== current.node.x || current.curY !== current.node.y)) {
            onMoveResizeElement(current.node, { x: current.curX, y: current.curY });
          } else if (
            current.mode === 'resize' &&
            (current.curW !== current.node.width || current.curH !== current.node.height)
          ) {
            onMoveResizeElement(current.node, { width: current.curW, height: current.curH });
          }
        }
        return null;
      });
    };

    window.addEventListener('pointermove', handleMove);
    window.addEventListener('pointerup', handleUp);
    return () => {
      window.removeEventListener('pointermove', handleMove);
      window.removeEventListener('pointerup', handleUp);
    };
  }, [dragState, frame, snapGrid, canvasRefOut, onMoveResizeElement]);

  const handleClick = (e: React.MouseEvent<HTMLCanvasElement>) => {
    if (builderMode) {
      onSelectElement(null);
      return;
    }
    const { hit } = hitTestFromEvent(e);
    if (hit) onHitClick(hit);
  };

  return (
    <div ref={stageRef} className={`preview-stage backdrop-${backdrop}`}>
      {/* Subtle HUD status bar in top corners */}
      <div className="stage-hud-top">
        <div className="stage-hud-left">
          {navHistoryDepth > 0 && (
            <button type="button" className="hud-pill hud-btn" onClick={onBack}>
              <ArrowLeft size={12} /> Back ({navHistoryDepth})
            </button>
          )}
          {frame && (
            <span className="hud-pill">
              {frame.width}×{frame.height}px · {frame.theme.displayName} · {fitMode ? 'Fit' : `${scale}x`}
            </span>
          )}
          {frame && !frame.canCloseWithEscape && (
            <span className="hud-pill hud-warn" title="can-close-with-escape: false — Escape key blocked">
              <Lock size={10} /> ESC Locked
            </span>
          )}
          {frame && frame.pause && (
            <span className="hud-pill hud-info" title="pause: true — pauses singleplayer game">
              <PauseCircle size={10} /> Pause
            </span>
          )}
          {frame && frame.afterAction !== 'none' && (
            <span className="hud-pill hud-info" title={`after-action: ${frame.afterAction}`}>
              after: {frame.afterAction}
            </span>
          )}
          {cursorPx && (
            <span className="hud-pill hud-mono">
              x:{cursorPx.x} y:{cursorPx.y}
            </span>
          )}
          {bedrockMode && bedrockPreview && (
            <button
              type="button"
              className={`hud-pill hud-btn hud-bedrock mode-${bedrockPreview.mode}`}
              onClick={onOpenBedrockJson}
              title="Inspect generated Bedrock JSON UI (ui/dialogui/*.json & ui/server_form.json)"
            >
              <Gamepad2 size={11} /> Bedrock · {bedrockPreview.modeLabel}
              {bedrockPreview.jsonUiEligible ? ` (${bedrockPreview.buttonSlots.length} slots)` : ''}
            </button>
          )}
        </div>
        <div className="stage-hud-right" />
      </div>

      {/* Main DialogScreen viewport */}
      <div className="stage-center">
        {parseError ? (
          <div className="stage-error-card">
            <div className="stage-error-title">YAML Compilation Error</div>
            <pre className="stage-error-body">{parseError}</pre>
          </div>
        ) : waitingForResponse ? (
          <div className="stage-closed-card mc-waiting-card">
            <div className="stage-closed-title">
              <Loader2 size={16} className="spin" /> Waiting for Response…
            </div>
            <p className="stage-closed-desc">
              <code>after-action: wait_for_response</code> replaced the dialog with Minecraft&apos;s waiting screen until the server sends a new dialog or closes it.
            </p>
            <div className="mc-footer-row">
              <button type="button" className="btn-primary" onClick={onResumeFromWait}>
                <RotateCcw size={13} /> Simulate Server Response
              </button>
              <button type="button" className="mc-btn" onClick={onWarningClick}>
                Disconnect / Close
              </button>
            </div>
          </div>
        ) : closed ? (
          <div className="stage-closed-card">
            <div className="stage-closed-title">Dialog Closed</div>
            <p className="stage-closed-desc">
              A <code>close</code> action or Escape key closed the active dialog session.
            </p>
            <button type="button" className="btn-primary" onClick={onReopen}>
              <RotateCcw size={14} /> Reopen Menu
            </button>
          </div>
        ) : frame ? (
          <div className="mc-dialog-screen">
            <div className="mc-dialog-header">
              {frame.title && <div className="mc-dialog-title">{frame.title}</div>}
              {(assets.vanillaPack?.guiUrls.warningButton || BUNDLED_ASSETS.warningSeal) && (
                <button
                  type="button"
                  className="mc-warning-btn"
                  title="This screen is controlled by the server. Click to simulate Minecraft's warning/disconnect escape."
                  onMouseEnter={() => setSealHover(true)}
                  onMouseLeave={() => setSealHover(false)}
                  onClick={onWarningClick}
                >
                  <img
                    src={
                      assets.vanillaPack?.guiUrls.warningButton
                        ? sealHover && assets.vanillaPack.guiUrls.warningButtonHighlighted
                          ? assets.vanillaPack.guiUrls.warningButtonHighlighted
                          : assets.vanillaPack.guiUrls.warningButton
                        : sealHover
                          ? BUNDLED_ASSETS.warningSealHighlighted
                          : BUNDLED_ASSETS.warningSeal
                    }
                    alt="Server-controlled dialog warning button"
                    className="mc-warning-seal"
                  />
                </button>
              )}
            </div>

            {hasCanvasVisuals && (
              <div className="canvas-frame-wrap">
                <canvas
                  ref={canvasRefOut}
                  className={`dialog-canvas ${!builderMode && hoveredHit ? 'is-clickable' : ''}`}
                  style={
                    fitDisplayDims
                      ? { width: fitDisplayDims.width, height: fitDisplayDims.height }
                      : undefined
                  }
                  onMouseMove={handleMouseMove}
                  onMouseLeave={handleMouseLeave}
                  onClick={handleClick}
                />

                {bedrockMode && bedrockPreview && !builderMode && (
                  <div className="bedrock-overlay" aria-label="Bedrock Touch and Controller Focus Overlay">
                    <div className="bedrock-safe-zone" title="Bedrock touch & controller safe-zone frame" />
                    {bedrockPreview.jsonUiEligible && (
                      <span
                        className="bedrock-close-preview"
                        title="Auto-injected Bedrock touch/controller Close button (button.menu_exit)"
                      >
                        ×
                      </span>
                    )}
                    {bedrockPreview.jsonUiEligible &&
                      bedrockPreview.buttonSlots.map((slot) => {
                        const isSmall = slot.w < 24 || slot.h < 16;
                        return (
                          <div
                            key={`br-slot-${slot.index}`}
                            className={`bedrock-slot-ring ${isSmall ? 'is-small-target' : ''}`}
                            style={{
                              left: `${(slot.x / frame.width) * 100}%`,
                              top: `${(slot.y / frame.height) * 100}%`,
                              width: `${(slot.w / frame.width) * 100}%`,
                              height: `${(slot.h / frame.height) * 100}%`,
                            }}
                          >
                            <span className="bedrock-slot-idx">#{slot.index}</span>
                          </div>
                        );
                      })}
                  </div>
                )}

                {builderMode && frame && (
                  <div className="builder-overlay" aria-label="Visual Canvas Builder Overlay">
                    {dragState && (
                      <>
                        <div
                          className="builder-guide-v"
                          style={{ left: `${(dragState.curX / frame.width) * 100}%` }}
                        />
                        <div
                          className="builder-guide-h"
                          style={{ top: `${(dragState.curY / frame.height) * 100}%` }}
                        />
                      </>
                    )}
                    {editableElements.map((el) => {
                      const isDragging = dragState?.node.id === el.id;
                      const isSel = selectedElementId === el.id || isDragging;
                      const bx = isDragging ? dragState.curX : el.x;
                      const by = isDragging ? dragState.curY : el.y;
                      const bw = isDragging ? dragState.curW : el.width;
                      const bh = isDragging ? dragState.curH : el.height;
                      return (
                        <div
                          key={el.id}
                          className={`builder-box ${isSel ? 'is-selected' : ''}`}
                          style={{
                            left: `${(bx / frame.width) * 100}%`,
                            top: `${(by / frame.height) * 100}%`,
                            width: `${(bw / frame.width) * 100}%`,
                            height: `${(bh / frame.height) * 100}%`,
                          }}
                          title={`${el.label} (${bx}, ${by} · ${bw}×${bh})`}
                          onPointerDown={(ev) => {
                            ev.stopPropagation();
                            onSelectElement(el);
                            setDragState({
                              mode: 'move',
                              node: el,
                              startClientX: ev.clientX,
                              startClientY: ev.clientY,
                              curX: el.x,
                              curY: el.y,
                              curW: el.width,
                              curH: el.height,
                            });
                          }}
                        >
                          {isSel && (
                            <span className="builder-tag">
                              {el.type} {bx},{by} {bw}×{bh}
                            </span>
                          )}
                          {isSel && el.resizable && (
                            <span
                              className="builder-resize-handle"
                              title="Drag to resize width & height"
                              onPointerDown={(ev) => {
                                ev.stopPropagation();
                                setDragState({
                                  mode: 'resize',
                                  node: el,
                                  startClientX: ev.clientX,
                                  startClientY: ev.clientY,
                                  curX: el.x,
                                  curY: el.y,
                                  curW: el.width,
                                  curH: el.height,
                                });
                              }}
                            />
                          )}
                        </div>
                      );
                    })}
                  </div>
                )}
              </div>
            )}

            <NativeDialogChrome
              frame={frame}
              scale={scale}
              vanillaPack={assets.vanillaPack}
              inputValues={inputValues}
              onInputChange={onInputChange}
              onAction={(act) => onAction(act, true)}
              onOpenDialog={onOpenDialog}
              resolveExternalTitle={resolveExternalTitle}
            />

            {bedrockMode && bedrockPreview && bedrockPreview.warnings.length > 0 && (
              <div className="bedrock-warnings-bar" role="status">
                {bedrockPreview.warnings.map((w, idx) => (
                  <div key={idx} className="bedrock-warning-item">
                    <AlertTriangle size={12} />
                    <span>{w}</span>
                  </div>
                ))}
              </div>
            )}
          </div>
        ) : null}
      </div>

      {/* Simulated Minecraft chat & actionbar banners */}
      {(actionbarText || chatBanner) && (
        <div className="mc-hud-bottom">
          {actionbarText && <div className="mc-actionbar-toast">{actionbarText}</div>}
          {chatBanner && <div className="mc-chat-toast">{chatBanner}</div>}
        </div>
      )}

      {/* Authentic Minecraft Tooltip */}
      {hoveredHit && (hoveredHit.tooltip || hoveredHit.itemHover) && (
        <div
          className="mc-tooltip"
          style={{
            left: Math.min(tooltipPos.x, (stageRef.current?.clientWidth ?? 600) - 240),
            top: Math.max(8, Math.min(tooltipPos.y, (stageRef.current?.clientHeight ?? 400) - 100)),
          }}
        >
          {hoveredHit.itemHover ? (
            <>
              <div
                className="mc-tooltip-item-name"
                style={{ color: RARITY_HEX[hoveredHit.itemHover.rarity ?? 'common'] ?? '#F4F6FA' }}
              >
                {hoveredHit.itemHover.name}
                {hoveredHit.itemHover.amount > 1 ? ` ×${hoveredHit.itemHover.amount}` : ''}
              </div>
              {hoveredHit.itemHover.lore.map((line, i) => (
                <div key={i} className="mc-tooltip-lore">
                  {line}
                </div>
              ))}
              <div className="mc-tooltip-meta">minecraft:{hoveredHit.itemHover.material}</div>
            </>
          ) : (
            hoveredHit.tooltip!.split('\n').map((line, i) => (
              <div key={i} className={i === 0 ? 'mc-tooltip-line-first' : 'mc-tooltip-line'}>
                {line}
              </div>
            ))
          )}
        </div>
      )}
    </div>
  );
};
