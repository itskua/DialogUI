package dev.kowa.dialogui.platform;

import dev.kowa.dialogui.api.DialogEngine;
import io.papermc.paper.connection.PlayerConfigurationConnection;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.event.connection.configuration.AsyncPlayerConnectionConfigureEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.logging.Logger;

/**
 * Zero-code pre-join configuration gate backed by Paper's {@link AsyncPlayerConnectionConfigureEvent}.
 * <p>
 * Displays a DialogUI menu during the client configuration phase (before the player spawns in the world)
 * with {@code can-close-with-escape: false} and {@code after-action: wait_for_response}, waiting for an
 * explicit accept/deny click (or interactive state updates inside the pre-join menu).
 */
public final class JoinGateManager {

    public enum Decision { ACCEPTED, DENIED, TIMEOUT }

    public record Config(
        boolean enabled,
        String menuId,
        int timeoutSeconds,
        String kickMessage,
        Set<String> acceptActions,
        Set<String> denyActions,
        boolean oncePerPlayer
    ) {
        public static final Config DISABLED = new Config(
            false, "", 60,
            "You must complete the server onboarding dialog to join.",
            Set.of("accept", "confirm", "continue"),
            Set.of("deny", "decline", "reject"),
            true
        );

        public static Config fromSection(ConfigurationSection sec) {
            if (sec == null) return DISABLED;
            boolean enabled = sec.getBoolean("enabled", false);
            String menu = sec.getString("menu", "");
            if (menu == null) menu = "";
            menu = menu.trim().toLowerCase(Locale.ROOT);
            int timeout = Math.clamp(sec.getInt("timeout-seconds", 60), 5, 600);
            String kick = sec.getString("kick-message", DISABLED.kickMessage());
            if (kick == null || kick.isBlank()) kick = DISABLED.kickMessage();
            Set<String> accept = parseActionSet(sec.get("accept-actions"), DISABLED.acceptActions());
            Set<String> deny = parseActionSet(sec.get("deny-actions"), DISABLED.denyActions());
            boolean once = sec.getBoolean("once-per-player", true);
            return new Config(enabled && !menu.isEmpty(), menu, timeout, kick, accept, deny, once);
        }

        private static Set<String> parseActionSet(Object raw, Set<String> fallback) {
            if (raw == null) return fallback;
            Set<String> out = new LinkedHashSet<>();
            if (raw instanceof Collection<?> col) {
                for (Object o : col) if (o != null && !String.valueOf(o).isBlank()) out.add(String.valueOf(o).trim().toLowerCase(Locale.ROOT));
            } else {
                for (String s : String.valueOf(raw).split(",")) if (!s.isBlank()) out.add(s.trim().toLowerCase(Locale.ROOT));
            }
            return out.isEmpty() ? fallback : Collections.unmodifiableSet(out);
        }
    }

    private static final class PendingGate {
        final UUID uuid;
        final String playerName;
        final CompletableFuture<Decision> future = new CompletableFuture<>();
        final Map<String, Object> state = new ConcurrentHashMap<>();

        PendingGate(UUID uuid, String playerName) {
            this.uuid = uuid;
            this.playerName = playerName;
        }
    }

    private final Path acceptedFile;
    private final Logger logger;
    private volatile Config config = Config.DISABLED;
    private final Set<UUID> acceptedUuids = ConcurrentHashMap.newKeySet();
    private final Map<UUID, PendingGate> pending = new ConcurrentHashMap<>();
    private final Set<UUID> activePostJoinGates = ConcurrentHashMap.newKeySet();

    public JoinGateManager(Path dataFolder, Logger logger) {
        this.acceptedFile = dataFolder == null ? null : dataFolder.resolve("join-gate-accepted.txt");
        this.logger = logger;
        loadAccepted();
    }

    public Config config() { return config; }

    public void reload(ConfigurationSection section) {
        this.config = Config.fromSection(section);
        loadAccepted();
    }

    public boolean isEnabled() {
        return config.enabled();
    }

    public boolean hasAccepted(UUID uuid) {
        return uuid != null && acceptedUuids.contains(uuid);
    }

