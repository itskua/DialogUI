import yaml from 'js-yaml';

export const MAX_INCLUDE_DEPTH = 8;

export type RawElementMap = Record<string, unknown>;
export type TemplateMap = Map<string, RawElementMap[]>;

function str(map: RawElementMap | null | undefined, key: string, def: string): string {
  if (!map) return def;
  const v = map[key];
  return v == null ? def : String(v);
}

function lowerTrim(raw: string): string {
  return raw ? raw.trim().toLowerCase() : '';
}

function blankToNull(raw: unknown): string | null {
  if (raw == null) return null;
  const s = String(raw);
  return s.trim() ? s : null;
}

function firstNonBlank(map: RawElementMap, ...keys: string[]): string | null {
  for (const key of keys) {
    const v = blankToNull(map[key]);
    if (v !== null) return v;
  }
  return null;
}

function readInt(raw: unknown, def: number): number {
  if (typeof raw === 'number' && Number.isFinite(raw)) return Math.trunc(raw);
  if (raw == null) return def;
  const s = String(raw).trim();
  if (!s) return def;
  const n = Number(s);
  return Number.isFinite(n) ? Math.trunc(n) : def;
}

function addValue(raw: unknown, delta: number): unknown {
  if (raw == null) return delta;
  if (typeof raw === 'number' && Number.isFinite(raw)) return Math.trunc(raw) + delta;
  const s = String(raw).trim();
  if (/^-?\d+$/.test(s)) return parseInt(s, 10) + delta;
  return raw;
}

function parseToken(token: string): { key: string; defaultValue: string | null } {
  const bar = token.indexOf('|');
  if (bar < 0) return { key: token.trim(), defaultValue: null };
  return {
    key: token.slice(0, bar).trim(),
    defaultValue: token.slice(bar + 1).trim(),
  };
}

function substituteString(s: string, params: Record<string, unknown> | null): unknown {
  if (!params || !s || !s.includes('{{')) return s;

  if (s.length >= 4 && s.startsWith('{{') && s.endsWith('}}')) {
    const close = s.indexOf('}}', 2);
    if (close === s.length - 2 && s.indexOf('{{', 2) < 0) {
      const parsed = parseToken(s.slice(2, -2));
      if (parsed.key && Object.prototype.hasOwnProperty.call(params, parsed.key)) {
        const value = params[parsed.key];
        if (value != null) {
          if (typeof value === 'number' || typeof value === 'boolean') return value;
          return String(value);
        }
        return parsed.defaultValue ?? '';
      }
      return parsed.defaultValue ?? '';
    }
  }

  let out = '';
  let pos = 0;
  const len = s.length;
  while (pos < len) {
    const open = s.indexOf('{{', pos);
    if (open < 0) {
      out += s.slice(pos);
      break;
    }
    out += s.slice(pos, open);
    const close = s.indexOf('}}', open + 2);
    if (close < 0) {
      out += s.slice(open);
      break;
    }
    const parsed = parseToken(s.slice(open + 2, close));
    let replacement = '';
    if (parsed.key && Object.prototype.hasOwnProperty.call(params, parsed.key)) {
      const val = params[parsed.key];
      if (val != null) replacement = String(val);
      else if (parsed.defaultValue != null) replacement = parsed.defaultValue;
    } else if (parsed.defaultValue != null) {
      replacement = parsed.defaultValue;
    }
    out += replacement;
    pos = close + 2;
  }
  return out;
}

function deepSubstitute(value: unknown, params: Record<string, unknown> | null): unknown {
  if (typeof value === 'string') {
    return params ? substituteString(value, params) : value;
  }
  if (Array.isArray(value)) {
    return value.map((item) => deepSubstitute(item, params));
  }
  if (value && typeof value === 'object') {
    const out: RawElementMap = {};
    for (const [k, v] of Object.entries(value as RawElementMap)) {
      out[k] = deepSubstitute(v, params);
    }
    return out;
  }
  return value;
}

function copyElementFields(raw: RawElementMap, params: Record<string, unknown> | null): RawElementMap {
  const copy: RawElementMap = {};
  for (const [k, v] of Object.entries(raw)) {
    if ((k === 'children' || k === 'elements') && Array.isArray(v)) continue;
    copy[k] = deepSubstitute(v, params);
  }
  return copy;
}

function applyOffset(el: RawElementMap, offsetX: number, offsetY: number): void {
  const type = lowerTrim(str(el, 'type', ''));
  if (type === 'repeat') {
    if (offsetX !== 0) el['offset-x'] = readInt(el['offset-x'], 0) + offsetX;
    if (offsetY !== 0) el['offset-y'] = readInt(el['offset-y'], 0) + offsetY;
    return;
  }
  if (offsetX !== 0) el['x'] = addValue(el['x'], offsetX);
  if (offsetY !== 0) el['y'] = addValue(el['y'], offsetY);
}

function toElementList(raw: unknown, context: string): RawElementMap[] {
  if (raw == null) return [];
  if (!Array.isArray(raw)) {
    throw new Error(`${context} elements must be a list of mappings`);
  }
  const out: RawElementMap[] = [];
  for (const entry of raw) {
    if (entry == null) continue;
    if (typeof entry !== 'object' || Array.isArray(entry)) {
      throw new Error(`${context} elements must be mappings`);
    }
    out.push(entry as RawElementMap);
  }
  return out;
}

