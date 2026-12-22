import type { StateMap, ThemePalette, ViewportId } from './types';
import { applyPapi, resolvePlaceholders, stripMiniMessage } from './placeholders';
import { Condition, isTruthy, type PapiResolver } from './condition';
import { parseConditionalBranch, parseDurationMs, splitSubActions } from './actionRules';
import { isCustomItemSpec, normalizeCustomItemSpec, normalizeLocale } from './dataSources';
import { lookupTheme } from './themes';

export interface MockInventoryMap {
  [material: string]: number;
}

export interface MenuFunctionDef {
  name: string;
  params: string[];
  actions: string;
}

export interface ActionExecutionContext {
  state: StateMap;
  inputs: Record<string, string>;
  viewport: ViewportId;
  playerThemeId: string | null;
  menuThemeLocked: boolean;
  customThemes: Map<string, ThemePalette>;
  papi?: PapiResolver;
  menuId?: string;
  functions?: Map<string, MenuFunctionDef>;
  balance?: number;
  permissions?: Set<string>;
  inventory?: MockInventoryMap;
  cooldowns?: Map<string, number>;
  nowMs?: number;
}

export interface ActionExecutionResult {
  nextState: StateMap;
  nextViewport: ViewportId;
  nextPlayerThemeId: string | null;
  nextBalance?: number;
  nextInventory?: MockInventoryMap;
  closed: boolean;
  navigate?: { kind: 'open' | 'push'; menuId: string } | { kind: 'back' };
  actionbar?: string;
  chatMessages: string[];
  logs: { kind: 'action' | 'state' | 'chat' | 'actionbar' | 'sound' | 'command' | 'console' | 'callback' | 'nav' | 'native' | 'error'; message: string }[];
}

export function formatMoney(amount: number): string {
  if (!Number.isFinite(amount)) return '0';
  if (Math.abs(amount - Math.round(amount)) < 1e-6 && Math.abs(amount) < 1e15) {
    return Math.round(amount).toLocaleString('en-US');
  }
  return amount.toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
}

export function parseMockInventory(raw: string | undefined): MockInventoryMap {
  const out: MockInventoryMap = {};
  if (!raw) return out;
  for (const part of raw.split(',')) {
    const trimmed = part.trim();
    if (!trimmed) continue;
    const colon = trimmed.lastIndexOf(':');
    if (colon > 0) {
      const mat = trimmed.slice(0, colon).trim().replace(/^minecraft:/i, '').toLowerCase();
      const qty = parseInt(trimmed.slice(colon + 1).trim(), 10);
      if (mat && Number.isFinite(qty) && qty > 0) out[mat] = (out[mat] ?? 0) + qty;
    } else {
      const mat = trimmed.replace(/^minecraft:/i, '').toLowerCase();
      if (mat) out[mat] = (out[mat] ?? 0) + 1;
    }
  }
  return out;
}

export function formatMockInventory(inv: MockInventoryMap): string {
  return Object.entries(inv)
    .filter(([, qty]) => qty > 0)
    .map(([mat, qty]) => `${mat}:${qty}`)
    .join(', ');
}

function parseItemSpec(raw: string): { material: string; amount: number } | null {
  const s = raw.trim();
  if (!s) return null;
  let qty = 1;
  let matPart = s;
  const lastColon = s.lastIndexOf(':');
  if (lastColon > 0 && lastColon < s.length - 1) {
    const tail = s.slice(lastColon + 1).trim();
    if (/^\d+$/.test(tail)) {
      qty = Math.max(1, parseInt(tail, 10));
      matPart = s.slice(0, lastColon).trim();
    }
  }
  const material = isCustomItemSpec(matPart)
    ? normalizeCustomItemSpec(matPart)
    : matPart.replace(/^minecraft:/i, '').trim().toLowerCase();
  return material ? { material, amount: qty } : null;
}

function isWhole(v: number): boolean {
  return Number.isFinite(v) && Math.abs(v - Math.round(v)) < 1e-9 && Math.abs(v) < 9e15;
}

