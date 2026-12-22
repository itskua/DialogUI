import yaml from 'js-yaml';
import type { Completion, CompletionContext, CompletionResult } from '@codemirror/autocomplete';
import type { Diagnostic } from '@codemirror/lint';
import type { EditorView, Tooltip } from '@codemirror/view';
import { OBSIDIAN_CYAN, rgbToHex } from './themes';

interface KeyDoc {
  key: string;
  detail: string;
  info: string;
  insert?: string;
}

const TOP_LEVEL_DOCS: KeyDoc[] = [
  { key: 'id', detail: 'string', info: 'Unique lowercase menu identifier (defaults to filename).' },
  { key: 'width', detail: '1..992', info: 'Canvas width in Minecraft GUI pixels (default 680).', insert: 'width: 348' },
  { key: 'height', detail: '1..360', info: 'Canvas height in Minecraft GUI pixels (default 340).', insert: 'height: 224' },
  { key: 'title', detail: 'string', info: 'Native Minecraft dialog header title (supports placeholders).' },
  { key: 'external-title', detail: 'string', info: 'Button title shown when this dialog appears inside a dialog_list.' },
  { key: 'dialog-type', detail: 'enum', info: 'Native Minecraft dialog container: notice, multi_action, confirmation, dialog_list, server_links.' },
  { key: 'can-close-with-escape', detail: 'boolean', info: 'Whether pressing Escape closes this dialog (default true).' },
  { key: 'pause', detail: 'boolean', info: 'Pause singleplayer while open (cannot combine with after-action: none).' },
  { key: 'after-action', detail: 'enum', info: 'Post-action lifecycle: none, close, or wait_for_response.' },
  { key: 'hide-footer', detail: 'boolean', info: 'Hide the vanilla Done/Close footer bar (default true).' },
  { key: 'theme', detail: 'theme id', info: 'Default theme palette ID (e.g. obsidian_cyan, gilded_aether, parchment_codex).' },
  { key: 'theme-locked', detail: 'boolean', info: 'Lock menu to its declared theme, ignoring per-player overrides.' },
  { key: 'responsive', detail: 'boolean', info: 'Compile both compact (348px) and wide (552px) layouts automatically.' },
  { key: 'auto-height', detail: 'boolean', info: 'Auto-size canvas height to compiled layout container content.' },
  { key: 'refresh-ticks', detail: 'integer >= 5', info: 'Auto-refresh cadence in server ticks for live menus.' },
  { key: 'enter-ticks', detail: '2..20', info: 'Tick cadence for enter-delay / typewriter animations.' },
  { key: 'enter-duration', detail: '0..120', info: 'Total tick budget for one-shot opening animations.' },
  { key: 'default-click-sound', detail: 'sound spec', info: 'Default click sound for this menu (e.g. "minecraft:ui.button.click 0.5 1.0" or "none").' },
  { key: 'default-open-sound', detail: 'sound spec', info: 'Default sound played when this menu opens (or "none").' },
  { key: 'persist-keys', detail: 'string[]', info: 'State keys persisted per player across sessions.' },
  { key: 'state-defaults', detail: 'map', info: 'Initial key/value state bindings for placeholders and widgets.' },
  { key: 'templates', detail: 'map', info: 'Reusable local partial element lists referenced via type: use.' },
  { key: 'sprites', detail: 'list', info: 'Inline procedural sprites (rounded_box, solid_rect, nine_slice).' },
  { key: 'elements', detail: 'list', info: 'Ordered list of canvas elements, widgets, and layout containers.' },
  { key: 'breakpoints', detail: 'map', info: 'Viewport-specific layouts (compact / wide).' },
  { key: 'inputs', detail: 'list', info: 'Native Minecraft DialogInput controls (text, range, boolean, select).' },
  { key: 'items', detail: 'list', info: 'Native Minecraft ItemDialogBody entries.' },
  { key: 'submit', detail: 'list', info: 'Native Minecraft DialogAction submit buttons.' },
  { key: 'buttons', detail: 'list', info: 'Native multi_action buttons.' },
  { key: 'dialogs', detail: 'string[]', info: 'Child menu IDs for dialog_type: dialog_list.' },
  { key: 'permission', detail: 'string', info: 'Required permission node to open via /dialogui open.' },
  { key: 'command', detail: 'string', info: 'Custom top-level command (e.g. shop -> /shop).' },
  { key: 'aliases', detail: 'string[]', info: 'Aliases for the custom menu command.' },
  { key: 'pause-menu', detail: 'boolean', info: 'Expose in minecraft:pause_screen_additions.' },
  { key: 'quick-action', detail: 'boolean', info: 'Expose in minecraft:quick_actions (G key).' },
  { key: 'triggers', detail: 'map', info: 'Zero-code player triggers (on-first-join, on-join, right-click-item, key).' },
  { key: 'functions', detail: 'map', info: 'Reusable parameterized action functions invoked via call:<fn>(...).' },
  { key: 'close-on-damage', detail: 'boolean', info: 'Automatically close menu when player takes damage.' },
  { key: 'close-on-death', detail: 'boolean', info: 'Automatically close menu when player dies.' },
  { key: 'reopen-previous', detail: 'boolean', info: 'Pop back to previous menu on close when history is non-empty.' },
  { key: 'bedrock', detail: 'auto | none | command:<cmd>', info: 'Floodgate/Geyser Bedrock Form fallback behavior.' },
];