export function parseLocalTemplates(rawTemplates: unknown): TemplateMap {
  const out: TemplateMap = new Map();
  if (!rawTemplates || typeof rawTemplates !== 'object' || Array.isArray(rawTemplates)) return out;
  for (const [rawKey, val] of Object.entries(rawTemplates as RawElementMap)) {
    const id = rawKey.trim();
    if (!id) continue;
    if (val == null) {
      out.set(id, []);
    } else if (Array.isArray(val)) {
      out.set(id, toElementList(val, `Template '${id}'`));
    } else if (typeof val === 'object') {
      const m = val as RawElementMap;
      if (m.elements == null) {
        throw new Error(`Template '${id}' must be an element list or a mapping with 'elements'`);
      }
      out.set(id, toElementList(m.elements, `Template '${id}'`));
    } else {
      throw new Error(`Template '${id}' must be an element list or a mapping with 'elements'`);
    }
  }
  return out;
}

export function parsePartialFile(yamlText: string, fallbackId: string): { id: string; elements: RawElementMap[] } {
  const doc = (yaml.load(yamlText) as RawElementMap | null) ?? {};
  const rawId = doc.id != null ? String(doc.id).trim() : '';
  const id = rawId || fallbackId.trim();
  if (!id) throw new Error('Partial requires a non-blank id');
  return { id, elements: toElementList(doc.elements, `Partial '${id}'`) };
}

function expandList(
  rawList: RawElementMap[] | null | undefined,
  localTemplates: TemplateMap,
  globalPartials: TemplateMap,
  depth: number,
  params: Record<string, unknown> | null,
  inheritedWhen: string | null
): RawElementMap[] {
  const out: RawElementMap[] = [];
  if (!rawList) return out;

  for (const raw of rawList) {
    if (!raw) continue;
    const copied = copyElementFields(raw, params);
    const ownWhen = blankToNull(copied.when);
    const effectiveWhen = ownWhen == null ? inheritedWhen : ownWhen;
    let type = lowerTrim(str(copied, 'type', 'sprite'));
    if (!type) type = 'sprite';

    if (type === 'include') {
      if (depth >= MAX_INCLUDE_DEPTH) {
        throw new Error(`Include nesting depth exceeds max ${MAX_INCLUDE_DEPTH}`);
      }
      const templateName = firstNonBlank(copied, 'template', 'partial', 'name');
      if (!templateName) {
        throw new Error("Include element requires 'template', 'partial', or 'name'");
      }
      const key = templateName.trim();
      const tpl = localTemplates.get(key) ?? globalPartials.get(key);
      if (!tpl) {
        throw new Error(`Missing template/partial: ${key}`);
      }
      const innerParams: Record<string, unknown> = params ? { ...params } : {};
      const paramsRaw = 'params' in copied ? copied.params : copied.with;
      if (paramsRaw && typeof paramsRaw === 'object' && !Array.isArray(paramsRaw)) {
        for (const [pk, pv] of Object.entries(paramsRaw as RawElementMap)) {
          innerParams[pk] = pv;
        }
      }
      const expanded = expandList(tpl, localTemplates, globalPartials, depth + 1, innerParams, effectiveWhen);
      const offsetX = readInt(copied['offset-x'], 0);
      const offsetY = readInt(copied['offset-y'], 0);
      if (offsetX !== 0 || offsetY !== 0) {
        for (const child of expanded) applyOffset(child, offsetX, offsetY);
      }
      out.push(...expanded);
      continue;
    }

    if (ownWhen == null && inheritedWhen != null) {
      copied.when = inheritedWhen;
    }

    const childInheritedWhen = effectiveWhen;
    if (Array.isArray(raw.children)) {
      copied.children = expandChildList(raw.children, localTemplates, globalPartials, depth, params, childInheritedWhen);
    } else if ('children' in raw) {
      copied.children = deepSubstitute(raw.children, params);
    }

    if (Array.isArray(raw.elements)) {
      copied.elements = expandChildList(raw.elements, localTemplates, globalPartials, depth, params, childInheritedWhen);
    } else if ('elements' in raw) {
      copied.elements = deepSubstitute(raw.elements, params);
    }

    out.push(copied);
  }
  return out;
}

function expandChildList(
  rawChildren: unknown[],
  localTemplates: TemplateMap,
  globalPartials: TemplateMap,
  depth: number,
  params: Record<string, unknown> | null,
  inheritedWhen: string | null
): RawElementMap[] {
  const maps: RawElementMap[] = [];
  for (const c of rawChildren) {
    if (c == null) continue;
    if (typeof c !== 'object' || Array.isArray(c)) {
      throw new Error('Nested element entries must be mappings');
    }
    maps.push(c as RawElementMap);
  }
  return expandList(maps, localTemplates, globalPartials, depth, params, inheritedWhen);
}

export function expandPartials(
  rawElements: RawElementMap[],
  localTemplates?: TemplateMap,
  globalPartials?: TemplateMap
): RawElementMap[] {
  return expandList(
    rawElements,
    localTemplates ?? new Map(),
    globalPartials ?? new Map(),
    0,
    null,
    null
  );
}
