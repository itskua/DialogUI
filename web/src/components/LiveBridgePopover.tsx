import React, { useState } from 'react';
import { Radio, Send, Unplug, X } from 'lucide-react';

export type BridgeStatus = 'disconnected' | 'connecting' | 'connected' | 'error';

interface LiveBridgePopoverProps {
  open: boolean;
  status: BridgeStatus;
  url: string;
  autoPush: boolean;
  saveToDisk: boolean;
  lastAck: string | null;
  onUrlChange: (url: string) => void;
  onAutoPushChange: (v: boolean) => void;
  onSaveToDiskChange: (v: boolean) => void;
  onConnect: () => void;
  onDisconnect: () => void;
  onPushNow: () => void;
  onClose: () => void;
}

export const LiveBridgePopover: React.FC<LiveBridgePopoverProps> = ({
  open,
  status,
  url,
  autoPush,
  saveToDisk,
  lastAck,
  onUrlChange,
  onAutoPushChange,
  onSaveToDiskChange,
  onConnect,
  onDisconnect,
  onPushNow,
  onClose,
}) => {
  const [localHint] = useState('Run /dialogui dev start in-game and paste the WebSocket URL below.');

  if (!open) return null;

  return (
    <div className="studio-modal-backdrop" onClick={onClose}>
      <div className="studio-modal bridge-modal" role="dialog" aria-modal="true" aria-label="Live Server Dev Bridge" onClick={(e) => e.stopPropagation()}>
        <div className="studio-modal-header">
          <div className="studio-modal-title">
            <Radio size={15} /> Live Server Dev Bridge
            <span className={`bridge-pill status-${status}`}>{status}</span>
          </div>
          <button type="button" className="icon-btn" onClick={onClose} title="Close">
            <X size={15} />
          </button>
        </div>

        <div className="bridge-body">
          <p className="bridge-hint">{localHint}</p>
          <label className="tb-field">
            <span>WebSocket URL (localhost only)</span>
            <input
              type="text"
              placeholder="ws://127.0.0.1:8766/?token=..."
              value={url}
              onChange={(e) => onUrlChange(e.target.value)}
            />
          </label>

          <div className="bridge-toggles">
            <label className="tb-checkbox">
              <input type="checkbox" checked={autoPush} onChange={(e) => onAutoPushChange(e.target.checked)} />
              <span>Auto-push YAML on edit (250ms debounce)</span>
            </label>
            <label className="tb-checkbox">
              <input type="checkbox" checked={saveToDisk} onChange={(e) => onSaveToDiskChange(e.target.checked)} />
              <span>Also save to plugins/DialogUI/menus/&lt;id&gt;.yml</span>
            </label>
          </div>

          {lastAck && <div className="bridge-ack">{lastAck}</div>}
        </div>

        <div className="studio-modal-footer">
          {status === 'connected' ? (
            <>
              <button type="button" className="tool-btn" onClick={onDisconnect}>
                <Unplug size={13} /> Disconnect
              </button>
              <button type="button" className="tool-btn accent-btn" onClick={onPushNow}>
                <Send size={13} /> Push Live Now
              </button>
            </>
          ) : (
            <button type="button" className="tool-btn accent-btn" onClick={onConnect} disabled={!url.trim()}>
              <Radio size={13} /> Connect to Paper Server
            </button>
          )}
        </div>
      </div>
    </div>
  );
};
