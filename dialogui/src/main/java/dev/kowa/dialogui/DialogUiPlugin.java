package dev.kowa.dialogui;

import dev.kowa.dialogui.api.DialogClickEvent;
import dev.kowa.dialogui.api.DialogCloseEvent;
import dev.kowa.dialogui.api.DialogEngine;
import dev.kowa.dialogui.api.DialogPackStatusEvent;
import dev.kowa.dialogui.api.DialogViewport;
import dev.kowa.dialogui.api.ThemePalette;
import dev.kowa.dialogui.bedrock.GeyserPackSync;
import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.dev.LiveDevBridge;
import dev.kowa.dialogui.dev.MenuFileWatcher;
import dev.kowa.dialogui.menu.DeluxeMenusImporter;
import dev.kowa.dialogui.menu.MenuValidator;
import dev.kowa.dialogui.menu.YamlMenu;
import dev.kowa.dialogui.platform.BedrockFormBridge;
import dev.kowa.dialogui.platform.JoinGateManager;
import io.papermc.paper.connection.PlayerConfigurationConnection;
import io.papermc.paper.connection.PlayerGameConnection;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.event.connection.configuration.AsyncPlayerConnectionConfigureEvent;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import net.kyori.adventure.nbt.api.BinaryTagHolder;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.*;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;

/** Standalone Paper 1.21.11-26.4 Dialog UI Engine plugin, event bridge, and {@code /dialogui} ({@code /dui}) command. */
public final class DialogUiPlugin extends JavaPlugin implements Listener {

    private DialogEngine engine;
    private JoinGateManager joinGate;
    private LiveDevBridge devBridge;
    private MenuFileWatcher fileWatcher;
    private java.util.function.Supplier<? extends Collection<? extends Player>> onlinePlayersSupplier = () -> Bukkit.getOnlinePlayers();

    private DialogEngine engineForCommands() {
        DialogEngine e = engine;
        if (e != null) return e;
        try { return DialogUI.isAvailable() ? DialogUI.engine() : null; } catch (Throwable ignored) { return null; }
    }

    void setOnlinePlayersSupplier(java.util.function.Supplier<? extends Collection<? extends Player>> supplier) {
        this.onlinePlayersSupplier = supplier != null ? supplier : () -> Bukkit.getOnlinePlayers();
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        engine = new DialogEngine(this);
        engine.initAndAttachHost();
        joinGate = new JoinGateManager(getDataFolder().toPath(), getLogger());
        joinGate.reload(getConfig().getConfigurationSection("join-gate"));
        DialogUI.bind(engine);
        Bukkit.getServicesManager().register(DialogEngine.class, engine, this, ServicePriority.Normal);
        registerPaperPluginCommandsAndPermissions();
        try { getServer().getMessenger().registerOutgoingPluginChannel(this, "BungeeCord"); } catch (Throwable ignored) {}
        Bukkit.getPluginManager().registerEvents(this, this);
        if (getConfig().getBoolean("dev.watch-files", false)) {
            startFileWatcher();
        }
        Bukkit.getScheduler().runTask(this, engine::finalizeStartup);
    }

    private boolean startFileWatcher() {
        long debounce = getConfig().getLong("dev.watch-debounce-ms", MenuFileWatcher.DEFAULT_DEBOUNCE_MS);
        if (fileWatcher == null) fileWatcher = new MenuFileWatcher(this, engine, debounce);
        try {
            boolean started = fileWatcher.start();
            if (started) getLogger().info("[DialogUI Dev] Live file watcher active (debounce=" + fileWatcher.debounceMs() + "ms).");
            return started;
        } catch (Exception ex) {
            getLogger().warning("[DialogUI Dev] Failed to start file watcher: " + ex.getMessage());
            return false;
        }
    }

    private void stopFileWatcher() {
        if (fileWatcher != null) fileWatcher.stop();
    }

