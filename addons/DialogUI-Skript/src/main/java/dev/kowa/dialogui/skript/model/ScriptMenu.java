package dev.kowa.dialogui.skript.model;

import dev.kowa.dialogui.menu.YamlMenu;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Mutable builder object exposed to Skript as a {@code dialoguimenu}.
 * It compiles to a regular DialogUI {@link YamlMenu} so script-authored menus use the exact same
 * elements, animations, placeholders, conditions, and state model as YAML menus.
 */
public final class ScriptMenu {

    public sealed interface InlineSprite permits RoundedBoxSprite, SolidRectSprite { String id(); }
    public record RoundedBoxSprite(String id, int width, int height, String fill, String border, String sheen) implements InlineSprite {}
    public record SolidRectSprite(String id, int width, int height, String fill) implements InlineSprite {}

    public sealed interface Element permits SpriteElement, TextElement, BarElement, HitboxElement, WidgetElement {}
    public record WidgetElement(String type, Map<String, Object> properties) implements Element {
        public WidgetElement {
            if (type == null || type.isBlank()) throw new IllegalArgumentException("Widget type must not be blank");
            type = type.trim().toLowerCase(Locale.ROOT);
            properties = properties == null ? Map.of() : new LinkedHashMap<>(properties);
        }
    }
    public record SpriteElement(String sprite, String x, String y, String tint, List<String> frames,
                                List<String> tintFrames, Integer frameTicks, String loop, String when) implements Element {}
    public record TextElement(String text, String x, String y, String color, String align, boolean micro,
                              Boolean bold, Boolean shadow, Integer maxWidth, List<String> tintFrames,
                              Integer frameTicks, String loop, String when) implements Element {}
    public record BarElement(String x, String y, String value, Integer total, String tint, String when) implements Element {}
    public record HitboxElement(String x, String y, int width, int height, String action, String sprite, String when) implements Element {}

    private final String id;
    private int width = 680;
    private int height = 340;
    private String theme;
    private boolean hideFooter = true;
    private int refreshTicks = 0;
    private final Map<String, Object> stateDefaults = new LinkedHashMap<>();
    private final List<InlineSprite> inlineSprites = new ArrayList<>();
    private final List<Element> elements = new ArrayList<>();

    public ScriptMenu(String id, int width, int height) {
        this.id = normalizeId(id);
        this.width = width;
        this.height = height;
    }

    public static String normalizeId(String raw) {
        if (raw == null || raw.isBlank()) throw new IllegalArgumentException("DialogUI menu id must not be blank");
        return raw.trim().toLowerCase(Locale.ROOT);
    }

    public String id() { return id; }
    public int width() { return width; }
    public int height() { return height; }
    public String theme() { return theme; }
    public void setTheme(String theme) { this.theme = (theme == null || theme.isBlank()) ? null : theme.trim(); }
    public boolean hideFooter() { return hideFooter; }
    public int refreshTicks() { return refreshTicks; }
    public Map<String, Object> stateDefaults() { return stateDefaults; }
    public List<InlineSprite> inlineSprites() { return inlineSprites; }
    public List<Element> elements() { return elements; }

    public void setSize(int width, int height) {
        if (width < 1 || width > 992) throw new IllegalArgumentException("Menu width must be between 1 and 992");
        if (height < 1 || height > 360) throw new IllegalArgumentException("Menu height must be between 1 and 360");
        this.width = width;
        this.height = height;
    }

    public void setHideFooter(boolean hideFooter) { this.hideFooter = hideFooter; }

    public void setRefreshTicks(int refreshTicks) {
        if (refreshTicks < 0) throw new IllegalArgumentException("Refresh ticks must be >= 0");
        this.refreshTicks = refreshTicks;
    }

    public void setStateDefault(String key, Object value) {
        if (key == null || key.isBlank()) throw new IllegalArgumentException("State default key must not be blank");
        stateDefaults.put(key.trim(), value);
    }

    public void addRoundedBox(String spriteId, int width, int height, String fill, String border, String sheen) {
        validateInlineSprite(spriteId, width, height);
        inlineSprites.add(new RoundedBoxSprite(spriteId.trim().toLowerCase(Locale.ROOT), width, height, fill, border, sheen));
    }

    public void addSolidRect(String spriteId, int width, int height, String fill) {
        validateInlineSprite(spriteId, width, height);
        inlineSprites.add(new SolidRectSprite(spriteId.trim().toLowerCase(Locale.ROOT), width, height, fill));
    }

    private static void validateInlineSprite(String spriteId, int width, int height) {
        if (spriteId == null || spriteId.isBlank()) throw new IllegalArgumentException("Inline sprite id must not be blank");
        if (width < 1 || width > 992 || height < 1 || height > 360) {
            throw new IllegalArgumentException("Inline sprite size out of bounds [1..992]x[1..360]: " + width + "x" + height);
        }
    }

    public void addSpriteElement(SpriteElement element) { elements.add(element); }
    public void addTextElement(TextElement element) { elements.add(element); }
    public void addBarElement(BarElement element) { elements.add(element); }
    public void addHitboxElement(HitboxElement element) {
        if (element.width() < 1 || element.width() > 992) throw new IllegalArgumentException("Hitbox width must be between 1 and 992");
        if (element.height() < 1 || element.height() > 360) throw new IllegalArgumentException("Hitbox height must be between 1 and 360");
        elements.add(element);
    }

