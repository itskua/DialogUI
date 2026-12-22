package dev.kowa.dialogui.api;

import dev.kowa.dialogui.menu.YamlMenu;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.StringReader;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Fluent high-level Java DSL builder for responsive, themed DialogUI menus with inline click lambdas.
 * <p>
 * Compiles directly through {@link YamlMenu} and {@code LayoutCompiler}, so Java-built menus inherit
 * all themes, auto-layout containers, widgets, expressions, custom items, localization, and Bedrock
 * form fallback automatically.
 *
 * <pre>{@code
 * DialogUI.menu("daily_reward")
 *     .theme("gilded_aether")
 *     .card("Daily Streak", c -> c
 *         .itemSlot(Material.DIAMOND, s -> s.rarity("legendary").badge("+5"))
 *         .button("Claim", b -> b.variant("gold").onClick(ctx -> { claim(ctx.player()); ctx.close(); })))
 *     .open(player);
 * }</pre>
 */
public final class DialogMenuBuilder {

    private final DialogEngine engine;
    private final String id;
    private final Map<String, DialogEngine.ClickHandler> inlineCallbacks = new LinkedHashMap<>();
    private final AtomicInteger callbackSeq = new AtomicInteger();

    private String themeId;
    private boolean themeLocked;
    private Integer width;
    private Integer height;
    private boolean responsive = true;
    private boolean autoHeight = true;
    private String title;
    private boolean hideFooter = true;
    private int refreshTicks;
    private String permission;
    private boolean commandOpenable = true;
    private String command;
    private String bedrockMode;
    private boolean closeOnDamage;
    private boolean closeOnDeath;
    private boolean reopenPrevious;
    private final Map<String, Object> stateDefaults = new LinkedHashMap<>();
    private final Set<String> persistKeys = new LinkedHashSet<>();
    private final Map<String, Map<String, Object>> functions = new LinkedHashMap<>();
    private final List<Map<String, Object>> inputs = new ArrayList<>();
    private final List<Map<String, Object>> submitButtons = new ArrayList<>();
    private final List<Map<String, Object>> rootElements = new ArrayList<>();
    private final ContainerBuilder rootContainer;

    DialogMenuBuilder(DialogEngine engine, String id) {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("Menu id must not be blank");
        this.engine = engine;
        this.id = id.trim().toLowerCase(Locale.ROOT);
        this.rootContainer = new ContainerBuilder(this, rootElements);
    }

    /** Creates a standalone builder not yet bound to a {@link DialogEngine}. */
    public static DialogMenuBuilder create(String id) {
        return new DialogMenuBuilder(null, id);
    }

    /** Creates a builder bound to {@code engine}. */
    public static DialogMenuBuilder create(DialogEngine engine, String id) {
        return new DialogMenuBuilder(engine, id);
    }

    public String id() { return id; }

    public DialogMenuBuilder theme(String themeId) { this.themeId = themeId; return this; }
    public DialogMenuBuilder themeLocked(boolean locked) { this.themeLocked = locked; return this; }
    public DialogMenuBuilder width(int width) { this.width = width; this.responsive = false; return this; }
    public DialogMenuBuilder height(int height) { this.height = height; this.autoHeight = false; return this; }
    public DialogMenuBuilder size(int width, int height) { this.width = width; this.height = height; this.responsive = false; this.autoHeight = false; return this; }
    public DialogMenuBuilder responsive() { this.responsive = true; return this; }
    public DialogMenuBuilder responsive(boolean responsive) { this.responsive = responsive; return this; }
    public DialogMenuBuilder autoHeight(boolean autoHeight) { this.autoHeight = autoHeight; return this; }
    public DialogMenuBuilder title(String title) { this.title = title; return this; }
    public DialogMenuBuilder hideFooter(boolean hideFooter) { this.hideFooter = hideFooter; return this; }
    public DialogMenuBuilder refreshTicks(int refreshTicks) { this.refreshTicks = Math.max(0, refreshTicks); return this; }
    public DialogMenuBuilder permission(String permission) { this.permission = permission; return this; }
    public DialogMenuBuilder commandOpenable(boolean openable) { this.commandOpenable = openable; return this; }
    public DialogMenuBuilder command(String command) { this.command = command; return this; }
    public DialogMenuBuilder bedrock(String mode) { this.bedrockMode = mode; return this; }
    public DialogMenuBuilder closeOnDamage(boolean closeOnDamage) { this.closeOnDamage = closeOnDamage; return this; }
    public DialogMenuBuilder closeOnDeath(boolean closeOnDeath) { this.closeOnDeath = closeOnDeath; return this; }
    public DialogMenuBuilder reopenPrevious(boolean reopenPrevious) { this.reopenPrevious = reopenPrevious; return this; }