const ELEMENT_TYPES: KeyDoc[] = [
  { key: 'text', detail: 'canvas', info: 'Pixel-exact text supporting inline <#RRGGBB>, <$token>, <b>, <reset>, wrap, micro, large, typewriter.' },
  { key: 'box', detail: 'widget', info: 'Themed rounded panel with tone:, fill:, border:, sheen:, optional action: and tooltip:.' },
  { key: 'button', detail: 'widget', info: 'Clickable themed button with label:, variant:/tone:, icon:, active:, action:.' },
  { key: 'sprite', detail: 'canvas', info: 'Draws an inline, built-in, or PNG sprite with optional tint: and frames: animation.' },
  { key: 'smooth_bar', detail: 'canvas', info: 'Arbitrary-width smooth progress bar with fill:, bg:, value:, total:.' },
  { key: 'bar', detail: 'canvas', info: '10-segment (or smooth when width: is set) progress bar.' },
  { key: 'nine_slice', detail: 'canvas', info: 'Stretched 9-slice panel sprite.' },
  { key: 'hitbox', detail: 'canvas', info: 'Invisible clickable region supporting action chains, open_url:, copy:, suggest:, tooltip:.' },
  { key: 'player_head', detail: 'canvas', info: 'Vanilla 1.21.11+ player head object component with optional hat: layer.' },
  { key: 'atlas_sprite', detail: 'canvas', info: 'Vanilla Minecraft item/block atlas texture sprite.' },
  { key: 'divider', detail: 'widget', info: '1px themed horizontal divider rule.' },
  { key: 'item_slot', detail: 'widget', info: 'RPG item card/slot with material:/item:, rarity:, amount:, badge:, lore:, live slot:.' },
  { key: 'item_grid', detail: 'widget', info: 'Multi-column grid of item_slot entries.' },
  { key: 'toggle', detail: 'widget', info: 'Interactive boolean toggle switch bound to state-key.' },
  { key: 'checkbox', detail: 'widget', info: 'Interactive checkbox bound to state-key.' },
  { key: 'slider', detail: 'widget', info: 'Interactive numeric slider bound to state-key.' },
  { key: 'stepper', detail: 'widget', info: 'Interactive - / value / + stepper bound to state-key.' },
  { key: 'dropdown', detail: 'widget', info: 'Overlay dropdown selector bound to state-key.' },
  { key: 'segmented', detail: 'widget', info: 'Horizontal segmented pill control.' },
  { key: 'radio', detail: 'widget', info: 'Vertical/horizontal radio button group.' },
  { key: 'tabs', detail: 'widget', info: 'Tab bar switching a state-key.' },
  { key: 'accordion', detail: 'widget', info: 'Expandable/collapsible section containing child elements.' },
  { key: 'pager', detail: 'widget', info: 'Pagination bar bound to a page state-key.' },
  { key: 'modal', detail: 'widget', info: 'Floating overlay modal dialog controlled by open-when.' },
  { key: 'toast', detail: 'widget', info: 'Semantic notification banner (info, success, warn, danger).' },
  { key: 'graph', detail: 'widget', info: 'Interactive pannable/zoomable skill tree / node graph.' },
  { key: 'scroll_list', detail: 'widget', info: 'Scrollable list viewport with filter-key support.' },
  { key: 'radial_ring', detail: 'widget', info: 'Circular progress / cooldown gauge.' },
  { key: 'sparkline', detail: 'widget', info: 'Compact trend line chart.' },
  { key: 'radar_chart', detail: 'widget', info: 'Multi-axis RPG stat polygon.' },
  { key: 'map_view', detail: 'widget', info: 'Live world map widget with pan/zoom, waypoints, and coordinate click actions.' },
  { key: 'repeat', detail: 'flow', info: 'Repeats child elements across items: or count: in a grid.' },
  { key: 'column', detail: 'layout', info: 'Vertical layout container (aliases: vstack, stack).' },
  { key: 'row', detail: 'layout', info: 'Horizontal layout container (alias: hstack).' },
  { key: 'grid', detail: 'layout', info: 'Fixed-column layout grid container.' },
  { key: 'card', detail: 'layout', info: 'Themed container box with optional title, subtitle, padding, and children.' },
  { key: 'spacer', detail: 'layout', info: 'Fixed gap spacer inside a row or column.' },
  { key: 'use', detail: 'partial', info: 'Expands a reusable partial/template with parameter substitution.' },
];

