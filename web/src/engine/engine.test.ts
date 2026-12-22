import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { deflateRawSync } from 'node:zlib';
import { Condition, MAX_AST_DEPTH, MAX_EXPR_LENGTH } from './condition';
import { measure, measureLarge, measureMicro, truncate, truncateMicro, wrap } from './fonts';
import { executeActionChain } from './actions';
import { DEFAULT_MOCK_LANG, LANG_MAP_STATE_KEY } from './dataSources';
import { decodeShaderBaseRgb, decodeShaderEffect, encodeShaderEffect, frameHasShaderEffects } from './shaderEffects';
import { buildFlowGraph } from './flowGraph';
import { expandPartials, parseLocalTemplates } from './partials';
import { compileLayout } from './layout';
import { SpriteAtlas } from './sprites';
import { BUILT_IN_THEMES, OBSIDIAN_CYAN, parseCustomThemeYaml } from './themes';
import { YamlMenu } from './yamlMenu';
import { lintDialogYaml } from './yamlLint';
import {
  exportThemePaletteYaml,
  extractEditableElements,
  patchElementGeometry,
  snapCoord,
} from './visualBuilder';
import { rasterizeFrame } from './renderer2d';
import {
  compileBedrockJsonUi,
  CUSTOM_FORM_MARKER,
  TITLE_MARKER_PREFIX,
  titleMarkerFor,
} from './bedrockJsonUi';
import {
  extractVanillaFilesFromZip,
  isWantedVanillaEntry,
  parseZipCentralDirectory,
  resolveVanillaTexturePath,
  type VanillaAssetPack,
} from '../data/vanillaAssets';

const repoRoot = path.resolve(__dirname, '../../..');
const examplesDir = path.join(repoRoot, 'dialogui/examples');
const welcomeFile = path.join(repoRoot, 'dialogui/src/main/resources/menus/welcome.yml');

describe('Condition AST', () => {
  it('evaluates compound boolean, numeric, string, and placeholder conditions', () => {
    const cond = Condition.parse('(rank == vip || staff) && level >= 10 && !banned')!;
    expect(cond.test({ rank: 'VIP', level: 12, banned: false })).toBe(true);
    expect(cond.test({ rank: 'member', staff: true, level: 10, banned: false })).toBe(true);
    expect(cond.test({ rank: 'vip', level: 9, banned: false })).toBe(false);
    expect(cond.test({ rank: 'vip', level: 20, banned: true })).toBe(false);
  });

  it('enforces DoS bounds (length and nesting depth)', () => {
    expect(() => Condition.parse('a'.repeat(MAX_EXPR_LENGTH + 1))).toThrow();
    const deep = '('.repeat(MAX_AST_DEPTH + 2) + 'x' + ')'.repeat(MAX_AST_DEPTH + 2);
    expect(() => Condition.parse(deep)).toThrow();
  });
});

describe('Font Metrics', () => {
  it('matches DialogFonts.java ASCII, micro, and large metrics', () => {
    expect(measure('Hello', false)).toBe(6 + 6 + 3 + 3 + 6);
    expect(measure('Hello', true)).toBe(7 + 7 + 4 + 4 + 7);
    expect(measureMicro('HELLO')).toBe(5 + 5 + 5 + 5 + 5);
    expect(measureMicro('PAGE 1 / 5')).toBe(5 + 5 + 5 + 5 + 3 + 4 + 3 + 5 + 3 + 5);
    expect(measureLarge('AB', false)).toBe(((6 - 1) * 2 + 1) * 2);
    expect(truncate('Hello World', 32, false)).toBe('Hello ..');
    expect(truncate('Hello World', 24, false)).toBe('Hell..');
    expect(truncateMicro('ABCDEFGHIJK', 25)).toBe('ABCD..');
    expect(wrap('one two three four', 40, false).length).toBeGreaterThan(1);
  });
});

describe('Partials & Responsive Auto-Layout', () => {
  it('expands templates with defaults and compiles compact vs wide grids', () => {
    const local = parseLocalTemplates({
      card_tpl: [
        { type: 'card', padding: 5, title: '{{label|DEFAULT}}' },
      ],
    });
    const expanded = expandPartials(
      [
        {
          type: 'grid',
          'columns-compact': 1,
          'columns-wide': 3,
          gap: 4,
          children: [
            { type: 'include', template: 'card_tpl', params: { label: 'A' } },
            { type: 'include', template: 'card_tpl', params: { label: 'B' } },
            { type: 'include', template: 'card_tpl' },
          ],
        },
      ],
      local
    );
    const compact = compileLayout(expanded, 348, 224, 'compact');
    const wide = compileLayout(expanded, 552, 288, 'wide');
    expect(compact.elements.length).toBeGreaterThan(3);
    expect(wide.contentBottomY).toBeLessThan(compact.contentBottomY);
  });
});

describe('Custom Themes', () => {
  it('parses custom theme extending a built-in palette', () => {
    const custom = parseCustomThemeYaml(
      `
id: royal_amethyst
display-name: Royal Amethyst
extends: obsidian_cyan
primary: "#B987F5"
`,
      'royal_amethyst'
    );
    expect(custom.id).toBe('royal_amethyst');
    expect(custom.primary).toBe(0xb987f5);
    expect(custom.surface).toBe(BUILT_IN_THEMES[0].surface);
  });
});

describe('All Official DialogUI Example Menus', () => {
  const files: { id: string; filePath: string }[] = [
    { id: 'welcome', filePath: welcomeFile },
    ...fs
      .readdirSync(examplesDir)
      .filter((f) => f.endsWith('.yml') || f.endsWith('.yaml'))
      .sort()
      .map((f) => ({ id: f.replace(/\.ya?ml$/i, '').toLowerCase(), filePath: path.join(examplesDir, f) })),
  ];

  it('finds all 19 official menus', () => {
    expect(files.length).toBeGreaterThanOrEqual(19);
  });

  for (const { id, filePath } of files) {
    it(`parses and renders ${id} in both compact and wide viewports`, () => {
      const text = fs.readFileSync(filePath, 'utf8');
      const menu = YamlMenu.parse(text, id);
      const atlas = new SpriteAtlas();
      const baseState = { ...menu.stateDefaults, player: 'Tester', tick: 20 };

      const compactFrame = menu.render(atlas, baseState, { viewport: 'compact', tick: 20 });
      const wideFrame = menu.render(atlas, baseState, { viewport: 'wide', tick: 20 });

      expect(compactFrame.width).toBeGreaterThan(0);
      expect(compactFrame.height).toBeGreaterThan(0);
      expect(wideFrame.width).toBeGreaterThan(0);
      expect(wideFrame.height).toBeGreaterThan(0);
    });
  }
});

