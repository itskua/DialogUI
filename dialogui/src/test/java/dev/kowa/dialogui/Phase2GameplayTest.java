package dev.kowa.dialogui;

import dev.kowa.dialogui.api.DialogEngine;
import dev.kowa.dialogui.api.VaultBridge;
import dev.kowa.dialogui.menu.ActionRules;
import dev.kowa.dialogui.menu.YamlMenu;
import dev.kowa.dialogui.platform.DialogPlatform;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class Phase2GameplayTest {

    @AfterEach
    void cleanupBridges() {
        VaultBridge.setTestProvider(null);
    }

    private static Plugin mockPlugin(Path dataDir) {
        org.bukkit.configuration.file.YamlConfiguration cfg = new org.bukkit.configuration.file.YamlConfiguration();
        cfg.set("pack.hosting", "none");
        cfg.set("clicks.min-interval-ms", 10);
        return (Plugin) Proxy.newProxyInstance(
            Plugin.class.getClassLoader(),
            new Class<?>[]{Plugin.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getDataFolder" -> dataDir.toFile();
                case "getConfig" -> cfg;
                case "getName" -> "DialogUI";
                case "getLogger" -> java.util.logging.Logger.getLogger("DialogUI-Test");
                default -> null;
            }
        );
    }

    private static Player mockPlayer(UUID uid, String name, Set<String> perms) {
        return (Player) Proxy.newProxyInstance(
            Player.class.getClassLoader(),
            new Class<?>[]{Player.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> uid;
                case "getName" -> name;
                case "hasPermission" -> args != null && args.length > 0 && perms.contains(String.valueOf(args[0]));
                case "equals" -> proxy == args[0];
                case "hashCode" -> uid.hashCode();
                case "toString" -> "MockPlayer(" + name + ")";
                default -> null;
            }
        );
    }

    private static final DialogPlatform NOOP_PLATFORM = new DialogPlatform() {
        @Override public Dialog compileCanvas(dev.kowa.dialogui.canvas.PixelCanvas canvas, boolean hideFooter) { return null; }
        @Override public void showDialog(Player player, Dialog dialog) {}
        @Override public void closeDialog(Player player) {}
        @Override public void setResourcePack(Player player, UUID packId, String url, byte[] sha1, Component prompt, boolean required) {}
        @Override public String extractClickAction(PlayerCustomClickEvent event) { return null; }
    };

    @Test
    void conditionalActionRulesCooldownsAndDurationParsing() {
        assertEquals(500L, ActionRules.parseDurationMs("500ms"));
        assertEquals(5000L, ActionRules.parseDurationMs("5s"));
        assertEquals(120_000L, ActionRules.parseDurationMs("2m"));
        assertEquals(3_600_000L, ActionRules.parseDurationMs("1h"));
        assertEquals(250L, ActionRules.parseDurationMs("5t"));

        ActionRules.ConditionalBranch b = ActionRules.parseConditional("coins >= 100?set_state:bought=true|step_state:coins:-100:set_state:err=broke");
        assertNotNull(b);
        assertEquals("coins >= 100", b.condition());
        assertEquals("set_state:bought=true|step_state:coins:-100", b.thenChain());
        assertEquals("set_state:err=broke", b.elseChain());
    }

    @Test
    void persistentStateVaultEconomyPermissionsAndCooldownsEndToEnd(@TempDir Path tempDir) throws Exception {
        Path menusDir = tempDir.resolve("menus");
        Files.createDirectories(menusDir);
        Files.writeString(menusDir.resolve("shop.yml"), """
            id: shop
            width: 300
            height: 120
            persist-keys:
              - purchased
            state-defaults:
              purchased: 0
              rank_note:
                value: "none"
                persist: true
              status: "idle"
            elements:
              - type: button
                x: 10
                y: 10
                width: 120
                height: 24
                label: "Buy"
                on-click:
                  - when: "balance >= 250"
                    cooldown: "5s"
                    actions:
                      - "take_money:250"
                      - "step_state:purchased:1"
                      - "set_state:status=bought"
                    deny-actions:
                      - "set_state:status=denied"
              - type: button
                x: 140
                y: 10
                width: 120
                height: 24
                label: "VIP Bonus"
                action: "require_perm:shop.vip;give_money:100;set_state:rank_note=vip_claimed"
            """);

        Map<UUID, Double> balances = new HashMap<>();
        UUID uid = UUID.randomUUID();
        balances.put(uid, 400.0d);
        VaultBridge.setTestProvider(new VaultBridge.EconomyProvider() {
            @Override public double getBalance(Player p) { return balances.getOrDefault(p.getUniqueId(), 0.0d); }
            @Override public boolean has(Player p, double a) { return getBalance(p) >= a; }
            @Override public boolean withdraw(Player p, double a) {
                if (!has(p, a)) return false;
                balances.put(p.getUniqueId(), getBalance(p) - a);
                return true;
            }
            @Override public boolean deposit(Player p, double a) {
                balances.put(p.getUniqueId(), getBalance(p) + a);
                return true;
            }
        });

        AtomicLong clock = new AtomicLong(1_000_000_000L);
        DialogEngine engine = new DialogEngine(mockPlugin(tempDir), NOOP_PLATFORM, clock::get);
        engine.rebuildPack();

        Player player = mockPlayer(uid, "Shopper", Set.of("shop.vip"));
        engine.open(player, "shop");
        assertEquals(400L, engine.sessionState(player).get("balance"));
        assertEquals("400", engine.sessionState(player).get("balance_formatted"));

        // Find the compiled buy button action from the menu
        YamlMenu loaded = YamlMenu.load(menusDir.resolve("shop.yml"));
        assertTrue(loaded.persistKeys().contains("purchased"));
        assertTrue(loaded.persistKeys().contains("rank_note"));
        String buyAction = loaded.render(engine.atlas(), engine.sessionState(player)).hitRegions().get(0).actionId();
        String vipAction = loaded.render(engine.atlas(), engine.sessionState(player)).hitRegions().get(1).actionId();

        // 1. First purchase succeeds (balance 400 -> 150, purchased 0 -> 1)
        clock.addAndGet(100_000_000L);
        engine.handleClickAction(player, buyAction);
        assertEquals(150.0d, balances.get(uid));
        assertEquals(1, engine.sessionState(player).get("purchased"));
        assertEquals("bought", engine.sessionState(player).get("status"));

        // 2. Immediate second click within 5s cooldown (and low balance) runs deny-actions
        clock.addAndGet(100_000_000L);
        engine.handleClickAction(player, buyAction);
        assertEquals("denied", engine.sessionState(player).get("status"));
        assertEquals(1, engine.sessionState(player).get("purchased"));

        // 3. VIP bonus adds 100 money (150 -> 250) and updates persisted rank_note
        clock.addAndGet(100_000_000L);
        engine.handleClickAction(player, vipAction);
        assertEquals(250.0d, balances.get(uid));
        assertEquals("vip_claimed", engine.sessionState(player).get("rank_note"));

        // 4. Close and reopen: persisted keys survive across sessions!
        engine.close(player);
        engine.open(player, "shop");
        assertEquals(1, engine.sessionState(player).get("purchased"));
        assertEquals("vip_claimed", engine.sessionState(player).get("rank_note"));
        assertEquals("idle", engine.sessionState(player).get("status")); // non-persisted resets to default

        // 5. After 6s, cooldown expired and balance is 250 -> second purchase succeeds!
        clock.addAndGet(6_000_000_000L);
        engine.handleClickAction(player, buyAction);
        assertEquals(0.0d, balances.get(uid));
        assertEquals(2, engine.sessionState(player).get("purchased"));
    }
}