const THEME_TOKENS: { token: string; rgb: number; info: string }[] = [
  { token: '$bg', rgb: OBSIDIAN_CYAN.bg, info: 'Deepest canvas background' },
  { token: '$surface', rgb: OBSIDIAN_CYAN.surface, info: 'Primary panel surface' },
  { token: '$surface_alt', rgb: OBSIDIAN_CYAN.surfaceAlt, info: 'Alternating panel surface' },
  { token: '$elevated', rgb: OBSIDIAN_CYAN.elevated, info: 'Raised card / secondary button surface' },
  { token: '$recess', rgb: OBSIDIAN_CYAN.recess, info: 'Recessed slot / well surface' },
  { token: '$sheen', rgb: OBSIDIAN_CYAN.sheen, info: 'Top bevel sheen highlight' },
  { token: '$border', rgb: OBSIDIAN_CYAN.border, info: 'Subtle panel border' },
  { token: '$border_strong', rgb: OBSIDIAN_CYAN.borderStrong, info: 'Prominent control border' },
  { token: '$border_active', rgb: OBSIDIAN_CYAN.borderActive, info: 'Active / focused highlight border' },
  { token: '$divider', rgb: OBSIDIAN_CYAN.divider, info: 'Horizontal divider rule' },
  { token: '$text', rgb: OBSIDIAN_CYAN.text, info: 'Primary readable text' },
  { token: '$text_secondary', rgb: OBSIDIAN_CYAN.textSecondary, info: 'Secondary body text' },
  { token: '$text_muted', rgb: OBSIDIAN_CYAN.textMuted, info: 'Muted caption / label text' },
  { token: '$text_dim', rgb: OBSIDIAN_CYAN.textDim, info: 'Disabled / dim text' },
  { token: '$on_accent', rgb: OBSIDIAN_CYAN.onAccent, info: 'Contrasting text on primary/gold/success fills' },
  { token: '$primary', rgb: OBSIDIAN_CYAN.primary, info: 'Primary brand accent' },
  { token: '$primary_soft', rgb: OBSIDIAN_CYAN.primarySoft, info: 'Softer highlight of primary accent' },
  { token: '$success', rgb: OBSIDIAN_CYAN.success, info: 'Positive / success semantic accent' },
  { token: '$gold', rgb: OBSIDIAN_CYAN.gold, info: 'Gold / warning / legendary accent' },
  { token: '$epic', rgb: OBSIDIAN_CYAN.epic, info: 'Epic / arcane purple accent' },
  { token: '$danger', rgb: OBSIDIAN_CYAN.danger, info: 'Danger / destructive red accent' },
];

const BUILT_IN_ICONS = [
  'ico_check', 'ico_close', 'ico_info', 'ico_warn', 'ico_lock', 'ico_star', 'ico_diamond',
  'ico_heart', 'ico_shield', 'ico_sword', 'ico_gear', 'ico_coin', 'ico_clock', 'ico_target',
  'ico_chev_up', 'ico_chev_down', 'ico_chev_left', 'ico_chev_right', 'ico_plus', 'ico_minus',
];