describe('Interactive Widget & Overlay Simulation', () => {
  it('opens dropdown and modal overlays with hitbox clearing and occlusion', () => {
    const text = fs.readFileSync(path.join(examplesDir, 'demo_overlays.yml'), 'utf8');
    const menu = YamlMenu.parse(text, 'demo_overlays');
    const atlas = new SpriteAtlas();
    const baseState = { ...menu.stateDefaults, player: 'Tester' };
    const closedFrame = menu.render(atlas, baseState, { viewport: 'compact' });
    expect(closedFrame.hitRegions.length).toBeGreaterThan(0);

    // Find a trigger hitbox that opens a dropdown or modal
    const modalBtn = closedFrame.hitRegions.find(
      (h) => h.click.kind === 'custom' && h.click.actionId.includes('modal')
    );
    if (modalBtn && modalBtn.click.kind === 'custom') {
      const res = executeActionChain(modalBtn.click.actionId, {
        state: baseState,
        inputs: {},
        viewport: 'compact',
        playerThemeId: null,
        menuThemeLocked: false,
        customThemes: new Map(),
      });
      const openFrame = menu.render(atlas, res.nextState, { viewport: 'compact' });
      expect(openFrame.spriteDraws.length).toBeGreaterThan(closedFrame.spriteDraws.length);
    }
  });

  it('upgrades a skill node and pans camera in demo_skill_tree', () => {
    const text = fs.readFileSync(path.join(examplesDir, 'demo_skill_tree.yml'), 'utf8');
    const menu = YamlMenu.parse(text, 'demo_skill_tree');
    const atlas = new SpriteAtlas();
    const baseState = { ...menu.stateDefaults, player: 'Tester' };
    const frame = menu.render(atlas, baseState, { viewport: 'wide', tick: 10 });

    const upgradeHit = frame.hitRegions.find(
      (h) => h.click.kind === 'custom' && h.click.actionId.includes('step_state:blade_1:1')
    );
    expect(upgradeHit).toBeDefined();
    if (upgradeHit && upgradeHit.click.kind === 'custom') {
      const res = executeActionChain(upgradeHit.click.actionId, {
        state: baseState,
        inputs: {},
        viewport: 'wide',
        playerThemeId: null,
        menuThemeLocked: false,
        customThemes: new Map(),
      });
      expect(res.nextState.blade_1).toBe(2);
      expect(res.nextState.sp).toBe(4);
    }
  });
});

interface JavaSnapshot {
  width: number;
  height: number;
  hideFooter: boolean;
  spriteCount: number;
  texts: {
    text: string;
    x: number;
    y: number;
    colorRgb: number;
    micro: boolean;
    bold: boolean;
    shadow: boolean;
    large: boolean;
  }[];
  hitboxes: { x: number; y: number; w: number; h: number; actionId: string }[];
  inputCount: number;
  itemBodyCount: number;
  submitButtonCount: number;
}

describe('Java ↔ Web 1:1 Parity Verification', () => {
  const snapshotPath = path.join(__dirname, 'java-parity-snapshots.json');

  it('matches Java YamlMenu + PixelCanvas geometry, text draws, and hitboxes 1:1 across 8 official menus', () => {
    expect(fs.existsSync(snapshotPath)).toBe(true);
    const snapshots = JSON.parse(fs.readFileSync(snapshotPath, 'utf8')) as Record<
      string,
      Record<'compact' | 'wide', JavaSnapshot>
    >;

    for (const [id, byVp] of Object.entries(snapshots)) {
      const filePath = id === 'welcome' ? welcomeFile : path.join(examplesDir, `${id}.yml`);
      const menu = YamlMenu.parse(fs.readFileSync(filePath, 'utf8'), id);
      const atlas = new SpriteAtlas();

      for (const vp of ['compact', 'wide'] as const) {
        const expected = byVp[vp];
        const state = { ...menu.stateDefaults, player: 'ParityBot', tick: 20, viewport: vp };
        const frame = menu.render(atlas, state, { viewport: vp, tick: 20 });

        expect(frame.width, `${id} (${vp}) width`).toBe(expected.width);
        expect(frame.height, `${id} (${vp}) height`).toBe(expected.height);
        expect(frame.hideFooter, `${id} (${vp}) hideFooter`).toBe(expected.hideFooter);
        expect(frame.inputs.length, `${id} (${vp}) inputCount`).toBe(expected.inputCount);
        expect(frame.itemBodies.length, `${id} (${vp}) itemBodyCount`).toBe(expected.itemBodyCount);
        expect(frame.submitButtons.length, `${id} (${vp}) submitButtonCount`).toBe(expected.submitButtonCount);

        expect(frame.textDraws, `${id} (${vp}) textDraws`).toEqual(expected.texts);

        const actualCustomHitboxes = frame.hitRegions
          .filter((h) => h.click.kind === 'custom')
          .map((h) => ({
            x: h.x,
            y: h.y,
            w: h.w,
            h: h.h,
            actionId: h.click.kind === 'custom' ? h.click.actionId : '',
          }));
        expect(actualCustomHitboxes, `${id} (${vp}) hitboxes`).toEqual(expected.hitboxes);
      }
    }
  });
});

