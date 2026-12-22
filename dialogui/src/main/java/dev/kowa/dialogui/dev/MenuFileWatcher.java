package dev.kowa.dialogui.dev;

import dev.kowa.dialogui.api.DialogEngine;
import dev.kowa.dialogui.menu.MenuValidator;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.logging.Logger;

/**
 * Opt-in virtual-thread {@link WatchService} monitoring {@code menus/}, {@code themes/},
 * {@code partials/}, and {@code lang/} for YAML edits with debounce, auto-validating and
 * hot-reloading changes in-game without manual commands.
 */
public final class MenuFileWatcher {

    public static final long DEFAULT_DEBOUNCE_MS = 300L;

    private final Path dataFolder;
    private final Plugin plugin;
    private final DialogEngine engine;
    private final Logger logger;
    private final long debounceMs;
    private final Consumer<Set<Path>> customHandler;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile WatchService watchService;
    private volatile Thread watchThread;
    private volatile ScheduledExecutorService debouncer;
    private final Map<WatchKey, Path> watchedDirs = new ConcurrentHashMap<>();
    private final Set<Path> pendingPaths = ConcurrentHashMap.newKeySet();
    private volatile ScheduledFuture<?> pendingFlush;

    public MenuFileWatcher(Plugin plugin, DialogEngine engine, long debounceMs) {
        this(plugin != null ? plugin.getDataFolder().toPath() : null, plugin, engine, debounceMs, null);
    }

    /** Test-friendly constructor accepting an explicit root folder and change callback. */
    public MenuFileWatcher(Path dataFolder, long debounceMs, Consumer<Set<Path>> customHandler) {
        this(dataFolder, null, null, debounceMs, customHandler);
    }

    private MenuFileWatcher(Path dataFolder, Plugin plugin, DialogEngine engine, long debounceMs, Consumer<Set<Path>> customHandler) {
        this.dataFolder = dataFolder;
        this.plugin = plugin;
        this.engine = engine;
        this.logger = plugin != null ? plugin.getLogger() : Logger.getLogger("DialogUI");
        this.debounceMs = Math.clamp(debounceMs, 25L, 5000L);
        this.customHandler = customHandler;
    }

    public boolean isRunning() { return running.get(); }
    public long debounceMs() { return debounceMs; }