const ACTION_PREFIXES: KeyDoc[] = [
  { key: 'set_state:', detail: 'key=value', info: 'Updates a session state key and re-renders.' },
  { key: 'toggle_state:', detail: 'key', info: 'Flips a boolean state key and re-renders.' },
  { key: 'step_state:', detail: 'key:delta[:min[:max]]', info: 'Increments/decrements a numeric state key with optional clamping.' },
  { key: 'clear_state:', detail: 'key', info: 'Removes a session state key and re-renders.' },
  { key: 'open_menu:', detail: 'menu_id', info: 'Replaces current dialog with another DialogUI menu.' },
  { key: 'push_menu:', detail: 'menu_id', info: 'Pushes current menu onto navigation history and opens target menu.' },
  { key: 'back', detail: 'nav', info: 'Pops back to the previous menu (or closes if stack is empty).' },
  { key: 'close', detail: 'lifecycle', info: 'Closes the dialog.' },
  { key: 'sound:', detail: 'key [vol] [pitch] | none', info: 'Plays a Minecraft sound, or "sound:none" to suppress default click sound.' },
  { key: 'msg:', detail: 'MiniMessage', info: 'Sends a formatted chat message to the player.' },
  { key: 'actionbar:', detail: 'MiniMessage', info: 'Sends an actionbar message to the player.' },
  { key: 'command:', detail: 'cmd', info: 'Runs a command as the clicking player.' },
  { key: 'console:', detail: 'cmd', info: 'Runs a command as server console.' },
  { key: 'set_theme:', detail: 'theme_id', info: 'Changes and persists the player theme.' },
  { key: 'toggle_viewport', detail: 'viewport', info: 'Toggles between compact and wide viewports.' },
  { key: 'open_url:', detail: 'https://...', info: 'Native client URL confirmation prompt.' },
  { key: 'copy:', detail: 'text', info: 'Native client copy-to-clipboard action.' },
  { key: 'suggest:', detail: '/cmd', info: 'Native client chat command suggestion.' },
  { key: 'command_template:', detail: '/cmd $(key)', info: 'Native Minecraft 1.21.11+ command template with $(input) macro.' },
  { key: 'if:', detail: 'cond?then:else', info: 'Conditional inline action branch.' },
  { key: 'require_money:', detail: 'amount', info: 'Requires Vault balance >= amount (stops chain otherwise).' },
  { key: 'take_money:', detail: 'amount', info: 'Withdraws Vault currency.' },
  { key: 'give_money:', detail: 'amount', info: 'Deposits Vault currency.' },
  { key: 'require_perm:', detail: 'node', info: 'Requires Bukkit permission node.' },
  { key: 'require_item:', detail: 'material[:qty]', info: 'Requires player inventory to contain item.' },
  { key: 'take_item:', detail: 'material[:qty]', info: 'Removes items from player inventory.' },
  { key: 'give_item:', detail: 'material[:qty]', info: 'Gives items to player inventory.' },
];

const KNOWN_TOP_LEVEL_SET = new Set([
  ...TOP_LEVEL_DOCS.map((d) => d.key),
  'hide_footer', 'compact-height', 'wide-height', 'public', 'command-openable',
  'command-description', 'click-sound', 'open-sound', 'dialog_type', 'external_title',
  'can_close_with_escape', 'after_action', 'submit-columns', 'submit_columns', 'columns',
  'exit-label', 'exit_label', 'exit-width', 'exit_width', 'button-width', 'button_width',
  'yes', 'no', 'true', 'false', 'confirm', 'cancel',
]);

const KNOWN_TYPES_SET = new Set([
  ...ELEMENT_TYPES.map((d) => d.key),
  'nineslice', 'skill_tree', 'vstack', 'stack', 'hstack',
]);