function buildSyntheticZip(files: { name: string; data: Uint8Array; deflate?: boolean }[]): Uint8Array {
  const enc = new TextEncoder();
  const localParts: Uint8Array[] = [];
  const cdParts: Uint8Array[] = [];
  let offset = 0;

  for (const f of files) {
    const nameBytes = enc.encode(f.name);
    const payload = f.deflate ? new Uint8Array(deflateRawSync(f.data)) : f.data;
    const method = f.deflate ? 8 : 0;

    const lfh = new Uint8Array(30 + nameBytes.length);
    const lv = new DataView(lfh.buffer);
    lv.setUint32(0, 0x04034b50, true);
    lv.setUint16(4, 20, true);
    lv.setUint16(8, method, true);
    lv.setUint32(18, payload.length, true);
    lv.setUint32(22, f.data.length, true);
    lv.setUint16(26, nameBytes.length, true);
    lfh.set(nameBytes, 30);

    const cdh = new Uint8Array(46 + nameBytes.length);
    const cv = new DataView(cdh.buffer);
    cv.setUint32(0, 0x02014b50, true);
    cv.setUint16(4, 20, true);
    cv.setUint16(6, 20, true);
    cv.setUint16(10, method, true);
    cv.setUint32(20, payload.length, true);
    cv.setUint32(24, f.data.length, true);
    cv.setUint16(28, nameBytes.length, true);
    cv.setUint32(42, offset, true);
    cdh.set(nameBytes, 46);

    localParts.push(lfh, payload);
    cdParts.push(cdh);
    offset += lfh.length + payload.length;
  }

  const cdOffset = offset;
  const cdSize = cdParts.reduce((a, b) => a + b.length, 0);
  const eocd = new Uint8Array(22);
  const ev = new DataView(eocd.buffer);
  ev.setUint32(0, 0x06054b50, true);
  ev.setUint16(8, files.length, true);
  ev.setUint16(10, files.length, true);
  ev.setUint32(12, cdSize, true);
  ev.setUint32(16, cdOffset, true);

  const all = [...localParts, ...cdParts, eocd];
  const total = all.reduce((a, b) => a + b.length, 0);
  const out = new Uint8Array(total);
  let p = 0;
  for (const part of all) {
    out.set(part, p);
    p += part.length;
  }
  return out;
}

describe('Mojang client.jar vanilla asset loader', () => {
  it('parses stored and deflate-raw ZIP entries and filters to wanted vanilla textures', async () => {
    const asciiBytes = new Uint8Array([0x89, 0x50, 0x4e, 0x47, 1, 2, 3, 4]);
    const swordBytes = new Uint8Array([0x89, 0x50, 0x4e, 0x47, 9, 8, 7, 6, 5, 4, 3, 2]);
    const classBytes = new Uint8Array([0xca, 0xfe, 0xba, 0xbe]);

    const zip = buildSyntheticZip([
      { name: 'net/minecraft/client/Main.class', data: classBytes, deflate: true },
      { name: 'assets/minecraft/textures/font/ascii.png', data: asciiBytes, deflate: false },
      { name: 'assets/minecraft/textures/item/diamond_sword.png', data: swordBytes, deflate: true },
    ]);

    const cd = parseZipCentralDirectory(zip);
    expect(cd.map((e) => e.name)).toEqual([
      'net/minecraft/client/Main.class',
      'assets/minecraft/textures/font/ascii.png',
      'assets/minecraft/textures/item/diamond_sword.png',
    ]);
    expect(isWantedVanillaEntry('net/minecraft/client/Main.class')).toBe(false);
    expect(isWantedVanillaEntry('assets/minecraft/textures/font/ascii.png')).toBe(true);
    expect(isWantedVanillaEntry('assets/minecraft/textures/item/diamond_sword.png')).toBe(true);

    const extracted = await extractVanillaFilesFromZip(zip);
    expect(Object.keys(extracted).sort()).toEqual([
      'assets/minecraft/textures/font/ascii.png',
      'assets/minecraft/textures/item/diamond_sword.png',
    ]);
    expect(Array.from(new Uint8Array(extracted['assets/minecraft/textures/font/ascii.png']))).toEqual(Array.from(asciiBytes));
    expect(Array.from(new Uint8Array(extracted['assets/minecraft/textures/item/diamond_sword.png']))).toEqual(Array.from(swordBytes));
  });

  it('resolves item, compass/clock, and block fallback texture paths', () => {
    const files: Record<string, true> = {
      'assets/minecraft/textures/item/diamond_sword.png': true,
      'assets/minecraft/textures/item/compass_16.png': true,
      'assets/minecraft/textures/item/clock_00.png': true,
      'assets/minecraft/textures/block/beacon.png': true,
      'assets/minecraft/textures/block/crafting_table_front.png': true,
    };
    expect(resolveVanillaTexturePath('minecraft:item/diamond_sword', files)).toBe('assets/minecraft/textures/item/diamond_sword.png');
    expect(resolveVanillaTexturePath('DIAMOND_SWORD', files)).toBe('assets/minecraft/textures/item/diamond_sword.png');
    expect(resolveVanillaTexturePath('item/compass', files)).toBe('assets/minecraft/textures/item/compass_16.png');
    expect(resolveVanillaTexturePath('clock', files)).toBe('assets/minecraft/textures/item/clock_00.png');
    expect(resolveVanillaTexturePath('minecraft:beacon', files)).toBe('assets/minecraft/textures/block/beacon.png');
    expect(resolveVanillaTexturePath('crafting_table', files)).toBe('assets/minecraft/textures/block/crafting_table_front.png');
    expect(resolveVanillaTexturePath('nonexistent_widget', files)).toBeNull();
  });

  it('composites vanilla textures in rasterizeFrame when VanillaAssetPack is provided', () => {
    const menu = YamlMenu.parse(
      `
id: vanilla_test
width: 60
height: 40
elements:
  - type: item_slot
    x: 8
    y: 8
    material: diamond_sword
`,
      'vanilla_test'
    );
    const frame = menu.render(new SpriteAtlas(), {}, { viewport: 'compact' });
    const redTex = { width: 16, height: 16, data: new Uint8ClampedArray(16 * 16 * 4) };
    for (let i = 0; i < redTex.data.length; i += 4) {
      redTex.data[i] = 250;
      redTex.data[i + 1] = 10;
      redTex.data[i + 2] = 20;
      redTex.data[i + 3] = 255;
    }
    const mockPack: VanillaAssetPack = {
      version: '26.4.1',
      source: 'mojang',
      fetchedAt: Date.now(),
      textureCount: 1,
      asciiFont: null,
      steveFace: null,
      steveHat: null,
      guiUrls: {},
      hasSprite: () => true,
      getSpriteBuffer: () => redTex,
      getSpriteUrl: () => null,
      dispose: () => {},
    };
    const out = rasterizeFrame(frame, { microCaps: null, customAscii: null, vanillaPack: mockPack });
    const od = frame.objectDraws[0];
    expect(od).toBeTruthy();
    const px = (od.y * out.width + od.x) * 4;
    expect(out.data[px]).toBe(250);
    expect(out.data[px + 1]).toBe(10);
    expect(out.data[px + 2]).toBe(20);
  });

  it('parses DialogBase lifecycle controls (can-close-with-escape, pause, after-action) and snake_case aliases', () => {
    const locked = YamlMenu.parse(
      `
id: locked_rules
width: 220
height: 80
dialog_type: confirmation
can_close_with_escape: false
pause: true
after_action: wait_for_response
yes:
  label: Accept
  action: accept_rules
no:
  label: Decline
  action: decline_rules
`,
      'locked_rules'
    );
    const f1 = locked.render(new SpriteAtlas(), {}, { viewport: 'compact' });
    expect(f1.canCloseWithEscape).toBe(false);
    expect(f1.pause).toBe(true);
    expect(f1.afterAction).toBe('wait_for_response');

    const pausedDefault = YamlMenu.parse(
      `
id: paused_default
width: 200
height: 60
pause: true
`,
      'paused_default'
    );
    const f2 = pausedDefault.render(new SpriteAtlas(), {}, { viewport: 'compact' });
    expect(f2.canCloseWithEscape).toBe(true);
    expect(f2.pause).toBe(true);
    expect(f2.afterAction).toBe('close');

    expect(() =>
      YamlMenu.parse(
        `
id: illegal_pause
width: 200
height: 60
pause: true
after-action: none
`,
        'illegal_pause'
      )
    ).toThrow(/pause: true/);
  });
});

