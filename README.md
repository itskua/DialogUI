# DialogUI

DialogUI is a 2D dialog UI engine for Paper servers. It renders custom full-screen menus inside Minecraft's native dialog screen with declarative YAML files, drop-in PNG sprites, and a Java API. The repository contains the core plugin in `dialogui/` and one official addon under `addons/`:

- DialogUI is the core engine. It builds menus from `plugins/DialogUI/menus/*.yml`, compiles PNG assets into bitmap fonts, builds the resource pack, and hosts the pack through Nexo 1.30+ or a built-in HTTP server.
- DialogUI-Skript (`addons/DialogUI-Skript/`) is the Skript 2.17+ addon. It lets scripts build menus, register assets, open menus, handle clicks and pack status events, and update session state through `dialogui` syntax.

Read the full documentation at [itskua.gitbook.io/dialogui](https://itskua.gitbook.io/dialogui/).

## DialogUI Studio (Interactive Web Preview & Visual Builder)

DialogUI ships a zero-backend static web studio in [`web/`](web/) (auto-deployed via [`.github/workflows/pages.yml`](.github/workflows/pages.yml)) with exact 1:1 Java ↔ Web rendering parity:

- **Live YAML Editor** with schema-driven CodeMirror autocomplete, hover docs, inline `$token` swatches, and live linter squiggles matching `/dialogui validate`.
- **Two-Way Visual Canvas Builder** — toggle **Build** mode to click-select elements (jumping directly to their YAML node), drag-move with 4px/8px snap guides, and drag-resize `width`/`height` live in YAML.
- **Visual `$token` Theme Builder** — live-edit custom palettes and export drop-in `plugins/DialogUI/themes/<id>.yml` files.
- **Mojang Vanilla Asset Loader (`MC Assets`)** — fetches `ascii.png`, vanilla item/block textures, and GUI sprites directly in the browser from Mojang's CDN and caches them in IndexedDB.
- **Live Server Dev Bridge (`/dialogui dev start`)** — opt-in, localhost-only WebSocket bridge with one-time session tokens to hot-reload menus directly onto your in-game Minecraft client in under 1 second.

```bash
cd web && npm install && npm run dev
```

## What DialogUI does

- Ships universal Java 21 JARs for `DialogUI` and `DialogUI-Skript` that run on Paper 1.21.11 through 26.4 on Java 21 or newer. The repository builds with Gradle 9.9.4 using shared conventions in `build-logic/` and the `gradle/libs.versions.toml` version catalog. `testAll` runs the Paper 1.21.11 / JDK 21 suite, `testPaper26All` runs the suite on JDK 25 against Paper 26.3 using the exact compiled Java 21 JAR, and `verifyAbi` checks bytecode major version `65` and Paper 26.3 / Adventure 5.2.0 ABI resolution.
- Ships one resource pack layout for formats `75` through `104` (`min_format: 75`, `max_format: 104`). The universal pack shares the `oath_v75` and `oath_v97` shader overlays, so mixed-client ViaVersion servers render menus on 1.21.11 and 26.4 clients at the same time.
- Loads declarative YAML menus from `plugins/DialogUI/menus/*.yml` with sprites, inline boxes, regular and micro small-caps text, progress bars, click hitboxes, `{placeholder}` values, `when` conditions, and chained click actions. Menus can also register their own player commands with top-level `command:` and `aliases:` keys.
- Ships a modular declarative widget library built from shared themed surfaces: `dropdown`, `toggle`, `stepper`, `slider`, `segmented`, `checkbox`, `radio`, `tabs`, `accordion`, `pager`, `modal`, `toast`, `item_slot`, `item_grid`, and interactive pan-and-zoom `graph` / `skill_tree`. Widgets manage session state directly (`toggle_state`, `step_state`, `clear_state`), support `when:`/`on-change:`, and auto-register their deduplicated sprites and hitboxes; `dropdown` and `modal` render in an occlusion-isolated overlay pass (priorities `10` and `20`) with backdrop hitboxes, `graph`/`skill_tree` clips nodes, edges, starfields, and hitboxes inside a camera `PixelCanvas.Viewport`, and `item_slot`/`item_grid` cards add rarity borders and native `minecraft:item` hover tooltips.
- Supports all native Minecraft protocol dialog types through top-level `dialog-type:` (`notice`, `multi_action` with `submit-columns:`, `confirmation` with `yes:`/`no:`, `dialog_list` with `dialogs:`/`columns:`/`button-width:`/`exit-label:`, and `server_links` with `columns:`/`button-width:`/`exit-label:`), plus `title:` and `external-title:` headers.
- Includes a hitbox wireframe debugger at `/dialogui debug <menu> [player]` (and `on`/`off` toggles) that outlines hit regions and prints `x,y WxH` tags in-game.
- Supports responsive viewports: `compact` (348 px wide, Auto-safe default) and `wide` (552 px desktop mode). Players switch with `/dialogui view <compact|wide>`, menus override layout per viewport with `breakpoints:`, `{viewport}` resolves to the active viewport, and `set_viewport` / `toggle_viewport` actions switch it from hitboxes.
- Adds the v2.2 theme system with six built-in palettes (`obsidian_cyan`, `gilded_aether`, `parchment_codex`, `nether_ember`, `emerald_grove`, `vanilla_slate`), `$token` colors (`$surface`, `$text`, `$primary`, `$border_active`, `$gold`, `$danger`, and more), per-player themes via `/dialogui theme <id|list|reset> [player]`, `set_theme:<id>` / `reset_theme` actions, `{theme}` and `theme == <id>` conditions, menu `theme:` / `theme-locked:` defaults, and custom `plugins/DialogUI/themes/*.yml` palettes with `extends:`.
- Adds responsive auto-layout containers (`column`, `row`, `grid`, `card`, `spacer`) and themed primitives (`box`, `button`, `divider`) compiled at load time. One `responsive: true` element list builds both `compact` (348 px) and `wide` (552 px) plans with `compact-height` / `wide-height` or `auto-height`, plus reusable `templates:` and `plugins/DialogUI/partials/*.yml` expanded through `type: include` with `{{param}}` / `{{param|default}}` placeholders.
- Includes focused pure-YAML examples in `dialogui/examples/`: `showcase_hub.yml`, `demo_visuals.yml`, `demo_form.yml`, `demo_settings.yml`, `demo_widgets.yml`, `demo_overlays.yml`, `demo_loadout.yml`, `demo_native_hub.yml`, `demo_confirm.yml`, `demo_links.yml`, `class_selector.yml`, `class_skills.yml`, `wayfinder.yml`, `wayfinder_warps.yml`, `demo_themes.yml`, `demo_layout.yml`, `demo_skill_tree.yml`, and `demo_rpg_quest.yml`.
- Adds Phase 3 authoring ergonomics: inline `shape: nine_slice` panels, `type: nine_slice`, arbitrary-width `type: smooth_bar` (and `width:` on `type: bar`), wrapped/truncated `type: text` with `wrap:`, `line-height:`, `max-lines:`, and micro `max-width:`, `type: repeat` list/grid/pagination templating, and a compiled, bounded `when:` boolean/numeric expression AST (`&&`, `||`, `!`, parentheses, `==`, `!=`, `<`, `<=`, `>`, `>=`, truthy keys, `{key}`, and `%papi%`).
- Adds built-in UX and navigation actions (`back`, `push_menu:<id>` / `push:<id>`, `sound:<key>[:<volume>[:<pitch>]]`, MiniMessage `message:`/`msg:` and `actionbar:`), a bounded per-player menu navigation stack (`pushMenu`, `popMenu`, `clearHistory`, `historyDepth`), a `PlaceholderProvider` SPI with `registerPlaceholder`/`unregisterPlaceholder`/`placeholderKeys`, and optional soft-depend `PlaceholderAPI` `%placeholder%` resolution with zero compile-time dependency.
- Renders HiDPI scaled sprites, 9-slice panels, smooth arbitrary-width bars, 2x display title text (`l0..l8` / `drawLargeText` / `large: true`), and bounds-clipped camera viewports (`PixelCanvas.viewport(...)`) through `SpriteAtlas` / `PackIO` / `PixelCanvas` (`registerStandaloneScaled`, `registerNineSlice`, `drawSmoothBar`, `drawNineSlice`, `drawWrappedText`, `drawWrappedMicro`, `drawLargeText`, `drawWrappedLargeText`, `viewport`, and composable `PixelCanvas.subCanvas(offsetX, offsetY)`), plus `DialogFonts.truncateMicro`, `wrapMicro`, `measureLarge`, `truncateLarge`, and `wrapLarge`.
- Renders native Paper 1.21.11–26.4 dialog forms from Java or YAML with `DialogInputSpec` text and multiline fields, number range sliders, boolean toggles, and single-option selectors, `ItemBodySpec` item bodies, and `DialogButtonSpec` submit footers, then extracts typed `DialogResponseView` values through `DialogEngine.ClickContext`, `DialogClickEvent`, and `{input.<key>}` placeholders in YAML click actions.
- Supports complete hitbox interactivity: text tooltips (`tooltip:`), item hovers (`PixelCanvas.addItemHitbox` / `HoverEvent.showItem`), and native client click actions (`open_url:` / `addUrlHitbox` with strict `http://` and `https://` validation, `copy:` / `addCopyHitbox`, and `suggest:` / `addSuggestHitbox`).
- Draws live player heads (`PixelCanvas.drawPlayerHead` / `type: player_head`) and native atlas sprites (`PixelCanvas.drawAtlasSprite` / `type: atlas_sprite`) through Adventure `ObjectComponent` with an 8 px advance and zero resource-pack glyphs required.
- Refreshes live menus on a tick interval with `refresh-ticks`. Built-in placeholders such as `{player}`, `{ping}`, `{online}`, `{world}`, `{x}`, `{y}`, `{z}`, `{biome}`, `{facing}`, `{tick}`, and `{viewport}` update on every refresh tick, and DialogUI sends a new dialog only when the compiled frame changes.
- Animates sprites and text from YAML with frame lists, tint frames, frame durations, `loop`, `ping_pong`, or `once` playback, plus bounded one-shot opening reveals (`enter-ticks`, `enter-duration`, per-element `enter-delay`, and `typewriter` text reveal) that automatically stop refreshing once settled.
- Draws live map and radar layouts from Java with `PixelCanvas.drawTileGrid`, `drawDashedLine`, and `drawMarker` using the built-in `px_4`, `px_6`, `px_8`, arrow, pin, player, pulse, zoom, compass, and target sprites.
- Turns drop-in PNG files in `plugins/DialogUI/assets/` and plugin sprite sheets into bitmap fonts without manual font JSON editing.
- Detects Nexo 1.30+ in `auto` mode, merges DialogUI assets into Nexo's pack, and keeps Nexo's pack metadata, icon, translations, and overlays intact. When Nexo is absent, DialogUI hosts the pack from a built-in HTTP server.
- Exposes `DialogUI.engine()` and a Bukkit `ServicesManager` provider so other plugins can register sprites, seed editable YAML menus, bind Java callbacks, register live menus with `registerLiveMenu` and `openLive`, push/pop bounded navigation history, supply `PlaceholderProvider` values, supply native fallback dialogs with action allowlists, enforce per-menu `permission` and `command-openable` rules, register custom `PackHost` implementations and `ActionHandler` click types, batch-update session state with `updateState`, broadcast refreshes, and clean up owned registrations (including placeholders) with `unregisterAll(owner)`.
- Ships `DialogUI-Skript`, a Skript 2.17+ addon that builds and registers DialogUI menus and assets from scripts, fires click, open, close, and pack status events, and reads or updates session state, viewport presets, and themes (`dialogui theme of %players%`, `dialogui themes`, and `set/reset dialogui theme of %players%`).

## Server folder layout

```text
server/
└── plugins/
    ├── DialogUI-3.0.0.jar               # Core Plugin (Required) — Paper 1.21.11-26.4, Java 21+
    ├── DialogUI-Skript-3.0.0.jar        # Official Addon (Optional) — requires DialogUI + Skript 2.17+
    ├── DialogUI/
    │   ├── config.yml                    # Default theme, pack hosting, HTTP bind and URL, shaders, cache, click rate limit
    │   ├── menus/
    │   │   ├── welcome.yml               # Created when menus/ has no .yml files
    │   │   └── *.yml                     # Your custom menus
    │   ├── themes/
    │   │   └── *.yml                     # Optional custom theme palettes (override or extends built-ins)
    │   ├── partials/
    │   │   └── *.yml                     # Optional reusable element partials for type: include
    │   ├── assets/
    │   │   └── *.png                     # Drop-in PNG sprites, scanned recursively
    │   └── pack/
    │       ├── dialogui-pack.zip        # Stable filename copy of the pack
    │       └── <sha1>.zip                # Content-addressed pack ZIP; stale 40-hex archives are pruned
    └── DialogUI-Skript/                 # Skript addon resource files when installed
```

## Quick start

1. Build and verify the universal JARs with the Gradle wrapper. The build compiles every module with the JDK 21 toolchain, runs `testPaper26All` and `verifyAbi` with the JDK 25 toolchain, and downloads missing toolchains through the Foojay resolver.

   ```bash
   ./gradlew testAll testPaper26All verifyAbi stageDist --no-daemon
   ```

   `testAll` runs the Paper 1.21.11 / JDK 21 test suite, `testPaper26All` runs the suite on JDK 25 against Paper `26.3.build.277-stable` using the exact compiled universal Java 21 JAR, and `verifyAbi` checks class file major version `65` and resolves external references against Paper 26.3 / Adventure 5.2.0. The `stageDist` task copies two universal JARs into `dist/`:

   - `dist/DialogUI-3.0.0.jar` — Core Plugin (Required)
   - `dist/addons/DialogUI-Skript-3.0.0.jar` — Official Addon (Optional, requires DialogUI + Skript 2.17+)

   The version comes from `mod.version=3.0.0` in `gradle.properties`. Each universal JAR runs on Paper 1.21.11 through 26.4 with Java 21 or newer. Copy `DialogUI-3.0.0.jar` and any optional addons you want into your server's `plugins/` folder. The core module also publishes `dev.kowa.dialogui:dialogui:3.0.0` to the local Maven repository with `./gradlew :dialogui:publishToMavenLocal`.

2. Start the server once:
   - If Nexo 1.30+ is installed, keep `pack.hosting: auto` in `plugins/DialogUI/config.yml`. DialogUI merges its pack into Nexo and leaves the built-in HTTP server off.
   - Without Nexo, replace `127.0.0.1` in `pack.url` inside `plugins/DialogUI/config.yml` with your server's reachable host or IP on port `8765`.

3. Create a menu at `plugins/DialogUI/menus/hello.yml`:
   ```yaml
   id: hello
   width: 260
   height: 110
   hide-footer: true
   refresh-ticks: 10

   sprites:
     - { id: hello_bg, shape: rounded_box, width: 244, height: 94, fill: "#11141C", border: "#2B3246", sheen: "#1A2030" }
     - { id: hello_btn, shape: rounded_box, width: 110, height: 20, fill: "#B8B8B8", border: "#F5F5F5", sheen: "#DADADA" }

   elements:
     - { type: sprite, sprite: hello_bg, x: 8, y: 8 }
     - { type: text, text: "Hello, {player}!", x: 130, y: 26, align: center, color: "#F4F6FA", bold: true }
     - { type: text, text: "EDIT PLUGINS/DIALOGUI/MENUS/HELLO.YML", x: 130, y: 44, align: center, color: "#7A839E", micro: true }
     - { type: sprite, sprite: hello_btn, x: 75, y: 66, tint: "#4CC9F0" }
     - { type: text, text: "CLOSE", x: 130, y: 72, align: center, color: "#0B0D12", bold: true, shadow: false }
     - { type: hitbox, x: 75, y: 66, width: 110, height: 20, action: "close" }
   ```

4. Reload DialogUI and open the menu in-game:
   ```text
   /dialogui reload
   /dialogui open hello
   ```
   Switch viewports with `/dialogui view compact` or `/dialogui view wide`. If DialogUI-Skript and Skript 2.17+ are installed, load the example at [`addons/DialogUI-Skript/examples/shop.sk`](addons/DialogUI-Skript/examples/shop.sk) and run `/shop`. Copy any file from `dialogui/examples/` into `plugins/DialogUI/menus/`, run `/dialogui reload`, and open its ID or registered command.

5. Native Paper dialog features work alongside pixel UI in the same menu:
   ```yaml
   id: feedback
   width: 360
   height: 220
   hide-footer: true

   inputs:
     - { type: text, key: hero, label: "Hero name", initial: "{player}", max-length: 24 }
     - { type: range, key: rating, label: "Rating", min: 1, max: 5, step: 1, initial: 5 }
     - { type: toggle, key: public, label: "Public", initial: true, on-true: "YES", on-false: "NO" }
     - type: select
       key: role
       label: "Role"
       options:
         - { id: builder, display: "Builder", initial: true }
         - miner

   items:
     - material: diamond
       amount: 1
       name: "Reward"
       description: "Shown as a native item body."

   submit:
     - { label: "Submit feedback", width: 160, action: "callback:feedback_submit" }

   elements:
     - { type: player_head, x: 16, y: 16, hat: true }
     - { type: atlas_sprite, atlas: "minecraft:blocks", sprite: "block/diamond_block", x: 40, y: 16 }
     - { type: hitbox, x: 16, y: 48, width: 120, height: 18, action: "open_url:https://docs.papermc.io/", tooltip: "OPEN PAPER DOCS" }
     - { type: hitbox, x: 148, y: 48, width: 120, height: 18, action: "copy:/dialogui open feedback", tooltip: "COPY COMMAND" }
   ```
   Read typed input values in Java through `DialogEngine.ClickContext` or `DialogClickEvent`:
   ```java
   engine.registerCallback("feedback_submit", ctx -> {
       String hero = ctx.inputText("hero");
       Integer rating = ctx.inputInt("rating");
       Boolean isPublic = ctx.inputBoolean("public");
       ctx.engine().close(ctx.player());
   });
   ```
   In YAML click actions, built-in actions (`set_state`, `msg`, `command`, `console`, `sound`, `open_menu`) expose submitted inputs as `{input.<key>}` placeholders without writing them into session state.

## Commands

| Command | Description |
| --- | --- |
| `/dialogui open <menu> [player]` | Open a loaded menu. Passing a target player requires `dialogui.admin` |
| `/dialogui view [compact\|wide]` | Show or switch your persisted viewport preset |
| `/dialogui theme [id\|list\|reset] [player]` | Show the active theme and available IDs, list themes, switch to a theme preset, or reset to the default. Targeting another player requires `dialogui.admin` |
| `/dialogui debug` | Toggle the hitbox wireframe overlay for yourself (`dialogui.admin`) |
| `/dialogui debug on\|off [player]` | Enable or disable the wireframe overlay for a player (`dialogui.admin`) |
| `/dialogui debug <menu> [player]` | Enable wireframe for a player (default yourself) and open the menu (`dialogui.admin`) |
| `/dialogui list` | List all loaded menu IDs |
| `/dialogui reload` | Recompile menus and rebuild the resource pack (`dialogui.admin`) |
| `/dialogui pack` | Resend the resource pack to yourself or show host info from console |
| `/dialogui perf` | Show pack, cache, menu, sprite, and session stats (`dialogui.admin`) |

## Documentation

Browse the live site at [itskua.gitbook.io/dialogui](https://itskua.gitbook.io/dialogui/), or read the Markdown guides in this repository:

| Guide | What it covers |
| --- | --- |
| [Getting started](docs/GETTING_STARTED.md) | Requirements, building the two universal JARs with Gradle, `build-logic/`, and `gradle/libs.versions.toml`, installation, config files, responsive viewports, themes and partials, declarative YAML commands, and all `/dialogui` commands |
| [YAML menus reference](docs/MENUS_YAML_REFERENCE.md) | Full `menus/*.yml` schema including `permission`, `command-openable`, declarative `command:`/`aliases:`, `theme:`/`theme-locked:`, responsive `breakpoints:` and single-list `responsive: true` auto-layout (`column`, `row`, `grid`, `card`, `spacer`), themed primitives (`box`, `button`, `divider`), `$token` colors, reusable `templates:` / `partials/*.yml` with `type: include`, inline sprites and `shape: nine_slice`, elements (`nine_slice`, `smooth_bar`, wrapped `text`, `repeat`), declarative widgets (`dropdown`, `toggle`, `stepper`, `segmented`, `checkbox`, `radio`, `tabs`, `accordion`, `pager`, `modal`, `toast`, `item_slot`, `item_grid`), native dialog types (`dialog-type:`, `title:`, `external-title:`), native `inputs:`, `items:`, and `submit:`/`buttons:` sections, `{input.<key>}` action placeholders, hitbox tooltips and native actions, `player_head` and `atlas_sprite` elements, live placeholders, `refresh-ticks`, animations, compound `when` AST conditions, built-in UX, theme, and state actions, `/dialogui debug`, optional PlaceholderAPI, and a warps menu example |
| [Skript addon guide](docs/SKRIPT.md) | Building script-defined menus and assets with DialogUI-Skript, events, conditions, state updates, viewport and theme syntax, pack controls, and asset path safety |
| [Custom assets and sprite atlas](docs/CUSTOM_ASSETS.md) | Drop-in PNGs, plugin sprite sheets, animated strips, HiDPI scaled sprites, 9-slice panels, smooth bar strips, icon Y-row ranges, built-in tile and map sprites, alpha-1 hitboxes, and engine limits |
| [Java API guide](docs/JAVA_API.md) | Building plugins on `dev.kowa.dialogui` with Maven publishing, `MenuOptions` access control, `ThemePalette`/`ThemeRegistry` themes, `DialogInputSpec`/`ItemBodySpec`/`DialogButtonSpec`/`DialogTypeSpec`, typed input extraction, hitbox hovers and native click actions, `ObjectComponent` player heads and atlas sprites, `PixelCanvas` smooth bars/9-slice/wrapped text/`SubCanvas`/overlay occlusion/raster helpers, debug wireframe (`setDebugWireframe`, `openDebug`), `DialogFonts` micro wrapping/truncation, navigation stack, `PlaceholderProvider`/PlaceholderAPI, `PackHost` and `ActionHandler` SPIs, batch state updates, live menus, tile grids, dialog caching, and native fallback allowlists |
| [Nexo and pack hosting](docs/NEXO_AND_PACK_HOSTING.md) | All five `pack.hosting` modes, custom `PackHost` registrations, Nexo 1.30+ merging, built-in HTTP hosting, reverse proxies, external CDNs, and pack archive pruning |
| [Multi-version shaders](docs/MULTI_VERSION_SHADERS.md) | The universal Java 21 JAR for Paper 1.21.11 through 26.4, `ShaderOverlayRegistry`, and the `oath_v75` and `oath_v97` shader overlays |
| [Formal invariants and proofs](docs/INVARIANTS_AND_PROOFS.md) | Layout, font, shader, HTTP, Nexo, input security, structural fingerprinting, Java 21 ABI, and Phase 3 rendering/composer/condition-AST invariants with property-based verification tests (`PT-16`) |

## Upcoming features

Upcoming features will be listed here.

## License

DialogUI and DialogUI-Skript are licensed under the [Apache License, Version 2.0](LICENSE). See [NOTICE](NOTICE) for attribution notices.
