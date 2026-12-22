package dev.kowa.dialogui;

import dev.kowa.dialogui.api.ActionHandler;
import dev.kowa.dialogui.api.DataSourceProvider;
import dev.kowa.dialogui.api.DialogEngine;
import dev.kowa.dialogui.api.DialogMenuBuilder;
import dev.kowa.dialogui.api.MapWaypoint;
import dev.kowa.dialogui.api.MenuOptions;
import dev.kowa.dialogui.api.PlaceholderProvider;
import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.pack.host.PackHostFactory;
import io.papermc.paper.dialog.Dialog;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.awt.image.BufferedImage;
import java.util.Collection;
import java.util.Map;
import java.util.function.Consumer;

/** Static facade over the active {@link DialogEngine} service. */
public final class DialogUI {

    private static volatile DialogEngine instance;

    private DialogUI() {}

    public static void bind(DialogEngine engine) { instance = engine; }
    public static boolean isAvailable() { return instance != null; }

    public static DialogEngine engine() {
        DialogEngine e = instance;
        if (e == null) throw new IllegalStateException("DialogUI is not initialized yet.");
        return e;
    }

    public static void registerAssets(String ns, Consumer<DialogEngine.AssetRegistrar> c) { engine().registerAssets(ns, c); }
    public static void registerAssets(Plugin owner, String ns, Consumer<DialogEngine.AssetRegistrar> c) { engine().registerAssets(owner, ns, c); }
    public static boolean unregisterAssets(String sourceId) { return engine().unregisterAssets(sourceId); }

    public static void registerMenu(String id, DialogEngine.MenuRenderer r, DialogEngine.ClickHandler h, DialogEngine.FallbackRenderer f) { engine().registerMenu(id, r, h, f, null); }
    public static void registerMenu(String id, DialogEngine.MenuRenderer r, DialogEngine.ClickHandler h, DialogEngine.FallbackRenderer f, Consumer<Player> onClose) { engine().registerMenu(id, r, h, f, onClose); }
    public static void registerMenu(String id, DialogEngine.MenuRenderer r, DialogEngine.ClickHandler h, DialogEngine.FallbackRenderer f, Consumer<Player> onClose, Map<String, Object> stateDefaults, boolean hideFooter) { engine().registerMenu(id, r, h, f, onClose, stateDefaults, hideFooter); }
    public static void registerMenu(String id, DialogEngine.MenuRenderer r, DialogEngine.ClickHandler h, DialogEngine.FallbackRenderer f, Consumer<Player> onClose, MenuOptions options) { engine().registerMenu(id, r, h, f, onClose, options); }
    public static void registerMenu(String id, DialogEngine.MenuRenderer r, DialogEngine.ClickHandler h, DialogEngine.FallbackRenderer f, Consumer<Player> onClose, Map<String, Object> stateDefaults, boolean hideFooter, MenuOptions options) { engine().registerMenu(id, r, h, f, onClose, stateDefaults, hideFooter, options); }
    public static void registerMenu(Plugin owner, String id, DialogEngine.MenuRenderer r, DialogEngine.ClickHandler h, DialogEngine.FallbackRenderer f, Consumer<Player> onClose) { engine().registerMenu(owner, id, r, h, f, onClose); }
    public static void registerMenu(Plugin owner, String id, DialogEngine.MenuRenderer r, DialogEngine.ClickHandler h, DialogEngine.FallbackRenderer f, Consumer<Player> onClose, MenuOptions options) { engine().registerMenu(owner, id, r, h, f, onClose, options); }
    public static void registerMenu(Plugin owner, String id, DialogEngine.MenuRenderer r, DialogEngine.ClickHandler h, DialogEngine.FallbackRenderer f, Consumer<Player> onClose, Map<String, Object> stateDefaults, boolean hideFooter) { engine().registerMenu(owner, id, r, h, f, onClose, stateDefaults, hideFooter); }
    public static void registerMenu(Plugin owner, String id, DialogEngine.MenuRenderer r, DialogEngine.ClickHandler h, DialogEngine.FallbackRenderer f, Consumer<Player> onClose, Map<String, Object> stateDefaults, boolean hideFooter, MenuOptions options) { engine().registerMenu(owner, id, r, h, f, onClose, stateDefaults, hideFooter, options); }