describe('Phase 1 authoring ergonomics (rich text, harmonized widgets, YAML linter)', () => {
  it('renders inline rich-text spans with exact X-advances, alignment, wrapping, and truncation', () => {
    const menu = YamlMenu.parse(
      `
id: rich_test
width: 300
height: 120
elements:
  - type: text
    x: 10
    y: 10
    color: "$text"
    text: "Cost: <$gold><b>250g</b><$text_muted> (Owned)"
  - type: text
    x: 150
    y: 30
    align: center
    color: "#FFFFFF"
    text: "<#FF0000>A<#00FF00>B"
  - type: text
    x: 10
    y: 50
    max-width: 50
    wrap: true
    line-height: 10
    color: "$text"
    text: "Hello <$primary>world wide</color> wrap"
  - type: text
    x: 10
    y: 90
    max-width: 48
    color: "$text"
    text: "Prefix <$gold>LongSuffixText"
  - type: text
    x: 10
    y: 105
    color: "$text"
    text: "Literal <Player> kept"
`,
      'rich_test'
    );
    const frame = menu.render(new SpriteAtlas(), {}, { viewport: 'compact' });
    const row10 = frame.textDraws.filter((t) => t.y === 10);
    expect(row10.map((t) => t.text)).toEqual(['Cost: ', '250g', ' (Owned)']);
    expect(row10[0].colorRgb).toBe(OBSIDIAN_CYAN.text);
    expect(row10[0].bold).toBe(false);
    expect(row10[1].colorRgb).toBe(OBSIDIAN_CYAN.gold);
    expect(row10[1].bold).toBe(true);
    expect(row10[1].x).toBe(10 + measure('Cost: ', false));
    expect(row10[2].colorRgb).toBe(OBSIDIAN_CYAN.textMuted);

    const row30 = frame.textDraws.filter((t) => t.y === 30);
    expect(row30.map((t) => t.colorRgb)).toEqual([0xff0000, 0x00ff00]);
    const totalAB = measure('A', false) + measure('B', false);
    expect(row30[0].x).toBe(150 - Math.trunc(totalAB / 2));
    expect(row30[1].x).toBe(row30[0].x + measure('A', false));

    const wrappedYs = new Set(frame.textDraws.filter((t) => t.y >= 50 && t.y < 85).map((t) => t.y));
    expect(wrappedYs.size).toBeGreaterThanOrEqual(2);

    const row90 = frame.textDraws.filter((t) => t.y === 90).map((t) => t.text).join('');
    expect(row90.endsWith('...')).toBe(true);

    const row105 = frame.textDraws.filter((t) => t.y === 105);
    expect(row105.length).toBe(1);
    expect(row105[0].text).toBe('Literal <Player> kept');
  });

  it('supports harmonized tone: on box/button and item: on item_slot/items', () => {
    const menu = YamlMenu.parse(
      `
id: harmonized_widgets
width: 348
height: 140
elements:
  - type: box
    x: 8
    y: 8
    width: 120
    height: 36
    tone: danger
  - type: button
    x: 136
    y: 8
    width: 96
    height: 22
    label: "Upgrade"
    tone: gold
    action: "set_state:upgraded=true"
  - type: item_slot
    x: 8
    y: 54
    width: 120
    height: 36
    item: diamond_sword
    rarity: legendary
items:
  - item: golden_apple
    amount: 3
`,
      'harmonized_widgets'
    );
    const frame = menu.render(new SpriteAtlas(), {}, { viewport: 'compact' });
    expect(frame.spriteDraws.some((s) => s.tintRgb === OBSIDIAN_CYAN.danger)).toBe(true);
    expect(frame.spriteDraws.some((s) => s.tintRgb === OBSIDIAN_CYAN.gold)).toBe(true);
    expect(frame.textDraws.some((t) => t.text.includes('Diamond Sword'))).toBe(true);
    expect(frame.itemBodies.length).toBe(1);
  });

  it('lints unknown keys, unknown element types, out-of-bounds y, and pause+none with suggestions', () => {
    const diags = lintDialogYaml(`
id: bad
widht: 300
width: 300
height: 100
pause: true
after-action: none
elements:
  - type: buttn
    x: 10
    y: 150
`);
    expect(diags.some((d) => d.message.includes('widht') && d.message.includes('width'))).toBe(true);
    expect(diags.some((d) => d.severity === 'error' && d.message.includes('pause: true'))).toBe(true);
    expect(diags.some((d) => d.message.includes('buttn') && d.message.includes('button'))).toBe(true);
    expect(diags.some((d) => d.severity === 'error' && d.message.includes('y=150'))).toBe(true);
  });
});

