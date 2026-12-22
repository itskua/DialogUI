package dev.kowa.dialogui;

import dev.kowa.dialogui.canvas.PixelCanvas;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.plugin.bootstrap.BootstrapContext;
import io.papermc.paper.plugin.bootstrap.PluginBootstrap;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.registry.TypedKey;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import io.papermc.paper.registry.event.RegistryEvents;
import io.papermc.paper.registry.keys.DialogKeys;
import io.papermc.paper.registry.keys.tags.DialogTagKeys;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;

/**
 * Paper {@link PluginBootstrap} that discovers YAML menus marked {@code pause-menu: true} or
 * {@code quick-action: true} in {@code plugins/DialogUI/menus/*.yml} and registers them into
 * Minecraft's native {@link RegistryEvents#DIALOG} registry and the
 * {@code minecraft:pause_screen_additions} / {@code minecraft:quick_actions} dialog tags.
 */
@SuppressWarnings("UnstableApiUsage")
public final class DialogUiBootstrap implements PluginBootstrap {

    /** Lightweight metadata discovered at bootstrap time before full Bukkit plugin enable. */
    public record BootstrapMenuEntry(
        String id,
        String title,
        String externalTitle,
        boolean pauseMenu,
        boolean quickAction
    ) {
        public Key dialogKey() {
            return Key.key("dialogui", sanitizeKeyPath(id));
        }

        public String displayLabel() {
            if (externalTitle != null && !externalTitle.isBlank()) return externalTitle;
            if (title != null && !title.isBlank()) return title;
            return prettifyId(id);
        }
    }

    @Override
    public void bootstrap(BootstrapContext context) {
        Path menusDir = context.getDataDirectory().resolve("menus");
        List<BootstrapMenuEntry> entries = discoverBootstrapMenus(menusDir);
        if (entries.isEmpty()) return;

        List<TypedKey<Dialog>> pauseKeys = new ArrayList<>();
        List<TypedKey<Dialog>> quickKeys = new ArrayList<>();
        Map<TypedKey<Dialog>, BootstrapMenuEntry> byKey = new LinkedHashMap<>();

        for (BootstrapMenuEntry entry : entries) {
            TypedKey<Dialog> typedKey = DialogKeys.create(entry.dialogKey());
            byKey.put(typedKey, entry);
            if (entry.pauseMenu()) pauseKeys.add(typedKey);
            if (entry.quickAction()) quickKeys.add(typedKey);
        }

        context.getLifecycleManager().registerEventHandler(RegistryEvents.DIALOG.compose(), event -> {
            for (Map.Entry<TypedKey<Dialog>, BootstrapMenuEntry> e : byKey.entrySet()) {
                BootstrapMenuEntry entry = e.getValue();
                String label = entry.displayLabel();
                event.registry().register(e.getKey(), builder -> {
                    DialogBase base = DialogBase.builder(Component.text(label))
                        .externalTitle(Component.text(label))
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(List.of(DialogBody.plainMessage(
                            Component.text("Click below to open the " + label + " DialogUI menu."), 260)))
                        .build();
                    ActionButton openBtn = ActionButton.builder(Component.text("Open " + label))
                        .width(180)
                        .action(DialogAction.customClick(
                            PixelCanvas.CLICK_ACTION_KEY,
                            PixelCanvas.actionTag("open_menu:" + entry.id())))
                        .build();
                    builder.base(base).type(DialogType.notice(openBtn));
                });
            }
        });

        context.getLifecycleManager().registerEventHandler(LifecycleEvents.TAGS.postFlatten(RegistryKey.DIALOG), event -> {
            if (!pauseKeys.isEmpty()) {
                event.registrar().addToTag(DialogTagKeys.PAUSE_SCREEN_ADDITIONS, pauseKeys);
            }
            if (!quickKeys.isEmpty()) {
                event.registrar().addToTag(DialogTagKeys.QUICK_ACTIONS, quickKeys);
            }
        });
    }

    /** Scans a menus directory for YAML files requesting native Pause Screen or Quick Actions registration. */
    public static List<BootstrapMenuEntry> discoverBootstrapMenus(Path menusDir) {
        if (menusDir == null || !Files.isDirectory(menusDir)) return List.of();
        List<Path> files;
        try (Stream<Path> s = Files.list(menusDir)) {
            files = s.filter(Files::isRegularFile)
                .filter(p -> {
                    String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
                    return n.endsWith(".yml") || n.endsWith(".yaml");
                })
                .sorted(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)))
                .toList();
        } catch (IOException ex) {
            return List.of();
        }

        List<BootstrapMenuEntry> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Path file : files) {
            try (Reader reader = Files.newBufferedReader(file)) {
                YamlConfiguration cfg = YamlConfiguration.loadConfiguration(reader);
                boolean pauseMenu = cfg.getBoolean("pause-menu", cfg.getBoolean("pause_menu", false));
                boolean quickAction = cfg.getBoolean("quick-action",
                    cfg.getBoolean("quick_action", cfg.getBoolean("quick-actions", false)));
                if (!pauseMenu && !quickAction) continue;

                String fallbackId = file.getFileName().toString().replaceFirst("\\.ya?ml$", "").toLowerCase(Locale.ROOT);
                String rawId = cfg.getString("id", fallbackId);
                String id = (rawId == null || rawId.isBlank()) ? fallbackId : rawId.trim().toLowerCase(Locale.ROOT);
                if (!seen.add(id)) continue;

                String title = cfg.getString("title", null);
                String extTitle = cfg.getString("external-title", cfg.getString("external_title", null));
                out.add(new BootstrapMenuEntry(id, title, extTitle, pauseMenu, quickAction));
            } catch (Exception ignored) {
                // Skip unreadable/invalid menu files at bootstrap; DialogEngine logs details on enable.
            }
        }
        return List.copyOf(out);
    }

    static String sanitizeKeyPath(String raw) {
        if (raw == null || raw.isBlank()) return "menu";
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-' || c == '/' || c == '.') {
                sb.append(c);
            } else {
                sb.append('_');
            }
        }
        return sb.isEmpty() ? "menu" : sb.toString();
    }

    private static String prettifyId(String id) {
        if (id == null || id.isBlank()) return "Menu";
        String[] parts = id.split("[_\\-]+");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
        }
        return sb.isEmpty() ? id : sb.toString();
    }
}