    public void markAccepted(UUID uuid) {
        if (uuid == null) return;
        if (acceptedUuids.add(uuid)) {
            appendAccepted(uuid);
        }
    }

    public void resetAccepted(UUID uuid) {
        if (uuid != null) acceptedUuids.remove(uuid);
    }

    /** Returns {@code true} when {@code uuid} should be shown the post-join Bedrock gate fallback. */
    public boolean shouldShowPostJoin(UUID uuid) {
        Config cfg = this.config;
        if (!cfg.enabled() || uuid == null) return false;
        return !(cfg.oncePerPlayer() && hasAccepted(uuid));
    }

    public void beginPostJoinGate(UUID uuid) {
        if (uuid != null) activePostJoinGates.add(uuid);
    }

    public void endPostJoinGate(UUID uuid) {
        if (uuid != null) activePostJoinGates.remove(uuid);
    }

    public boolean isInPostJoinGate(UUID uuid) {
        return uuid != null && activePostJoinGates.contains(uuid);
    }

    /**
     * Evaluates a click action from a Bedrock post-join gate menu.
     * Marks acceptance on {@link Decision#ACCEPTED}, kicks on {@link Decision#DENIED}, or returns {@code null}
     * for non-terminal state interactions inside the gate menu.
     */
    public Decision handlePostJoinAction(Player player, String action) {
        if (player == null) return null;
        UUID uid = player.getUniqueId();
        if (uid == null || !activePostJoinGates.contains(uid)) return null;
        Decision decision = classifyAction(action);
        if (decision == Decision.ACCEPTED) {
            activePostJoinGates.remove(uid);
            if (config.oncePerPlayer()) markAccepted(uid);
            return Decision.ACCEPTED;
        }
        if (decision == Decision.DENIED) {
            activePostJoinGates.remove(uid);
            try { player.kick(Component.text(config.kickMessage())); } catch (Throwable ignored) {}
            return Decision.DENIED;
        }
        return null;
    }

    /** Kicks a Bedrock player who dismissed the mandatory post-join gate without accepting. */
    public boolean handlePostJoinClosedWithoutDecision(Player player) {
        if (player == null) return false;
        UUID uid = player.getUniqueId();
        if (uid == null || !activePostJoinGates.remove(uid)) return false;
        if (config.oncePerPlayer() && hasAccepted(uid)) return false;
        try { player.kick(Component.text(config.kickMessage())); } catch (Throwable ignored) {}
        return true;
    }

    /** Classifies a click action string as ACCEPTED, DENIED, or null (non-terminal / interactive state update). */
    public Decision classifyAction(String action) {
        if (action == null || action.isBlank()) return null;
        Config cfg = this.config;
        for (String step : action.split(";")) {
            String s = step.trim().toLowerCase(Locale.ROOT);
            if (s.isEmpty()) continue;
            if (s.equals("join_gate:accept") || cfg.acceptActions().contains(s)) return Decision.ACCEPTED;
            if (s.equals("join_gate:deny") || cfg.denyActions().contains(s)) return Decision.DENIED;
            int colon = s.indexOf(':');
            if (colon > 0) {
                String head = s.substring(0, colon);
                if (cfg.acceptActions().contains(head)) return Decision.ACCEPTED;
                if (cfg.denyActions().contains(head)) return Decision.DENIED;
            }
        }
        return null;
    }