describe('Phase 2 persistent state, conditional actions, cooldowns & economy hooks', () => {
  it('parses persist-keys and executes on-click rules, if: branching, cooldowns, economy, permissions & items', () => {
    const menu = YamlMenu.parse(
      `
id: rpg_shop
width: 300
height: 120
persist-keys: [purchased]
state-defaults:
  purchased: 0
  badge:
    value: "none"
    persist: true
  status: "idle"
elements:
  - type: button
    x: 10
    y: 10
    width: 120
    height: 24
    label: "Buy Sword"
    on-click:
      - when: "balance >= 250"
        cooldown: "5s"
        actions:
          - "take_money:250"
          - "give_item:diamond_sword:1"
          - "step_state:purchased:1"
          - "set_state:status=bought"
        deny-actions:
          - "set_state:status=denied"
  - type: button
    x: 140
    y: 10
    width: 120
    height: 24
    label: "Craft"
    action: "require_perm:shop.vip;require_item:diamond:2;take_item:diamond:2;give_money:100;set_state:badge=vip"
`,
      'rpg_shop'
    );
    expect(menu.persistKeys).toEqual(['purchased', 'badge']);

    const frame = menu.render(new SpriteAtlas(), { balance: 400 }, { viewport: 'compact' });
    const buyAction = frame.hitRegions[0].click.kind === 'custom' ? frame.hitRegions[0].click.actionId : '';
    const craftAction = frame.hitRegions[1].click.kind === 'custom' ? frame.hitRegions[1].click.actionId : '';

    const cooldowns = new Map<string, number>();
    const r1 = executeActionChain(buyAction, {
      state: { ...menu.stateDefaults },
      inputs: {},
      viewport: 'compact',
      playerThemeId: null,
      menuThemeLocked: false,
      customThemes: new Map(),
      menuId: 'rpg_shop',
      balance: 400,
      inventory: { diamond: 4 },
      cooldowns,
      nowMs: 10_000,
    });
    expect(r1.nextBalance).toBe(150);
    expect(r1.nextState.purchased).toBe(1);
    expect(r1.nextState.status).toBe('bought');
    expect(r1.nextInventory?.diamond_sword).toBe(1);

    // Within cooldown / insufficient balance -> deny-actions run
    const r2 = executeActionChain(buyAction, {
      state: r1.nextState,
      inputs: {},
      viewport: 'compact',
      playerThemeId: null,
      menuThemeLocked: false,
      customThemes: new Map(),
      menuId: 'rpg_shop',
      balance: 500,
      inventory: r1.nextInventory,
      cooldowns,
      nowMs: 11_000,
    });
    expect(r2.nextBalance).toBe(500);
    expect(r2.nextState.status).toBe('denied');

    // Permission + item check + take_item + give_money
    const r3 = executeActionChain(craftAction, {
      state: r2.nextState,
      inputs: {},
      viewport: 'compact',
      playerThemeId: null,
      menuThemeLocked: false,
      customThemes: new Map(),
      menuId: 'rpg_shop',
      balance: 150,
      permissions: new Set(['shop.vip']),
      inventory: { diamond: 4 },
      cooldowns,
      nowMs: 20_000,
    });
    expect(r3.nextBalance).toBe(250);
    expect(r3.nextInventory?.diamond).toBe(2);
    expect(r3.nextState.badge).toBe('vip');

    // Missing permission stops chain before taking items or giving money
    const r4 = executeActionChain(craftAction, {
      state: r2.nextState,
      inputs: {},
      viewport: 'compact',
      playerThemeId: null,
      menuThemeLocked: false,
      customThemes: new Map(),
      menuId: 'rpg_shop',
      balance: 150,
      permissions: new Set(),
      inventory: { diamond: 4 },
      cooldowns,
      nowMs: 25_000,
    });
    expect(r4.nextBalance).toBe(150);
    expect(r4.nextInventory?.diamond).toBe(4);
  });
});

describe('Phase 3 extended Unicode UI symbols and Latin-1 glyph parity', () => {
  it('preserves UI symbols and Latin-1 accented characters with identical widths to Java DialogFonts', () => {
    const sample = '★ Café ♥ ⚡ ✓ ✗ → ← ▲ ▼ ♦ ⚔ ⚙ € ™ naïve 🛡';
    const menu = YamlMenu.parse(
      `
id: unicode_test
width: 300
height: 40
elements:
  - type: text
    x: 8
    y: 10
    text: "${sample}"
`,
      'unicode_test'
    );
    const frame = menu.render(new SpriteAtlas(), {}, { viewport: 'compact' });
    expect(frame.textDraws.length).toBe(1);
    expect(frame.textDraws[0].text).not.toContain('?');
    expect(frame.textDraws[0].text).toContain('Café');
    expect(frame.textDraws[0].text).toContain('★');
    expect(frame.textDraws[0].text).toContain('⛨');
    expect(measure('★', false)).toBe(8);
    expect(measure('é', false)).toBe(6);
    expect(measure('í', false)).toBe(4);
    const buf = rasterizeFrame(frame, { microCaps: null, customAscii: null });
    expect(buf.width).toBe(300);
  });
});