const ELEMENT_KEY_DOCS: KeyDoc[] = [
  { key: 'type', detail: 'element type', info: 'Element, widget, or layout container type.' },
  { key: 'x', detail: 'px', info: 'Horizontal canvas coordinate in pixels.' },
  { key: 'y', detail: 'px', info: 'Vertical canvas coordinate in pixels.' },
  { key: 'width', detail: 'px', info: 'Element width in pixels.' },
  { key: 'height', detail: 'px', info: 'Element height in pixels.' },
  { key: 'when', detail: 'condition', info: 'Show element only when condition evaluates true.' },
  { key: 'text', detail: 'string', info: 'Text string (supports {placeholders} and <#hex>, <$token>, <b>, <reset>).' },
  { key: 'label', detail: 'string', info: 'Button or control display label.' },
  { key: 'color', detail: 'color|$token', info: 'Text or divider color (#RRGGBB or $token).' },
  { key: 'align', detail: 'left|center|right', info: 'Text horizontal alignment.' },
  { key: 'micro', detail: 'boolean', info: 'Use crisp 6px small-caps micro font.' },
  { key: 'large', detail: 'boolean', info: 'Use 2x (16px) display font.' },
  { key: 'bold', detail: 'boolean', info: 'Render text bold.' },
  { key: 'shadow', detail: 'boolean', info: 'Drop shadow behind text (defaults to theme contrast).' },
  { key: 'wrap', detail: 'boolean', info: 'Word-wrap text within max-width.' },
  { key: 'max-width', detail: 'px', info: 'Maximum text width before truncation or wrapping.' },
  { key: 'line-height', detail: 'px', info: 'Line spacing for wrapped text.' },
  { key: 'max-lines', detail: 'int', info: 'Maximum wrapped lines to draw.' },
  { key: 'typewriter', detail: 'bool|int', info: 'Chars per frame for typewriter reveal.' },
  { key: 'enter-delay', detail: 'ticks', info: 'Reveal element after N animation frames.' },
  { key: 'tone', detail: 'semantic tone', info: 'Semantic color tone (surface, elevated, recess, info, primary, success, warn, gold, epic, danger).' },
  { key: 'variant', detail: 'button style', info: 'Button style: primary, secondary, gold, success, danger.' },
  { key: 'fill', detail: 'color|$token', info: 'Background fill color.' },
  { key: 'border', detail: 'color|$token', info: 'Border color.' },
  { key: 'sheen', detail: 'color|$token', info: 'Top bevel highlight color.' },
  { key: 'action', detail: 'action chain', info: 'Semicolon-separated action chain on click.' },
  { key: 'tooltip', detail: 'string', info: 'Hover tooltip text (supports \\n newlines).' },
  { key: 'icon', detail: 'ico_*', info: 'Built-in 8x8 monochrome icon ID.' },
  { key: 'material', detail: 'mc item', info: 'Minecraft material ID (alias: item).' },
  { key: 'item', detail: 'mc item', info: 'Alias for material on item_slot / items.' },
  { key: 'rarity', detail: 'tier', info: 'common, uncommon, rare, epic, legendary.' },
  { key: 'state-key', detail: 'string', info: 'Session state key bound to this widget.' },
  { key: 'sprite', detail: 'sprite id', info: 'Inline, built-in, or asset sprite ID.' },
  { key: 'tint', detail: 'color|$token', info: 'Multiplicative sprite tint.' },
  { key: 'value', detail: 'int|{key}', info: 'Current progress bar / gauge value.' },
  { key: 'total', detail: 'int|{key}', info: 'Maximum progress bar / gauge value.' },
  { key: 'bg', detail: 'color|$token', info: 'Background track color.' },
  { key: 'padding', detail: 'px', info: 'Inner padding for layout containers.' },
  { key: 'gap', detail: 'px', info: 'Spacing between container children.' },
  { key: 'children', detail: 'list', info: 'Nested child elements inside a layout container.' },
];

const DOC_LOOKUP = new Map<string, KeyDoc>();
for (const d of [...TOP_LEVEL_DOCS, ...ELEMENT_KEY_DOCS]) {
  if (!DOC_LOOKUP.has(d.key)) DOC_LOOKUP.set(d.key, d);
}
const TOKEN_LOOKUP = new Map(THEME_TOKENS.map((t) => [t.token, t]));

function levenshtein(a: string, b: string): number {
  const m = a.length;
  const n = b.length;
  if (Math.abs(m - n) > 3) return Math.abs(m - n);
  let prev = Array.from({ length: n + 1 }, (_, j) => j);
  let curr = new Array<number>(n + 1);
  for (let i = 1; i <= m; i++) {
    curr[0] = i;
    for (let j = 1; j <= n; j++) {
      const cost = a[i - 1] === b[j - 1] ? 0 : 1;
      curr[j] = Math.min(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost);
    }
    [prev, curr] = [curr, prev];
  }
  return prev[n];
}

function closestMatch(needle: string, candidates: Iterable<string>): string | null {
  const lower = needle.toLowerCase();
  const maxDist = lower.length >= 7 ? 3 : 2;
  let best: string | null = null;
  let bestDist = maxDist + 1;
  for (const cand of candidates) {
    const d = levenshtein(lower, cand.toLowerCase());
    if (d > 0 && d < bestDist) {
      bestDist = d;
      best = cand;
    }
  }
  return best;
}