    /** Handles Paper's async configuration event before the player enters the game world. */
    public void handleConfigure(AsyncPlayerConnectionConfigureEvent event, DialogEngine engine) {
        Config cfg = this.config;
        if (event == null || engine == null || !cfg.enabled()) return;
        if (!engine.menuIds().contains(cfg.menuId())) return;
        PlayerConfigurationConnection conn = event.getConnection();
        if (conn == null) return;

        UUID uuid = conn.getProfile().getId();
        String name = conn.getProfile().getName() != null ? conn.getProfile().getName() : "Player";
        if (uuid == null) return;
        // Bedrock players cannot render Java configuration-phase dialogs; handled post-join via PlayerJoinEvent.
        if (BedrockFormBridge.isBedrockUuid(uuid)) return;
        if (cfg.oncePerPlayer() && hasAccepted(uuid)) return;

        PendingGate gate = new PendingGate(uuid, name);
        pending.put(uuid, gate);
        try {
            Dialog dialog = engine.compileConfigurationDialog(cfg.menuId(), name, uuid, gate.state);
            if (dialog == null) return;
            conn.getAudience().showDialog(dialog);

            Decision decision;
            try {
                decision = gate.future.get(cfg.timeoutSeconds(), TimeUnit.SECONDS);
            } catch (TimeoutException tex) {
                decision = Decision.TIMEOUT;
            } catch (InterruptedException iex) {
                Thread.currentThread().interrupt();
                decision = Decision.TIMEOUT;
            } catch (Exception ex) {
                decision = Decision.DENIED;
            }

            if (decision == Decision.ACCEPTED) {
                if (cfg.oncePerPlayer()) markAccepted(uuid);
                try { conn.getAudience().closeDialog(); } catch (Throwable ignored) {}
            } else {
                conn.disconnect(Component.text(cfg.kickMessage()));
            }
        } finally {
            pending.remove(uuid, gate);
        }
    }

    /** Handles a {@code PlayerCustomClickEvent} arriving while a client is in the configuration phase. */
    public boolean handleConfigurationClick(PlayerConfigurationConnection conn, String action, DialogEngine engine) {
        if (conn == null || action == null || action.isBlank()) return false;
        UUID uuid = conn.getProfile().getId();
        if (uuid == null) return false;
        PendingGate gate = pending.get(uuid);
        if (gate == null) return false;

        // Apply any simple set_state/toggle_state updates inside the pre-join menu before checking decision.
        boolean stateChanged = applyPreJoinStateSteps(gate.state, action);
        Decision decision = classifyAction(action);
        if (decision != null) {
            gate.future.complete(decision);
            return true;
        }
        if (stateChanged && engine != null) {
            Dialog updated = engine.compileConfigurationDialog(config.menuId(), gate.playerName, uuid, gate.state);
            if (updated != null) {
                conn.getAudience().showDialog(updated);
            }
        }
        return true;
    }

    /** Programmatic helper for tests and external hooks to complete a pending gate decision. */
    public boolean completeDecision(UUID uuid, Decision decision) {
        PendingGate gate = uuid == null ? null : pending.get(uuid);
        return gate != null && gate.future.complete(decision);
    }

    static boolean applyPreJoinStateSteps(Map<String, Object> state, String action) {
        boolean changed = false;
        for (String rawStep : action.split(";")) {
            String step = rawStep.trim();
            if (step.startsWith("set_state:")) {
                String body = step.substring("set_state:".length());
                int eq = body.indexOf('=');
                if (eq > 0) {
                    state.put(body.substring(0, eq).trim(), body.substring(eq + 1).trim());
                    changed = true;
                }
            } else if (step.startsWith("toggle_state:")) {
                String k = step.substring("toggle_state:".length()).trim();
                if (!k.isEmpty()) {
                    Object prev = state.get(k);
                    boolean cur = prev instanceof Boolean b ? b : "true".equalsIgnoreCase(String.valueOf(prev));
                    state.put(k, !cur);
                    changed = true;
                }
            }
        }
        return changed;
    }

    private void loadAccepted() {
        if (acceptedFile == null || !Files.isRegularFile(acceptedFile)) return;
        try {
            for (String line : Files.readAllLines(acceptedFile, StandardCharsets.UTF_8)) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
                try { acceptedUuids.add(UUID.fromString(trimmed)); } catch (IllegalArgumentException ignored) {}
            }
        } catch (IOException ex) {
            if (logger != null) logger.warning("[DialogUI] Failed to read join-gate-accepted.txt: " + ex.getMessage());
        }
    }

    private void appendAccepted(UUID uuid) {
        if (acceptedFile == null) return;
        try {
            Files.createDirectories(acceptedFile.getParent());
            Files.writeString(acceptedFile, uuid.toString() + System.lineSeparator(), StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ex) {
            if (logger != null) logger.warning("[DialogUI] Failed to save join-gate acceptance: " + ex.getMessage());
        }
    }
}