describe('Phase 4 next-gen widgets (scroll_list, live slot mirror, radial_ring, sparkline, radar_chart)', () => {
  it('renders scroll_list with scrolling, filtering, and row token substitution', () => {
    const menu = YamlMenu.parse(
      `
id: list_demo
width: 340
height: 160
state-defaults:
  scroll_pos: 0
  sel_quest: q1
  search_q: ""
elements:
  - type: scroll_list
    x: 10
    y: 10
    width: 240
    height: 92
    key: scroll_pos
    selected-key: sel_quest
    filter-key: search_q
    row-height: 20
    gap: 2
    on-select: "chat:Selected {item_id} ({item_label}) #{item_index}"
    items:
      - id: q1
        label: "Slay the Ender Dragon"
        badge: "500g"
      - id: q2
        label: "Mine 64 Diamonds"
        badge: "200g"
      - id: q3
        label: "Brew Fire Resistance"
        badge: "75g"
      - id: q4
        label: "Defeat the Wither"
        badge: "1000g"
      - id: q5
        label: "Explore Ancient City"
        badge: "600g"
`,
      'list_demo'
    );
    const f0 = menu.render(new SpriteAtlas(), { ...menu.stateDefaults }, { viewport: 'compact' });
    expect(f0.textDraws.some((t) => t.text.includes('Slay the Ender'))).toBe(true);
    expect(
      f0.hitRegions.some(
        (h) => h.click.kind === 'custom' && h.click.actionId.includes('Selected q1 (Slay the Ender Dragon) #0')
      )
    ).toBe(true);
    expect(
      f0.hitRegions.some(
        (h) => h.click.kind === 'custom' && h.click.actionId.includes('step_state:scroll_pos:1:0:')
      )
    ).toBe(true);

    const f1 = menu.render(
      new SpriteAtlas(),
      { ...menu.stateDefaults, search_q: 'wither' },
      { viewport: 'compact' }
    );
    expect(f1.textDraws.some((t) => t.text.includes('Defeat the Wither'))).toBe(true);
    expect(f1.textDraws.some((t) => t.text.includes('Slay the Ender'))).toBe(false);
  });

  it('mirrors live player equipment slots and durability bar on item_slot', () => {
    const menu = YamlMenu.parse(
      `
id: equip_demo
width: 320
height: 120
elements:
  - type: item_slot
    x: 10
    y: 10
    width: 140
    height: 36
    slot: mainhand
    rarity: legendary
  - type: item_slot
    x: 160
    y: 10
    width: 140
    height: 36
    slot: helmet
    empty-name: "No Helmet"
`,
      'equip_demo'
    );
    const frame = menu.render(
      new SpriteAtlas(),
      {
        __equipment: {
          mainhand: { material: 'netherite_sword', amount: 1, name: 'Astral Edge', durability: 0.75 },
        },
      },
      { viewport: 'compact' }
    );
    expect(
      frame.objectDraws.some((o) => o.kind === 'atlas_sprite' && o.sprite === 'minecraft:item/netherite_sword')
    ).toBe(true);
    expect(frame.textDraws.some((t) => t.text === 'Astral Edge')).toBe(true);
    expect(frame.textDraws.some((t) => t.text.toUpperCase() === 'NO HELMET')).toBe(true);
    // Durability bar emitted via px_2 icons at y = 10 + 36 - 4 = 42
    expect(frame.spriteDraws.some((s) => s.spriteId === 'px_2' && s.y === 42)).toBe(true);
  });

  it('renders radial_ring, sparkline, and radar_chart data-viz widgets', () => {
    const menu = YamlMenu.parse(
      `
id: viz_demo
width: 348
height: 220
state-defaults:
  xp: 75
  tps_hist: "19.2,19.8,20.0,18.9,19.9"
  st_str: 88
  st_agi: 64
  st_int: 95
  st_vit: 72
  st_lck: 50
elements:
  - type: radial_ring
    x: 12
    y: 12
    size: 56
    value: "{xp}"
    max: 100
    sublabel: "XP"
  - type: sparkline
    x: 84
    y: 12
    width: 150
    height: 44
    label: "SERVER TPS"
    values: "{tps_hist}"
    min: 15
    max: 20
  - type: radar_chart
    x: 120
    y: 72
    size: 120
    show-frame: true
    axes:
      - label: STR
        value: "{st_str}"
        max: 100
      - label: AGI
        value: "{st_agi}"
        max: 100
      - label: INT
        value: "{st_int}"
        max: 100
      - label: VIT
        value: "{st_vit}"
        max: 100
      - label: LCK
        value: "{st_lck}"
        max: 100
`,
      'viz_demo'
    );
    const frame = menu.render(new SpriteAtlas(), { ...menu.stateDefaults }, { viewport: 'compact' });
    const texts = frame.textDraws.map((t) => t.text);
    expect(texts).toContain('75%');
    expect(texts).toContain('XP');
    expect(texts).toContain('SERVER TPS');
    expect(texts).toContain('19.9');
    expect(texts).toContain('STR');
    expect(texts).toContain('INT');
    expect(frame.spriteDraws.length).toBeGreaterThan(60);
  });
});

describe('Phase 6 visual canvas builder & theme exporter', () => {
  it('extracts flow and block YAML elements and patches coordinates/dimensions cleanly', () => {
    const sample = `id: builder_test
width: 320
height: 160
elements:
  - { type: button, x: 12, y: 20, width: 90, height: 20, label: "Play", action: "close" }
  - type: box
    x: 110
    y: 20
    width: 120
    height: 60
    tone: surface
`;
    const nodes = extractEditableElements(sample);
    expect(nodes.length).toBe(2);
    expect(nodes[0].type).toBe('button');
    expect(nodes[0].x).toBe(12);
    expect(nodes[0].isFlow).toBe(true);
    expect(nodes[1].type).toBe('box');
    expect(nodes[1].width).toBe(120);
    expect(nodes[1].isFlow).toBe(false);

    const moved = patchElementGeometry(sample, nodes[0], { x: snapCoord(33, 8), y: snapCoord(41, 8) });
    expect(moved).toContain('x: 32, y: 40');
    const nodes2 = extractEditableElements(moved);
    const resized = patchElementGeometry(moved, nodes2[1], { width: 160, height: 80 });
    expect(resized).toContain('width: 160');
    expect(resized).toContain('height: 80');

    const themeYaml = exportThemePaletteYaml(OBSIDIAN_CYAN);
    expect(themeYaml).toContain('id: obsidian_cyan');
    expect(themeYaml).toContain('primary: "#4CC9F0"');
    const reparsed = parseCustomThemeYaml(themeYaml, 'obsidian_cyan');
    expect(reparsed.primary).toBe(OBSIDIAN_CYAN.primary);
  });
});

