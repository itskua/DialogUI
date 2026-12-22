export interface ConditionalBranch {
  condition: string;
  thenChain: string;
  elseChain: string;
}

const KNOWN_PREFIXES = new Set([
  'set_state', 'toggle_state', 'step_state', 'clear_state', 'open_menu', 'open',
  'push_menu', 'push', 'command', 'cmd', 'player_cmd', 'console', 'console_cmd',
  'callback', 'sound', 'msg', 'message', 'actionbar', 'set_theme', 'set_viewport',
  'require_money', 'take_money', 'give_money', 'require_perm', 'require_item',
  'has_item', 'take_item', 'give_item', 'cooldown', 'if', 'minecraft', 'http', 'https',
]);

export function parseDurationMs(raw: string | null | undefined): number {
  if (!raw) return 0;
  const s = raw.trim().toLowerCase();
  if (!s) return 0;
  let mult = 1000;
  let numPart = s;
  if (s.endsWith('ms')) {
    mult = 1;
    numPart = s.slice(0, -2).trim();
  } else if (s.endsWith('s')) {
    mult = 1000;
    numPart = s.slice(0, -1).trim();
  } else if (s.endsWith('m')) {
    mult = 60_000;
    numPart = s.slice(0, -1).trim();
  } else if (s.endsWith('h')) {
    mult = 3_600_000;
    numPart = s.slice(0, -1).trim();
  } else if (s.endsWith('t')) {
    mult = 50;
    numPart = s.slice(0, -1).trim();
  }
  const val = Number(numPart);
  if (!Number.isFinite(val) || val <= 0) return 0;
  return Math.max(1, Math.round(val * mult));
}

function findTopLevelChar(s: string, target: string, start = 0): number {
  let inSingle = false;
  let inDouble = false;
  let depth = 0;
  for (let i = start; i < s.length; i++) {
    const c = s[i];
    if (c === '\\' && i + 1 < s.length) {
      i++;
      continue;
    }
    if (c === "'" && !inDouble) inSingle = !inSingle;
    else if (c === '"' && !inSingle) inDouble = !inDouble;
    else if (!inSingle && !inDouble) {
      if (c === '(' || c === '{') depth++;
      else if (c === ')' || c === '}') depth = Math.max(0, depth - 1);
      else if (depth === 0 && c === target) return i;
    }
  }
  return -1;
}

function isInsideMultiColonAction(rest: string, colonPos: number): boolean {
  const segStart = Math.max(rest.lastIndexOf('|', colonPos - 1), rest.lastIndexOf(';', colonPos - 1)) + 1;
  const segBefore = rest.slice(segStart, colonPos).trim().toLowerCase();
  if (
    segBefore.startsWith('step_state:') ||
    segBefore.startsWith('cooldown:') ||
    segBefore.startsWith('require_item:') ||
    segBefore.startsWith('has_item:') ||
    segBefore.startsWith('take_item:') ||
    segBefore.startsWith('give_item:') ||
    segBefore.startsWith('sound:')
  ) {
    const after = rest.slice(colonPos + 1).trim();
    const nextColon = after.indexOf(':');
    if (nextColon > 0 && KNOWN_PREFIXES.has(after.slice(0, nextColon).trim().toLowerCase())) {
      return false;
    }
    const lowerAfter = after.toLowerCase();
    if (lowerAfter === 'close' || lowerAfter === 'back' || lowerAfter === 'noop') return false;
    return true;
  }
  return false;
}

function findElseSeparator(rest: string): number {
  let inSingle = false;
  let inDouble = false;
  let depth = 0;
  let nestedIf = 0;
  for (let i = 0; i < rest.length; i++) {
    const c = rest[i];
    if (c === '\\' && i + 1 < rest.length) {
      i++;
      continue;
    }
    if (c === "'" && !inDouble) inSingle = !inSingle;
    else if (c === '"' && !inSingle) inDouble = !inDouble;
    else if (!inSingle && !inDouble) {
      if (c === '(' || c === '{') depth++;
      else if (c === ')' || c === '}') depth = Math.max(0, depth - 1);
      else if (depth === 0) {
        if (c === '?') nestedIf++;
        else if (c === ':' && rest[i + 1] === ':') {
          if (nestedIf === 0) return i;
          nestedIf--;
          i++;
        }
      }
    }
  }
  inSingle = false;
  inDouble = false;
  depth = 0;
  nestedIf = 0;
  for (let i = 0; i < rest.length; i++) {
    const c = rest[i];
    if (c === '\\' && i + 1 < rest.length) {
      i++;
      continue;
    }
    if (c === "'" && !inDouble) inSingle = !inSingle;
    else if (c === '"' && !inSingle) inDouble = !inDouble;
    else if (!inSingle && !inDouble) {
      if (c === '(' || c === '{') depth++;
      else if (c === ')' || c === '}') depth = Math.max(0, depth - 1);
      else if (depth === 0) {
        if (c === '?') nestedIf++;
        else if (c === ':') {
          let j = i - 1;
          while (j >= 0 && /[A-Za-z0-9_]/.test(rest[j])) j--;
          const word = rest.slice(j + 1, i).toLowerCase();
          if (KNOWN_PREFIXES.has(word)) continue;
          if (isInsideMultiColonAction(rest, i)) continue;
          if (nestedIf === 0) return i;
          nestedIf--;
        }
      }
    }
  }
  return -1;
}

