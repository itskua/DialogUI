import type { LiveMockContext, StateMap } from './types';

export const LANG_MAP_STATE_KEY = '__dialogui_lang_map';
export const DATASOURCE_MOCK_STATE_KEY = '__dialogui_mock_ctx';

export const DEFAULT_MOCK_LANG: Record<string, Record<string, string>> = {
  en_us: {
    'common.close': 'Close',
    'common.back': 'Back',
    'common.confirm': 'Confirm',
    'common.cancel': 'Cancel',
    'shop.title': 'Item Shop',
    'shop.buy': 'Buy Now',
    'welcome.greeting': 'Welcome back!',
  },
  es_es: {
    'common.close': 'Cerrar',
    'common.back': 'Volver',
    'common.confirm': 'Confirmar',
    'common.cancel': 'Cancelar',
    'shop.title': 'Tienda de Objetos',
    'shop.buy': 'Comprar',
    'welcome.greeting': 'Bienvenido de nuevo!',
  },
  fr_fr: {
    'common.close': 'Fermer',
    'common.back': 'Retour',
    'common.confirm': 'Confirmer',
    'common.cancel': 'Annuler',
    'shop.title': 'Boutique',
    'shop.buy': 'Acheter',
    'welcome.greeting': 'Bon retour!',
  },
  de_de: {
    'common.close': 'Schliessen',
    'common.back': 'Zurueck',
    'common.confirm': 'Bestaetigen',
    'common.cancel': 'Abbrechen',
    'shop.title': 'Gegenstandsladen',
    'shop.buy': 'Kaufen',
    'welcome.greeting': 'Willkommen zurueck!',
  },
};

export function normalizeLocale(raw: string | null | undefined): string {
  if (!raw || !raw.trim()) return 'en_us';
  return raw.trim().toLowerCase().replace(/-/g, '_');
}

export function resolveLangValue(
  bundles: Record<string, Record<string, string>> | undefined,
  localeRaw: string | null | undefined,
  key: string
): string | undefined {
  if (!bundles || !key) return undefined;
  const loc = normalizeLocale(localeRaw);
  const exact = bundles[loc];
  if (exact && key in exact) return exact[key];
  const under = loc.indexOf('_');
  if (under > 0) {
    const base = loc.slice(0, under);
    if (bundles[base] && key in bundles[base]) return bundles[base][key];
    for (const [k, map] of Object.entries(bundles)) {
      if (k.startsWith(`${base}_`) && key in map) return map[key];
    }
  }
  const fallback = bundles.en_us;
  if (fallback && key in fallback) return fallback[key];
  return undefined;
}

export function lookupStateOrLang(state: StateMap | null | undefined, key: string): unknown {
  if (!state || !key) return undefined;
  if (state[key] !== undefined) return state[key];
  if (key.startsWith('lang.')) {
    const subKey = key.slice(5);
    const bundles = state[LANG_MAP_STATE_KEY] as Record<string, Record<string, string>> | undefined;
    const loc = typeof state.locale === 'string' ? state.locale : 'en_us';
    return resolveLangValue(bundles, loc, subKey);
  }
  return undefined;
}

const CUSTOM_ITEM_PREFIXES = new Set(['nexo', 'ia', 'itemsadder', 'oraxen', 'craftengine']);

export function isCustomItemSpec(raw: string | null | undefined): boolean {
  if (!raw) return false;
  const idx = raw.indexOf(':');
  if (idx <= 0 || idx >= raw.length - 1) return false;
  return CUSTOM_ITEM_PREFIXES.has(raw.slice(0, idx).trim().toLowerCase());
}

export function normalizeCustomItemSpec(raw: string): string {
  const s = raw.trim();
  const idx = s.indexOf(':');
  if (idx <= 0 || idx >= s.length - 1) return s.toLowerCase();
  let pfx = s.slice(0, idx).trim().toLowerCase();
  if (pfx === 'itemsadder') pfx = 'ia';
  return `${pfx}:${s.slice(idx + 1).trim()}`;
}

export function prettyCustomItemName(spec: string): string {
  let tail = spec.trim();
  const lastColon = tail.lastIndexOf(':');
  if (lastColon >= 0 && lastColon < tail.length - 1) tail = tail.slice(lastColon + 1);
  const lastSlash = tail.lastIndexOf('/');
  if (lastSlash >= 0 && lastSlash < tail.length - 1) tail = tail.slice(lastSlash + 1);
  const res = tail
    .split(/[_-]+/)
    .filter(Boolean)
    .map((w) => w.charAt(0).toUpperCase() + w.slice(1))
    .join(' ');
  return res || 'Custom Item';
}