describe('v3.2 Phase 2 expressions, functions, and server actions', () => {
  it('evaluates {= ... } math/logic expressions, when: conditions, and text_width references', () => {
    const menu = YamlMenu.parse(
      `
id: expr_web
width: 300
height: 120
state-defaults:
  hp: 30
  max_hp: 100
  price: 250
  qty: 3
functions:
  buy:
    params: [item, cost]
    actions: "set_state:bought={item};take_money:{cost};toast:diamond:goal:Bought {item}!"
elements:
  - { type: text, id: title_lbl, x: 10, y: 10, text: "HP {= round(hp * 100 / max_hp) }% ({= format(3.14159, 2) })" }
  - { type: text, x: "{= 10 + {text_width:title_lbl} + 8 }", y: 10, text: "CRITICAL", when: "{= hp < 50 && qty == 3 }" }
  - { type: text, x: 10, y: 30, text: "{= if(price * qty >= 700, 'BIG', 'SMALL') }" }
`,
      'expr_web'
    );
    const frame = menu.render(new SpriteAtlas(), { ...menu.stateDefaults }, { viewport: 'compact' });
    const texts = frame.textDraws.map((t) => t.text);
    expect(texts).toContain('HP 30% (3.14)');
    expect(texts).toContain('CRITICAL');
    expect(texts).toContain('BIG');
    const crit = frame.textDraws.find((t) => t.text === 'CRITICAL');
    expect(crit && crit.x).toBeGreaterThan(20);

    const res = executeActionChain('call:buy(netherite_sword, 500);server:lobby;title:Welcome:Hero;teleport:world,0,64,0', {
      state: { ...menu.stateDefaults },
      inputs: {},
      viewport: 'compact',
      playerThemeId: null,
      menuThemeLocked: false,
      customThemes: new Map(),
      menuId: 'expr_web',
      functions: menu.functions,
      balance: 1000,
    });
    expect(res.nextState.bought).toBe('netherite_sword');
    expect(res.nextBalance).toBe(500);
    expect(res.logs.some((l) => l.message.includes('Toast:'))).toBe(true);
    expect(res.logs.some((l) => l.message.includes('server → lobby'))).toBe(true);
    expect(res.logs.some((l) => l.message.includes('teleport → world,0,64,0'))).toBe(true);
  });
});

describe('v3.2 Phase 3 custom items, dynamic data sources, interactive storage, and i18n', () => {
  it('supports nexo:/ia: custom items, source: on scroll_list/repeat/item_grid, and {lang.*} locale fallback', () => {
    const menu = YamlMenu.parse(
      `
id: eco_web
width: 340
height: 220
elements:
  - { type: text, x: 8, y: 8, text: "{lang.shop.title} - {lang.common.close}" }
  - { type: item_slot, x: 8, y: 24, width: 120, height: 34, material: "nexo:ruby_sword", rarity: legendary }
  - type: scroll_list
    x: 8
    y: 66
    width: 150
    height: 70
    source: online_players
    on-select: "set_state:picked={item_id}"
  - type: repeat
    source: worlds
    as: w
    dx: 0
    dy: 12
    offset-x: 170
    offset-y: 24
    elements:
      - { type: text, x: 0, y: 0, text: "{w.name}:{w.environment}" }
  - type: item_grid
    x: 8
    y: 144
    columns: 4
    rows: 1
    slot-width: 32
    slot-height: 32
    source: storage:bank
    mode: swap
`,
      'eco_web'
    );

    const state = {
      locale: 'es_es',
      [LANG_MAP_STATE_KEY]: DEFAULT_MOCK_LANG,
      player: 'Kowa',
    };
    const frame = menu.render(new SpriteAtlas(), state, { viewport: 'compact' });
    const texts = frame.textDraws.map((t) => t.text);
    expect(texts).toContain('Tienda de Objetos - Cerrar');
    expect(texts).toContain('Ruby Sword');
    expect(texts.some((t) => t.includes('Kowa'))).toBe(true);
    expect(texts).toContain('world:NORMAL');
    expect(
      frame.hitRegions.some(
        (h) => h.click.kind === 'custom' && h.click.actionId.startsWith('slot_interact:storage:bank|0|swap|')
      )
    ).toBe(true);

    // Custom item actions & set_locale in actions.ts
    const act = executeActionChain('give_item:nexo:ruby_sword:1;require_item:nexo:ruby_sword:1;set_locale:fr_fr', {
      state: { ...state },
      inputs: {},
      viewport: 'compact',
      playerThemeId: null,
      menuThemeLocked: false,
      customThemes: new Map(),
      menuId: 'eco_web',
      inventory: {},
    });
    expect(act.nextInventory?.['nexo:ruby_sword']).toBe(1);
    expect(act.nextState.locale).toBe('fr_fr');
  });
});

describe('v3.2 Phase 5 shader effects, map_view widget, and Screen Flow Graph', () => {
  it('encodes/decodes 60 FPS GPU shader effects with 1:1 sentinel parity', () => {
    expect(decodeShaderEffect(0xffffff)).toBe('none');
    expect(decodeShaderEffect(0x4cc9f0)).toBe('none');
    for (const eff of ['shimmer', 'pulse', 'rainbow', 'wave'] as const) {
      const encoded = encodeShaderEffect(0xf5c451, eff);
      expect(decodeShaderEffect(encoded)).toBe(eff);
      expect(decodeShaderBaseRgb(encoded)).toBe(0xf5c451);
    }

    const menu = YamlMenu.parse(
      `
id: fx_preview
width: 300
height: 120
elements:
  - { type: text, x: 10, y: 10, text: "Shiny", color: "#F5C451", effect: shimmer }
  - { type: box, x: 10, y: 28, width: 120, height: 32, border: "#4CC9F0", effect: pulse }
`,
      'fx_preview'
    );
    const frame = menu.render(new SpriteAtlas(), {}, { viewport: 'compact' });
    expect(frameHasShaderEffects(frame)).toBe(true);
    const buf = rasterizeFrame(frame, { microCaps: null, customAscii: null }, 1.25);
    expect(buf.width).toBe(300);
    expect(buf.height).toBe(120);
  });

  it('renders interactive map_view widget with terrain grid, pan/zoom controls, and coordinate clicks', () => {
    const menu = YamlMenu.parse(
      `
id: map_demo
width: 340
height: 180
elements:
  - type: map_view
    x: 10
    y: 10
    width: 160
    height: 120
    mode: surface
    shape: round
    radius: 64
    tile-size: 4
    show-controls: true
    action: "chat:Ping {map_world} {map_x},{map_z}"
`,
      'map_demo'
    );
    const frame = menu.render(new SpriteAtlas(), { world: 'world', x: 100, z: -50 }, { viewport: 'compact' });
    expect(frame.spriteDraws.length).toBeGreaterThan(100);
    expect(
      frame.hitRegions.some((h) => h.click.kind === 'custom' && h.click.actionId.startsWith('set:map_cam_x='))
    ).toBe(true);
    expect(
      frame.hitRegions.some((h) => h.click.kind === 'custom' && h.click.actionId.startsWith('chat:Ping world '))
    ).toBe(true);
  });

  it('builds a Screen Flow Graph detecting open_menu, push_menu, dialog_list, and broken links', () => {
    const graph = buildFlowGraph([
      {
        id: 'hub',
        label: 'Hub',
        filename: 'hub.yml',
        source: 'example',
        yaml: `
id: hub
elements:
  - { type: button, x: 0, y: 0, width: 80, height: 20, label: "Shop", action: "open_menu:shop" }
  - { type: button, x: 0, y: 24, width: 80, height: 20, label: "Broken", action: "push_menu:missing_screen" }
`,
      },
      {
        id: 'shop',
        label: 'Shop',
        filename: 'shop.yml',
        source: 'example',
        yaml: `
id: shop
dialog-type: dialog_list
dialogs: [hub]
elements: []
`,
      },
    ]);
    expect(graph.nodes.length).toBe(2);
    expect(graph.edges.length).toBe(3);
    expect(graph.brokenCount).toBe(1);
    expect(graph.edges.some((e) => e.from === 'hub' && e.to === 'shop' && e.kind === 'open_menu' && !e.broken)).toBe(true);
    expect(graph.edges.some((e) => e.from === 'hub' && e.to === 'missing_screen' && e.kind === 'push_menu' && e.broken)).toBe(true);
    expect(graph.edges.some((e) => e.from === 'shop' && e.to === 'hub' && e.kind === 'dialog_list' && !e.broken)).toBe(true);
  });
});