export function parseConditionalBranch(expr: string): ConditionalBranch | null {
  const qIdx = findTopLevelChar(expr, '?', 0);
  if (qIdx <= 0) return null;
  const condition = expr.slice(0, qIdx).trim();
  if (!condition) return null;
  const rest = expr.slice(qIdx + 1);
  const elseIdx = findElseSeparator(rest);
  if (elseIdx < 0) return { condition, thenChain: rest.trim(), elseChain: '' };
  const sepLen = rest[elseIdx] === ':' && rest[elseIdx + 1] === ':' ? 2 : 1;
  return {
    condition,
    thenChain: rest.slice(0, elseIdx).trim(),
    elseChain: rest.slice(elseIdx + sepLen).trim(),
  };
}

export function splitSubActions(chain: string): string[] {
  if (!chain || !chain.trim()) return [];
  const out: string[] = [];
  let cur = '';
  let inSingle = false;
  let inDouble = false;
  let depth = 0;
  for (let i = 0; i < chain.length; i++) {
    const c = chain[i];
    if (c === '\\' && i + 1 < chain.length) {
      cur += c + chain[++i];
      continue;
    }
    if (c === "'" && !inDouble) inSingle = !inSingle;
    else if (c === '"' && !inSingle) inDouble = !inDouble;
    else if (!inSingle && !inDouble) {
      if (c === '(' || c === '{') depth++;
      else if (c === ')' || c === '}') depth = Math.max(0, depth - 1);
      else if (depth === 0 && (c === '|' || c === ';')) {
        if (c === '|' && chain[i + 1] === '|') {
          cur += '||';
          i++;
          continue;
        }
        const s = stripOuterParens(cur.trim());
        if (s) out.push(s);
        cur = '';
        continue;
      }
    }
    cur += c;
  }
  const tail = stripOuterParens(cur.trim());
  if (tail) out.push(tail);
  return out;
}

function stripOuterParens(s: string): string {
  while (s.length >= 2 && s.startsWith('(') && s.endsWith(')')) {
    let depth = 0;
    let matchesEnd = true;
    for (let i = 0; i < s.length; i++) {
      if (s[i] === '(') depth++;
      else if (s[i] === ')') {
        depth--;
        if (depth === 0 && i < s.length - 1) {
          matchesEnd = false;
          break;
        }
      }
    }
    if (!matchesEnd || depth !== 0) break;
    s = s.slice(1, -1).trim();
  }
  return s;
}

function joinRuleActions(raw: unknown): string {
  if (raw == null) return '';
  if (Array.isArray(raw)) {
    return raw
      .map((o) => (o == null ? '' : String(o).trim()))
      .filter(Boolean)
      .join('|');
  }
  return String(raw).trim();
}

export function compileOnClick(rawOnClick: unknown, fallbackAction: string | null, scopeId: string): string | null {
  if (rawOnClick == null) return fallbackAction;
  const rules: Record<string, unknown>[] = [];
  if (Array.isArray(rawOnClick)) {
    for (const item of rawOnClick) {
      if (item && typeof item === 'object' && !Array.isArray(item)) rules.push(item as Record<string, unknown>);
      else if (item != null && String(item).trim()) rules.push({ actions: [String(item).trim()] });
    }
  } else if (typeof rawOnClick === 'object') {
    rules.push(rawOnClick as Record<string, unknown>);
  } else {
    const s = String(rawOnClick).trim();
    return s || fallbackAction;
  }
  if (!rules.length) return fallbackAction;

  const steps: string[] = [];
  rules.forEach((rule, i) => {
    const when = rule.when == null ? '' : String(rule.when).trim();
    const cooldown = rule.cooldown == null ? '' : String(rule.cooldown).trim();
    const cooldownKey = rule['cooldown-key'] == null ? `${scopeId}_r${i + 1}` : String(rule['cooldown-key']).trim();
    const actions = joinRuleActions(rule.actions ?? rule.action);
    const deny = joinRuleActions(rule['deny-actions'] ?? rule.deny);

    let body = actions;
    if (cooldown) {
      const cdStep = `cooldown:${cooldownKey}:${cooldown}`;
      if (deny) {
        body = `if:cooldown_ready:${cooldownKey}:${cooldown}?${body || 'noop'}::${deny}`;
      } else {
        body = body ? `${cdStep}|${body}` : cdStep;
      }
    }
    if (when) {
      const thenPart = !body ? 'noop' : body.startsWith('if:') ? `(${body})` : body;
      steps.push(deny ? `if:${when}?${thenPart}::${deny}` : `if:${when}?${thenPart}`);
    } else if (body) {
      steps.push(body);
    }
  });
  return steps.length ? steps.join(';') : fallbackAction;
}
