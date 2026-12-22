import yaml from 'js-yaml';

export type FlowEdgeKind = 'open_menu' | 'push_menu' | 'dialog_list' | 'back';

export interface FlowNode {
  id: string;
  label: string;
  filename: string;
  themeId: string;
  dialogType: string;
  elementCount: number;
  x: number;
  y: number;
  inDegree: number;
  outDegree: number;
  source: 'example' | 'local' | 'active';
}

export interface FlowEdge {
  id: string;
  from: string;
  to: string;
  kind: FlowEdgeKind;
  broken: boolean;
}

export interface FlowGraphData {
  nodes: FlowNode[];
  edges: FlowEdge[];
  brokenCount: number;
}

export interface FlowMenuSource {
  id: string;
  label: string;
  filename: string;
  yaml: string;
  source: 'example' | 'local' | 'active';
}

const ACTION_TARGET_RE = /\b(open_menu|open|push_menu|push)\s*:\s*([a-zA-Z0-9_-]+)/gi;
const BACK_ACTION_RE = /(?:^|[;|])\s*(?:back|pop_menu|pop)\s*(?:$|[;|])/i;

function scanActionString(raw: string, out: { to: string; kind: FlowEdgeKind }[]): void {
  if (!raw) return;
  ACTION_TARGET_RE.lastIndex = 0;
  let m: RegExpExecArray | null;
  while ((m = ACTION_TARGET_RE.exec(raw)) !== null) {
    const verb = m[1].toLowerCase();
    const target = m[2].trim().toLowerCase();
    if (!target || target.startsWith('{')) continue;
    const kind: FlowEdgeKind = verb.startsWith('push') ? 'push_menu' : 'open_menu';
    out.push({ to: target, kind });
  }
  if (BACK_ACTION_RE.test(raw)) {
    out.push({ to: '__back__', kind: 'back' });
  }
}

function walkYamlObject(
  node: unknown,
  found: { to: string; kind: FlowEdgeKind }[],
  elementCounter: { count: number }
): void {
  if (node == null) return;
  if (typeof node === 'string') {
    scanActionString(node, found);
    return;
  }
  if (Array.isArray(node)) {
    for (const item of node) walkYamlObject(item, found, elementCounter);
    return;
  }
  if (typeof node === 'object') {
    const rec = node as Record<string, unknown>;
    if (typeof rec.type === 'string') {
      elementCounter.count++;
    }
    if (Array.isArray(rec.dialogs)) {
      for (const d of rec.dialogs) {
        if (typeof d === 'string' && d.trim()) {
          found.push({ to: d.trim().toLowerCase(), kind: 'dialog_list' });
        }
      }
    }
    for (const [k, v] of Object.entries(rec)) {
      if (k === 'dialogs') continue;
      if (
        typeof v === 'string' &&
        (k === 'action' ||
          k === 'on-click' ||
          k === 'on-change' ||
          k === 'on-select' ||
          k === 'confirm-action' ||
          k === 'cancel-action' ||
          k === 'dismiss-action' ||
          k === 'item-action' ||
          k === 'actions')
      ) {
        scanActionString(v, found);
      } else if (v && typeof v === 'object') {
        walkYamlObject(v, found, elementCounter);
      }
    }
  }
}

/** Builds a clean node-and-edge screen navigation graph across all loaded DialogUI menus. */
export function buildFlowGraph(sources: FlowMenuSource[]): FlowGraphData {
  const byId = new Map<string, FlowNode>();
  const rawEdges: { from: string; to: string; kind: FlowEdgeKind }[] = [];

  for (const src of sources) {
    let parsed: Record<string, unknown> | null = null;
    try {
      const loaded = yaml.load(src.yaml);
      if (loaded && typeof loaded === 'object') parsed = loaded as Record<string, unknown>;
    } catch {
      parsed = null;
    }

    const menuId = (
      parsed && typeof parsed.id === 'string' && parsed.id.trim() ? parsed.id.trim() : src.id
    ).toLowerCase();
    const themeId =
      parsed && typeof parsed.theme === 'string' && parsed.theme.trim() ? parsed.theme.trim() : 'obsidian_cyan';
    const dialogType =
      parsed && typeof (parsed['dialog-type'] ?? parsed.dialog_type) === 'string'
        ? String(parsed['dialog-type'] ?? parsed.dialog_type).trim().toLowerCase()
        : 'notice';

    const transitions: { to: string; kind: FlowEdgeKind }[] = [];
    const counter = { count: 0 };
    if (parsed) {
      walkYamlObject(parsed, transitions, counter);
    }

    byId.set(menuId, {
      id: menuId,
      label: src.label || menuId,
      filename: src.filename,
      themeId,
      dialogType,
      elementCount: counter.count,
      x: 0,
      y: 0,
      inDegree: 0,
      outDegree: 0,
      source: src.source,
    });

    const dedup = new Set<string>();
    for (const tr of transitions) {
      if (tr.kind === 'back') continue;
      if (tr.to === menuId) continue;
      const key = `${menuId}->${tr.to}:${tr.kind}`;
      if (dedup.has(key)) continue;
      dedup.add(key);
      rawEdges.push({ from: menuId, to: tr.to, kind: tr.kind });
    }
  }

  const edges: FlowEdge[] = [];
  let brokenCount = 0;
  for (let i = 0; i < rawEdges.length; i++) {
    const e = rawEdges[i];
    const fromNode = byId.get(e.from);
    const toNode = byId.get(e.to);
    const broken = !toNode;
    if (broken) brokenCount++;
    if (fromNode) fromNode.outDegree++;
    if (toNode) toNode.inDegree++;
    edges.push({
      id: `e_${i}_${e.from}_${e.to}`,
      from: e.from,
      to: e.to,
      kind: e.kind,
      broken,
    });
  }

  // Sort nodes so hubs (most edges) appear first, then assign clean grid coordinates
  const nodes = Array.from(byId.values()).sort(
    (a, b) => b.outDegree + b.inDegree - (a.outDegree + a.inDegree) || a.id.localeCompare(b.id)
  );
  const cols = Math.max(2, Math.min(4, Math.ceil(Math.sqrt(nodes.length))));
  const cellW = 240;
  const cellH = 128;
  for (let i = 0; i < nodes.length; i++) {
    const col = i % cols;
    const row = Math.floor(i / cols);
    nodes[i].x = 40 + col * cellW;
    nodes[i].y = 40 + row * cellH;
  }

  return { nodes, edges, brokenCount };
}