export function executeActionChain(rawAction: string, ctx: ActionExecutionContext): ActionExecutionResult {
  const nextState: StateMap = { ...ctx.state };
  let nextViewport: ViewportId = ctx.viewport;
  let nextPlayerThemeId: string | null = ctx.playerThemeId;
  let curBalance = ctx.balance !== undefined ? ctx.balance : (typeof nextState.balance === 'number' ? nextState.balance : 0);
  const hasBalanceTracking = ctx.balance !== undefined;
  const curInv: MockInventoryMap = ctx.inventory ? { ...ctx.inventory } : {};
  const hasInvTracking = ctx.inventory !== undefined;
  const cooldowns = ctx.cooldowns ?? new Map<string, number>();
  const nowMs = ctx.nowMs ?? Date.now();
  const menuPrefix = (ctx.menuId ?? 'menu').toLowerCase();
  let closed = false;
  let stopped = false;
  let navigate: ActionExecutionResult['navigate'] = undefined;
  let actionbar: string | undefined = undefined;
  const chatMessages: string[] = [];
  const logs: ActionExecutionResult['logs'] = [];

  const scope = (): StateMap => {
    const out: StateMap = { ...nextState };
    if (hasBalanceTracking) {
      out.balance = curBalance;
      out.balance_formatted = formatMoney(curBalance);
    }
    for (const [k, v] of Object.entries(ctx.inputs)) {
      out[`input.${k}`] = v;
    }
    return out;
  };

  const resolveScope = (expr: string, withPapi = false): string => {
    const resolved = resolvePlaceholders(expr, scope());
    return withPapi ? applyPapi(resolved, ctx.papi) : resolved;
  };

  const tryCooldown = (spec: string): boolean => {
    const colon = spec.lastIndexOf(':');
    if (colon <= 0 || colon >= spec.length - 1) return true;
    const key = `${menuPrefix}:${spec.slice(0, colon).trim().toLowerCase()}`;
    const durMs = parseDurationMs(spec.slice(colon + 1).trim());
    if (durMs <= 0) return true;
    const prev = cooldowns.get(key);
    if (prev !== undefined && nowMs - prev >= 0 && nowMs - prev < durMs) {
      logs.push({ kind: 'error', message: `Cooldown active (${spec.slice(0, colon).trim()})` });
      return false;
    }
    cooldowns.set(key, nowMs);
    return true;
  };

  const runSteps = (steps: string[], depth: number): void => {
    if (depth > 8) return;
    for (const rawSeg of steps) {
      if (stopped) return;
      const seg = rawSeg.trim();
      if (!seg || seg.toLowerCase() === 'noop') continue;

      const lower = seg.toLowerCase();
      if (lower === 'close') {
        closed = true;
        stopped = true;
        logs.push({ kind: 'nav', message: 'Closed dialog' });
        return;
      }
      if (lower === 'back') {
        navigate = { kind: 'back' };
        stopped = true;
        logs.push({ kind: 'nav', message: 'Navigated back (history pop)' });
        return;
      }
      if (lower === 'toggle_viewport') {
        nextViewport = nextViewport === 'compact' ? 'wide' : 'compact';
        nextState.viewport = nextViewport;
        logs.push({ kind: 'state', message: `Viewport switched to ${nextViewport}` });
        continue;
      }
      if (lower === 'reset_theme') {
        nextPlayerThemeId = null;
        delete nextState.theme;
        logs.push({ kind: 'state', message: 'Reset player theme override to default' });
        continue;
      }

      if (lower.startsWith('call:')) {
        const callSpec = resolveScope(seg.slice(5), true).trim();
        if (ctx.functions && callSpec) {
          const lp = callSpec.indexOf('(');
          const fnName = (lp < 0 ? callSpec : callSpec.slice(0, lp)).trim().toLowerCase();
          const fn = ctx.functions.get(fnName);
          if (fn) {
            const args: string[] = [];
            if (lp >= 0) {
              const rp = callSpec.lastIndexOf(')');
              const body = rp > lp ? callSpec.slice(lp + 1, rp) : callSpec.slice(lp + 1);
              let cur = '';
              let q = '';
              let pd = 0;
              for (let i = 0; i < body.length; i++) {
                const c = body.charAt(i);
                if (q) {
                  if (c === '\\' && i + 1 < body.length) cur += body.charAt(++i);
                  else if (c === q) q = '';
                  else cur += c;
                } else if (c === "'" || c === '"') q = c;
                else if (c === '(') { pd++; cur += c; }
                else if (c === ')') { if (pd > 0) pd--; cur += c; }
                else if (c === ',' && pd === 0) { args.push(cur.trim()); cur = ''; }
                else cur += c;
              }
              if (cur.trim() || args.length) args.push(cur.trim());
            }
            let expanded = fn.actions;
            for (let i = 0; i < fn.params.length; i++) {
              expanded = expanded.split(`{${fn.params[i]}}`).join(args[i] ?? '');
            }
            runSteps(splitSubActions(expanded), depth + 1);
          }
        }
        continue;
      }

      if (lower.startsWith('if:')) {
        const branch = parseConditionalBranch(seg.slice(3));
        if (branch) {
          let passed = true;
          if (branch.condition.toLowerCase().startsWith('cooldown_ready:')) {
            passed = tryCooldown(resolveScope(branch.condition.slice(15), true).trim());
          } else {
            const cond = Condition.parse(branch.condition);
            passed = cond ? cond.test(scope(), ctx.papi) : true;
          }
          const chosen = passed ? branch.thenChain : branch.elseChain;
          if (chosen) runSteps(splitSubActions(chosen), depth + 1);
        }
        continue;
      }

      const colonIdx = seg.indexOf(':');
      if (colonIdx < 0) {
        logs.push({ kind: 'action', message: `Action: ${seg}` });
        continue;
      }
      const prefix = seg.slice(0, colonIdx).trim().toLowerCase();
      const arg = seg.slice(colonIdx + 1);

      switch (prefix) {
        case 'cooldown': {
          if (!tryCooldown(resolveScope(arg, true).trim())) {
            stopped = true;
            return;
          }
          break;
        }
        case 'require_money': {
          const amt = Number(resolveScope(arg, true).trim());
          if (Number.isFinite(amt) && amt > 0 && curBalance < amt) {
            logs.push({ kind: 'error', message: `Insufficient balance (${formatMoney(curBalance)} < ${formatMoney(amt)})` });
            stopped = true;
            return;
          }
          break;
        }
        case 'take_money': {
          const amt = Number(resolveScope(arg, true).trim());
          if (Number.isFinite(amt) && amt > 0) {
            if (curBalance < amt) {
              logs.push({ kind: 'error', message: `Cannot take ${formatMoney(amt)} (balance ${formatMoney(curBalance)})` });
              stopped = true;
              return;
            }
            curBalance = Number((curBalance - amt).toFixed(4));
            nextState.balance = curBalance;
            nextState.balance_formatted = formatMoney(curBalance);
            logs.push({ kind: 'state', message: `take_money -${formatMoney(amt)} → ${formatMoney(curBalance)}` });
          }
          break;
        }
        case 'give_money': {
          const amt = Number(resolveScope(arg, true).trim());
          if (Number.isFinite(amt) && amt > 0) {
            curBalance = Number((curBalance + amt).toFixed(4));
            nextState.balance = curBalance;
            nextState.balance_formatted = formatMoney(curBalance);
            logs.push({ kind: 'state', message: `give_money +${formatMoney(amt)} → ${formatMoney(curBalance)}` });
          }
          break;
        }
        case 'require_perm': {
          const perm = resolveScope(arg, true).trim().toLowerCase();
          if (perm && ctx.permissions && !ctx.permissions.has(perm) && !ctx.permissions.has('*')) {
            logs.push({ kind: 'error', message: `Missing permission '${perm}'` });
            stopped = true;
            return;
          }
          break;
        }
        case 'require_item':
        case 'has_item': {
          const spec = parseItemSpec(resolveScope(arg, true));
          if (!spec || (curInv[spec.material] ?? 0) < spec.amount) {
            logs.push({ kind: 'error', message: `Missing item ${spec ? `${spec.material} x${spec.amount}` : arg}` });
            stopped = true;
            return;
          }
          break;
        }
        case 'take_item': {
          const spec = parseItemSpec(resolveScope(arg, true));
          if (!spec || (curInv[spec.material] ?? 0) < spec.amount) {
            logs.push({ kind: 'error', message: `Cannot take ${spec ? `${spec.material} x${spec.amount}` : arg}` });
            stopped = true;
            return;
          }
          curInv[spec.material] = (curInv[spec.material] ?? 0) - spec.amount;
          if (curInv[spec.material] <= 0) delete curInv[spec.material];
          logs.push({ kind: 'state', message: `take_item ${spec.material} x${spec.amount}` });
          break;
        }
        case 'give_item': {
          const spec = parseItemSpec(resolveScope(arg, true));
          if (spec) {
            curInv[spec.material] = (curInv[spec.material] ?? 0) + spec.amount;
            logs.push({ kind: 'state', message: `give_item ${spec.material} x${spec.amount}` });
          }
          break;
        }
        case 'set_state': {
          const eq = arg.indexOf('=');
          if (eq > 0) {
            const k = arg.slice(0, eq).trim();
            const vRaw = resolveScope(arg.slice(eq + 1));
            let parsed: unknown = vRaw;
            if (vRaw === 'true') parsed = true;
            else if (vRaw === 'false') parsed = false;
            else if (/^-?\d+$/.test(vRaw.trim())) parsed = parseInt(vRaw.trim(), 10);
            else if (/^-?\d+\.\d+$/.test(vRaw.trim())) parsed = parseFloat(vRaw.trim());
            nextState[k] = parsed;
            logs.push({ kind: 'state', message: `set_state ${k} = ${JSON.stringify(parsed)}` });
          }
          break;
        }
        case 'toggle_state': {
          const k = resolveScope(arg).trim();
          if (k) {
            const next = !isTruthy(nextState[k]);
            nextState[k] = next;
            logs.push({ kind: 'state', message: `toggle_state ${k} → ${next}` });
          }
          break;
        }
        case 'clear_state': {
          const k = resolveScope(arg).trim();
          if (k) {
            delete nextState[k];
            logs.push({ kind: 'state', message: `clear_state ${k}` });
          }
          break;
        }
        case 'step_state': {
          const parts = resolveScope(arg).split(':');
          if (parts.length >= 2) {
            const k = parts[0].trim();
            const delta = Number(parts[1].trim());
            if (k && Number.isFinite(delta)) {
              const curRaw = nextState[k];
              const curNum =
                typeof curRaw === 'number' && Number.isFinite(curRaw)
                  ? curRaw
                  : curRaw != null && !Number.isNaN(Number(curRaw))
                    ? Number(curRaw)
                    : 0;
              let minVal = parts.length >= 3 && parts[2].trim() !== '' ? Number(parts[2].trim()) : null;
              let maxVal = parts.length >= 4 && parts[3].trim() !== '' ? Number(parts[3].trim()) : null;
              if (minVal !== null && !Number.isFinite(minVal)) minVal = null;
              if (maxVal !== null && !Number.isFinite(maxVal)) maxVal = null;
              if (minVal !== null && maxVal !== null && minVal > maxVal) {
                const tmp = minVal;
                minVal = maxVal;
                maxVal = tmp;
              }
              let next = curNum + delta;
              if (minVal !== null) next = Math.max(minVal, next);
              if (maxVal !== null) next = Math.min(maxVal, next);
              const allInt =
                isWhole(curNum) &&
                isWhole(delta) &&
                (minVal === null || isWhole(minVal)) &&
                (maxVal === null || isWhole(maxVal));
              nextState[k] = allInt ? Math.round(next) : Number(next.toFixed(6));
              logs.push({ kind: 'state', message: `step_state ${k} → ${nextState[k]}` });
            }
          }
          break;
        }
        case 'set_viewport': {
          const vp = resolveScope(arg).trim().toLowerCase();
          if (vp === 'compact' || vp === 'wide') {
            nextViewport = vp;
            nextState.viewport = vp;
            logs.push({ kind: 'state', message: `set_viewport → ${vp}` });
          }
          break;
        }
        case 'set_theme': {
          const tid = resolveScope(arg).trim().toLowerCase();
          const found = lookupTheme(tid, ctx.customThemes);
          if (found) {
            nextPlayerThemeId = found.id;
            if (!ctx.menuThemeLocked) {
              nextState.theme = found.id;
            }
            logs.push({ kind: 'state', message: `set_theme → ${found.displayName} (${found.id})` });
          }
          break;
        }
        case 'open_menu':
        case 'open': {
          const target = resolveScope(arg).trim().toLowerCase();
          if (target) {
            navigate = { kind: 'open', menuId: target };
            logs.push({ kind: 'nav', message: `open_menu → ${target}` });
          }
          stopped = true;
          return;
        }
        case 'push_menu':
        case 'push': {
          const target = resolveScope(arg, true).trim().toLowerCase();
          if (target) {
            navigate = { kind: 'push', menuId: target };
            logs.push({ kind: 'nav', message: `push_menu → ${target}` });
          }
          stopped = true;
          return;
        }
        case 'sound': {
          const s = resolveScope(arg, true).trim();
          if (s && s.toLowerCase() !== 'none') logs.push({ kind: 'sound', message: `♪ ${s}` });
          break;
        }
        case 'msg':
        case 'message': {
          const m = stripMiniMessage(resolveScope(arg, true));
          chatMessages.push(m);
          logs.push({ kind: 'chat', message: m });
          break;
        }
        case 'actionbar': {
          const m = stripMiniMessage(resolveScope(arg, true));
          actionbar = m;
          logs.push({ kind: 'actionbar', message: m });
          break;
        }
        case 'command':
        case 'cmd':
        case 'player_cmd': {
          const c = resolveScope(arg);
          logs.push({ kind: 'command', message: `/${c}` });
          break;
        }
        case 'console':
        case 'console_cmd': {
          const c = resolveScope(arg);
          logs.push({ kind: 'console', message: c });
          break;
        }
        case 'callback': {
          const cb = resolveScope(arg);
          logs.push({ kind: 'callback', message: `callback:${cb}` });
          break;
        }
        case 'toast': {
          const spec = stripMiniMessage(resolveScope(arg, true).trim());
          logs.push({ kind: 'native', message: `Toast: ${spec}` });
          break;
        }
        case 'delay': {
          const rawDelay = arg.trim();
          const cIdx = rawDelay.indexOf(':');
          if (cIdx > 0 && cIdx < rawDelay.length - 1) {
            const ticks = resolveScope(rawDelay.slice(0, cIdx), true).trim();
            const sub = rawDelay.slice(cIdx + 1).trim();
            logs.push({ kind: 'action', message: `delay(${ticks}t) → ${sub}` });
            if (sub) runSteps(splitSubActions(sub), depth + 1);
          }
          break;
        }
        case 'server': {
          const srv = resolveScope(arg, true).trim();
          logs.push({ kind: 'nav', message: `server → ${srv}` });
          break;
        }
        case 'title': {
          const t = stripMiniMessage(resolveScope(arg, true).trim());
          logs.push({ kind: 'native', message: `Title: ${t}` });
          break;
        }
        case 'confirm': {
          const rawConf = resolveScope(arg, true).trim();
          logs.push({ kind: 'nav', message: `confirm dialog → ${rawConf}` });
          break;
        }
        case 'teleport': {
          const dest = resolveScope(arg, true).trim();
          logs.push({ kind: 'action', message: `teleport → ${dest}` });
          break;
        }
        case 'slot_interact': {
          const parts = resolveScope(arg, true).split('|');
          const target = (parts[0] ?? '').trim();
          const slot = (parts[1] ?? '0').trim();
          const mode = (parts[2] ?? 'swap').trim();
          logs.push({ kind: 'state', message: `slot_interact ${mode} on ${target}[${slot}]` });
          break;
        }
        case 'set_locale': {
          const loc = normalizeLocale(resolveScope(arg, true));
          nextState.locale = loc;
          logs.push({ kind: 'state', message: `set_locale → ${loc}` });
          break;
        }
        default: {
          logs.push({ kind: 'action', message: resolveScope(seg) });
          break;
        }
      }
    }
  };

  runSteps(rawAction.split(';'), 0);

  return {
    nextState,
    nextViewport,
    nextPlayerThemeId,
    nextBalance: hasBalanceTracking ? curBalance : undefined,
    nextInventory: hasInvTracking ? curInv : undefined,
    closed,
    navigate,
    actionbar,
    chatMessages,
    logs,
  };
}