    public DialogMenuBuilder state(String key, Object value) {
        if (key != null && !key.isBlank()) stateDefaults.put(key.trim(), value);
        return this;
    }

    public DialogMenuBuilder persist(String... keys) {
        if (keys != null) {
            for (String k : keys) if (k != null && !k.isBlank()) persistKeys.add(k.trim());
        }
        return this;
    }

    public DialogMenuBuilder function(String name, List<String> params, String actions) {
        if (name != null && !name.isBlank()) {
            Map<String, Object> fn = new LinkedHashMap<>();
            if (params != null && !params.isEmpty()) fn.put("params", List.copyOf(params));
            fn.put("actions", actions == null ? "" : actions);
            functions.put(name.trim().toLowerCase(Locale.ROOT), fn);
        }
        return this;
    }

    public DialogMenuBuilder textInput(String key, String label, String initial) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "text");
        m.put("key", key);
        m.put("label", label == null ? key : label);
        if (initial != null) m.put("initial", initial);
        inputs.add(m);
        return this;
    }

    public DialogMenuBuilder booleanInput(String key, String label, boolean initial) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "boolean");
        m.put("key", key);
        m.put("label", label == null ? key : label);
        m.put("initial", initial);
        inputs.add(m);
        return this;
    }

    public DialogMenuBuilder input(Map<String, Object> inputSpec) {
        if (inputSpec != null && !inputSpec.isEmpty()) inputs.add(new LinkedHashMap<>(inputSpec));
        return this;
    }

    public DialogMenuBuilder submitButton(String label, String action) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("label", label == null ? "Submit" : label);
        m.put("action", action == null ? "close" : action);
        submitButtons.add(m);
        return this;
    }

    public DialogMenuBuilder submitButton(String label, Consumer<DialogEngine.ClickContext> onClick) {
        return submitButton(label, registerInlineCallback(onClick));
    }

    // ---- Top-level Layout & Element Shorthands (delegating to rootContainer) ----

    public DialogMenuBuilder card(String title, Consumer<ContainerBuilder> body) {
        rootContainer.card(title, body);
        return this;
    }

    public DialogMenuBuilder card(String title, String subtitle, Consumer<ContainerBuilder> body) {
        rootContainer.card(title, subtitle, body);
        return this;
    }

    public DialogMenuBuilder column(Consumer<ContainerBuilder> body) {
        rootContainer.column(body);
        return this;
    }

    public DialogMenuBuilder column(int gap, Consumer<ContainerBuilder> body) {
        rootContainer.column(gap, body);
        return this;
    }

    public DialogMenuBuilder row(Consumer<ContainerBuilder> body) {
        rootContainer.row(body);
        return this;
    }

    public DialogMenuBuilder row(int gap, Consumer<ContainerBuilder> body) {
        rootContainer.row(gap, body);
        return this;
    }

    public DialogMenuBuilder grid(int columns, Consumer<ContainerBuilder> body) {
        rootContainer.grid(columns, body);
        return this;
    }

    public DialogMenuBuilder text(String text) {
        rootContainer.text(text);
        return this;
    }

    public DialogMenuBuilder text(String text, Consumer<TextBuilder> config) {
        rootContainer.text(text, config);
        return this;
    }

    public DialogMenuBuilder button(String label, String action) {
        rootContainer.button(label, action);
        return this;
    }

    public DialogMenuBuilder button(String label, Consumer<ButtonBuilder> config) {
        rootContainer.button(label, config);
        return this;
    }

    public DialogMenuBuilder itemSlot(Material material, Consumer<ItemSlotBuilder> config) {
        rootContainer.itemSlot(material, config);
        return this;
    }

    public DialogMenuBuilder itemSlot(String itemSpec, Consumer<ItemSlotBuilder> config) {
        rootContainer.itemSlot(itemSpec, config);
        return this;
    }

    public DialogMenuBuilder itemGrid(String source, Consumer<WidgetBuilder> config) {
        rootContainer.itemGrid(source, config);
        return this;
    }

    public DialogMenuBuilder toggle(String stateKey, String label, Consumer<WidgetBuilder> config) {
        rootContainer.toggle(stateKey, label, config);
        return this;
    }

    public DialogMenuBuilder slider(String stateKey, int min, int max, Consumer<WidgetBuilder> config) {
        rootContainer.slider(stateKey, min, max, config);
        return this;
    }

    public DialogMenuBuilder stepper(String stateKey, int min, int max, Consumer<WidgetBuilder> config) {
        rootContainer.stepper(stateKey, min, max, config);
        return this;
    }

    public DialogMenuBuilder tabs(String stateKey, List<String> tabs, Consumer<WidgetBuilder> config) {
        rootContainer.tabs(stateKey, tabs, config);
        return this;
    }

    public DialogMenuBuilder scrollList(String source, Consumer<WidgetBuilder> config) {
        rootContainer.scrollList(source, config);
        return this;
    }

    public DialogMenuBuilder radialRing(String value, int max, Consumer<WidgetBuilder> config) {
        rootContainer.radialRing(value, max, config);
        return this;
    }

    public DialogMenuBuilder progressBar(String value, int total, Consumer<WidgetBuilder> config) {
        rootContainer.progressBar(value, total, config);
        return this;
    }

    public DialogMenuBuilder divider() {
        rootContainer.divider();
        return this;
    }

    public DialogMenuBuilder spacer(int size) {
        rootContainer.spacer(size);
        return this;
    }

    public DialogMenuBuilder rawElement(Map<String, Object> element) {
        rootContainer.rawElement(element);
        return this;
    }

    String registerInlineCallback(Consumer<DialogEngine.ClickContext> handler) {
        if (handler == null) return "noop";
        String cbId = "__dsl_" + id + "_" + callbackSeq.incrementAndGet();
        inlineCallbacks.put(cbId, handler::accept);
        return "callback:" + cbId;
    }

    public Map<String, DialogEngine.ClickHandler> inlineCallbacks() {
        return Collections.unmodifiableMap(inlineCallbacks);
    }

    /** Serializes this builder into DialogUI's declarative YAML format. */
    public String toYaml() {
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("id", id);
        if (themeId != null && !themeId.isBlank()) cfg.set("theme", themeId);
        if (themeLocked) cfg.set("theme-locked", true);
        if (responsive && width == null) {
            cfg.set("responsive", true);
            if (autoHeight) cfg.set("auto-height", true);
        } else {
            cfg.set("width", width != null ? width : 348);
            cfg.set("height", height != null ? height : 224);
            if (autoHeight && height == null) cfg.set("auto-height", true);
        }
        if (title != null) cfg.set("title", title);
        cfg.set("hide-footer", hideFooter);
        if (refreshTicks > 0) cfg.set("refresh-ticks", refreshTicks);
        if (permission != null && !permission.isBlank()) cfg.set("permission", permission);
        if (!commandOpenable) cfg.set("command-openable", false);
        if (command != null && !command.isBlank()) cfg.set("command", command);
        if (bedrockMode != null && !bedrockMode.isBlank()) cfg.set("bedrock", bedrockMode);
        if (closeOnDamage) cfg.set("close-on-damage", true);
        if (closeOnDeath) cfg.set("close-on-death", true);
        if (reopenPrevious) cfg.set("reopen-previous", true);
        if (!persistKeys.isEmpty()) cfg.set("persist-keys", new ArrayList<>(persistKeys));
        if (!stateDefaults.isEmpty()) {
            ConfigurationSection sec = cfg.createSection("state-defaults");
            for (Map.Entry<String, Object> e : stateDefaults.entrySet()) sec.set(e.getKey(), e.getValue());
        }
        if (!functions.isEmpty()) {
            ConfigurationSection fsec = cfg.createSection("functions");
            for (Map.Entry<String, Map<String, Object>> e : functions.entrySet()) {
                ConfigurationSection sub = fsec.createSection(e.getKey());
                for (Map.Entry<String, Object> f : e.getValue().entrySet()) sub.set(f.getKey(), f.getValue());
            }
        }
        if (!inputs.isEmpty()) cfg.set("inputs", inputs);
        if (!submitButtons.isEmpty()) cfg.set("submit", submitButtons);

        // If user added multiple root elements without an explicit outer layout container,
        // wrap in a padded column so top-level widgets stack cleanly instead of overlapping at (0, 0).
        List<Map<String, Object>> finalElements = rootElements;
        if (!rootElements.isEmpty() && needsAutoRootColumn(rootElements)) {
            Map<String, Object> wrapper = new LinkedHashMap<>();
            wrapper.put("type", "column");
            wrapper.put("x", 8);
            wrapper.put("y", 8);
            wrapper.put("padding", 0);
            wrapper.put("gap", 6);
            wrapper.put("children", new ArrayList<>(rootElements));
            finalElements = List.of(wrapper);
        }
        cfg.set("elements", finalElements);
        return cfg.saveToString();
    }

    private static boolean needsAutoRootColumn(List<Map<String, Object>> elems) {
        if (elems.size() == 1) {
            Object t = elems.get(0).get("type");
            String type = t == null ? "" : String.valueOf(t).toLowerCase(Locale.ROOT);
            if ("column".equals(type) || "vstack".equals(type) || "stack".equals(type)
                || "row".equals(type) || "hstack".equals(type) || "grid".equals(type) || "card".equals(type)) {
                return false;
            }
        }
        for (Map<String, Object> e : elems) {
            if (e.containsKey("x") || e.containsKey("y")) return false;
        }
        return true;
    }

    /** Compiles this builder into a {@link YamlMenu} without registering it. */
    public YamlMenu build() {
        return YamlMenu.load(new StringReader(toYaml()), id);
    }

    /** Registers this menu and its inline callbacks with the bound {@link DialogEngine}. */
    public YamlMenu register() {
        return register(null);
    }

    /** Registers this menu and its inline callbacks with the bound {@link DialogEngine}, owned by {@code owner}. */
    public YamlMenu register(Plugin owner) {
        if (engine == null) throw new IllegalStateException("DialogMenuBuilder is not bound to a DialogEngine; pass an engine or call registerOn(engine, owner).");
        return registerOn(engine, owner);
    }

    /** Registers this menu and its inline callbacks on {@code targetEngine}. */
    public YamlMenu registerOn(DialogEngine targetEngine, Plugin owner) {
        if (targetEngine == null) throw new IllegalArgumentException("DialogEngine must not be null");
        YamlMenu compiled = build();
        for (Map.Entry<String, DialogEngine.ClickHandler> entry : inlineCallbacks.entrySet()) {
            targetEngine.registerCallback(owner, entry.getKey(), entry.getValue());
        }
        targetEngine.registerYamlMenu(owner, compiled);
        return compiled;
    }

    /** Registers this menu and opens it immediately for {@code player}. */
    public void open(Player player) {
        open(player, null);
    }

    /** Registers this menu and opens it immediately for {@code player} with initial state. */
    public void open(Player player, Map<String, Object> initialState) {
        register();
        engine.open(player, id, initialState);
    }

    /** Registers this menu and opens it for every player in {@code players}. */
    public void open(Iterable<? extends Player> players) {
        register();
        engine.open(players, id);
    }

    // ---- Nested Fluent Builders ----

    public static final class ContainerBuilder {
        private final DialogMenuBuilder root;
        private final List<Map<String, Object>> children;

        ContainerBuilder(DialogMenuBuilder root, List<Map<String, Object>> children) {
            this.root = root;
            this.children = children;
        }

        public ContainerBuilder card(String title, Consumer<ContainerBuilder> body) {
            return card(title, null, body);
        }

        public ContainerBuilder card(String title, String subtitle, Consumer<ContainerBuilder> body) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", "card");
            if (title != null && !title.isBlank()) m.put("title", title);
            if (subtitle != null && !subtitle.isBlank()) m.put("subtitle", subtitle);
            m.put("padding", 8);
            m.put("gap", 6);
            List<Map<String, Object>> nested = new ArrayList<>();
            if (body != null) body.accept(new ContainerBuilder(root, nested));
            m.put("children", nested);
            children.add(m);
            return this;
        }

        public ContainerBuilder column(Consumer<ContainerBuilder> body) {
            return column(6, body);
        }

        public ContainerBuilder column(int gap, Consumer<ContainerBuilder> body) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", "column");
            m.put("gap", Math.max(0, gap));
            List<Map<String, Object>> nested = new ArrayList<>();
            if (body != null) body.accept(new ContainerBuilder(root, nested));
            m.put("children", nested);
            children.add(m);
            return this;
        }

        public ContainerBuilder row(Consumer<ContainerBuilder> body) {
            return row(6, body);
        }

        public ContainerBuilder row(int gap, Consumer<ContainerBuilder> body) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", "row");
            m.put("gap", Math.max(0, gap));
            List<Map<String, Object>> nested = new ArrayList<>();
            if (body != null) body.accept(new ContainerBuilder(root, nested));
            m.put("children", nested);
            children.add(m);
            return this;
        }

        public ContainerBuilder grid(int columns, Consumer<ContainerBuilder> body) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", "grid");
            m.put("columns", Math.max(1, columns));
            m.put("gap", 6);
            List<Map<String, Object>> nested = new ArrayList<>();
            if (body != null) body.accept(new ContainerBuilder(root, nested));
            m.put("children", nested);
            children.add(m);
            return this;
        }

        public ContainerBuilder text(String text) {
            return text(text, null);
        }

        public ContainerBuilder text(String text, Consumer<TextBuilder> config) {
            TextBuilder tb = new TextBuilder(text);
            if (config != null) config.accept(tb);
            children.add(tb.map);
            return this;
        }

        public ContainerBuilder button(String label, String action) {
            return button(label, b -> b.action(action));
        }

        public ContainerBuilder button(String label, Consumer<ButtonBuilder> config) {
            ButtonBuilder bb = new ButtonBuilder(root, label);
            if (config != null) config.accept(bb);
            children.add(bb.map);
            return this;
        }

        public ContainerBuilder itemSlot(Material material, Consumer<ItemSlotBuilder> config) {
            String mat = material == null ? "stone" : material.name().toLowerCase(Locale.ROOT);
            return itemSlot(mat, config);
        }

        public ContainerBuilder itemSlot(String itemSpec, Consumer<ItemSlotBuilder> config) {
            ItemSlotBuilder sb = new ItemSlotBuilder(root, itemSpec);
            if (config != null) config.accept(sb);
            children.add(sb.map);
            return this;
        }

        public ContainerBuilder itemGrid(String source, Consumer<WidgetBuilder> config) {
            WidgetBuilder wb = new WidgetBuilder(root, "item_grid");
            if (source != null && !source.isBlank()) wb.prop("source", source);
            if (config != null) config.accept(wb);
            children.add(wb.map);
            return this;
        }

        public ContainerBuilder toggle(String stateKey, String label, Consumer<WidgetBuilder> config) {
            WidgetBuilder wb = new WidgetBuilder(root, "toggle")
                .prop("key", stateKey)
                .prop("label", label == null ? "" : label);
            if (config != null) config.accept(wb);
            children.add(wb.map);
            return this;
        }

        public ContainerBuilder slider(String stateKey, int min, int max, Consumer<WidgetBuilder> config) {
            WidgetBuilder wb = new WidgetBuilder(root, "slider")
                .prop("key", stateKey)
                .prop("min", min)
                .prop("max", max);
            if (config != null) config.accept(wb);
            children.add(wb.map);
            return this;
        }

        public ContainerBuilder stepper(String stateKey, int min, int max, Consumer<WidgetBuilder> config) {
            WidgetBuilder wb = new WidgetBuilder(root, "stepper")
                .prop("key", stateKey)
                .prop("min", min)
                .prop("max", max);
            if (config != null) config.accept(wb);
            children.add(wb.map);
            return this;
        }

        public ContainerBuilder tabs(String stateKey, List<String> tabs, Consumer<WidgetBuilder> config) {
            WidgetBuilder wb = new WidgetBuilder(root, "tabs")
                .prop("key", stateKey)
                .prop("tabs", tabs == null ? List.of() : new ArrayList<>(tabs));
            if (config != null) config.accept(wb);
            children.add(wb.map);
            return this;
        }

        public ContainerBuilder scrollList(String source, Consumer<WidgetBuilder> config) {
            WidgetBuilder wb = new WidgetBuilder(root, "scroll_list");
            if (source != null && !source.isBlank()) wb.prop("source", source);
            if (config != null) config.accept(wb);
            children.add(wb.map);
            return this;
        }

        public ContainerBuilder radialRing(String value, int max, Consumer<WidgetBuilder> config) {
            WidgetBuilder wb = new WidgetBuilder(root, "radial_ring")
                .prop("value", value)
                .prop("max", max);
            if (config != null) config.accept(wb);
            children.add(wb.map);
            return this;
        }

        public ContainerBuilder progressBar(String value, int total, Consumer<WidgetBuilder> config) {
            WidgetBuilder wb = new WidgetBuilder(root, "smooth_bar")
                .prop("value", value)
                .prop("total", total);
            if (config != null) config.accept(wb);
            children.add(wb.map);
            return this;
        }

        public ContainerBuilder divider() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", "divider");
            children.add(m);
            return this;
        }

        public ContainerBuilder spacer(int size) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", "spacer");
            m.put("size", Math.max(1, size));
            children.add(m);
            return this;
        }

        public ContainerBuilder rawElement(Map<String, Object> element) {
            if (element != null && !element.isEmpty()) children.add(new LinkedHashMap<>(element));
            return this;
        }
    }

    public static final class TextBuilder {
        final Map<String, Object> map = new LinkedHashMap<>();

        TextBuilder(String text) {
            map.put("type", "text");
            map.put("text", text == null ? "" : text);
        }

        public TextBuilder id(String id) { map.put("id", id); return this; }
        public TextBuilder color(String color) { map.put("color", color); return this; }
        public TextBuilder align(String align) { map.put("align", align); return this; }
        public TextBuilder bold(boolean bold) { map.put("bold", bold); return this; }
        public TextBuilder micro(boolean micro) { map.put("micro", micro); return this; }
        public TextBuilder large(boolean large) { map.put("large", large); return this; }
        public TextBuilder shadow(boolean shadow) { map.put("shadow", shadow); return this; }
        public TextBuilder wrap(int maxWidth) { map.put("wrap", true); map.put("max-width", maxWidth); return this; }
        public TextBuilder when(String condition) { map.put("when", condition); return this; }
        public TextBuilder pos(int x, int y) { map.put("x", x); map.put("y", y); return this; }
        public TextBuilder prop(String key, Object value) { map.put(key, value); return this; }
    }

    public static final class ButtonBuilder {
        private final DialogMenuBuilder root;
        final Map<String, Object> map = new LinkedHashMap<>();

        ButtonBuilder(DialogMenuBuilder root, String label) {
            this.root = root;
            map.put("type", "button");
            map.put("label", label == null ? "" : label);
            map.put("height", 20);
        }

        public ButtonBuilder id(String id) { map.put("id", id); return this; }
        public ButtonBuilder variant(String variant) { map.put("variant", variant); return this; }
        public ButtonBuilder icon(String icon) { map.put("icon", icon); return this; }
        public ButtonBuilder width(int width) { map.put("width", width); return this; }
        public ButtonBuilder autoWidth() { map.put("width", "auto"); return this; }
        public ButtonBuilder height(int height) { map.put("height", height); return this; }
        public ButtonBuilder tooltip(String tooltip) { map.put("tooltip", tooltip); return this; }
        public ButtonBuilder active(String condition) { map.put("active", condition); return this; }
        public ButtonBuilder when(String condition) { map.put("when", condition); return this; }
        public ButtonBuilder pos(int x, int y) { map.put("x", x); map.put("y", y); return this; }
        public ButtonBuilder action(String action) { map.put("action", action == null ? "noop" : action); return this; }
        public ButtonBuilder onClick(Consumer<DialogEngine.ClickContext> handler) {
            map.put("action", root.registerInlineCallback(handler));
            return this;
        }
        public ButtonBuilder prop(String key, Object value) { map.put(key, value); return this; }
    }

    public static final class ItemSlotBuilder {
        private final DialogMenuBuilder root;
        final Map<String, Object> map = new LinkedHashMap<>();

        ItemSlotBuilder(DialogMenuBuilder root, String itemSpec) {
            this.root = root;
            map.put("type", "item_slot");
            map.put("material", itemSpec == null ? "stone" : itemSpec);
        }

        public ItemSlotBuilder id(String id) { map.put("id", id); return this; }
        public ItemSlotBuilder amount(int amount) { map.put("amount", amount); return this; }
        public ItemSlotBuilder name(String name) { map.put("name", name); return this; }
        public ItemSlotBuilder lore(String... lines) { map.put("lore", lines == null ? List.of() : Arrays.asList(lines)); return this; }
        public ItemSlotBuilder rarity(String rarity) { map.put("rarity", rarity); return this; }
        public ItemSlotBuilder badge(String badge) { map.put("badge", badge); return this; }
        public ItemSlotBuilder vault(String vaultSpec, int slot) { map.put("vault", vaultSpec); map.put("slot", slot); return this; }
        public ItemSlotBuilder mode(String mode) { map.put("mode", mode); return this; }
        public ItemSlotBuilder accept(String... specs) { map.put("accept", specs == null ? List.of() : Arrays.asList(specs)); return this; }
        public ItemSlotBuilder deny(String... specs) { map.put("deny", specs == null ? List.of() : Arrays.asList(specs)); return this; }
        public ItemSlotBuilder when(String condition) { map.put("when", condition); return this; }
        public ItemSlotBuilder pos(int x, int y) { map.put("x", x); map.put("y", y); return this; }
        public ItemSlotBuilder action(String action) { map.put("action", action == null ? "noop" : action); return this; }
        public ItemSlotBuilder onClick(Consumer<DialogEngine.ClickContext> handler) {
            map.put("action", root.registerInlineCallback(handler));
            return this;
        }
        public ItemSlotBuilder prop(String key, Object value) { map.put(key, value); return this; }
    }

    public static final class WidgetBuilder {
        private final DialogMenuBuilder root;
        final Map<String, Object> map = new LinkedHashMap<>();

        WidgetBuilder(DialogMenuBuilder root, String type) {
            this.root = root;
            map.put("type", type);
        }

        public WidgetBuilder id(String id) { map.put("id", id); return this; }
        public WidgetBuilder pos(int x, int y) { map.put("x", x); map.put("y", y); return this; }
        public WidgetBuilder size(int width, int height) { map.put("width", width); map.put("height", height); return this; }
        public WidgetBuilder width(int width) { map.put("width", width); return this; }
        public WidgetBuilder height(int height) { map.put("height", height); return this; }
        public WidgetBuilder when(String condition) { map.put("when", condition); return this; }
        public WidgetBuilder action(String action) { map.put("action", action); return this; }
        public WidgetBuilder onChange(String action) { map.put("on-change", action); return this; }
        public WidgetBuilder onChange(Consumer<DialogEngine.ClickContext> handler) {
            map.put("on-change", root.registerInlineCallback(handler));
            return this;
        }
        public WidgetBuilder onClick(Consumer<DialogEngine.ClickContext> handler) {
            map.put("action", root.registerInlineCallback(handler));
            return this;
        }
        public WidgetBuilder prop(String key, Object value) { map.put(key, value); return this; }
    }
}