    public static void registerLiveMenu(String id, int refreshTicks, DialogEngine.MenuRenderer r, DialogEngine.ClickHandler h, DialogEngine.FallbackRenderer f, Consumer<Player> onClose) { engine().registerLiveMenu(id, refreshTicks, r, h, f, onClose); }
    public static void registerLiveMenu(String id, int refreshTicks, DialogEngine.MenuRenderer r, DialogEngine.ClickHandler h, DialogEngine.FallbackRenderer f, Consumer<Player> onClose, Map<String, Object> stateDefaults, boolean hideFooter) { engine().registerLiveMenu(id, refreshTicks, r, h, f, onClose, stateDefaults, hideFooter); }
    public static void registerLiveMenu(String id, int refreshTicks, DialogEngine.MenuRenderer r, DialogEngine.ClickHandler h, DialogEngine.FallbackRenderer f, Consumer<Player> onClose, MenuOptions options) { engine().registerLiveMenu(id, refreshTicks, r, h, f, onClose, options); }
    public static void registerLiveMenu(String id, int refreshTicks, DialogEngine.MenuRenderer r, DialogEngine.ClickHandler h, DialogEngine.FallbackRenderer f, Consumer<Player> onClose, Map<String, Object> stateDefaults, boolean hideFooter, MenuOptions options) { engine().registerLiveMenu(id, refreshTicks, r, h, f, onClose, stateDefaults, hideFooter, options); }
    public static void registerLiveMenu(Plugin owner, String id, int refreshTicks, DialogEngine.MenuRenderer r, DialogEngine.ClickHandler h, DialogEngine.FallbackRenderer f, Consumer<Player> onClose) { engine().registerLiveMenu(owner, id, refreshTicks, r, h, f, onClose); }
    public static void registerLiveMenu(Plugin owner, String id, int refreshTicks, DialogEngine.MenuRenderer r, DialogEngine.ClickHandler h, DialogEngine.FallbackRenderer f, Consumer<Player> onClose, MenuOptions options) { engine().registerLiveMenu(owner, id, refreshTicks, r, h, f, onClose, options); }
    public static void registerLiveMenu(Plugin owner, String id, int refreshTicks, DialogEngine.MenuRenderer r, DialogEngine.ClickHandler h, DialogEngine.FallbackRenderer f, Consumer<Player> onClose, Map<String, Object> stateDefaults, boolean hideFooter) { engine().registerLiveMenu(owner, id, refreshTicks, r, h, f, onClose, stateDefaults, hideFooter); }
    public static void registerLiveMenu(Plugin owner, String id, int refreshTicks, DialogEngine.MenuRenderer r, DialogEngine.ClickHandler h, DialogEngine.FallbackRenderer f, Consumer<Player> onClose, Map<String, Object> stateDefaults, boolean hideFooter, MenuOptions options) { engine().registerLiveMenu(owner, id, refreshTicks, r, h, f, onClose, stateDefaults, hideFooter, options); }

    public static void registerCallback(String id, DialogEngine.ClickHandler h) { engine().registerCallback(id, h); }
    public static void registerCallback(Plugin owner, String id, DialogEngine.ClickHandler h) { engine().registerCallback(owner, id, h); }
    public static boolean unregisterCallback(String id) { return engine().unregisterCallback(id); }

    public static void registerPrewarmer(String ns, Runnable r) { engine().registerPrewarmer(ns, r); }
    public static void registerPrewarmer(Plugin owner, String ns, Runnable r) { engine().registerPrewarmer(owner, ns, r); }
    public static boolean unregisterPrewarmer(String id) { return engine().unregisterPrewarmer(id); }

    public static DialogMenuBuilder menu(String id) { return engine().menu(id); }

    public static void seedMenuYaml(Plugin owner, String res, String file) { engine().seedMenuYaml(owner, res, file); }
    public static void open(Player p, String menuId) { engine().open(p, menuId); }
    public static void open(Player p, String menuId, Map<String, Object> state) { engine().open(p, menuId, state); }
    public static void open(Iterable<? extends Player> players, String menuId) { engine().open(players, menuId); }
    public static void open(Iterable<? extends Player> players, String menuId, Map<String, Object> state) { engine().open(players, menuId, state); }
    public static void open(Player p, Dialog dialog) { engine().open(p, dialog); }
    public static void openLive(Player p, String menuId) { engine().openLive(p, menuId); }
    public static void openLive(Player p, String menuId, Map<String, Object> state) { engine().openLive(p, menuId, state); }
    public static void openLive(Player p, String menuId, Map<String, Object> state, int refreshTicks) { engine().openLive(p, menuId, state, refreshTicks); }
    public static void pushMenu(Player p, String menuId) { engine().pushMenu(p, menuId); }
    public static void pushMenu(Player p, String menuId, Map<String, Object> state) { engine().pushMenu(p, menuId, state); }
    public static boolean popMenu(Player p) { return engine().popMenu(p); }
    public static void clearHistory(Player p) { engine().clearHistory(p); }
    public static int historyDepth(Player p) { return engine().historyDepth(p); }
    public static void close(Player p) { engine().close(p); }
    public static void close(Iterable<? extends Player> players) { engine().close(players); }
    public static boolean closeIfOpen(Player p, String menuId) { return engine().closeIfOpen(p, menuId); }
    public static int closeIfOpen(Iterable<? extends Player> players, String menuId) { return engine().closeIfOpen(players, menuId); }