    public synchronized boolean start() throws IOException {
        if (running.get()) return false;
        if (dataFolder == null) return false;
        WatchService ws = FileSystems.getDefault().newWatchService();
        watchedDirs.clear();
        for (String sub : List.of("menus", "themes", "partials", "lang")) {
            Path dir = dataFolder.resolve(sub);
            if (!Files.isDirectory(dir)) {
                try { Files.createDirectories(dir); } catch (IOException ignored) { continue; }
            }
            registerTree(ws, dir);
        }
        this.watchService = ws;
        this.debouncer = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "dialogui-watch-debounce");
            t.setDaemon(true);
            return t;
        });
        this.running.set(true);
        this.watchThread = Thread.ofVirtual().name("dialogui-file-watcher").start(() -> watchLoop(ws));
        return true;
    }

    public synchronized void stop() {
        running.set(false);
        ScheduledFuture<?> pf = pendingFlush;
        pendingFlush = null;
        if (pf != null) pf.cancel(false);
        pendingPaths.clear();
        WatchService ws = watchService;
        watchService = null;
        if (ws != null) {
            try { ws.close(); } catch (IOException ignored) {}
        }
        watchedDirs.clear();
        ScheduledExecutorService deb = debouncer;
        debouncer = null;
        if (deb != null) deb.shutdownNow();
        Thread wt = watchThread;
        watchThread = null;
        if (wt != null) wt.interrupt();
    }

    private void registerTree(WatchService ws, Path root) {
        try (var stream = Files.walk(root)) {
            stream.filter(Files::isDirectory).forEach(dir -> {
                try {
                    WatchKey key = dir.register(ws,
                        StandardWatchEventKinds.ENTRY_CREATE,
                        StandardWatchEventKinds.ENTRY_MODIFY,
                        StandardWatchEventKinds.ENTRY_DELETE);
                    watchedDirs.put(key, dir.toAbsolutePath().normalize());
                } catch (IOException ignored) {}
            });
        } catch (IOException ignored) {}
    }

    private void watchLoop(WatchService ws) {
        while (running.get()) {
            WatchKey key;
            try {
                key = ws.take();
            } catch (InterruptedException | ClosedWatchServiceException ex) {
                break;
            }
            Path dir = watchedDirs.get(key);
            boolean queuedAny = false;
            for (WatchEvent<?> ev : key.pollEvents()) {
                if (ev.kind() == StandardWatchEventKinds.OVERFLOW) continue;
                @SuppressWarnings("unchecked")
                WatchEvent<Path> pathEv = (WatchEvent<Path>) ev;
                Path rel = pathEv.context();
                if (dir == null || rel == null) continue;
                Path full = dir.resolve(rel).toAbsolutePath().normalize();
                if (ev.kind() == StandardWatchEventKinds.ENTRY_CREATE && Files.isDirectory(full)) {
                    registerTree(ws, full);
                    continue;
                }
                if (isWatchableYaml(full.getFileName() != null ? full.getFileName().toString() : "")) {
                    pendingPaths.add(full);
                    queuedAny = true;
                }
            }
            if (!key.reset()) {
                watchedDirs.remove(key);
            }
            if (queuedAny) {
                scheduleDebouncedFlush();
            }
        }
    }

    static boolean isWatchableYaml(String fileName) {
        if (fileName == null || fileName.isBlank()) return false;
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (lower.startsWith(".") || lower.endsWith("~") || lower.endsWith(".tmp") || lower.endsWith(".swp")) {
            return false;
        }
        return lower.endsWith(".yml") || lower.endsWith(".yaml");
    }

    private synchronized void scheduleDebouncedFlush() {
        ScheduledExecutorService deb = debouncer;
        if (deb == null || deb.isShutdown() || !running.get()) return;
        ScheduledFuture<?> prev = pendingFlush;
        if (prev != null) prev.cancel(false);
        pendingFlush = deb.schedule(this::flushPending, debounceMs, TimeUnit.MILLISECONDS);
    }

    private void flushPending() {
        if (!running.get()) return;
        Set<Path> batch = new LinkedHashSet<>(pendingPaths);
        pendingPaths.removeAll(batch);
        if (batch.isEmpty()) return;
        if (customHandler != null) {
            try { customHandler.accept(Collections.unmodifiableSet(batch)); }
            catch (Throwable ex) { logger.warning("[DialogUI Watch] Change handler failed: " + ex.getMessage()); }
            return;
        }
        applyEngineReload(batch);
    }

    private void applyEngineReload(Set<Path> changed) {
        if (engine == null || dataFolder == null) return;
        Path menusRoot = dataFolder.resolve("menus").toAbsolutePath().normalize();
        boolean allExistingMenus = true;
        List<Path> menuFiles = new ArrayList<>();
        for (Path p : changed) {
            if (p.startsWith(menusRoot) && Files.isRegularFile(p)) {
                menuFiles.add(p);
            } else {
                allExistingMenus = false;
                break;
            }
        }
        final boolean onlyExistingMenus = allExistingMenus;
        Runnable task = () -> {
            try {
                if (onlyExistingMenus && !menuFiles.isEmpty()) {
                    Set<String> reloadedIds = new LinkedHashSet<>();
                    for (Path file : menuFiles) {
                        String raw = Files.readString(file, StandardCharsets.UTF_8);
                        String fallback = file.getFileName().toString().replaceFirst("(?i)\\.ya?ml$", "");
                        String id = engine.hotReloadYamlMenu(fallback, raw, false);
                        reloadedIds.add(id);
                        MenuValidator.Report report = engine.validateMenu(id);
                        if (report != null && (report.hasErrors() || report.hasWarnings())) {
                            logger.warning("[DialogUI Watch] '" + id + "' reloaded with "
                                + report.errorCount() + " error(s), " + report.warningCount() + " warning(s).");
                        } else {
                            logger.info("[DialogUI Watch] Hot-reloaded menu '" + id + "' (zero pack reload).");
                        }
                    }
                    refreshViewingPlayers(reloadedIds);
                } else {
                    engine.reloadAll();
                    logger.info("[DialogUI Watch] Auto-reloaded DialogUI (" + changed.size() + " file(s) changed).");
                }
            } catch (Throwable ex) {
                logger.warning("[DialogUI Watch] Auto-reload failed: " + ex.getMessage());
            }
        };
        if (plugin != null) {
            try {
                if (Bukkit.getServer() != null) {
                    Bukkit.getScheduler().runTask(plugin, task);
                    return;
                }
            } catch (Throwable ignored) {}
        }
        task.run();
    }

    private void refreshViewingPlayers(Set<String> reloadedIds) {
        try {
            if (Bukkit.getServer() == null) return;
            for (Player p : Bukkit.getOnlinePlayers()) {
                String active = engine.activeMenuId(p);
                if (active != null && reloadedIds.contains(active)) {
                    engine.open(p, active, engine.sessionState(p));
                }
            }
        } catch (Throwable ignored) {}
    }
}