    private void registerPaperPluginCommandsAndPermissions() {
        try {
            if (Bukkit.getPluginManager().getPermission("dialogui.use") == null) {
                Bukkit.getPluginManager().addPermission(new Permission("dialogui.use",
                    "Allows opening DialogUI menus and requesting the UI resource pack", PermissionDefault.TRUE));
            }
            if (Bukkit.getPluginManager().getPermission("dialogui.admin") == null) {
                Bukkit.getPluginManager().addPermission(new Permission("dialogui.admin",
                    "Allows reloading DialogUI, opening menus for other players, and inspecting perf stats", PermissionDefault.OP));
            }
        } catch (Throwable ignored) {}
        try {
            if (getCommand("dialogui") == null) {
                CommandMap map = Bukkit.getCommandMap();
                Command cmd = new Command("dialogui",
                    "Manage DialogUI menus, resource packs, viewport layout, and performance metrics",
                    "/dialogui <open|view|theme|debug|validate|list|reload|pack|perf>",
                    List.of("dui")) {
                    @Override
                    public boolean execute(CommandSender sender, String label, String[] args) {
                        if (!sender.hasPermission("dialogui.use")) {
                            sender.sendMessage(Component.text("No permission (dialogui.use).", NamedTextColor.RED));
                            return true;
                        }
                        return DialogUiPlugin.this.onCommand(sender, this, label, args);
                    }

                    @Override
                    public List<String> tabComplete(CommandSender sender, String alias, String[] args) {
                        if (!sender.hasPermission("dialogui.use")) return List.of();
                        return DialogUiPlugin.this.onTabComplete(sender, this, alias, args);
                    }
                };
                cmd.setPermission("dialogui.use");
                map.register("dialogui", cmd);
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public void onDisable() {
        stopFileWatcher();
        if (devBridge != null) devBridge.stop();
        if (engine != null) engine.shutdown();
        DialogUI.bind(null);
    }

    /** Returns {@code true} when {@code pack.send-when} is configured to {@code before_world}. */
    public static boolean isBeforeWorldPackMode(org.bukkit.configuration.Configuration cfg) {
        if (cfg == null) return false;
        String mode = cfg.getString("pack.send-when", "after_join");
        return mode != null && "before_world".equalsIgnoreCase(mode.trim());
    }

    /** Accessor for the pre-join configuration gate manager. */
    public JoinGateManager joinGate() { return joinGate; }

    /** Accessor for the live file watcher (may be null if never started). */
    public MenuFileWatcher fileWatcher() { return fileWatcher; }

    @EventHandler
    public void onConfigure(AsyncPlayerConnectionConfigureEvent e) {
        DialogEngine eng = engineForCommands();
        if (eng == null) return;
        if (getConfig().getBoolean("pack.send-on-join", true) && isBeforeWorldPackMode(getConfig())
                && eng.packHost() != null && !eng.packHost().sendsOnJoinExternally()) {
            PlayerConfigurationConnection conn = e.getConnection();
            if (conn != null) {
                boolean ok = eng.sendPackBeforeWorld(conn.getAudience(), conn.getProfile().getId());
                if (!ok) {
                    conn.disconnect(Component.text("This server requires the DialogUI resource pack to join."));
                    return;
                }
            }
        }
        JoinGateManager gate = joinGate;
        if (gate != null) {
            gate.handleConfigure(e, eng);
        }
    }

    @EventHandler
    public void onCustomClick(PlayerCustomClickEvent e) {
        if (!PixelCanvas.CLICK_ACTION_KEY.equals(e.getIdentifier())) return;
        DialogEngine eng = engineForCommands();
        if (eng == null) return;
        if (e.getCommonConnection() instanceof PlayerConfigurationConnection cfgConn) {
            String act = eng.extractClickAction(e);
            if (act != null && !act.isEmpty() && joinGate != null) {
                joinGate.handleConfigurationClick(cfgConn, act, eng);
            }
            return;
        }
        if (!(e.getCommonConnection() instanceof PlayerGameConnection conn)) return;
        String act = eng.extractClickAction(e);
        if (act == null || act.isEmpty()) return;
        Player p = conn.getPlayer();
        Map<String, Object> inputs = eng.extractClickInputs(p, e);
        String finalAct = act;
        if (Bukkit.isPrimaryThread()) eng.handleClickAction(p, finalAct, inputs);
        else Bukkit.getScheduler().runTask(this, () -> eng.handleClickAction(p, finalAct, inputs));
    }

    @EventHandler
    public void onPackStatus(PlayerResourcePackStatusEvent e) {
        if (engine.packHost() != null && !engine.packHost().matchesPackUuid(e.getID())) return;
        switch (e.getStatus()) {
            case SUCCESSFULLY_LOADED -> { engine.markPackLoaded(e.getPlayer().getUniqueId(), true); Bukkit.getPluginManager().callEvent(new DialogPackStatusEvent(e.getPlayer(), e.getStatus(), true, engine)); }
            case DECLINED, FAILED_DOWNLOAD, FAILED_RELOAD, INVALID_URL, DISCARDED -> { engine.markPackLoaded(e.getPlayer().getUniqueId(), false); Bukkit.getPluginManager().callEvent(new DialogPackStatusEvent(e.getPlayer(), e.getStatus(), false, engine)); }
            default -> {}
        }
    }

    @EventHandler public void onJoin(PlayerJoinEvent e) {
        if (getConfig().getBoolean("pack.send-on-join", true)
                && !isBeforeWorldPackMode(getConfig())
                && engine.packHost() != null
                && !engine.packHost().sendsOnJoinExternally()) {
            engine.sendPack(e.getPlayer());
        }
        boolean postJoinGate = getConfig().getBoolean("bedrock.post-join-gate", true);
        if (tryScheduleBedrockPostJoinGate(e.getPlayer(), engineForCommands(), joinGate, postJoinGate,
                task -> Bukkit.getScheduler().runTaskLater(this, task, 2L))) {
            return;
        }
        fireJoinTriggers(e.getPlayer());
    }

    /**
     * Pure testable helper that schedules the post-join Bedrock join-gate menu 2 ticks after spawn
     * for Floodgate players who have not yet passed the gate.
     */
    public static boolean tryScheduleBedrockPostJoinGate(
        Player player,
        DialogEngine eng,
        JoinGateManager gate,
        boolean enabled,
        java.util.function.Consumer<Runnable> scheduler
    ) {
        if (!enabled || player == null || eng == null || gate == null || scheduler == null) return false;
        if (!BedrockFormBridge.isBedrockPlayer(player)) return false;
        UUID uid = player.getUniqueId();
        if (!gate.shouldShowPostJoin(uid)) return false;
        String menuId = gate.config().menuId();
        if (menuId == null || menuId.isBlank() || !eng.menuIds().contains(menuId)) return false;
        scheduler.accept(() -> {
            if (!player.isOnline()) return;
            if (!gate.shouldShowPostJoin(uid)) return;
            gate.beginPostJoinGate(uid);
            try {
                eng.open(player, menuId);
            } catch (Throwable ignored) {
                gate.endPostJoinGate(uid);
            }
        });
        return true;
    }

    @EventHandler
    public void onDialogClick(DialogClickEvent e) {
        JoinGateManager gate = joinGate;
        if (gate == null || e.getPlayer() == null) return;
        UUID uid = e.getPlayer().getUniqueId();
        if (!gate.isInPostJoinGate(uid)) return;
        JoinGateManager.Decision decision = gate.handlePostJoinAction(e.getPlayer(), e.getAction());
        if (decision == JoinGateManager.Decision.ACCEPTED) {
            DialogEngine eng = engineForCommands();
            if (eng != null) eng.close(e.getPlayer());
        } else if (decision == JoinGateManager.Decision.DENIED) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onDialogClose(DialogCloseEvent e) {
        JoinGateManager gate = joinGate;
        if (gate == null || e.getPlayer() == null) return;
        if (gate.isInPostJoinGate(e.getPlayer().getUniqueId())) {
            gate.handlePostJoinClosedWithoutDecision(e.getPlayer());
        }
    }

    @EventHandler
    public void onPlayerInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Action action = e.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;
        ItemStack item = e.getItem();
        if (item == null || item.getType().isAir()) return;
        DialogEngine eng = engineForCommands();
        if (eng == null) return;
        YamlMenu match = findRightClickMenu(eng.yamlMenus(), e.getPlayer(), item);
        if (match != null) {
            e.setCancelled(true);
            eng.open(e.getPlayer(), match.id());
        }
    }

    private void fireJoinTriggers(Player player) {
        DialogEngine eng = engineForCommands();
        if (eng == null || player == null) return;
        boolean firstJoin = !player.hasPlayedBefore();
        YamlMenu chosen = findJoinTriggerMenu(eng.yamlMenus(), player, firstJoin);
        if (chosen == null) return;
        int delay = Math.max(1, chosen.triggers().onJoinDelayTicks());
        String menuId = chosen.id();
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (player.isOnline()) {
                try { eng.open(player, menuId); } catch (Throwable ignored) {}
            }
        }, delay);
    }

    /** Pure helper selecting the first matching join-trigger menu for a player (unit-testable). */
    public static YamlMenu findJoinTriggerMenu(Collection<YamlMenu> menus, Player player, boolean firstJoin) {
        if (menus == null) return null;
        for (YamlMenu menu : menus) {
            if (menu == null) continue;
            YamlMenu.Triggers tr = menu.triggers();
            if (tr == null) continue;
            boolean matches = (firstJoin && tr.onFirstJoin()) || tr.onJoin();
            if (!matches) continue;
            if (menu.permission() != null && player != null && !player.hasPermission(menu.permission())) continue;
            return menu;
        }
        return null;
    }

    /** Pure helper selecting the first matching right-click item trigger menu (unit-testable). */
    public static YamlMenu findRightClickMenu(Collection<YamlMenu> menus, Player player, ItemStack item) {
        if (menus == null || item == null) return null;
        String itemDisplay = null;
        try {
            ItemMeta meta = item.getItemMeta();
            if (meta != null && meta.hasDisplayName() && meta.displayName() != null) {
                itemDisplay = PlainTextComponentSerializer.plainText().serialize(meta.displayName());
            }
        } catch (Throwable ignored) {}
        for (YamlMenu menu : menus) {
            if (menu == null) continue;
            YamlMenu.Triggers tr = menu.triggers();
            if (tr == null || tr.rightClickItems().isEmpty()) continue;
            if (!tr.rightClickItems().contains(item.getType())) continue;
            if (tr.rightClickName() != null && !tr.rightClickName().isBlank()) {
                if (itemDisplay == null || !itemDisplay.toLowerCase(Locale.ROOT).contains(tr.rightClickName().toLowerCase(Locale.ROOT))) {
                    continue;
                }
            }
            if (menu.permission() != null && player != null && !player.hasPermission(menu.permission())) continue;
            return menu;
        }
        return null;
    }

    @EventHandler
    public void onSwapHandItems(PlayerSwapHandItemsEvent e) {
        DialogEngine eng = engineForCommands();
        if (eng == null) return;
        String key = e.getPlayer().isSneaking() ? "shift_swap_hands" : "swap_hands";
        YamlMenu match = findKeybindMenu(eng.yamlMenus(), e.getPlayer(), key);
        if (match != null) {
            e.setCancelled(true);
            eng.open(e.getPlayer(), match.id());
        }
    }

    @EventHandler
    public void onDropItem(PlayerDropItemEvent e) {
        DialogEngine eng = engineForCommands();
        if (eng == null) return;
        YamlMenu match = findKeybindMenu(eng.yamlMenus(), e.getPlayer(), "drop");
        if (match != null) {
            e.setCancelled(true);
            eng.open(e.getPlayer(), match.id());
        }
    }

    @EventHandler
    public void onEntityDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player player)) return;
        DialogEngine eng = engineForCommands();
        if (eng == null) return;
        String activeId = eng.activeMenuId(player);
        if (activeId == null) return;
        YamlMenu active = eng.yamlMenu(activeId);
        if (active != null && active.closeOnDamage()) {
            eng.close(player);
        }
    }

    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent e) {
        DialogEngine eng = engineForCommands();
        if (eng == null) return;
        Player player = e.getEntity();
        String activeId = eng.activeMenuId(player);
        if (activeId == null) return;
        YamlMenu active = eng.yamlMenu(activeId);
        if (active != null && active.closeOnDeath()) {
            eng.close(player);
        }
    }

    /** Pure helper selecting the first matching keybind trigger menu ({@code swap_hands}, {@code shift_swap_hands}, {@code drop}). */
    public static YamlMenu findKeybindMenu(Collection<YamlMenu> menus, Player player, String keybind) {
        if (menus == null || keybind == null || keybind.isBlank()) return null;
        String normalized = keybind.trim().toLowerCase(Locale.ROOT);
        for (YamlMenu menu : menus) {
            if (menu == null || menu.triggers() == null) continue;
            if (!menu.triggers().keybinds().contains(normalized)) continue;
            if (menu.permission() != null && player != null && !player.hasPermission(menu.permission())) continue;
            return menu;
        }
        return null;
    }

    @EventHandler public void onQuit(PlayerQuitEvent e) {
        if (joinGate != null) joinGate.endPostJoinGate(e.getPlayer().getUniqueId());
        engine.handlePlayerQuit(e.getPlayer());
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        DialogEngine eng = engineForCommands();
        if (eng == null) { sender.sendMessage(Component.text("[DialogUI] Engine is not initialized.", NamedTextColor.RED)); return true; }
        if (args.length == 0) { sender.sendMessage(Component.text("Usage: /dialogui <open|view|theme|debug|validate|list|reload|pack|perf>", NamedTextColor.GRAY)); return true; }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "view" -> {
                if (args.length < 2) {
                    if (sender instanceof Player p) {
                        DialogViewport current = eng.viewport(p);
                        sender.sendMessage(Component.text("[DialogUI] Current viewport: " + current.id() + " (" + current.safeWidth() + "px). Usage: /dialogui view <compact|wide>", NamedTextColor.GRAY));
                    } else {
                        sender.sendMessage(Component.text("Usage: /dialogui view <compact|wide>", NamedTextColor.GRAY));
                    }
                    return true;
                }
                DialogViewport vp = DialogViewport.parseOrNull(args[1]);
                if (vp == null) {
                    sender.sendMessage(Component.text("Usage: /dialogui view <compact|wide>", NamedTextColor.RED));
                    return true;
                }
                if (!(sender instanceof Player p)) {
                    sender.sendMessage(Component.text("Only players can change their dialog viewport.", NamedTextColor.RED));
                    return true;
                }
                eng.setViewport(p, vp);
                sender.sendMessage(Component.text("Viewport set to " + vp.id() + " (" + vp.safeWidth() + "px).", NamedTextColor.GREEN));
            }
            case "theme" -> {
                if (args.length == 1) {
                    String available = String.join(", ", eng.themes().ids());
                    if (sender instanceof Player p) {
                        ThemePalette current = eng.theme(p);
                        sender.sendMessage(Component.text("[DialogUI] Current theme: " + current.id() + " (" + current.displayName() + "). Available: " + available, NamedTextColor.GRAY));
                    } else {
                        sender.sendMessage(Component.text("[DialogUI] Available themes: " + available + ". Usage: /dialogui theme <id|list|reset> [player]", NamedTextColor.GRAY));
                    }
                    return true;
                }
                String sub = args[1].trim();
                String lowerSub = sub.toLowerCase(Locale.ROOT);
                if ("list".equals(lowerSub)) {
                    List<String> entries = new ArrayList<>();
                    for (ThemePalette palette : eng.themes().all()) entries.add(palette.id() + " (" + palette.displayName() + ")");
                    sender.sendMessage(Component.text("[DialogUI] Themes (" + entries.size() + "): " + String.join(", ", entries), NamedTextColor.GRAY));
                    return true;
                }
                if ("reset".equals(lowerSub)) {
                    if (args.length >= 3 && !admin(sender)) return true;
                    Player target = resolveDebugTarget(sender, args.length >= 3 ? args[2] : null);
                    if (target == null) { sender.sendMessage(Component.text("Player not found.", NamedTextColor.RED)); return true; }
                    eng.resetTheme(target);
                    sender.sendMessage(Component.text("[DialogUI] Reset theme to default for " + target.getName() + " (" + eng.theme(target).id() + ").", NamedTextColor.GREEN));
                    return true;
                }
                if (args.length >= 3 && !admin(sender)) return true;
                Player target = resolveDebugTarget(sender, args.length >= 3 ? args[2] : null);
                if (target == null) { sender.sendMessage(Component.text("Player not found.", NamedTextColor.RED)); return true; }
                if (!eng.setTheme(target, sub)) {
                    sender.sendMessage(Component.text("[DialogUI] Unknown theme '" + sub + "'. Valid themes: " + String.join(", ", eng.themes().ids()), NamedTextColor.RED));
                    return true;
                }
                ThemePalette applied = eng.themes().getOrNull(sub);
                sender.sendMessage(Component.text("[DialogUI] Theme set to " + (applied != null ? applied.id() + " (" + applied.displayName() + ")" : sub) + " for " + target.getName() + ".", NamedTextColor.GREEN));
                return true;
            }
            case "debug" -> {
                if (!admin(sender)) return true;
                if (args.length == 1) {
                    if (sender instanceof Player p) {
                        boolean enabled = eng.toggleDebugWireframe(p);
                        sender.sendMessage(Component.text("[DialogUI] Debug wireframe " + (enabled ? "enabled" : "disabled") + ".",
                            enabled ? NamedTextColor.GREEN : NamedTextColor.GRAY));
                    } else {
                        sender.sendMessage(Component.text("Usage: /dialogui debug [on|off|<menu>] [player]", NamedTextColor.GRAY));
                    }
                    return true;
                }
                String second = args[1].trim();
                String lower = second.toLowerCase(Locale.ROOT);
                if ("on".equals(lower) || "off".equals(lower)) {
                    boolean enabled = "on".equals(lower);
                    Player target = resolveDebugTarget(sender, args.length >= 3 ? args[2] : null);
                    if (target == null) { sender.sendMessage(Component.text("Player not found.", NamedTextColor.RED)); return true; }
                    eng.setDebugWireframe(target, enabled);
                    sender.sendMessage(Component.text("[DialogUI] Debug wireframe " + (enabled ? "enabled" : "disabled")
                        + " for " + target.getName() + ".", enabled ? NamedTextColor.GREEN : NamedTextColor.GRAY));
                    return true;
                }
                Player target = resolveDebugTarget(sender, args.length >= 3 ? args[2] : null);
                if (target == null) { sender.sendMessage(Component.text("Player not found.", NamedTextColor.RED)); return true; }
                String menuId = second;
                if (eng.menuIds().contains(menuId.toLowerCase(Locale.ROOT)) && !eng.canOpenViaCommand(sender, menuId)) {
                    sender.sendMessage(Component.text("[DialogUI] You do not have permission to open menu '" + args[1] + "' via command.", NamedTextColor.RED));
                    return true;
                }
                try {
                    eng.openDebug(target, menuId);
                    sender.sendMessage(Component.text("[DialogUI] Debug wireframe enabled and opened menu '" + args[1] + "' for " + target.getName() + ".", NamedTextColor.GREEN));
                } catch (IllegalArgumentException ex) {
                    sender.sendMessage(Component.text("[DialogUI] " + ex.getMessage(), NamedTextColor.RED));
                }
            }
            case "open" -> {
                if (args.length < 2) { sender.sendMessage(Component.text("Usage: /dialogui open <menu> [player]", NamedTextColor.RED)); return true; }
                if (args.length >= 3 && !admin(sender)) return true;
                String menuId = args[1].trim().toLowerCase(Locale.ROOT);
                if (eng.menuIds().contains(menuId) && !eng.canOpenViaCommand(sender, menuId)) {
                    sender.sendMessage(Component.text("[DialogUI] You do not have permission to open menu '" + args[1] + "' via command.", NamedTextColor.RED));
                    return true;
                }
                Player t = args.length >= 3 ? Bukkit.getPlayerExact(args[2]) : (sender instanceof Player p ? p : null);
                if (t == null) { sender.sendMessage(Component.text("Player not found.", NamedTextColor.RED)); return true; }
                try { eng.open(t, args[1]); } catch (IllegalArgumentException ex) { sender.sendMessage(Component.text("[DialogUI] " + ex.getMessage(), NamedTextColor.RED)); }
            }
            case "list" -> sender.sendMessage(Component.text("[DialogUI] ", TextColor.color(0x4CC9F0), TextDecoration.BOLD)
                .append(Component.text("Menus (" + eng.menuIds().size() + "): " + String.join(", ", eng.menuIds()), NamedTextColor.GRAY)));
            case "reload" -> {
                if (!admin(sender)) return true;
                long t0 = System.nanoTime();
                eng.reloadAll();
                if (joinGate != null) joinGate.reload(getConfig().getConfigurationSection("join-gate"));
                DialogEngine.PackInfo info = eng.packInfo();
                sender.sendMessage(Component.text(String.format(Locale.ROOT, "[DialogUI] Reloaded %d menus & pack in %.1fms via %s (SHA-1 %s...)",
                    eng.menuIds().size(), (System.nanoTime() - t0) / 1e6, info.hostSummary(), shortSha(info.sha1Hex())), NamedTextColor.GREEN));
            }
            case "pack" -> {
                if (args.length >= 2 && "bedrock".equalsIgnoreCase(args[1].trim())) {
                    if (!admin(sender)) return true;
                    GeyserPackSync.SyncResult sync = eng.forceSyncBedrockPack();
                    if (!sync.enabled()) {
                        sender.sendMessage(Component.text("[DialogUI Bedrock] ", TextColor.color(0x4CC9F0), TextDecoration.BOLD)
                            .append(Component.text(sync.statusMessage(), NamedTextColor.YELLOW)));
                        return true;
                    }
                    String syncedDesc = sync.syncedPaths().isEmpty()
                        ? "none (copy plugins/DialogUI/pack/DialogUI-bedrock.mcpack or set bedrock.geyser-packs-dir)"
                        : String.join(", ", sync.syncedPaths().stream().map(java.nio.file.Path::toString).toList());
                    sender.sendMessage(Component.text("[DialogUI Bedrock] ", TextColor.color(0x4CC9F0), TextDecoration.BOLD)
                        .append(Component.text(String.format(Locale.ROOT,
                            "Pack ready: %d/%d JSON UI menu(s), %d files (%.1f KB), SHA-1 %s...",
                            sync.jsonUiMenus(), sync.totalBlueprints(), sync.fileCount(),
                            sync.zipBytes() / 1024.0, shortSha(sync.sha1Hex())), NamedTextColor.GREEN)));
                    sender.sendMessage(Component.text("  Staged: " + (sync.stagedPath() != null ? sync.stagedPath() : "none")
                        + " | Geyser Sync: " + syncedDesc
                        + " | EventBus: " + (sync.geyserEventHooked() ? "hooked" : "file-export"), NamedTextColor.GRAY));
                    return true;
                }
                DialogEngine.PackInfo info = eng.packInfo();
                if (sender instanceof Player p) { eng.sendPack(p); p.sendMessage(Component.text("[DialogUI] Sent pack via " + info.hostSummary() + " (" + shortSha(info.sha1Hex()) + "...)", TextColor.color(0x4CC9F0))); }
                else sender.sendMessage("Host: " + info.hostSummary() + " | SHA-1: " + info.sha1Hex() + " | Files: " + info.fileCount());
            }
            case "validate" -> {
                if (!admin(sender)) return true;
                List<MenuValidator.Report> reports;
                if (args.length >= 2) {
                    MenuValidator.Report single = eng.validateMenu(args[1]);
                    if (single == null) {
                        sender.sendMessage(Component.text("[DialogUI] Unknown YAML menu '" + args[1] + "'.", NamedTextColor.RED));
                        return true;
                    }
                    reports = List.of(single);
                } else {
                    reports = eng.validateAllMenus();
                }
                if (reports.isEmpty()) {
                    sender.sendMessage(Component.text("[DialogUI] No YAML menus found to validate.", NamedTextColor.GRAY));
                    return true;
                }
                int totalErr = 0, totalWarn = 0;
                for (MenuValidator.Report r : reports) {
                    totalErr += r.errorCount();
                    totalWarn += r.warningCount();
                    NamedTextColor statusCol = r.hasErrors() ? NamedTextColor.RED : (r.hasWarnings() ? NamedTextColor.YELLOW : NamedTextColor.GREEN);
                    String status = r.hasErrors() ? "FAIL" : (r.hasWarnings() ? "WARN" : "OK");
                    MenuValidator.Metrics m = r.metrics();
                    sender.sendMessage(Component.text("[Validate] " + r.menuId() + " ", TextColor.color(0x4CC9F0))
                        .append(Component.text(status, statusCol, TextDecoration.BOLD))
                        .append(Component.text(String.format(Locale.ROOT, " (%dx%d, %d elems, ~%d glyphs, %d err, %d warn)",
                            m.canvasWidth(), m.canvasHeight(), m.elementCount(), m.estimatedGlyphs(), r.errorCount(), r.warningCount()), NamedTextColor.GRAY)));
                    for (MenuValidator.Issue issue : r.issues()) {
                        NamedTextColor col = issue.severity() == MenuValidator.Severity.ERROR ? NamedTextColor.RED
                            : (issue.severity() == MenuValidator.Severity.WARNING ? NamedTextColor.YELLOW : NamedTextColor.GRAY);
                        sender.sendMessage(Component.text("  " + issue.format(), col));
                    }
                }
                sender.sendMessage(Component.text(String.format(Locale.ROOT,
                    "[DialogUI] Validated %d menu(s): %d error(s), %d warning(s).", reports.size(), totalErr, totalWarn),
                    totalErr > 0 ? NamedTextColor.RED : (totalWarn > 0 ? NamedTextColor.YELLOW : NamedTextColor.GREEN)));
            }
            case "dev" -> {
                if (!admin(sender)) return true;
                String sub = args.length >= 2 ? args[1].trim().toLowerCase(Locale.ROOT) : "status";
                if (devBridge == null) devBridge = new LiveDevBridge(this, eng);
                switch (sub) {
                    case "start" -> {
                        int port = 8766;
                        if (args.length >= 3) {
                            try { port = Integer.parseInt(args[2].trim()); }
                            catch (NumberFormatException ignored) {
                                sender.sendMessage(Component.text("Invalid port: " + args[2], NamedTextColor.RED));
                                return true;
                            }
                        }
                        try {
                            UUID ownerUid = sender instanceof Player p ? p.getUniqueId() : null;
                            String url = devBridge.start(port, ownerUid);
                            sender.sendMessage(Component.text("[DialogUI Dev] ", TextColor.color(0x4CC9F0), TextDecoration.BOLD)
                                .append(Component.text("Localhost live bridge started! Paste in DialogUI Studio -> Live Bridge:", NamedTextColor.GREEN)));
                            sender.sendMessage(Component.text(url, NamedTextColor.YELLOW)
                                .clickEvent(net.kyori.adventure.text.event.ClickEvent.copyToClipboard(url))
                                .hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(Component.text("Click to copy WebSocket URL"))));
                        } catch (Exception ex) {
                            sender.sendMessage(Component.text("[DialogUI Dev] Failed to start bridge: " + ex.getMessage(), NamedTextColor.RED));
                        }
                    }
                    case "stop" -> {
                        devBridge.stop();
                        sender.sendMessage(Component.text("[DialogUI Dev] Live dev bridge stopped.", NamedTextColor.GRAY));
                    }
                    case "watch" -> {
                        String mode = args.length >= 3 ? args[2].trim().toLowerCase(Locale.ROOT) : "status";
                        switch (mode) {
                            case "on", "start" -> {
                                if (fileWatcher != null && fileWatcher.isRunning()) {
                                    sender.sendMessage(Component.text("[DialogUI Dev] Live file watcher is already running.", NamedTextColor.GRAY));
                                } else if (startFileWatcher()) {
                                    sender.sendMessage(Component.text("[DialogUI Dev] Live file watcher enabled (auto-reloading menus/themes/partials/lang).", NamedTextColor.GREEN));
                                } else {
                                    sender.sendMessage(Component.text("[DialogUI Dev] Could not start live file watcher.", NamedTextColor.RED));
                                }
                            }
                            case "off", "stop" -> {
                                stopFileWatcher();
                                sender.sendMessage(Component.text("[DialogUI Dev] Live file watcher disabled.", NamedTextColor.GRAY));
                            }
                            default -> {
                                boolean active = fileWatcher != null && fileWatcher.isRunning();
                                sender.sendMessage(Component.text("[DialogUI Dev] File watcher is " + (active ? "ON" : "OFF")
                                    + ". Usage: /dialogui dev watch <on|off>", active ? NamedTextColor.GREEN : NamedTextColor.GRAY));
                            }
                        }
                    }
                    default -> {
                        boolean watchActive = fileWatcher != null && fileWatcher.isRunning();
                        if (devBridge.isRunning()) {
                            sender.sendMessage(Component.text("[DialogUI Dev] Bridge running on 127.0.0.1:" + devBridge.port()
                                + " (" + devBridge.connectedClients() + " client(s)) | File watcher: " + (watchActive ? "ON" : "OFF"), NamedTextColor.GREEN));
                        } else {
                            sender.sendMessage(Component.text("[DialogUI Dev] Bridge is stopped | File watcher: " + (watchActive ? "ON" : "OFF")
                                + ". Run /dialogui dev <start|watch on> to begin.", NamedTextColor.GRAY));
                        }
                    }
                }
            }
            case "perf" -> {
                if (!admin(sender)) return true;
                DialogEngine.PackInfo info = eng.packInfo(); long h = eng.cacheHits(), m = eng.cacheMisses();
                sender.sendMessage(Component.text("[DialogUI Perf] ", TextColor.color(0x4CC9F0), TextDecoration.BOLD)
                    .append(Component.text(String.format(Locale.ROOT, "Host: %s | Pack: %d files (%.1f KB) | Cache: %d (%.1f%%: %d/%d) | Menus: %d | Sprites: %d | Active: %d",
                        info.hostSummary(), info.fileCount(), info.zipBytes() / 1024.0, eng.cachedDialogCount(),
                        (h + m) == 0 ? 100.0 : (h * 100.0 / (h + m)), h, m, eng.menuIds().size(), eng.atlas().allSprites().size(), eng.activeSessionCount()), NamedTextColor.GRAY)));
            }
            case "data" -> {
                if (!admin(sender)) return true;
                String sub = args.length >= 2 ? args[1].trim().toLowerCase(Locale.ROOT) : "export";
                if (!"export".equals(sub)) {
                    sender.sendMessage(Component.text("Usage: /dialogui data export", NamedTextColor.GRAY));
                    return true;
                }
                try {
                    java.nio.file.Path out = eng.exportStudioSnapshot(null);
                    sender.sendMessage(Component.text("[DialogUI] ", TextColor.color(0x4CC9F0), TextDecoration.BOLD)
                        .append(Component.text("Exported Studio data snapshot to " + out.getFileName()
                            + " (" + eng.themes().all().size() + " themes, " + eng.menuIds().size() + " menus).", NamedTextColor.GREEN)));
                } catch (Exception ex) {
                    sender.sendMessage(Component.text("[DialogUI] Export failed: " + ex.getMessage(), NamedTextColor.RED));
                }
            }
            case "import" -> {
                if (!admin(sender)) return true;
                if (args.length < 3 || !"deluxemenus".equalsIgnoreCase(args[1].trim())) {
                    sender.sendMessage(Component.text("Usage: /dialogui import deluxemenus <file> [targetMenuId]", NamedTextColor.GRAY));
                    return true;
                }
                String fileArg = args[2].trim();
                String targetId = args.length >= 4 ? args[3].trim() : null;
                java.nio.file.Path dataDir = getDataFolder().toPath();
                java.nio.file.Path src = resolveImportFile(dataDir, fileArg);
                if (src == null || !java.nio.file.Files.isRegularFile(src)) {
                    sender.sendMessage(Component.text("[DialogUI] DeluxeMenus file not found: " + fileArg
                        + " (checked plugins/DialogUI/imports/ and plugins/DeluxeMenus/gui_menus/)", NamedTextColor.RED));
                    return true;
                }
                try {
                    DeluxeMenusImporter.ImportResult res = DeluxeMenusImporter.importFile(src, targetId);
                    java.nio.file.Path destDir = dataDir.resolve("menus");
                    java.nio.file.Files.createDirectories(destDir);
                    java.nio.file.Path destFile = destDir.resolve(res.menuId() + ".yml");
                    java.nio.file.Files.writeString(destFile, res.yaml(), java.nio.charset.StandardCharsets.UTF_8);
                    eng.reloadAll();
                    sender.sendMessage(Component.text("[DialogUI] ", TextColor.color(0x4CC9F0), TextDecoration.BOLD)
                        .append(Component.text("Imported '" + src.getFileName() + "' -> menus/" + res.menuId() + ".yml ("
                            + res.importedItems() + " items converted, " + res.skippedItems() + " skipped).", NamedTextColor.GREEN)));
                } catch (Exception ex) {
                    sender.sendMessage(Component.text("[DialogUI] DeluxeMenus import failed: " + ex.getMessage(), NamedTextColor.RED));
                }
            }
            default -> sender.sendMessage(Component.text("Usage: /dialogui <open|view|theme|debug|validate|dev|data|import|list|reload|pack|perf>", NamedTextColor.GRAY));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String a, String[] args) {
        if (args.length == 1) return (s.hasPermission("dialogui.admin") ? List.of("open", "view", "theme", "debug", "validate", "dev", "data", "import", "list", "reload", "pack", "perf") : List.of("open", "view", "theme", "list", "pack"))
            .stream().filter(x -> x.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        if (args.length == 2 && "pack".equalsIgnoreCase(args[0]) && s.hasPermission("dialogui.admin")) {
            return filterByPrefix(List.of("bedrock"), args[1]);
        }
        if (args.length == 2 && "data".equalsIgnoreCase(args[0]) && s.hasPermission("dialogui.admin")) {
            return filterByPrefix(List.of("export"), args[1]);
        }
        if (args.length == 2 && "import".equalsIgnoreCase(args[0]) && s.hasPermission("dialogui.admin")) {
            return filterByPrefix(List.of("deluxemenus"), args[1]);
        }
        if (args.length == 2 && "dev".equalsIgnoreCase(args[0]) && s.hasPermission("dialogui.admin")) {
            return filterByPrefix(List.of("start", "stop", "status", "watch"), args[1]);
        }
        if (args.length == 3 && "dev".equalsIgnoreCase(args[0]) && "watch".equalsIgnoreCase(args[1]) && s.hasPermission("dialogui.admin")) {
            return filterByPrefix(List.of("on", "off", "status"), args[2]);
        }
        if (args.length == 2 && "view".equalsIgnoreCase(args[0])) {
            return filterByPrefix(List.of("compact", "wide"), args[1]);
        }
        DialogEngine eng = engineForCommands();
        if (args.length == 2 && "theme".equalsIgnoreCase(args[0])) {
            List<String> options = new ArrayList<>();
            options.add("list");
            options.add("reset");
            if (eng != null) options.addAll(eng.themes().ids());
            return filterByPrefix(options, args[1]);
        }
        if (args.length == 3 && "theme".equalsIgnoreCase(args[0]) && s.hasPermission("dialogui.admin")) {
            return filterByPrefix(onlinePlayerNames(), args[2]);
        }
        if (args.length == 2 && "debug".equalsIgnoreCase(args[0])) {
            if (!s.hasPermission("dialogui.admin")) return List.of();
            List<String> options = new ArrayList<>();
            options.add("on");
            options.add("off");
            if (eng != null) options.addAll(eng.menuIds());
            return filterByPrefix(options, args[1]);
        }
        if (args.length == 3 && "debug".equalsIgnoreCase(args[0])) {
            if (!s.hasPermission("dialogui.admin")) return List.of();
            return filterByPrefix(onlinePlayerNames(), args[2]);
        }
        if (args.length == 2 && "validate".equalsIgnoreCase(args[0])) {
            if (!s.hasPermission("dialogui.admin") || eng == null) return List.of();
            return filterByPrefix(eng.menuIds(), args[1]);
        }
        if (args.length == 2 && "open".equalsIgnoreCase(args[0])) {
            if (eng == null) return List.of();
            return eng.menuIds().stream()
                .filter(x -> x.startsWith(args[1].toLowerCase(Locale.ROOT)))
                .filter(x -> eng.canOpenViaCommand(s, x))
                .toList();
        }
        if (args.length == 3 && "open".equalsIgnoreCase(args[0]) && s.hasPermission("dialogui.admin")) {
            return filterByPrefix(onlinePlayerNames(), args[2]);
        }
        return List.of();
    }

    private List<String> onlinePlayerNames() {
        List<String> names = new ArrayList<>();
        try {
            Collection<? extends Player> online = onlinePlayersSupplier != null ? onlinePlayersSupplier.get() : null;
            if (online != null) for (Player p : online) if (p != null && p.getName() != null) names.add(p.getName());
        } catch (Throwable ignored) {}
        return names;
    }

    private Player resolveDebugTarget(CommandSender sender, String playerName) {
        if (playerName != null && !playerName.isBlank()) {
            try {
                Player exact = Bukkit.getPlayerExact(playerName);
                if (exact != null) return exact;
            } catch (Throwable ignored) {}
            try {
                Collection<? extends Player> online = onlinePlayersSupplier != null ? onlinePlayersSupplier.get() : null;
                if (online != null) {
                    for (Player p : online) {
                        if (p != null && p.getName() != null && p.getName().equalsIgnoreCase(playerName)) return p;
                    }
                }
            } catch (Throwable ignored) {}
            return null;
        }
        return sender instanceof Player p ? p : null;
    }

    /** Case-insensitive prefix filter used for player-name tab completion. */
    static List<String> filterByPrefix(Collection<String> values, String prefix) {
        if (values == null) return List.of();
        String p = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String value : values) {
            if (value != null && value.toLowerCase(Locale.ROOT).startsWith(p)) out.add(value);
        }
        return out;
    }

    private static java.nio.file.Path resolveImportFile(java.nio.file.Path dataDir, String fileArg) {
        if (fileArg == null || fileArg.isBlank() || fileArg.contains("..")) return null;
        java.nio.file.Path importsCandidate = dataDir.resolve("imports").resolve(fileArg).normalize();
        if (java.nio.file.Files.isRegularFile(importsCandidate)) return importsCandidate;
        java.nio.file.Path pluginsDir = dataDir.getParent();
        if (pluginsDir != null) {
            java.nio.file.Path dmCandidate = pluginsDir.resolve("DeluxeMenus").resolve("gui_menus").resolve(fileArg).normalize();
            if (java.nio.file.Files.isRegularFile(dmCandidate)) return dmCandidate;
        }
        java.nio.file.Path direct = dataDir.resolve(fileArg).normalize();
        if (direct.startsWith(dataDir.normalize()) && java.nio.file.Files.isRegularFile(direct)) return direct;
        return null;
    }

    private static boolean admin(CommandSender s) { if (s.hasPermission("dialogui.admin")) return true; s.sendMessage(Component.text("No permission (dialogui.admin).", NamedTextColor.RED)); return false; }
    private static String shortSha(String s) { return s.length() > 10 ? s.substring(0, 10) : s; }
}