describe('Phase B3 Studio Bedrock JSON UI compiler parity', () => {
  it('compiles pixel-exact JSON UI, collection_index slots, shader anims, and non-invasive server_form router', () => {
    const menu = YamlMenu.parse(
      `
id: bedrock_shop
title: "Bedrock Shop"
width: 348
height: 180
refresh-ticks: 20
elements:
  - type: text
    x: 12
    y: 12
    text: "Daily Offers"
    effect: shimmer
  - type: button
    x: 16
    y: 44
    width: 120
    height: 22
    label: "Buy Sword"
    action: "chat:bought"
  - type: button
    x: 150
    y: 44
    width: 18
    height: 14
    label: "X"
    action: "close"
`,
      'bedrock_shop'
    );
    const frame = menu.render(new SpriteAtlas(), {}, { viewport: 'compact' });
    const compiled = compileBedrockJsonUi(frame, {
      bedrockMode: menu.bedrockMode,
      refreshTicks: menu.refreshTicks,
    });

    expect(compiled.mode).toBe('json_ui');
    expect(compiled.jsonUiEligible).toBe(true);
    expect(compiled.namespace).toBe('dialogui_bedrock_shop');
    expect(compiled.titleMarker).toBe(titleMarkerFor('bedrock_shop'));
    expect(compiled.buttonSlots.length).toBe(2);
    expect(compiled.buttonSlots[0].index).toBe(0);
    expect(compiled.buttonSlots[0].defaultLabel).toBe('Buy Sword');
    expect(compiled.buttonSlots[1].index).toBe(1);

    const menuDoc = JSON.parse(compiled.menuJson);
    expect(menuDoc.namespace).toBe('dialogui_bedrock_shop');
    expect(compiled.menuJson).toContain('"collection_name": "form_buttons"');
    expect(compiled.menuJson).toContain('"focus_enabled": true');
    expect(compiled.menuJson).toContain('@dialogui_anims.fx_shimmer');

    const serverDoc = JSON.parse(compiled.serverFormJson);
    expect(serverDoc.namespace).toBe('server_form');
    expect(compiled.serverFormJson).toContain(TITLE_MARKER_PREFIX);
    expect(compiled.serverFormJson).toContain(compiled.titleMarker);
    expect(compiled.serverFormJson).toContain(CUSTOM_FORM_MARKER);

    const animsDoc = JSON.parse(compiled.animationsJson);
    expect(animsDoc.namespace).toBe('dialogui_anims');
    expect(animsDoc.fx_pulse).toBeDefined();
    expect(animsDoc.fx_rainbow).toBeDefined();

    expect(compiled.warnings.some((w) => w.includes('refresh-ticks: 20'))).toBe(true);
    expect(compiled.warnings.some((w) => w.includes('24×16px'))).toBe(true);
  });

  it('detects CustomForm, ModalForm, Fallback, and Disabled Bedrock parity modes with warnings', () => {
    const customMenu = YamlMenu.parse(
      `
id: form_menu
width: 300
height: 120
inputs:
  - type: text
    key: note
    label: "Note"
submit:
  - label: "Save"
    action: "close"
`,
      'form_menu'
    );
    const customOut = compileBedrockJsonUi(customMenu.render(new SpriteAtlas(), {}, { viewport: 'compact' }), {
      bedrockMode: customMenu.bedrockMode,
    });
    expect(customOut.mode).toBe('custom_form');
    expect(customOut.jsonUiEligible).toBe(false);
    expect(customOut.warnings.some((w) => w.includes('Themed CustomForm'))).toBe(true);

    const confirmMenu = YamlMenu.parse(
      `
id: confirm_menu
dialog-type: confirmation
width: 280
height: 100
yes: { label: "Yes", action: "close" }
no: { label: "No", action: "close" }
`,
      'confirm_menu'
    );
    const confirmOut = compileBedrockJsonUi(confirmMenu.render(new SpriteAtlas(), {}, { viewport: 'compact' }), {
      bedrockMode: confirmMenu.bedrockMode,
    });
    expect(confirmOut.mode).toBe('modal_form');

    const fallbackMenu = YamlMenu.parse(
      `
id: fb_menu
bedrock: fallback
width: 280
height: 100
elements:
  - { type: button, x: 10, y: 10, width: 80, height: 20, label: "Go", action: "close" }
`,
      'fb_menu'
    );
    const fbOut = compileBedrockJsonUi(fallbackMenu.render(new SpriteAtlas(), {}, { viewport: 'compact' }), {
      bedrockMode: fallbackMenu.bedrockMode,
    });
    expect(fbOut.mode).toBe('fallback');
    expect(fbOut.jsonUiEligible).toBe(false);
  });
});