/** Context-aware CodeMirror completion source for DialogUI YAML menus. */
export function dialoguiCompletionSource(context: CompletionContext): CompletionResult | null {
  const line = context.state.doc.lineAt(context.pos);
  const before = line.text.slice(0, context.pos - line.from);

  // 1. Inside inline rich-text tag <$... or <b
  const richMatch = before.match(/<(\$[a-zA-Z0-9_-]*|[a-zA-Z/]*)$/);
  if (richMatch) {
    const start = context.pos - richMatch[1].length;
    const options: Completion[] = [
      ...THEME_TOKENS.map((t) => ({
        label: t.token,
        type: 'variable',
        detail: rgbToHex(t.rgb),
        info: t.info,
        apply: `${t.token}>`,
      })),
      { label: 'b', type: 'keyword', detail: 'bold on', apply: 'b>' },
      { label: '/b', type: 'keyword', detail: 'bold off', apply: '/b>' },
      { label: 'reset', type: 'keyword', detail: 'reset style', apply: 'reset>' },
    ];
    return { from: start, options, validFor: /^[$a-zA-Z0-9_/-]*$/ };
  }

  // 2. Theme token value ($...)
  const tokenMatch = before.match(/\$[a-zA-Z0-9_-]*$/);
  if (tokenMatch) {
    const start = context.pos - tokenMatch[0].length;
    return {
      from: start,
      options: THEME_TOKENS.map((t) => ({
        label: t.token,
        type: 'variable',
        detail: rgbToHex(t.rgb),
        info: t.info,
      })),
      validFor: /^\$[a-zA-Z0-9_-]*$/,
    };
  }

  // 3. Value completions after "key: "
  const kvMatch = before.match(/^\s*(?:-\s*)?([a-zA-Z0-9_-]+):\s*(.*)$/);
  if (kvMatch) {
    const key = kvMatch[1].toLowerCase();
    const rawVal = kvMatch[2].replace(/^['"]/, '');
    const from = context.pos - rawVal.length;

    if (key === 'type') {
      return {
        from,
        options: ELEMENT_TYPES.map((t) => ({
          label: t.key,
          type: 'type',
          detail: t.detail,
          info: t.info,
        })),
        validFor: /^[a-zA-Z0-9_-]*$/,
      };
    }
    if (key === 'dialog-type' || key === 'dialog_type') {
      return {
        from,
        options: ['notice', 'multi_action', 'confirmation', 'dialog_list', 'server_links'].map((v) => ({
          label: v,
          type: 'enum',
        })),
      };
    }
    if (key === 'after-action' || key === 'after_action') {
      return {
        from,
        options: ['none', 'close', 'wait_for_response'].map((v) => ({ label: v, type: 'enum' })),
      };
    }
    if (key === 'theme') {
      return {
        from,
        options: ['obsidian_cyan', 'gilded_aether', 'parchment_codex', 'nether_ember', 'emerald_grove', 'vanilla_slate'].map((v) => ({
          label: v,
          type: 'constant',
        })),
      };
    }
    if (key === 'tone') {
      return {
        from,
        options: ['surface', 'surface_alt', 'elevated', 'recess', 'info', 'primary', 'success', 'warn', 'gold', 'epic', 'danger'].map((v) => ({
          label: v,
          type: 'enum',
        })),
      };
    }
    if (key === 'variant') {
      return {
        from,
        options: ['primary', 'secondary', 'gold', 'success', 'danger'].map((v) => ({ label: v, type: 'enum' })),
      };
    }
    if (key === 'align') {
      return {
        from,
        options: ['left', 'center', 'right'].map((v) => ({ label: v, type: 'enum' })),
      };
    }
    if (key === 'rarity') {
      return {
        from,
        options: ['common', 'uncommon', 'rare', 'epic', 'legendary'].map((v) => ({ label: v, type: 'enum' })),
      };
    }
    if (key === 'icon') {
      return {
        from,
        options: BUILT_IN_ICONS.map((v) => ({ label: v, type: 'constant', detail: '8x8 built-in' })),
      };
    }
    if (key === 'action' || key === 'on-change' || key === 'on-select' || key === 'confirm-action' || key === 'cancel-action') {
      const segMatch = rawVal.match(/([^;]*)$/);
      const seg = segMatch ? segMatch[1].trimStart() : rawVal;
      const segFrom = context.pos - seg.length;
      return {
        from: segFrom,
        options: ACTION_PREFIXES.map((a) => ({
          label: a.key,
          type: 'function',
          detail: a.detail,
          info: a.info,
        })),
        validFor: /^[a-zA-Z0-9_:-]*$/,
      };
    }
    if (['color', 'fill', 'border', 'sheen', 'tint', 'bg'].includes(key)) {
      return {
        from,
        options: THEME_TOKENS.map((t) => ({
          label: t.token,
          type: 'variable',
          detail: rgbToHex(t.rgb),
          info: t.info,
        })),
      };
    }
    return null;
  }

  // 4. Key name completion (top-level vs nested)
  const keyMatch = before.match(/^(\s*)(?:-\s*)?([a-zA-Z0-9_-]*)$/);
  if (keyMatch && (context.explicit || keyMatch[2].length >= 1)) {
    const indent = keyMatch[1].length;
    const prefix = keyMatch[2];
    const from = context.pos - prefix.length;
    const pool = indent === 0 && !before.trimStart().startsWith('-') ? TOP_LEVEL_DOCS : ELEMENT_KEY_DOCS;
    return {
      from,
      options: pool.map((d) => ({
        label: d.key,
        type: 'property',
        detail: d.detail,
        info: d.info,
        apply: d.insert ?? `${d.key}: `,
      })),
      validFor: /^[a-zA-Z0-9_-]*$/,
    };
  }

  return null;
}

/** Hover tooltip showing key & $theme token documentation inside the YAML editor. */
export function dialoguiHoverTooltip(view: EditorView, pos: number): Tooltip | null {
  const line = view.state.doc.lineAt(pos);
  const col = pos - line.from;
  const text = line.text;

  // Check if hovering a $token
  let start = col;
  let end = col;
  while (start > 0 && /[$a-zA-Z0-9_-]/.test(text[start - 1])) start--;
  while (end < text.length && /[a-zA-Z0-9_-]/.test(text[end])) end++;
  const word = text.slice(start, end);
  if (word.startsWith('$') && TOKEN_LOOKUP.has(word)) {
    const tok = TOKEN_LOOKUP.get(word)!;
    const hex = rgbToHex(tok.rgb);
    return {
      pos: line.from + start,
      end: line.from + end,
      above: true,
      create() {
        const dom = document.createElement('div');
        dom.className = 'cm-dialogui-hover';
        dom.innerHTML = `<div class="cm-hover-title"><span class="cm-hover-swatch" style="background:${hex}"></span><strong>${tok.token}</strong> <code>${hex}</code></div><div class="cm-hover-desc">${tok.info}</div>`;
        return { dom };
      },
    };
  }

  // Check if hovering a YAML key before ':'
  const keyMatch = text.match(/^(\s*(?:-\s*)?)([a-zA-Z0-9_-]+)\s*:/);
  if (keyMatch) {
    const keyStart = keyMatch[1].length;
    const keyEnd = keyStart + keyMatch[2].length;
    if (col >= keyStart && col <= keyEnd) {
      const doc = DOC_LOOKUP.get(keyMatch[2]);
      if (doc) {
        return {
          pos: line.from + keyStart,
          end: line.from + keyEnd,
          above: true,
          create() {
            const dom = document.createElement('div');
            dom.className = 'cm-dialogui-hover';
            dom.innerHTML = `<div class="cm-hover-title"><strong>${doc.key}</strong> <code>${doc.detail}</code></div><div class="cm-hover-desc">${doc.info}</div>`;
            return { dom };
          },
        };
      }
    }
  }
  return null;
}

function findLineOffset(docText: string, needleRegex: RegExp, fromLine = 0): { from: number; to: number } | null {
  const lines = docText.split('\n');
  let offset = 0;
  for (let i = 0; i < lines.length; i++) {
    const line = lines[i];
    if (i >= fromLine) {
      const m = line.match(needleRegex);
      if (m && m.index !== undefined) {
        return { from: offset + m.index, to: offset + m.index + m[0].length };
      }
    }
    offset += line.length + 1;
  }
  return null;
}

/** Live CodeMirror YAML linter mirroring Java MenuValidator rules with "did you mean?" suggestions. */
export function lintDialogYaml(docText: string): Diagnostic[] {
  const diagnostics: Diagnostic[] = [];
  if (!docText.trim()) return diagnostics;

  let parsed: unknown;
  try {
    parsed = yaml.load(docText);
  } catch (err) {
    const e = err as { message?: string; mark?: { line?: number; column?: number } };
    const lineNum = e?.mark?.line ?? 0;
    const lines = docText.split('\n');
    let from = 0;
    for (let i = 0; i < Math.min(lineNum, lines.length); i++) from += lines[i].length + 1;
    const to = Math.min(docText.length, from + Math.max(1, (lines[lineNum]?.length ?? 1)));
    diagnostics.push({
      from,
      to,
      severity: 'error',
      message: e?.message ?? 'YAML syntax error',
    });
    return diagnostics;
  }

  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
    diagnostics.push({ from: 0, to: Math.min(docText.length, 20), severity: 'error', message: 'Menu YAML root must be a mapping.' });
    return diagnostics;
  }

  const root = parsed as Record<string, unknown>;

  // 1. Unknown top-level keys
  for (const key of Object.keys(root)) {
    if (!KNOWN_TOP_LEVEL_SET.has(key)) {
      const loc = findLineOffset(docText, new RegExp(`^${key.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}\\s*:`, 'm')) ?? { from: 0, to: 1 };
      const suggestion = closestMatch(key, KNOWN_TOP_LEVEL_SET);
      diagnostics.push({
        from: loc.from,
        to: loc.to,
        severity: 'warning',
        message: `Unknown top-level key '${key}'${suggestion ? ` — did you mean '${suggestion}'?` : ''}`,
      });
    }
  }

  // 2. Canvas bounds
  const w = typeof root.width === 'number' ? root.width : 680;
  const h = typeof root.height === 'number' ? root.height : 340;
  if (w < 1 || w > 992) {
    const loc = findLineOffset(docText, /^width:\s*.+/) ?? { from: 0, to: 1 };
    diagnostics.push({ from: loc.from, to: loc.to, severity: 'error', message: `Canvas width ${w} out of range [1, 992].` });
  }
  if (h < 1 || h > 360) {
    const loc = findLineOffset(docText, /^height:\s*.+/) ?? { from: 0, to: 1 };
    diagnostics.push({ from: loc.from, to: loc.to, severity: 'error', message: `Canvas height ${h} out of range [1, 360].` });
  }

  // 3. pause + after-action: none safety rule
  const pause = root.pause === true;
  const afterRaw = root['after-action'] ?? root.after_action;
  if (pause && typeof afterRaw === 'string' && afterRaw.trim().toLowerCase() === 'none') {
    const loc = findLineOffset(docText, /^after[-_]action:\s*.+/) ?? { from: 0, to: 1 };
    diagnostics.push({
      from: loc.from,
      to: loc.to,
      severity: 'error',
      message: "Cannot combine 'pause: true' with 'after-action: none' (Minecraft forbids it; use 'close' or 'wait_for_response').",
    });
  }

  // 4. Scan element types & static Y bounds
  const walkElements = (arr: unknown, maxH: number) => {
    if (!Array.isArray(arr)) return;
    for (const item of arr) {
      if (!item || typeof item !== 'object' || Array.isArray(item)) continue;
      const el = item as Record<string, unknown>;
      if (typeof el.type === 'string') {
        const t = el.type.trim().toLowerCase();
        if (t && !KNOWN_TYPES_SET.has(t)) {
          const loc = findLineOffset(docText, new RegExp(`type:\\s*['"]?${t.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}['"]?`)) ?? { from: 0, to: 1 };
          const sug = closestMatch(t, KNOWN_TYPES_SET);
          diagnostics.push({
            from: loc.from,
            to: loc.to,
            severity: 'warning',
            message: `Unknown element type '${t}'${sug ? ` — did you mean '${sug}'?` : ''}`,
          });
        }
      }
      if (typeof el.y === 'number' && (el.y < 0 || el.y >= maxH)) {
        const loc = findLineOffset(docText, new RegExp(`\\by:\\s*${el.y}\\b`)) ?? { from: 0, to: 1 };
        diagnostics.push({
          from: loc.from,
          to: loc.to,
          severity: 'error',
          message: `Static y=${el.y} is outside canvas height [0, ${maxH}).`,
        });
      }
      if (Array.isArray(el.elements)) walkElements(el.elements, maxH);
      if (Array.isArray(el.children)) walkElements(el.children, maxH);
    }
  };
  walkElements(root.elements, h);

  return diagnostics;
}