    public void addWidgetElement(String type, Map<String, Object> properties) {
        elements.add(new WidgetElement(type, properties));
    }

    /** Serializes this builder to DialogUI's YAML menu schema and compiles it. */
    public YamlMenu build() {
        return YamlMenu.load(new StringReader(toYaml()), id);
    }

    /** Returns the YAML text that will be handed to DialogUI's YAML menu compiler. */
    public String toYaml() {
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("id", id);
        cfg.set("width", width);
        cfg.set("height", height);
        if (theme != null && !theme.isBlank()) cfg.set("theme", theme);
        cfg.set("hide-footer", hideFooter);
        cfg.set("refresh-ticks", refreshTicks);
        if (!stateDefaults.isEmpty()) {
            ConfigurationSection section = cfg.createSection("state-defaults");
            for (Map.Entry<String, Object> entry : stateDefaults.entrySet()) section.set(entry.getKey(), entry.getValue());
        }
        if (!inlineSprites.isEmpty()) {
            List<Map<String, Object>> sprites = new ArrayList<>();
            for (InlineSprite sprite : inlineSprites) {
                Map<String, Object> map = new LinkedHashMap<>();
                map.put("id", sprite.id());
                if (sprite instanceof RoundedBoxSprite rounded) {
                    map.put("shape", "rounded_box");
                    map.put("width", rounded.width());
                    map.put("height", rounded.height());
                    if (rounded.fill() != null) map.put("fill", rounded.fill());
                    if (rounded.border() != null) map.put("border", rounded.border());
                    if (rounded.sheen() != null) map.put("sheen", rounded.sheen());
                } else if (sprite instanceof SolidRectSprite solid) {
                    map.put("shape", "solid_rect");
                    map.put("width", solid.width());
                    map.put("height", solid.height());
                    if (solid.fill() != null) map.put("fill", solid.fill());
                }
                sprites.add(map);
            }
            cfg.set("sprites", sprites);
        }
        if (!elements.isEmpty()) {
            List<Map<String, Object>> list = new ArrayList<>();
            for (Element element : elements) list.add(toMap(element));
            cfg.set("elements", list);
        }
        return cfg.saveToString();
    }

    private static Map<String, Object> toMap(Element element) {
        Map<String, Object> map = new LinkedHashMap<>();
        if (element instanceof SpriteElement sprite) {
            map.put("type", "sprite");
            map.put("sprite", sprite.sprite());
            map.put("x", sprite.x());
            map.put("y", sprite.y());
            if (sprite.tint() != null) map.put("tint", sprite.tint());
            if (sprite.frames() != null && !sprite.frames().isEmpty()) map.put("frames", sprite.frames());
            if (sprite.tintFrames() != null && !sprite.tintFrames().isEmpty()) map.put("tint-frames", sprite.tintFrames());
            if (sprite.frameTicks() != null && sprite.frameTicks() > 0) map.put("frame-ticks", sprite.frameTicks());
            if (sprite.loop() != null) map.put("loop", sprite.loop());
            if (sprite.when() != null) map.put("when", sprite.when());
        } else if (element instanceof TextElement text) {
            map.put("type", "text");
            map.put("text", text.text());
            map.put("x", text.x());
            map.put("y", text.y());
            if (text.color() != null) map.put("color", text.color());
            if (text.align() != null) map.put("align", text.align());
            if (text.micro()) map.put("micro", true);
            if (text.bold() != null) map.put("bold", text.bold());
            if (text.shadow() != null) map.put("shadow", text.shadow());
            if (text.maxWidth() != null && text.maxWidth() > 0) map.put("max-width", text.maxWidth());
            if (text.tintFrames() != null && !text.tintFrames().isEmpty()) map.put("tint-frames", text.tintFrames());
            if (text.frameTicks() != null && text.frameTicks() > 0) map.put("frame-ticks", text.frameTicks());
            if (text.loop() != null) map.put("loop", text.loop());
            if (text.when() != null) map.put("when", text.when());
        } else if (element instanceof BarElement bar) {
            map.put("type", "bar");
            map.put("x", bar.x());
            map.put("y", bar.y());
            map.put("value", bar.value());
            if (bar.total() != null) map.put("total", bar.total());
            if (bar.tint() != null) map.put("tint", bar.tint());
            if (bar.when() != null) map.put("when", bar.when());
        } else if (element instanceof HitboxElement hitbox) {
            map.put("type", "hitbox");
            map.put("x", hitbox.x());
            map.put("y", hitbox.y());
            map.put("width", hitbox.width());
            map.put("height", hitbox.height());
            if (hitbox.action() != null) map.put("action", hitbox.action());
            if (hitbox.sprite() != null) map.put("sprite", hitbox.sprite());
            if (hitbox.when() != null) map.put("when", hitbox.when());
        } else if (element instanceof WidgetElement widget) {
            map.put("type", widget.type());
            for (Map.Entry<String, Object> entry : widget.properties().entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    map.put(entry.getKey(), entry.getValue());
                }
            }
        }
        return map;
    }
}
