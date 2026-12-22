import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type {
  ActionLogEntry,
  CompiledFrame,
  HitRegion,
  LiveMockContext,
  PixelBuffer,
  StateMap,
  ThemePalette,
  ViewportId,
} from './engine/types';
import {
  executeActionChain,
  formatMockInventory,
  formatMoney,
  parseMockInventory,
} from './engine/actions';
import { makePapiResolver } from './engine/placeholders';
import { DATASOURCE_MOCK_STATE_KEY, DEFAULT_MOCK_LANG, LANG_MAP_STATE_KEY } from './engine/dataSources';
import { parsePartialFile, type TemplateMap } from './engine/partials';
import { SpriteAtlas } from './engine/sprites';
import { BUILT_IN_THEMES, parseCustomThemeYaml } from './engine/themes';
import { YamlMenu } from './engine/yamlMenu';
import { compileBedrockJsonUi } from './engine/bedrockJsonUi';
import {
  BUNDLED_ASSETS,
  decodeDataUrlToPixelBuffer,
  decodeFileToPixelBuffer,
  EXAMPLE_MENUS,
} from './data/repoAssets';
import {
  clearVanillaPackCache,
  fetchMojangManifest,
  fetchVanillaAssetsFromMojang,
  hydrateVanillaPack,
  loadVanillaAssetsFromZipBytes,
  loadVanillaPackFromCache,
  type MojangVersionEntry,
  type VanillaAssetPack,
  type VanillaLoadProgress,
} from './data/vanillaAssets';
import { Toolbar } from './components/Toolbar';
import { YamlEditor } from './components/YamlEditor';
import { PreviewStage, type BackdropMode } from './components/PreviewStage';
import { InspectorDrawer, type InspectorTab } from './components/InspectorDrawer';
import { ThemeBuilderModal } from './components/ThemeBuilderModal';
import { LiveBridgePopover, type BridgeStatus } from './components/LiveBridgePopover';
import { FlowGraphView } from './components/FlowGraphView';
import type { FlowMenuSource } from './engine/flowGraph';
import {
  pickAndScanLocalFolder,
  saveLocalMenuFile,
  type LocalFolderMenuFile,
} from './utils/localFolderSync';
import yaml from 'js-yaml';
import {
  extractEditableElements,
  patchElementGeometry,
  type EditableElementNode,
} from './engine/visualBuilder';

interface NavHistoryItem {
  menuId: string;
  yamlText: string;
  state: StateMap;
  tick: number;
}

const DEFAULT_MOCK: LiveMockContext = {
  player: 'Kowa',
  ping: 24,
  online: 42,
  world: 'world',
  x: 128,
  y: 64,
  z: -256,
  biome: 'plains',
  facing: 'NE',
  balance: 1250,
  permissions: 'dialogui.vip, shop.buy',
  inventory: 'diamond:16, emerald:32, golden_apple:4',
  locale: 'en_us',
  lang: DEFAULT_MOCK_LANG,
  equipment: {
    mainhand: { material: 'netherite_sword', amount: 1, name: 'Astral Edge', lore: ['Sharpness V', '+12 Attack'], durability: 0.82 },
    offhand: { material: 'shield', amount: 1, name: 'Aegis Ward', lore: ['Unbreaking III'], durability: 0.64 },
    helmet: { material: 'diamond_helmet', amount: 1, name: 'Crown of Dawn', durability: 0.91 },
    chestplate: { material: 'diamond_chestplate', amount: 1, durability: 0.45 },
    leggings: { material: 'diamond_leggings', amount: 1, durability: 0.78 },
    boots: { material: 'diamond_boots', amount: 1, durability: 0.18 },
  },
  papi: {
    player_health: '20',
    player_level: '30',
    vault_eco_balance: '1250',
  },
};

function persistStorageKey(menuId: string): string {
  return `dialogui:persist:${menuId.trim().toLowerCase()}`;
}

function loadPersistedBrowserState(menuId: string, persistKeys: string[]): StateMap {
  if (!persistKeys.length) return {};
  try {
    const raw = window.localStorage.getItem(persistStorageKey(menuId));
    if (!raw) return {};
    const parsed = JSON.parse(raw) as Record<string, unknown>;
    const out: StateMap = {};
    for (const k of persistKeys) {
      if (k in parsed && parsed[k] !== undefined) out[k] = parsed[k];
    }
    return out;
  } catch {
    return {};
  }
}

function savePersistedBrowserState(menuId: string, persistKeys: string[], state: StateMap): void {
  if (!persistKeys.length) return;
  try {
    const subset: StateMap = {};
    for (const k of persistKeys) {
      if (state[k] !== undefined) subset[k] = state[k];
    }
    window.localStorage.setItem(persistStorageKey(menuId), JSON.stringify(subset));
  } catch {
    // ignore storage quota errors
  }
}