    public static String activeMenuId(Player p) { return engine().activeMenuId(p); }
    public static DialogEngine.DialogSession session(Player p) { return engine().session(p); }
    public static Map<String, Object> sessionState(Player p) { return engine().sessionState(p); }
    public static boolean setSessionState(Player p, String key, Object value) { return engine().setSessionState(p, key, value); }
    public static boolean updateState(Player p, Map<String, Object> updates) { return engine().updateState(p, updates); }
    public static boolean removeSessionState(Player p, String key) { return engine().removeSessionState(p, key); }
    public static boolean runAction(Player p, String actionChain) { return engine().runAction(p, actionChain); }
    public static boolean setElementText(Player p, String elementId, String text) { return engine().setElementText(p, elementId, text); }
    public static boolean setElementVisible(Player p, String elementId, boolean visible) { return engine().setElementVisible(p, elementId, visible); }
    public static boolean setElementColor(Player p, String elementId, String colorHexOrToken) { return engine().setElementColor(p, elementId, colorHexOrToken); }
    public static boolean clearElementOverride(Player p, String elementId) { return engine().clearElementOverride(p, elementId); }
    public static Object getGlobalState(String key) { return engine().getGlobalState(key); }
    public static int setGlobalState(String key, Object value) { return engine().setGlobalState(key, value); }
    public static int clearGlobalState(String key) { return engine().clearGlobalState(key); }
    public static Object getPlayerVar(Player p, String key) { return engine().getPlayerVar(p, key); }
    public static Object setPlayerVar(Player p, String key, Object value) { return engine().setPlayerVar(p, key, value); }
    public static boolean refreshActive(Player p) { return engine().refreshActive(p); }
    public static int broadcastRefresh(String menuId) { return engine().broadcastRefresh(menuId); }
    public static boolean canOpenViaCommand(CommandSender sender, String menuId) { return engine().canOpenViaCommand(sender, menuId); }

    public static void rebuildPack() { engine().rebuildPack(); }
    public static void reloadAll() { engine().reloadAll(); }
    public static boolean hasPackLoaded(Player p) { return engine().hasPackLoaded(p); }
    public static void sendPack(Player p) { engine().sendPack(p); }
    public static boolean isPackReady() { return engine().isPackReady(); }
    public static DialogEngine.PackInfo packInfo() { return engine().packInfo(); }

    public static void registerPackHost(String id, PackHostFactory factory) { engine().registerPackHost(id, factory); }
    public static void registerPackHost(Plugin owner, String id, PackHostFactory factory) { engine().registerPackHost(owner, id, factory); }
    public static boolean unregisterPackHost(String id) { return engine().unregisterPackHost(id); }
    public static void registerActionType(String prefix, ActionHandler handler) { engine().registerActionType(prefix, handler); }
    public static void registerActionType(Plugin owner, String prefix, ActionHandler handler) { engine().registerActionType(owner, prefix, handler); }
    public static boolean unregisterActionType(String prefix) { return engine().unregisterActionType(prefix); }

    public static void registerPlaceholder(String key, PlaceholderProvider provider) { engine().registerPlaceholder(key, provider); }
    public static void registerPlaceholder(Plugin owner, String key, PlaceholderProvider provider) { engine().registerPlaceholder(owner, key, provider); }
    public static boolean unregisterPlaceholder(String key) { return engine().unregisterPlaceholder(key); }

    public static void registerDataSource(String id, DataSourceProvider provider) { engine().registerDataSource(id, provider); }
    public static void registerDataSource(Plugin owner, String id, DataSourceProvider provider) { engine().registerDataSource(owner, id, provider); }
    public static boolean unregisterDataSource(String id) { return engine().unregisterDataSource(id); }

    public static void addWaypoint(MapWaypoint waypoint) { engine().addWaypoint(waypoint); }
    public static boolean removeWaypoint(String id) { return engine().removeWaypoint(id); }
    public static void clearWaypoints() { engine().clearWaypoints(); }
    public static Collection<MapWaypoint> waypoints() { return engine().waypoints(); }
    public static PixelCanvas showImage(Player player, BufferedImage image) { return engine().showImage(player, image); }
    public static PixelCanvas showImage(Player player, String title, BufferedImage image) { return engine().showImage(player, title, image); }

    public static boolean unregisterMenu(String id) { return engine().unregisterMenu(id); }
    public static int unregisterAll(Plugin owner) { return engine().unregisterAll(owner); }
}
