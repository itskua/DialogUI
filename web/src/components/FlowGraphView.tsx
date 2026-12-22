import React, { useMemo, useState } from 'react';
import { AlertTriangle, GitBranch, ZoomIn, ZoomOut, RotateCcw } from 'lucide-react';
import { buildFlowGraph, type FlowMenuSource } from '../engine/flowGraph';

interface FlowGraphViewProps {
  menus: FlowMenuSource[];
  activeMenuId: string;
  onSelectMenu: (menuId: string) => void;
}

const NODE_W = 192;
const NODE_H = 78;

const EDGE_COLORS: Record<string, string> = {
  open_menu: '#4cc9f0',
  push_menu: '#f5c451',
  dialog_list: '#b16ef5',
  back: '#94a3b8',
};

export const FlowGraphView: React.FC<FlowGraphViewProps> = ({
  menus,
  activeMenuId,
  onSelectMenu,
}) => {
  const [zoom, setZoom] = useState(1);
  const [pan, setPan] = useState<{ x: number; y: number }>({ x: 0, y: 0 });
  const [dragging, setDragging] = useState<{ sx: number; sy: number; ox: number; oy: number } | null>(null);
  const [selectedId, setSelectedId] = useState<string | null>(null);

  const graph = useMemo(() => buildFlowGraph(menus), [menus]);
  const nodeMap = useMemo(() => {
    const map = new Map<string, (typeof graph.nodes)[number]>();
    for (const n of graph.nodes) map.set(n.id, n);
    return map;
  }, [graph]);

  const maxX = Math.max(800, ...graph.nodes.map((n) => n.x + NODE_W + 60));
  const maxY = Math.max(520, ...graph.nodes.map((n) => n.y + NODE_H + 80));

  const activeNorm = activeMenuId.trim().toLowerCase();

  return (
    <div
      className="flow-graph-stage"
      style={{
        position: 'relative',
        flex: 1,
        overflow: 'hidden',
        background: 'radial-gradient(circle at 25% 20%, #151b28 0%, #0b0e16 100%)',
        userSelect: 'none',
        cursor: dragging ? 'grabbing' : 'grab',
      }}
      onMouseDown={(e) => {
        if ((e.target as HTMLElement).closest('[data-flow-node]')) return;
        setDragging({ sx: e.clientX, sy: e.clientY, ox: pan.x, oy: pan.y });
      }}
      onMouseMove={(e) => {
        if (!dragging) return;
        setPan({ x: dragging.ox + (e.clientX - dragging.sx), y: dragging.oy + (e.clientY - dragging.sy) });
      }}
      onMouseUp={() => setDragging(null)}
      onMouseLeave={() => setDragging(null)}
    >
      {/* Header summary strip */}
      <div
        style={{
          position: 'absolute',
          top: 10,
          left: 12,
          right: 12,
          zIndex: 10,
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'space-between',
          pointerEvents: 'none',
        }}
      >
        <div
          style={{
            display: 'flex',
            alignItems: 'center',
            gap: 10,
            padding: '6px 12px',
            borderRadius: 8,
            background: 'rgba(15, 20, 31, 0.92)',
            border: '1px solid rgba(76, 201, 240, 0.25)',
            color: '#e2e8f0',
            fontSize: 12,
            pointerEvents: 'auto',
          }}
        >
          <GitBranch size={14} color="#4cc9f0" />
          <strong>Screen Flow Graph</strong>
          <span style={{ color: '#94a3b8' }}>
            {graph.nodes.length} menus · {graph.edges.length} links
          </span>
          {graph.brokenCount > 0 && (
            <span style={{ display: 'inline-flex', alignItems: 'center', gap: 4, color: '#f87171' }}>
              <AlertTriangle size={12} /> {graph.brokenCount} broken target{graph.brokenCount > 1 ? 's' : ''}
            </span>
          )}
        </div>

        <div
          style={{
            display: 'flex',
            alignItems: 'center',
            gap: 6,
            padding: '4px 8px',
            borderRadius: 8,
            background: 'rgba(15, 20, 31, 0.92)',
            border: '1px solid rgba(148, 163, 184, 0.2)',
            pointerEvents: 'auto',
          }}
        >
          <button
            type="button"
            className="tool-btn icon-only"
            title="Zoom Out"
            onClick={() => setZoom((z) => Math.max(0.5, Number((z - 0.15).toFixed(2))))}
          >
            <ZoomOut size={13} />
          </button>
          <span style={{ fontSize: 11, color: '#cbd5e1', minWidth: 36, textAlign: 'center' }}>
            {Math.round(zoom * 100)}%
          </span>
          <button
            type="button"
            className="tool-btn icon-only"
            title="Zoom In"
            onClick={() => setZoom((z) => Math.min(1.8, Number((z + 0.15).toFixed(2))))}
          >
            <ZoomIn size={13} />
          </button>
          <button
            type="button"
            className="tool-btn icon-only"
            title="Reset View"
            onClick={() => {
              setZoom(1);
              setPan({ x: 0, y: 0 });
            }}
          >
            <RotateCcw size={13} />
          </button>
        </div>
      </div>

      {/* Interactive SVG Canvas */}
      <div
        style={{
          transform: `translate(${pan.x}px, ${pan.y}px) scale(${zoom})`,
          transformOrigin: '0 0',
          width: maxX,
          height: maxY,
          position: 'relative',
          paddingTop: 32,
        }}
      >
        <svg
          width={maxX}
          height={maxY}
          style={{ position: 'absolute', inset: 0, pointerEvents: 'none', overflow: 'visible' }}
        >
          <defs>
            {(['open_menu', 'push_menu', 'dialog_list', 'broken'] as const).map((k) => {
              const col = k === 'broken' ? '#f87171' : EDGE_COLORS[k];
              return (
                <marker
                  key={k}
                  id={`arrow-${k}`}
                  markerWidth="8"
                  markerHeight="8"
                  refX="7"
                  refY="4"
                  orient="auto"
                >
                  <path d="M0,0 L8,4 L0,8 Z" fill={col} />
                </marker>
              );
            })}
          </defs>

          {graph.edges.map((edge) => {
            const from = nodeMap.get(edge.from);
            if (!from) return null;
            const to = nodeMap.get(edge.to);
            const x1 = from.x + NODE_W;
            const y1 = from.y + NODE_H / 2;
            const x2 = to ? to.x : from.x + NODE_W + 46;
            const y2 = to ? to.y + NODE_H / 2 : from.y + NODE_H + 20;
            const midX = (x1 + x2) / 2;
            const d = `M ${x1} ${y1} C ${midX} ${y1}, ${midX} ${y2}, ${x2} ${y2}`;
            const col = edge.broken ? '#f87171' : EDGE_COLORS[edge.kind] ?? '#4cc9f0';
            const highlighted =
              selectedId != null && (edge.from === selectedId || edge.to === selectedId);
            return (
              <g key={edge.id} opacity={selectedId && !highlighted ? 0.25 : 0.92}>
                <path
                  d={d}
                  fill="none"
                  stroke={col}
                  strokeWidth={highlighted ? 2.5 : 1.6}
                  strokeDasharray={edge.broken ? '5 4' : undefined}
                  markerEnd={`url(#arrow-${edge.broken ? 'broken' : edge.kind})`}
                />
                {edge.broken && (
                  <text
                    x={x2 + 4}
                    y={y2 + 4}
                    fill="#f87171"
                    fontSize={10}
                    fontFamily="monospace"
                  >
                    ? {edge.to}
                  </text>
                )}
              </g>
            );
          })}
        </svg>

        {graph.nodes.map((node) => {
          const isActive = node.id === activeNorm;
          const isSelected = node.id === selectedId;
          return (
            <div
              key={node.id}
              data-flow-node={node.id}
              onClick={() => {
                setSelectedId(node.id);
                onSelectMenu(node.id);
              }}
              onMouseEnter={() => setSelectedId(node.id)}
              onMouseLeave={() => setSelectedId(null)}
              style={{
                position: 'absolute',
                left: node.x,
                top: node.y,
                width: NODE_W,
                height: NODE_H,
                borderRadius: 10,
                padding: '9px 11px',
                background: isActive ? 'rgba(20, 34, 52, 0.96)' : 'rgba(17, 22, 34, 0.94)',
                border: `1.5px solid ${
                  isActive ? '#4cc9f0' : isSelected ? '#f5c451' : 'rgba(148, 163, 184, 0.22)'
                }`,
                boxShadow: isActive
                  ? '0 0 0 2px rgba(76, 201, 240, 0.2), 0 8px 20px rgba(0,0,0,0.4)'
                  : '0 6px 14px rgba(0,0,0,0.32)',
                cursor: 'pointer',
                display: 'flex',
                flexDirection: 'column',
                justifyContent: 'space-between',
                transition: 'border-color 120ms ease',
              }}
            >
              <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 6 }}>
                <span
                  style={{
                    fontSize: 12,
                    fontWeight: 700,
                    color: '#f8fafc',
                    overflow: 'hidden',
                    textOverflow: 'ellipsis',
                    whiteSpace: 'nowrap',
                  }}
                >
                  {node.id}
                </span>
                <span
                  style={{
                    fontSize: 9,
                    padding: '1px 5px',
                    borderRadius: 4,
                    background:
                      node.source === 'local'
                        ? 'rgba(82, 209, 123, 0.16)'
                        : 'rgba(76, 201, 240, 0.14)',
                    color: node.source === 'local' ? '#52d17b' : '#4cc9f0',
                    textTransform: 'uppercase',
                  }}
                >
                  {node.dialogType}
                </span>
              </div>
              <div style={{ fontSize: 10, color: '#94a3b8', overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                {node.filename} · {node.themeId}
              </div>
              <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', fontSize: 10, color: '#64748b' }}>
                <span>{node.elementCount} elems</span>
                <span>
                  in {node.inDegree} · out {node.outDegree}
                </span>
              </div>
            </div>
          );
        })}
      </div>

      {/* Legend */}
      <div
        style={{
          position: 'absolute',
          bottom: 10,
          left: 12,
          display: 'flex',
          gap: 12,
          padding: '5px 10px',
          borderRadius: 8,
          background: 'rgba(15, 20, 31, 0.9)',
          border: '1px solid rgba(148, 163, 184, 0.18)',
          fontSize: 11,
          color: '#cbd5e1',
        }}
      >
        <span style={{ color: '#4cc9f0' }}>● open_menu</span>
        <span style={{ color: '#f5c451' }}>● push_menu</span>
        <span style={{ color: '#b16ef5' }}>● dialog_list</span>
        <span style={{ color: '#f87171' }}>┄ broken</span>
        <span style={{ color: '#94a3b8' }}>Click any node to edit</span>
      </div>
    </div>
  );
};