function encodeSharePayload(payload: { yaml: string; vp: ViewportId; theme: string | null }): string {
  const bytes = new TextEncoder().encode(JSON.stringify(payload));
  let bin = '';
  for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
  return btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

function decodeSharePayload(hash: string): { yaml: string; vp?: ViewportId; theme?: string | null } | null {
  try {
    const clean = hash.replace(/^#share=/, '').trim();
    if (!clean) return null;
    const b64 = clean.replace(/-/g, '+').replace(/_/g, '/');
    const bin = atob(b64);
    const bytes = new Uint8Array(bin.length);
    for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
    const parsed = JSON.parse(new TextDecoder().decode(bytes));
    if (parsed && typeof parsed.yaml === 'string') return parsed;
  } catch {
    return null;
  }
  return null;
}

export const App: React.FC = () => {
  const initialExample = EXAMPLE_MENUS[0] ?? {
    id: 'welcome',
    label: 'Welcome',
    category: 'Showcases' as const,
    filename: 'welcome.yml',
    yaml: '',
  };

  const [activeMenuId, setActiveMenuId] = useState<string>(initialExample.id);
  const [yamlText, setYamlText] = useState<string>(initialExample.yaml);
  const [viewport, setViewport] = useState<ViewportId>('compact');
  const [playerThemeId, setPlayerThemeId] = useState<string | null>(null);
  const [scale, setScale] = useState<number>(2);
  const [fitMode, setFitMode] = useState<boolean>(true);
  const [wireframe, setWireframe] = useState<boolean>(false);
  const [bedrockMode, setBedrockMode] = useState<boolean>(false);
  const [backdrop, setBackdrop] = useState<BackdropMode>('minecraft');
  const [playing, setPlaying] = useState<boolean>(true);
  const [tick, setTick] = useState<number>(0);
  const [closed, setClosed] = useState<boolean>(false);
  const [waitingForResponse, setWaitingForResponse] = useState<boolean>(false);
  const [sessionState, setSessionState] = useState<StateMap>({});
  const [inputValues, setInputValues] = useState<Record<string, string>>({});
  const [mockContext, setMockContext] = useState<LiveMockContext>(DEFAULT_MOCK);
  const [navStack, setNavStack] = useState<NavHistoryItem[]>([]);
  const [inspectorOpen, setInspectorOpen] = useState<boolean>(true);
  const [inspectorTab, setInspectorTab] = useState<InspectorTab>('console');
  const [logs, setLogs] = useState<ActionLogEntry[]>([]);
  const [actionbarText, setActionbarText] = useState<string | null>(null);
  const [chatBanner, setChatBanner] = useState<string | null>(null);
  const [copiedShare, setCopiedShare] = useState<boolean>(false);

  // Phase 6: Visual Builder, Theme Builder, and Live Dev Bridge
  const [builderMode, setBuilderMode] = useState<boolean>(false);
  const [snapGrid, setSnapGrid] = useState<number>(4);
  const [selectedElementId, setSelectedElementId] = useState<string | null>(null);
  const [highlightRange, setHighlightRange] = useState<{ from: number; to: number } | null>(null);
  const [themeBuilderOpen, setThemeBuilderOpen] = useState<boolean>(false);
  const [bridgeOpen, setBridgeOpen] = useState<boolean>(false);
  const [bridgeUrl, setBridgeUrl] = useState<string>('');
  const [bridgeStatus, setBridgeStatus] = useState<BridgeStatus>('disconnected');
  const [bridgeAutoPush, setBridgeAutoPush] = useState<boolean>(true);
  const [bridgeSaveDisk, setBridgeSaveDisk] = useState<boolean>(false);
  const [bridgeLastAck, setBridgeLastAck] = useState<string | null>(null);
  const wsRef = useRef<WebSocket | null>(null);

  // Phase 5.3: Screen Flow Graph & Local Folder Sync
  const [flowView, setFlowView] = useState<boolean>(false);
  const [localFolderName, setLocalFolderName] = useState<string | null>(null);
  const [localMenus, setLocalMenus] = useState<Map<string, LocalFolderMenuFile>>(() => new Map());

  // Decoded PNG assets
  const [microCapsBuf, setMicroCapsBuf] = useState<PixelBuffer | null>(null);
  const [microIconsBuf, setMicroIconsBuf] = useState<PixelBuffer | null>(null);
  const [customAsciiBuf, setCustomAsciiBuf] = useState<PixelBuffer | null>(null);
  const [vanillaPack, setVanillaPack] = useState<VanillaAssetPack | null>(null);
  const [vanillaProgress, setVanillaProgress] = useState<VanillaLoadProgress | null>(null);
  const [mojangVersions, setMojangVersions] = useState<MojangVersionEntry[]>([]);
  const [selectedMcVersion, setSelectedMcVersion] = useState<string>('');
  const [assetRevision, setAssetRevision] = useState<number>(0);
  const [customSprites, setCustomSprites] = useState<Map<string, PixelBuffer>>(() => new Map());
  const [customThemes, setCustomThemes] = useState<Map<string, ThemePalette>>(() => new Map());
  const [customPartials, setCustomPartials] = useState<TemplateMap>(() => new Map());

  const logCounterRef = useRef(1);
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const vanillaPackRef = useRef<VanillaAssetPack | null>(null);
  const cooldownsRef = useRef<Map<string, number>>(new Map());

  const installVanillaPack = useCallback((next: VanillaAssetPack | null) => {
    const prev = vanillaPackRef.current;
    vanillaPackRef.current = next;
    setVanillaPack(next);
    setAssetRevision((r) => r + 1);
    if (prev && prev !== next) {
      prev.dispose();
    }
  }, []);

  useEffect(() => {
    return () => {
      vanillaPackRef.current?.dispose();
    };
  }, []);

  // Auto-restore cached Vanilla Minecraft assets from IndexedDB on mount
  useEffect(() => {
    let cancelled = false;
    loadVanillaPackFromCache()
      .then(async (stored) => {
        if (!stored || cancelled) return;
        const hydrated = await hydrateVanillaPack(stored);
        if (cancelled) {
          hydrated.dispose();
          return;
        }
        installVanillaPack(hydrated);
        setSelectedMcVersion((cur) => cur || hydrated.version);
      })
      .catch(() => {});
    return () => {
      cancelled = true;
    };
  }, [installVanillaPack]);

  // Lazily populate release versions from Mojang's version_manifest_v2.json when Assets tab opens
  useEffect(() => {
    if (!inspectorOpen || inspectorTab !== 'assets' || mojangVersions.length > 0) return;
    let cancelled = false;
    fetchMojangManifest()
      .then((manifest) => {
        if (cancelled) return;
        const releases = manifest.versions.filter((v) => v.type === 'release').slice(0, 20);
        setMojangVersions(releases);
        setSelectedMcVersion((cur) => cur || manifest.latestRelease || releases[0]?.id || '');
      })
      .catch(() => {});
    return () => {
      cancelled = true;
    };
  }, [inspectorOpen, inspectorTab, mojangVersions.length]);

  // Decode bundled PNG resources on mount
  useEffect(() => {
    let cancelled = false;
    if (BUNDLED_ASSETS.microCaps) {
      decodeDataUrlToPixelBuffer(BUNDLED_ASSETS.microCaps)
        .then((buf) => {
          if (!cancelled) setMicroCapsBuf(buf);
        })
        .catch(() => {});
    }
    if (BUNDLED_ASSETS.microIcons) {
      decodeDataUrlToPixelBuffer(BUNDLED_ASSETS.microIcons)
        .then((buf) => {
          if (!cancelled) setMicroIconsBuf(buf);
        })
        .catch(() => {});
    }
    return () => {
      cancelled = true;
    };
  }, []);

  // Load shared menu from URL hash on initial mount
  useEffect(() => {
    if (window.location.hash.startsWith('#share=')) {
      const shared = decodeSharePayload(window.location.hash);
      if (shared) {
        setYamlText(shared.yaml);
        if (shared.vp === 'compact' || shared.vp === 'wide') setViewport(shared.vp);
        if (shared.theme) setPlayerThemeId(shared.theme);
      }
    }
  }, []);

  const appendLogs = useCallback(
    (entries: { kind: ActionLogEntry['kind']; message: string }[]) => {
      if (entries.length === 0) return;
      const ts = new Date().toLocaleTimeString([], { hour12: false, hour: '2-digit', minute: '2-digit', second: '2-digit' });
      setLogs((prev) => {
        const next = [
          ...entries.map((e) => ({ id: logCounterRef.current++, timestamp: ts, kind: e.kind, message: e.message })),
          ...prev,
        ];
        return next.slice(0, 120);
      });
    },
    []
  );

  // Parse active YAML menu
  const parsedResult = useMemo<{ menu: YamlMenu | null; error: string | null }>(() => {
    try {
      const menu = YamlMenu.parse(yamlText, activeMenuId, customPartials);
      return { menu, error: null };
    } catch (err) {
      return { menu: null, error: err instanceof Error ? err.message : String(err) };
    }
  }, [yamlText, activeMenuId, customPartials]);

  const activeMenu = parsedResult.menu;
  const parseError = parsedResult.error;

  // Registry of all official example menus for dialog_list external titles and open_menu/push_menu
  const exampleRegistry = useMemo(() => {
    const map = new Map<string, { entry: (typeof EXAMPLE_MENUS)[number]; menu: YamlMenu | null }>();
    for (const ex of EXAMPLE_MENUS) {
      let m: YamlMenu | null = null;
      try {
        m = YamlMenu.parse(ex.yaml, ex.id, customPartials);
      } catch {
        m = null;
      }
      map.set(ex.id, { entry: ex, menu: m });
      if (m && m.id !== ex.id) map.set(m.id, { entry: ex, menu: m });
    }
    return map;
  }, [customPartials]);

  // Seed state-defaults + persisted localStorage keys when switching menu ID
  const lastSeededKeyRef = useRef<string>('');
  useEffect(() => {
    if (!activeMenu) return;
    const seedKey = `${activeMenuId}::${activeMenu.id}`;
    if (lastSeededKeyRef.current !== seedKey) {
      lastSeededKeyRef.current = seedKey;
      const persisted = loadPersistedBrowserState(activeMenu.id, activeMenu.persistKeys);
      setSessionState({ ...activeMenu.stateDefaults, ...persisted });
      setTick(0);
      setClosed(false);
    }
  }, [activeMenu, activeMenuId]);

  // Persist designated persist-keys to localStorage whenever sessionState updates
  useEffect(() => {
    if (!activeMenu || activeMenu.persistKeys.length === 0) return;
    savePersistedBrowserState(activeMenu.id, activeMenu.persistKeys, sessionState);
  }, [activeMenu, sessionState]);

  // Live tick timer for refresh-ticks and opening enter-ticks reveals
  const hasAnimation = Boolean(activeMenu && (activeMenu.refreshTicks > 0 || activeMenu.enterDurationTicks > 0));
  useEffect(() => {
    if (!playing || !activeMenu || closed) return;
    const isEnterPhase = activeMenu.enterDurationTicks > 0 && tick < activeMenu.enterDurationTicks;
    if (!isEnterPhase && activeMenu.refreshTicks <= 0) return;
    const intervalTicks = isEnterPhase ? Math.max(2, activeMenu.enterTicks || 2) : Math.max(5, activeMenu.refreshTicks);
    const ms = intervalTicks * 50; // 20 Minecraft ticks per second
    const timer = window.setInterval(() => {
      setTick((prev) => {
        if (activeMenu.refreshTicks <= 0 && activeMenu.enterDurationTicks > 0 && prev >= activeMenu.enterDurationTicks) {
          return prev;
        }
        return prev + 1;
      });
    }, ms);
    return () => window.clearInterval(timer);
  }, [playing, activeMenu, closed, tick]);

  const papiResolver = useMemo(() => makePapiResolver(mockContext), [mockContext]);

  // Compile active frame
  const compiledFrame: CompiledFrame | null = useMemo(() => {
    if (!activeMenu) return null;
    const atlas = new SpriteAtlas(microIconsBuf);
    for (const [id, buf] of customSprites.entries()) {
      atlas.register(id, buf);
    }
    const mockBal = mockContext.balance ?? 1250;
    const mergedState: StateMap = {
      ...activeMenu.stateDefaults,
      balance: mockBal,
      balance_formatted: formatMoney(mockBal),
      __equipment: mockContext.equipment,
      [LANG_MAP_STATE_KEY]: mockContext.lang ?? DEFAULT_MOCK_LANG,
      [DATASOURCE_MOCK_STATE_KEY]: mockContext,
      locale: mockContext.locale ?? 'en_us',
      ...sessionState,
      player: sessionState.player ?? mockContext.player,
      ping: mockContext.ping,
      online: mockContext.online,
      world: mockContext.world,
      x: mockContext.x,
      y: mockContext.y,
      z: mockContext.z,
      biome: mockContext.biome,
      facing: mockContext.facing,
      tick,
      viewport,
    };
    try {
      return activeMenu.render(atlas, mergedState, {
        viewport,
        tick,
        debugWireframe: wireframe,
        papi: papiResolver,
        customThemes,
        playerThemeId,
      });
    } catch {
      return null;
    }
  }, [
    activeMenu,
    microIconsBuf,
    customSprites,
    sessionState,
    mockContext,
    tick,
    viewport,
    wireframe,
    papiResolver,
    customThemes,
    playerThemeId,
  ]);

  // Keep native input initial values initialized when frame inputs change
  useEffect(() => {
    if (!compiledFrame) return;
    setInputValues((prev) => {
      let changed = false;
      const next = { ...prev };
      for (const inp of compiledFrame.inputs) {
        if (next[inp.key] !== undefined) continue;
        changed = true;
        if (inp.kind === 'text') next[inp.key] = inp.initial;
        else if (inp.kind === 'range') {
          const mid = (inp.start + inp.end) / 2;
          const v = inp.initial ?? mid;
          next[inp.key] = Math.abs(v - Math.round(v)) < 1e-6 ? String(Math.round(v)) : String(v);
        } else if (inp.kind === 'boolean') next[inp.key] = inp.initial ? inp.onTrue : inp.onFalse;
        else if (inp.kind === 'select') {
          const defOpt = inp.options.find((o) => o.initial) ?? inp.options[0];
          next[inp.key] = defOpt?.id ?? '';
        }
      }
      return changed ? next : prev;
    });
  }, [compiledFrame]);

  const allThemes = useMemo(() => {
    const map = new Map<string, ThemePalette>();
    for (const t of BUILT_IN_THEMES) map.set(t.id, t);
    for (const [id, t] of customThemes.entries()) map.set(id, t);
    return Array.from(map.values());
  }, [customThemes]);

  const activeExample = EXAMPLE_MENUS.find((e) => e.id === activeMenuId);
  const isDirty = Boolean(
    activeExample && activeExample.yaml.replace(/\r\n/g, '\n') !== yamlText.replace(/\r\n/g, '\n')
  );

  const openMenuById = useCallback(
    (targetId: string, pushHistory: boolean) => {
      const cleanId = targetId.trim().toLowerCase();
      const found = exampleRegistry.get(cleanId);
      if (!found) {
        appendLogs([{ kind: 'error', message: `Menu '${cleanId}' not found in loaded examples` }]);
        return;
      }
      if (pushHistory) {
        setNavStack((prev) =>
          [...prev, { menuId: activeMenuId, yamlText, state: { ...sessionState }, tick }].slice(-16)
        );
      }
      setActiveMenuId(found.entry.id);
      setYamlText(found.entry.yaml);
      setSessionState(found.menu ? { ...found.menu.stateDefaults } : {});
      setInputValues({});
      setTick(0);
      setClosed(false);
    },
    [exampleRegistry, activeMenuId, yamlText, sessionState, tick, appendLogs]
  );

  const handleBack = useCallback(() => {
    setNavStack((prev) => {
      if (prev.length === 0) {
        setClosed(true);
        return prev;
      }
      const last = prev[prev.length - 1];
      setActiveMenuId(last.menuId);
      setYamlText(last.yamlText);
      setSessionState(last.state);
      setTick(last.tick);
      setClosed(false);
      return prev.slice(0, -1);
    });
  }, []);

  const flashBanner = useCallback((setter: React.Dispatch<React.SetStateAction<string | null>>, msg: string) => {
    setter(msg);
    window.setTimeout(() => {
      setter((cur) => (cur === msg ? null : cur));
    }, 3200);
  }, []);

  const handleAction = useCallback(
    (actionId: string, fromNativeButton = false) => {
      if (!actionId || actionId === 'noop') return;
      const trimmed = actionId.trim();
      const lower = trimmed.toLowerCase();

      const applyAfterAction = (didClose: boolean, didNavigate: boolean) => {
        if (!fromNativeButton || didClose || didNavigate || !compiledFrame) return;
        if (compiledFrame.afterAction === 'close') {
          setClosed(true);
        } else if (compiledFrame.afterAction === 'wait_for_response') {
          setWaitingForResponse(true);
        }
      };

      if (lower.startsWith('open_url:')) {
        const url = trimmed.slice(9);
        appendLogs([{ kind: 'native', message: `open_url → ${url}` }]);
        flashBanner(setChatBanner, `Client open_url: ${url}`);
        applyAfterAction(false, false);
        return;
      }
      if (lower.startsWith('copy:')) {
        const txt = trimmed.slice(5);
        navigator.clipboard?.writeText(txt);
        appendLogs([{ kind: 'native', message: `copy_to_clipboard → ${txt}` }]);
        flashBanner(setActionbarText, `Copied: ${txt}`);
        applyAfterAction(false, false);
        return;
      }
      if (lower.startsWith('suggest:')) {
        const cmd = trimmed.slice(8);
        appendLogs([{ kind: 'native', message: `suggest_command → ${cmd}` }]);
        flashBanner(setChatBanner, `Chat suggested: ${cmd}`);
        applyAfterAction(false, false);
        return;
      }
      if (lower.startsWith('command_template:')) {
        const tpl = trimmed.slice(17).trim();
        const expanded = tpl.replace(/\$\(([A-Za-z0-9_]+)\)/g, (_, k: string) => inputValues[k] ?? '');
        appendLogs([{ kind: 'command', message: `dynamic/run_command → ${expanded}` }]);
        flashBanner(setChatBanner, `Client ran macro command: ${expanded}`);
        applyAfterAction(false, false);
        return;
      }

      const mockPerms = new Set(
        (mockContext.permissions ?? '')
          .split(',')
          .map((s) => s.trim().toLowerCase())
          .filter(Boolean)
      );
      const mockInv = parseMockInventory(mockContext.inventory);
      const res = executeActionChain(trimmed, {
        state: { ...(activeMenu?.stateDefaults ?? {}), ...sessionState },
        inputs: inputValues,
        viewport,
        playerThemeId,
        menuThemeLocked: Boolean(activeMenu?.themeLocked),
        customThemes,
        papi: papiResolver,
        menuId: activeMenu?.id ?? activeMenuId,
        functions: activeMenu?.functions,
        balance: mockContext.balance ?? 1250,
        permissions: mockPerms,
        inventory: mockInv,
        cooldowns: cooldownsRef.current,
      });

      setSessionState(res.nextState);
      if (
        (res.nextBalance !== undefined && res.nextBalance !== (mockContext.balance ?? 1250)) ||
        (res.nextInventory !== undefined && formatMockInventory(res.nextInventory) !== formatMockInventory(mockInv))
      ) {
        setMockContext((prev) => ({
          ...prev,
          balance: res.nextBalance ?? prev.balance,
          inventory: res.nextInventory ? formatMockInventory(res.nextInventory) : prev.inventory,
        }));
      }
      if (res.nextViewport !== viewport) setViewport(res.nextViewport);
      if (res.nextPlayerThemeId !== playerThemeId) setPlayerThemeId(res.nextPlayerThemeId);
      if (res.closed) {
        setClosed(true);
        setWaitingForResponse(false);
      }
      if (res.actionbar) flashBanner(setActionbarText, res.actionbar);
      if (res.chatMessages.length > 0) flashBanner(setChatBanner, res.chatMessages[res.chatMessages.length - 1]);
      appendLogs(res.logs);

      if (res.navigate) {
        setWaitingForResponse(false);
        if (res.navigate.kind === 'back') handleBack();
        else openMenuById(res.navigate.menuId, res.navigate.kind === 'push');
      }
      applyAfterAction(res.closed, Boolean(res.navigate));
    },
    [
      activeMenu,
      activeMenuId,
      compiledFrame,
      sessionState,
      mockContext,
      inputValues,
      viewport,
      playerThemeId,
      customThemes,
      papiResolver,
      appendLogs,
      flashBanner,
      handleBack,
      openMenuById,
    ]
  );

  // Minecraft Escape key simulation respecting DialogBase.canCloseWithEscape
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key !== 'Escape' || !compiledFrame || closed) return;
      const target = e.target as HTMLElement | null;
      if (target && (target.closest('.cm-editor') || target.tagName === 'INPUT' || target.tagName === 'TEXTAREA' || target.tagName === 'SELECT')) {
        return;
      }
      e.preventDefault();
      if (waitingForResponse) {
        setWaitingForResponse(false);
        setClosed(true);
        appendLogs([{ kind: 'native', message: 'Escape closed Waiting for Response screen' }]);
        return;
      }
      if (!compiledFrame.canCloseWithEscape) {
        appendLogs([{ kind: 'native', message: 'Escape blocked (can-close-with-escape: false)' }]);
        flashBanner(setActionbarText, 'Escape disabled by can-close-with-escape: false');
        return;
      }
      if (compiledFrame.dialogType.kind === 'confirmation') {
        handleAction(compiledFrame.dialogType.no.actionId, true);
      } else {
        setClosed(true);
        appendLogs([{ kind: 'native', message: 'Dialog dismissed via Escape key' }]);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [compiledFrame, closed, waitingForResponse, appendLogs, flashBanner, handleAction]);

  const handleHitClick = useCallback(
    (hit: HitRegion) => {
      const ck = hit.click;
      if (ck.kind === 'custom') {
        handleAction(ck.actionId);
      } else if (ck.kind === 'open_url') {
        appendLogs([{ kind: 'native', message: `open_url → ${ck.url}` }]);
        flashBanner(setChatBanner, `Client would open URL: ${ck.url}`);
      } else if (ck.kind === 'copy') {
        navigator.clipboard?.writeText(ck.text);
        appendLogs([{ kind: 'native', message: `Copied to clipboard: ${ck.text}` }]);
        flashBanner(setActionbarText, `Copied: ${ck.text}`);
      } else if (ck.kind === 'suggest') {
        appendLogs([{ kind: 'native', message: `Suggest command: ${ck.command}` }]);
        flashBanner(setChatBanner, `Chat input suggested: ${ck.command}`);
      }
    },
    [handleAction, appendLogs, flashBanner]
  );

  const handleSelectExample = (id: string) => {
    const localHit = localMenus.get(id.trim().toLowerCase());
    if (localHit) {
      setNavStack([]);
      setActiveMenuId(localHit.id);
      setYamlText(localHit.yaml);
      setInputValues({});
      setClosed(false);
      setTick(0);
      lastSeededKeyRef.current = '';
      return;
    }
    const ex = EXAMPLE_MENUS.find((e) => e.id === id);
    if (!ex) return;
    setNavStack([]);
    setActiveMenuId(ex.id);
    setYamlText(ex.yaml);
    setInputValues({});
    setClosed(false);
    setTick(0);
    lastSeededKeyRef.current = '';
  };

  const handleOpenLocalFolder = useCallback(async () => {
    try {
      const scan = await pickAndScanLocalFolder();
      if (!scan) return;
      setLocalFolderName(scan.folderName);
      const nextMenus = new Map<string, LocalFolderMenuFile>();
      for (const m of scan.menus) nextMenus.set(m.id, m);
      setLocalMenus(nextMenus);

      if (scan.themes.length > 0) {
        setCustomThemes((prev) => {
          const next = new Map(prev);
          for (const t of scan.themes) {
            try {
              const parsed = parseCustomThemeYaml(t.text, t.filename.replace(/\.ya?ml$/i, ''), next);
              next.set(parsed.id, parsed);
            } catch {
              // ignore malformed theme
            }
          }
          return next;
        });
      }
      if (scan.partials.length > 0) {
        setCustomPartials((prev) => {
          const next = new Map(prev);
          for (const p of scan.partials) {
            try {
              const parsed = parsePartialFile(p.text, p.filename.replace(/\.ya?ml$/i, ''));
              next.set(parsed.id, parsed.elements);
            } catch {
              // ignore malformed partial
            }
          }
          return next;
        });
      }
      if (scan.langFiles.length > 0) {
        const mergedLang: Record<string, Record<string, string>> = { ...(mockContext.lang ?? DEFAULT_MOCK_LANG) };
        for (const lf of scan.langFiles) {
          try {
            const raw = yaml.load(lf.text);
            if (raw && typeof raw === 'object') {
              const flat: Record<string, string> = {};
              const walk = (obj: Record<string, unknown>, prefix: string) => {
                for (const [k, v] of Object.entries(obj)) {
                  const full = prefix ? `${prefix}.${k}` : k;
                  if (v && typeof v === 'object' && !Array.isArray(v)) walk(v as Record<string, unknown>, full);
                  else if (v != null) flat[full] = String(v);
                }
              };
              walk(raw as Record<string, unknown>, '');
              mergedLang[lf.locale] = flat;
            }
          } catch {
            // ignore malformed lang file
          }
        }
        setMockContext((prev) => ({ ...prev, lang: mergedLang }));
      }
      if (scan.menus.length > 0) {
        const first = scan.menus[0];
        setActiveMenuId(first.id);
        setYamlText(first.yaml);
        setClosed(false);
        setTick(0);
        lastSeededKeyRef.current = '';
      }
      appendLogs([
        {
          kind: 'native',
          message: `Synced local folder '${scan.folderName}': ${scan.menus.length} menu(s), ${scan.themes.length} theme(s), ${scan.partials.length} partial(s)`,
        },
      ]);
      flashBanner(setActionbarText, `Opened local folder '${scan.folderName}' (${scan.menus.length} menus)`);
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      appendLogs([{ kind: 'error', message: `Local Folder Sync: ${msg}` }]);
      flashBanner(setActionbarText, msg);
    }
  }, [appendLogs, flashBanner, mockContext.lang]);

  const activeLocalMenu = localMenus.get(activeMenuId.trim().toLowerCase()) ?? null;

  const handleSaveLocalFile = useCallback(async () => {
    if (!activeLocalMenu) return;
    try {
      await saveLocalMenuFile(activeLocalMenu.handle, yamlText);
      setLocalMenus((prev) => {
        const next = new Map(prev);
        next.set(activeLocalMenu.id, { ...activeLocalMenu, yaml: yamlText });
        return next;
      });
      appendLogs([{ kind: 'native', message: `Saved '${activeLocalMenu.relativePath}' to disk` }]);
      flashBanner(setActionbarText, `Saved ${activeLocalMenu.filename} to disk`);
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      appendLogs([{ kind: 'error', message: `Failed saving '${activeLocalMenu.filename}': ${msg}` }]);
    }
  }, [activeLocalMenu, yamlText, appendLogs, flashBanner]);

  const flowMenuSources = useMemo<FlowMenuSource[]>(() => {
    const map = new Map<string, FlowMenuSource>();
    for (const ex of EXAMPLE_MENUS) {
      map.set(ex.id.toLowerCase(), {
        id: ex.id,
        label: ex.label,
        filename: ex.filename,
        yaml: ex.yaml,
        source: 'example',
      });
    }
    for (const lm of localMenus.values()) {
      map.set(lm.id.toLowerCase(), {
        id: lm.id,
        label: lm.id,
        filename: lm.filename,
        yaml: lm.yaml,
        source: 'local',
      });
    }
    const activeKey = (activeMenu?.id ?? activeMenuId).trim().toLowerCase();
    const existing = map.get(activeKey);
    map.set(activeKey, {
      id: activeMenu?.id ?? activeMenuId,
      label: existing?.label ?? activeMenuId,
      filename: existing?.filename ?? `${activeMenuId}.yml`,
      yaml: yamlText,
      source: existing?.source ?? 'active',
    });
    return Array.from(map.values());
  }, [localMenus, activeMenu, activeMenuId, yamlText]);

  const handleExportPng = () => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const url = canvas.toDataURL('image/png');
    const a = document.createElement('a');
    a.href = url;
    a.download = `${activeMenu?.id ?? 'dialogui'}-${viewport}-${scale}x.png`;
    a.click();
    appendLogs([{ kind: 'native', message: `Exported PNG (${canvas.width}×${canvas.height})` }]);
  };

  const handleCopyShareLink = () => {
    const encoded = encodeSharePayload({ yaml: yamlText, vp: viewport, theme: playerThemeId });
    const url = `${window.location.origin}${window.location.pathname}#share=${encoded}`;
    window.history.replaceState(null, '', `#share=${encoded}`);
    navigator.clipboard?.writeText(url);
    setCopiedShare(true);
    window.setTimeout(() => setCopiedShare(false), 1800);
    appendLogs([{ kind: 'native', message: 'Copied shareable URL to clipboard' }]);
  };

  const handleFetchVanillaAssets = useCallback(async (preferredVersion?: string) => {
    try {
      const pack = await fetchVanillaAssetsFromMojang((progress) => {
        setVanillaProgress(progress);
      }, preferredVersion);
      installVanillaPack(pack);
      setSelectedMcVersion(pack.version);
      appendLogs([
        {
          kind: 'native',
          message: `Loaded Vanilla MC ${pack.version} from Mojang CDN (${pack.textureCount} textures${pack.asciiFont ? ' + ascii.png' : ''})`,
        },
      ]);
      flashBanner(setActionbarText, `Loaded MC ${pack.version} vanilla textures & font`);
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      setVanillaProgress({ phase: 'error', message: `Failed to fetch Mojang assets: ${msg}` });
      appendLogs([{ kind: 'error', message: `Mojang vanilla asset fetch failed: ${msg}` }]);
    }
  }, [installVanillaPack, appendLogs, flashBanner]);

  const handleClearVanillaAssets = useCallback(async () => {
    await clearVanillaPackCache();
    installVanillaPack(null);
    setVanillaProgress(null);
    appendLogs([{ kind: 'native', message: 'Cleared cached Vanilla Minecraft assets' }]);
  }, [installVanillaPack, appendLogs]);

  const handleUploadFiles = async (files: FileList) => {
    const addedLogs: { kind: ActionLogEntry['kind']; message: string }[] = [];
    for (const file of Array.from(files)) {
      const lower = file.name.toLowerCase();
      if (lower.endsWith('.jar') || lower.endsWith('.zip')) {
        try {
          const bytes = new Uint8Array(await file.arrayBuffer());
          const label = file.name.replace(/\.(jar|zip)$/i, '');
          const pack = await loadVanillaAssetsFromZipBytes(bytes, label, 'local', (progress) => {
            setVanillaProgress(progress);
          });
          installVanillaPack(pack);
          addedLogs.push({
            kind: 'native',
            message: `Loaded archive '${file.name}' (${pack.textureCount} textures${pack.asciiFont ? ' + ascii.png' : ''})`,
          });
        } catch (err) {
          const msg = err instanceof Error ? err.message : String(err);
          setVanillaProgress({ phase: 'error', message: `Failed archive '${file.name}': ${msg}` });
          addedLogs.push({ kind: 'error', message: `Failed archive '${file.name}': ${msg}` });
        }
      } else if (lower.endsWith('.ttf') || lower.endsWith('.otf')) {
        try {
          const family = `dialogui_${file.name.replace(/\.(ttf|otf)$/i, '').toLowerCase().replace(/[^a-z0-9_]/g, '_')}`;
          const bytes = await file.arrayBuffer();
          const face = new FontFace(family, bytes);
          await face.load();
          document.fonts.add(face);
          setAssetRevision((r) => r + 1);
          addedLogs.push({ kind: 'native', message: `Loaded custom font '${family.slice(9)}' (use font: ${family.slice(9)})` });
        } catch (err) {
          addedLogs.push({ kind: 'error', message: `Failed font '${file.name}': ${err}` });
        }
      } else if (lower.endsWith('.png')) {
        try {
          const buf = await decodeFileToPixelBuffer(file);
          const stem = file.name.replace(/\.png$/i, '').toLowerCase().replace(/[^a-z0-9_.-]/g, '_');
          setCustomSprites((prev) => {
            const next = new Map(prev);
            next.set(stem, buf);
            return next;
          });
          addedLogs.push({ kind: 'native', message: `Loaded sprite '${stem}' (${buf.width}×${buf.height})` });
        } catch (err) {
          addedLogs.push({ kind: 'error', message: `Failed PNG '${file.name}': ${err}` });
        }
      } else if (lower.endsWith('.yml') || lower.endsWith('.yaml')) {
        const text = await file.text();
        const stem = file.name.replace(/\.ya?ml$/i, '').toLowerCase();
        // Heuristic: if it has elements: treat as partial, otherwise theme
        if (/^\s*elements\s*:/m.test(text)) {
          try {
            const partial = parsePartialFile(text, stem);
            setCustomPartials((prev) => {
              const next = new Map(prev);
              next.set(partial.id, partial.elements);
              return next;
            });
            addedLogs.push({ kind: 'native', message: `Loaded partial '${partial.id}'` });
          } catch (err) {
            addedLogs.push({ kind: 'error', message: `Failed partial '${file.name}': ${err}` });
          }
        } else {
          try {
            const theme = parseCustomThemeYaml(text, stem, customThemes);
            setCustomThemes((prev) => {
              const next = new Map(prev);
              next.set(theme.id, theme);
              return next;
            });
            setPlayerThemeId(theme.id);
            addedLogs.push({ kind: 'native', message: `Loaded custom theme '${theme.displayName}' (${theme.id})` });
          } catch (err) {
            addedLogs.push({ kind: 'error', message: `Failed theme '${file.name}': ${err}` });
          }
        }
      }
    }
    appendLogs(addedLogs);
  };

  const handleUploadAsciiFont = async (file: File) => {
    try {
      const buf = await decodeFileToPixelBuffer(file);
      setCustomAsciiBuf(buf);
      appendLogs([{ kind: 'native', message: `Loaded custom ascii.png (${buf.width}×${buf.height})` }]);
    } catch (err) {
      appendLogs([{ kind: 'error', message: `Failed ascii.png: ${err}` }]);
    }
  };

  const resolveExternalTitle = useCallback(
    (menuId: string) => {
      const found = exampleRegistry.get(menuId.trim().toLowerCase());
      if (found?.menu) return found.menu.getExternalTitle(sessionState, papiResolver);
      return menuId
        .split('_')
        .filter(Boolean)
        .map((w) => w.charAt(0).toUpperCase() + w.slice(1))
        .join(' ');
    },
    [exampleRegistry, sessionState, papiResolver]
  );

  const handleAssetDecoded = useCallback(() => {
    setAssetRevision((r) => r + 1);
  }, []);

  const rendererAssets = useMemo(
    () => ({
      microCaps: microCapsBuf,
      customAscii: customAsciiBuf,
      vanillaPack,
      onAssetDecoded: handleAssetDecoded,
    }),
    [microCapsBuf, customAsciiBuf, vanillaPack, handleAssetDecoded]
  );

  const editableElements = useMemo(
    () => (builderMode ? extractEditableElements(yamlText, viewport) : []),
    [builderMode, yamlText, viewport]
  );

  const bedrockPreview = useMemo(
    () =>
      compiledFrame
        ? compileBedrockJsonUi(compiledFrame, {
            bedrockMode: activeMenu?.bedrockMode,
            refreshTicks: activeMenu?.refreshTicks,
          })
        : null,
    [compiledFrame, activeMenu]
  );

  const handleSelectBuilderElement = useCallback((node: EditableElementNode | null) => {
    setSelectedElementId(node ? node.id : null);
    setHighlightRange(node ? { from: node.fromOffset, to: node.toOffset } : null);
  }, []);

  const handleMoveResizeElement = useCallback(
    (node: EditableElementNode, patch: { x?: number; y?: number; width?: number; height?: number }) => {
      setYamlText((prev) => patchElementGeometry(prev, node, patch));
    },
    []
  );

  const handleApplyLiveTheme = useCallback((theme: ThemePalette) => {
    const normId = theme.id.trim().toLowerCase().replace(/[^a-z0-9_-]/g, '_') || 'custom_theme';
    const normalized: ThemePalette = { ...theme, id: normId };
    setCustomThemes((prev) => {
      const next = new Map(prev);
      next.set(normId, normalized);
      return next;
    });
    setPlayerThemeId(normId);
  }, []);

  const pushYamlToBridge = useCallback(
    (yamlPayload: string, menuIdPayload: string) => {
      const ws = wsRef.current;
      if (!ws || ws.readyState !== WebSocket.OPEN) return;
      ws.send(
        JSON.stringify({
          type: 'push_yaml',
          menuId: menuIdPayload,
          yaml: yamlPayload,
          save: bridgeSaveDisk,
        })
      );
    },
    [bridgeSaveDisk]
  );

  const handleDisconnectBridge = useCallback(() => {
    const ws = wsRef.current;
    wsRef.current = null;
    if (ws) {
      try {
        ws.close();
      } catch {
        // ignore
      }
    }
    setBridgeStatus('disconnected');
  }, []);

  const handleConnectBridge = useCallback(() => {
    const trimmed = bridgeUrl.trim();
    if (!trimmed) return;
    handleDisconnectBridge();
    setBridgeStatus('connecting');
    setBridgeLastAck(null);
    try {
      const ws = new WebSocket(trimmed);
      wsRef.current = ws;
      ws.onopen = () => {
        setBridgeStatus('connected');
        setBridgeLastAck('Connected to localhost Paper server!');
        appendLogs([{ kind: 'native', message: 'Connected to /dialogui dev live bridge' }]);
      };
      ws.onmessage = (ev) => {
        try {
          const msg = JSON.parse(String(ev.data)) as { type?: string; menuId?: string; ms?: number; message?: string };
          if (msg.type === 'ack') {
            setBridgeLastAck(`Hot-reloaded '${msg.menuId}' in ${msg.ms ?? 0}ms`);
          } else if (msg.type === 'error') {
            setBridgeLastAck(`Error: ${msg.message ?? 'unknown'}`);
          } else if (msg.type === 'hello') {
            setBridgeLastAck('Handshake OK — ready to push live!');
          }
        } catch {
          // ignore
        }
      };
      ws.onerror = () => {
        setBridgeStatus('error');
        setBridgeLastAck('WebSocket connection failed (check /dialogui dev start & token)');
      };
      ws.onclose = () => {
        if (wsRef.current === ws) wsRef.current = null;
        setBridgeStatus((cur) => (cur === 'error' ? 'error' : 'disconnected'));
      };
    } catch (err) {
      setBridgeStatus('error');
      setBridgeLastAck(err instanceof Error ? err.message : String(err));
    }
  }, [bridgeUrl, handleDisconnectBridge, appendLogs]);

  useEffect(() => {
    return () => {
      wsRef.current?.close();
    };
  }, []);

  useEffect(() => {
    if (bridgeStatus !== 'connected' || !bridgeAutoPush || parseError) return;
    const handle = window.setTimeout(() => {
      pushYamlToBridge(yamlText, activeMenu?.id ?? activeMenuId);
    }, 250);
    return () => window.clearTimeout(handle);
  }, [yamlText, activeMenu, activeMenuId, bridgeStatus, bridgeAutoPush, parseError, pushYamlToBridge]);

  return (
    <div className="studio-shell">
      <Toolbar
        examples={EXAMPLE_MENUS}
        activeMenuId={activeMenuId}
        onSelectExample={handleSelectExample}
        viewport={viewport}
        onViewportChange={setViewport}
        themes={allThemes}
        activeThemeId={compiledFrame?.theme.id ?? playerThemeId ?? activeMenu?.themeId ?? 'obsidian_cyan'}
        themeLocked={Boolean(activeMenu?.themeLocked)}
        onThemeChange={(id) => setPlayerThemeId(id)}
        scale={scale}
        fitMode={fitMode}
        onScaleChange={(s, fit) => {
          setScale(s);
          setFitMode(fit);
        }}
        wireframe={wireframe}
        onWireframeToggle={() => setWireframe((w) => !w)}
        bedrockMode={bedrockMode}
        onBedrockModeToggle={() => {
          setBedrockMode((prev) => {
            const next = !prev;
            if (next) {
              setInspectorTab('bedrock');
              setInspectorOpen(true);
            }
            return next;
          });
        }}
        backdrop={backdrop}
        onBackdropChange={setBackdrop}
        playing={playing}
        tick={tick}
        hasAnimation={hasAnimation}
        onTogglePlay={() => setPlaying((p) => !p)}
        onReplayEnter={() => {
          setTick(0);
          setPlaying(true);
          setClosed(false);
        }}
        onExportPng={handleExportPng}
        onCopyShareLink={handleCopyShareLink}
        copiedShare={copiedShare}
        vanillaVersion={vanillaPack?.version ?? null}
        vanillaProgress={vanillaProgress}
        onVanillaAction={() => {
          if (vanillaPack) {
            setInspectorTab('assets');
            setInspectorOpen(true);
          } else {
            void handleFetchVanillaAssets();
          }
        }}
        builderMode={builderMode}
        onBuilderModeToggle={() => {
          setBuilderMode((b) => !b);
          setSelectedElementId(null);
          setHighlightRange(null);
        }}
        snapGrid={snapGrid}
        onSnapGridChange={setSnapGrid}
        onOpenThemeBuilder={() => setThemeBuilderOpen(true)}
        bridgeStatus={bridgeStatus}
        onOpenLiveBridge={() => setBridgeOpen(true)}
        flowView={flowView}
        onToggleFlowView={() => setFlowView((f) => !f)}
        localFolderName={localFolderName}
        canSaveLocalFile={Boolean(activeLocalMenu)}
        onOpenLocalFolder={() => void handleOpenLocalFolder()}
        onSaveLocalFile={() => void handleSaveLocalFile()}
        localMenuOptions={Array.from(localMenus.values()).map((m) => ({ id: m.id, filename: m.filename }))}
      />

      <main className="studio-workspace">
        <div className="workspace-left">
          <YamlEditor
            value={yamlText}
            filename={activeExample?.filename ?? `${activeMenuId}.yml`}
            parseError={parseError}
            isDirty={isDirty}
            highlightRange={highlightRange}
            onChange={setYamlText}
            onReset={() => {
              if (activeExample) {
                setYamlText(activeExample.yaml);
                setClosed(false);
              }
            }}
          />
        </div>

        <div className="workspace-right">
          {flowView ? (
            <FlowGraphView
              menus={flowMenuSources}
              activeMenuId={activeMenu?.id ?? activeMenuId}
              onSelectMenu={(menuId) => {
                const norm = menuId.trim().toLowerCase();
                if (localMenus.has(norm) || EXAMPLE_MENUS.some((e) => e.id.toLowerCase() === norm)) {
                  const found = EXAMPLE_MENUS.find((e) => e.id.toLowerCase() === norm);
                  handleSelectExample(localMenus.has(norm) ? norm : found ? found.id : norm);
                } else {
                  openMenuById(menuId, false);
                }
                setFlowView(false);
              }}
            />
          ) : (
            <PreviewStage
              frame={compiledFrame}
              parseError={parseError}
              assets={rendererAssets}
              assetRevision={assetRevision}
              scale={scale}
              fitMode={fitMode}
              backdrop={backdrop}
              closed={closed}
              waitingForResponse={waitingForResponse}
              actionbarText={actionbarText}
              chatBanner={chatBanner}
              navHistoryDepth={navStack.length}
              inputValues={inputValues}
              onInputChange={(k, v) => setInputValues((prev) => ({ ...prev, [k]: v }))}
              onHitClick={handleHitClick}
              onAction={handleAction}
              onOpenDialog={(id) => openMenuById(id, true)}
              onBack={handleBack}
              onReopen={() => {
                setClosed(false);
                setWaitingForResponse(false);
                setTick(0);
              }}
              onResumeFromWait={() => {
                setWaitingForResponse(false);
                appendLogs([{ kind: 'native', message: 'Simulated server response: dialog restored' }]);
              }}
              onWarningClick={() => {
                setWaitingForResponse(false);
                setClosed(true);
                appendLogs([{ kind: 'native', message: 'Warning button clicked (returns player to pause/disconnect screen)' }]);
                flashBanner(setChatBanner, 'Minecraft Warning Button: returns player to title/disconnect screen');
              }}
              resolveExternalTitle={resolveExternalTitle}
              canvasRefOut={canvasRef}
              builderMode={builderMode}
              snapGrid={snapGrid}
              editableElements={editableElements}
              selectedElementId={selectedElementId}
              onSelectElement={handleSelectBuilderElement}
              onMoveResizeElement={handleMoveResizeElement}
              bedrockMode={bedrockMode}
              bedrockPreview={bedrockPreview}
              onOpenBedrockJson={() => {
                setInspectorTab('bedrock');
                setInspectorOpen(true);
              }}
            />
          )}

          <InspectorDrawer
            open={inspectorOpen}
            onToggleOpen={() => setInspectorOpen((o) => !o)}
            activeTab={inspectorTab}
            onTabChange={setInspectorTab}
            sessionState={sessionState}
            onSetStateKey={(k, v) => setSessionState((prev) => ({ ...prev, [k]: v }))}
            onDeleteStateKey={(k) =>
              setSessionState((prev) => {
                const next = { ...prev };
                delete next[k];
                return next;
              })
            }
            onResetState={() => {
              setSessionState(activeMenu ? { ...activeMenu.stateDefaults } : {});
              setTick(0);
              setClosed(false);
            }}
            persistKeys={activeMenu?.persistKeys ?? []}
            onResetPersistedState={() => {
              if (!activeMenu) return;
              try {
                window.localStorage.removeItem(persistStorageKey(activeMenu.id));
              } catch {
                // ignore
              }
              setSessionState({ ...activeMenu.stateDefaults });
              appendLogs([{ kind: 'state', message: `Cleared persisted state for '${activeMenu.id}'` }]);
            }}
            mockContext={mockContext}
            onMockContextChange={setMockContext}
            customSpriteIds={Array.from(customSprites.keys())}
            customThemeIds={Array.from(customThemes.keys())}
            customPartialIds={Array.from(customPartials.keys())}
            hasCustomAscii={Boolean(customAsciiBuf)}
            vanillaPack={vanillaPack}
            vanillaProgress={vanillaProgress}
            mojangVersions={mojangVersions}
            selectedMcVersion={selectedMcVersion}
            onSelectMcVersion={setSelectedMcVersion}
            onFetchVanillaAssets={(ver) => void handleFetchVanillaAssets(ver)}
            onClearVanillaAssets={() => void handleClearVanillaAssets()}
            onUploadFiles={handleUploadFiles}
            onUploadAsciiFont={handleUploadAsciiFont}
            onClearCustomAssets={() => {
              setCustomSprites(new Map());
              setCustomThemes(new Map());
              setCustomPartials(new Map());
              setCustomAsciiBuf(null);
            }}
            logs={logs}
            onClearLogs={() => setLogs([])}
            bedrockPreview={bedrockPreview}
          />
        </div>
      </main>

      <ThemeBuilderModal
        open={themeBuilderOpen}
        initialBase={compiledFrame?.theme ?? BUILT_IN_THEMES[0]}
        onClose={() => setThemeBuilderOpen(false)}
        onApplyLive={handleApplyLiveTheme}
      />

      <LiveBridgePopover
        open={bridgeOpen}
        status={bridgeStatus}
        url={bridgeUrl}
        autoPush={bridgeAutoPush}
        saveToDisk={bridgeSaveDisk}
        lastAck={bridgeLastAck}
        onUrlChange={setBridgeUrl}
        onAutoPushChange={setBridgeAutoPush}
        onSaveToDiskChange={setBridgeSaveDisk}
        onConnect={handleConnectBridge}
        onDisconnect={handleDisconnectBridge}
        onPushNow={() => pushYamlToBridge(yamlText, activeMenu?.id ?? activeMenuId)}
        onClose={() => setBridgeOpen(false)}
      />
    </div>
  );
};