export function resolveMockDataSource(
  sourceSpec: string,
  state: StateMap
): Record<string, unknown>[] {
  const trimmed = sourceSpec.trim();
  if (!trimmed) return [];
  const colon = trimmed.indexOf(':');
  const id = (colon > 0 ? trimmed.slice(0, colon) : trimmed).trim().toLowerCase();
  const arg = colon > 0 && colon < trimmed.length - 1 ? trimmed.slice(colon + 1).trim() : '';

  const customSources = state.__datasources as Record<string, Record<string, unknown>[]> | undefined;
  if (customSources) {
    if (trimmed in customSources) return customSources[trimmed];
    if (id in customSources) return customSources[id];
  }

  const mock = state[DATASOURCE_MOCK_STATE_KEY] as LiveMockContext | undefined;
  const playerName = String(state.player ?? mock?.player ?? 'Kowa');
  const worldName = String(state.world ?? mock?.world ?? 'world');
  const ping = Number(state.ping ?? mock?.ping ?? 24);

  switch (id) {
    case 'online_players':
      return [
        { id: playerName, name: playerName, label: playerName, world: worldName, ping, health: 20, subtitle: `${worldName} • ${ping}ms`, badge: `${ping}ms` },
        { id: 'Alex', name: 'Alex', label: 'Alex', world: 'world_nether', ping: 42, health: 18, subtitle: 'world_nether • 42ms', badge: '42ms' },
        { id: 'Steve', name: 'Steve', label: 'Steve', world: 'world', ping: 19, health: 20, subtitle: 'world • 19ms', badge: '19ms' },
      ];
    case 'worlds':
      return [
        { id: 'world', name: 'world', label: 'world', environment: 'NORMAL', players: 12, subtitle: 'NORMAL • 12 online', badge: '12' },
        { id: 'world_nether', name: 'world_nether', label: 'world_nether', environment: 'NETHER', players: 4, subtitle: 'NETHER • 4 online', badge: '4' },
        { id: 'world_the_end', name: 'world_the_end', label: 'world_the_end', environment: 'THE_END', players: 2, subtitle: 'THE_END • 2 online', badge: '2' },
      ];
    case 'player_inventory': {
      const rows: Record<string, unknown>[] = [];
      const invStr = mock?.inventory ?? 'diamond:16, emerald:32, golden_apple:4';
      const parsed: { material: string; amount: number }[] = [];
      for (const part of invStr.split(',')) {
        const t = part.trim();
        if (!t) continue;
        const lc = t.lastIndexOf(':');
        if (lc > 0 && /^\d+$/.test(t.slice(lc + 1).trim())) {
          parsed.push({ material: t.slice(0, lc).trim(), amount: parseInt(t.slice(lc + 1).trim(), 10) });
        } else {
          parsed.push({ material: t, amount: 1 });
        }
      }
      for (let i = 0; i < 36; i++) {
        const it = parsed[i];
        if (it) {
          rows.push({
            slot: i,
            id: String(i),
            vault: 'player_inventory',
            empty: false,
            material: it.material,
            amount: it.amount,
            name: prettyCustomItemName(it.material),
            label: prettyCustomItemName(it.material),
            badge: it.amount > 1 ? `x${it.amount}` : '',
          });
        } else {
          rows.push({ slot: i, id: String(i), vault: 'player_inventory', empty: true, material: 'air', amount: 0, name: '', label: 'Empty' });
        }
      }
      return rows;
    }
    case 'ender_chest':
    case 'storage': {
      const vaultName = id === 'storage' ? `storage:${arg || 'default'}` : 'ender_chest';
      const rows: Record<string, unknown>[] = [];
      for (let i = 0; i < 27; i++) {
        if (i === 0) {
          rows.push({ slot: 0, id: '0', vault: vaultName, empty: false, material: 'diamond', amount: 8, name: 'Diamond', label: 'Diamond', badge: 'x8' });
        } else if (i === 1) {
          rows.push({ slot: 1, id: '1', vault: vaultName, empty: false, material: 'netherite_ingot', amount: 2, name: 'Netherite Ingot', label: 'Netherite Ingot', badge: 'x2' });
        } else {
          rows.push({ slot: i, id: String(i), vault: vaultName, empty: true, material: 'air', amount: 0, name: '', label: 'Empty' });
        }
      }
      return rows;
    }
    default:
      return [];
  }
}
