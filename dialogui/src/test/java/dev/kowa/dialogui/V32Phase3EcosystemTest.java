package dev.kowa.dialogui;

import dev.kowa.dialogui.api.CustomItemBridge;
import dev.kowa.dialogui.api.DialogEngine;
import dev.kowa.dialogui.api.LangRegistry;
import dev.kowa.dialogui.api.StorageVaultManager;
import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.menu.MenuValidator;
import dev.kowa.dialogui.menu.widget.WidgetSupport;
import dev.kowa.dialogui.platform.DialogPlatform;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** Unit tests for DialogUI v3.2 Phase 3: CustomItemBridge, Dynamic Data Sources, Interactive Storage Vaults & LangRegistry i18n. */
class V32Phase3EcosystemTest {

    @AfterEach
    void tearDown() {
        CustomItemBridge.setTestProvider(null);
    }

    @Test
    void customItemBridgeResolvesMatchesAndDrivesItemActions(@TempDir Path tmpDir) throws Exception {
        ItemStack rubySword = WidgetSupport.buildItemStack(Material.DIAMOND_SWORD, 1, "Ruby Blade", List.of("Forged in magma"));
        ItemStack mythrilIngot = WidgetSupport.buildItemStack(Material.IRON_INGOT, 1, "Mythril Ingot", List.of("Rare ore"));

        CustomItemBridge.setTestProvider(new CustomItemBridge.CustomItemProvider() {
            @Override
            public ItemStack resolve(String prefix, String id) {
                if ("nexo".equals(prefix) && "ruby_sword".equals(id)) return rubySword.clone();
                if ("ia".equals(prefix) && "rpg:mythril".equals(id)) return mythrilIngot.clone();
                return null;
            }

            @Override
            public String identify(ItemStack stack) {
                if (stack == null) return null;
                if (stack.getType() == Material.DIAMOND_SWORD) return "nexo:ruby_sword";
                if (stack.getType() == Material.IRON_INGOT) return "itemsadder:rpg:mythril";
                return null;
            }
        });

        assertTrue(CustomItemBridge.isCustomSpec("nexo:ruby_sword"));
        assertTrue(CustomItemBridge.isCustomSpec("ia:rpg:mythril"));
        assertTrue(CustomItemBridge.isCustomSpec("itemsadder:rpg:mythril"));
        assertTrue(CustomItemBridge.isCustomSpec("oraxen:phoenix_bow"));
        assertTrue(CustomItemBridge.isCustomSpec("craftengine:aether_gem"));
        assertFalse(CustomItemBridge.isCustomSpec("diamond"));
        assertEquals("ia:rpg:mythril", CustomItemBridge.normalizeSpec("itemsadder:rpg:mythril"));
        assertEquals("Ruby Sword", CustomItemBridge.prettyCustomName("nexo:ruby_sword"));

        ItemStack resolved = CustomItemBridge.resolveItem("nexo:ruby_sword", 2);
        assertNotNull(resolved);
        assertEquals(Material.DIAMOND_SWORD, resolved.getType());
        assertEquals(2, resolved.getAmount());
        assertTrue(CustomItemBridge.matchesItemSpec(resolved, "nexo:ruby_sword"));
        assertTrue(CustomItemBridge.matchesItemSpec(mythrilIngot, "ia:rpg:mythril"));
        assertTrue(CustomItemBridge.matchesItemSpec(mythrilIngot, "itemsadder:rpg:mythril"));
        assertFalse(CustomItemBridge.matchesItemSpec(resolved, "ia:rpg:mythril"));

        // Verify item_slot + items: body + require_item/take_item/give_item with custom item specs!
        Files.createDirectories(tmpDir.resolve("menus"));
        Files.writeString(tmpDir.resolve("menus").resolve("forge.yml"), """
            id: forge
            width: 300
            height: 140
            items:
              - material: nexo:ruby_sword
                amount: 1
            elements:
              - type: item_slot
                x: 12
                y: 12
                width: 120
                height: 36
                material: nexo:ruby_sword
                rarity: legendary
                action: "require_item:ia:rpg:mythril:2;take_item:ia:rpg:mythril:2;give_item:nexo:ruby_sword:1;set_state:forged=true"
            """, StandardCharsets.UTF_8);

        TestHarness h = createHarness(tmpDir);
        MockInventory inv = new MockInventory();
        inv.setItem(0, CustomItemBridge.resolveItem("ia:rpg:mythril", 3));
        Player p = mockPlayer(UUID.randomUUID(), "Blacksmith", Locale.US, inv);

        h.engine.open(p, "forge");
        PixelCanvas canvas = h.lastCanvas.get();
        assertNotNull(canvas);
        assertEquals(1, canvas.itemBodies().size());
        assertEquals(Material.DIAMOND_SWORD, canvas.itemBodies().get(0).item().getType());

        // Click forge action: consumes 2 ia:rpg:mythril (leaving 1) and grants 1 nexo:ruby_sword!
        h.engine.handleClickAction(p, "require_item:ia:rpg:mythril:2;take_item:ia:rpg:mythril:2;give_item:nexo:ruby_sword:1;set_state:forged=true");
        assertEquals("true", String.valueOf(h.engine.sessionState(p).get("forged")));
        assertEquals(1, inv.countType(Material.IRON_INGOT));
        assertEquals(1, inv.countType(Material.DIAMOND_SWORD));

        // Second click fails require_item (only 1 mythril left) -> state unchanged, still 1 sword
        h.engine.handleClickAction(p, "require_item:ia:rpg:mythril:2;take_item:ia:rpg:mythril:2;give_item:nexo:ruby_sword:1;set_state:forged=again");
        assertEquals("true", String.valueOf(h.engine.sessionState(p).get("forged")));
        assertEquals(1, inv.countType(Material.DIAMOND_SWORD));
    }

    @Test
    void dynamicDataSourcesAndInteractiveStorageVaultSlotsPersistAndTransfer(@TempDir Path tmpDir) throws Exception {
        Files.createDirectories(tmpDir.resolve("menus"));
        Files.writeString(tmpDir.resolve("menus").resolve("vault_ui.yml"), """
            id: vault_ui
            width: 340
            height: 220
            elements:
              - type: scroll_list
                x: 8
                y: 8
                width: 150
                height: 90
                source: party_members
                item-label: "{item.name}"
                item-subtitle: "Lv.{item.level}"
                item-badge: "{item.role}"
                on-select: "set_state:picked={item_id}"
              - type: repeat
                source: party_members
                as: member
                dx: 0
                dy: 14
                offset-x: 170
                offset-y: 10
                elements:
                  - { type: text, x: 0, y: 0, text: "{member.name}:{member.role}" }
              - type: item_grid
                x: 8
                y: 110
                columns: 4
                rows: 1
                slot-width: 34
                slot-height: 34
                gap-x: 4
                gap-y: 4
                source: storage:bank
                mode: swap
                accept: "diamond, emerald"
                deny: "dirt"
            """, StandardCharsets.UTF_8);

        TestHarness h = createHarness(tmpDir);
        h.engine.registerDataSource("party_members", (player, arg, state) -> List.of(
            Map.of("id", "aria", "name", "Aria", "level", 45, "role", "Mage"),
            Map.of("id", "kane", "name", "Kane", "level", 50, "role", "Tank")
        ));

        // Validate zero unknown-key warnings from MenuValidator on Phase 3 YAML syntax!
        MenuValidator.Report report = h.engine.validateMenu("vault_ui");
        assertNotNull(report);
        assertFalse(report.hasErrors(), () -> "Errors: " + report.issues());
        assertFalse(report.hasWarnings(), () -> "Unexpected warnings: " + report.issues());

        MockInventory inv = new MockInventory();
        inv.setItemInMainHand(WidgetSupport.buildItemStack(Material.DIAMOND, 5, null, null));
        Player p = mockPlayer(UUID.randomUUID(), "VaultUser", Locale.US, inv);

        h.engine.open(p, "vault_ui");
        PixelCanvas c0 = h.lastCanvas.get();
        assertNotNull(c0);
        // Verify scroll_list & repeat rendered dynamic rows from DataSourceProvider!
        assertTrue(c0.textDraws().stream().anyMatch(t -> t.text().contains("Aria")));
        assertTrue(c0.textDraws().stream().anyMatch(t -> t.text().equals("Aria:Mage")));
        assertTrue(c0.textDraws().stream().anyMatch(t -> t.text().equals("Kane:Tank")));

        // Verify interactive item_grid generated slot_interact hitbox for slot 0 and swaps player's hand diamond into storage:bank[0]!
        String slot0Act = c0.allowedActions().stream()
            .filter(a -> a.startsWith("slot_interact:storage:bank|0|swap|"))
            .findFirst().orElse(null);
        assertNotNull(slot0Act, "Expected slot_interact action on vault slot 0; got " + c0.allowedActions());

        h.engine.handleClickAction(p, slot0Act);
        assertNull(inv.getItemInMainHand(), "Mainhand diamond should have been deposited into vault slot 0");
        ItemStack stored = h.engine.storageVaults().getSlot(p, "bank", 0);
        assertNotNull(stored);
        assertEquals(Material.DIAMOND, stored.getType());
        assertEquals(5, stored.getAmount());

        // Reload StorageVaultManager from disk and verify persistence!
        StorageVaultManager reloaded = new StorageVaultManager(tmpDir, java.util.logging.Logger.getLogger("test"));
        ItemStack fromDisk = reloaded.getSlot(p, "bank", 0);
        assertNotNull(fromDisk);
        assertEquals(Material.DIAMOND, fromDisk.getType());
        assertEquals(5, fromDisk.getAmount());

        // Denied item (DIRT) must NOT be accepted into the slot!
        inv.setItemInMainHand(WidgetSupport.buildItemStack(Material.DIRT, 16, null, null));
        h.engine.handleClickAction(p, slot0Act);
        assertEquals(Material.DIRT, inv.getItemInMainHand().getType(), "Denied item must remain in player hand");
        assertEquals(Material.DIAMOND, h.engine.storageVaults().getSlot(p, "bank", 0).getType());

        // Empty hand withdraws diamond back out of slot 0!
        inv.setItemInMainHand(null);
        h.engine.handleClickAction(p, slot0Act);
        assertNotNull(inv.getItemInMainHand());
        assertEquals(Material.DIAMOND, inv.getItemInMainHand().getType());
        assertEquals(5, inv.getItemInMainHand().getAmount());
        assertNull(h.engine.storageVaults().getSlot(p, "bank", 0));
    }

    @Test
    void langRegistryResolvesPerPlayerLocaleWithFallbackChainAndLiveSwitch(@TempDir Path tmpDir) throws Exception {
        Path langDir = tmpDir.resolve("lang");
        Files.createDirectories(langDir);
        Files.writeString(langDir.resolve("en_us.yml"), """
            shop:
              title: "Item Shop"
              buy: "Buy"
            common:
              close: "Close"
            """, StandardCharsets.UTF_8);
        Files.writeString(langDir.resolve("es.yml"), """
            shop:
              title: "Tienda"
            """, StandardCharsets.UTF_8);
        Files.writeString(langDir.resolve("es_mx.yml"), """
            shop:
              buy: "Comprar Ahora"
            """, StandardCharsets.UTF_8);

        Files.createDirectories(tmpDir.resolve("menus"));
        Files.writeString(tmpDir.resolve("menus").resolve("i18n_shop.yml"), """
            id: i18n_shop
            width: 260
            height: 100
            elements:
              - { type: text, x: 10, y: 10, text: "{lang.shop.title} - {lang.shop.buy} ({lang.common.close})" }
              - { type: button, x: 10, y: 34, width: 100, height: 20, label: "EN", action: "set_locale:en_us" }
            """, StandardCharsets.UTF_8);

        TestHarness h = createHarness(tmpDir);

        // Player with es_MX locale gets: shop.buy from es_mx, shop.title from es fallback, common.close from en_us fallback!
        Player pMx = mockPlayer(UUID.randomUUID(), "Mateo", Locale.forLanguageTag("es-MX"), new MockInventory());
        h.engine.open(pMx, "i18n_shop");
        PixelCanvas cMx = h.lastCanvas.get();
        assertNotNull(cMx);
        assertTrue(cMx.textDraws().stream().anyMatch(t -> t.text().equals("Tienda - Comprar Ahora (Close)")),
            "Expected fallback chain es_mx -> es -> en_us, got: " + cMx.textDraws());

        // Switching player locale live via set_locale:en_us re-renders in English!
        h.engine.handleClickAction(pMx, "set_locale:en_us");
        PixelCanvas cEn = h.lastCanvas.get();
        assertTrue(cEn.textDraws().stream().anyMatch(t -> t.text().equals("Item Shop - Buy (Close)")),
            "Expected English text after set_locale:en_us, got: " + cEn.textDraws());
        assertEquals("en_us", h.engine.lang().resolveLocale(pMx));
    }

    // ---- Test Harness Helpers ----

    private record TestHarness(DialogEngine engine, AtomicReference<PixelCanvas> lastCanvas) {}

    private static TestHarness createHarness(Path tmpDir) {
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("pack.hosting", "none");
        cfg.set("clicks.min-interval-ms", 0);
        Plugin stub = (Plugin) Proxy.newProxyInstance(Plugin.class.getClassLoader(), new Class<?>[]{Plugin.class},
            (p, m, a) -> switch (m.getName()) {
                case "getDataFolder" -> tmpDir.toFile();
                case "getConfig" -> cfg;
                case "getLogger" -> java.util.logging.Logger.getLogger("DialogUI-Test");
                case "getName" -> "DialogUI";
                case "isEnabled" -> true;
                default -> null;
            });
        AtomicReference<PixelCanvas> lastCanvas = new AtomicReference<>();
        DialogPlatform platform = new DialogPlatform() {
            private PixelCanvas compiled;
            @Override public Dialog compileCanvas(PixelCanvas c, boolean hideFooter) { this.compiled = c; return null; }
            @Override public void showDialog(Player p, Dialog d) { lastCanvas.set(compiled); }
            @Override public void closeDialog(Player p) {}
            @Override public void setResourcePack(Player p, UUID id, String u, byte[] sha, Component pr, boolean req) {}
            @Override public String extractClickAction(PlayerCustomClickEvent e) { return null; }
        };
        DialogEngine engine = new DialogEngine(stub, platform);
        engine.initAndAttachHost();
        engine.finalizeStartup();
        return new TestHarness(engine, lastCanvas);
    }

    private static final class MockInventory {
        private final ItemStack[] slots = new ItemStack[36];
        private ItemStack mainHand;

        void setItem(int i, ItemStack s) { slots[i] = s; }
        ItemStack getItem(int i) { return slots[i]; }
        void setItemInMainHand(ItemStack s) { mainHand = s; }
        ItemStack getItemInMainHand() { return mainHand; }

        ItemStack[] getContents() {
            ItemStack[] all = Arrays.copyOf(slots, slots.length);
            return all;
        }

        Map<Integer, ItemStack> addItem(ItemStack... items) {
            for (ItemStack it : items) {
                if (it == null) continue;
                for (int i = 0; i < slots.length; i++) {
                    if (slots[i] == null || slots[i].getType() == Material.AIR) {
                        slots[i] = it.clone();
                        break;
                    }
                }
            }
            return Map.of();
        }

        int countType(Material mat) {
            int total = 0;
            for (ItemStack s : slots) if (s != null && s.getType() == mat) total += s.getAmount();
            if (mainHand != null && mainHand.getType() == mat) total += mainHand.getAmount();
            return total;
        }

        PlayerInventory asProxy() {
            return (PlayerInventory) Proxy.newProxyInstance(
                PlayerInventory.class.getClassLoader(), new Class<?>[]{PlayerInventory.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getContents" -> getContents();
                    case "getItem" -> getItem((Integer) args[0]);
                    case "setItem" -> { setItem((Integer) args[0], (ItemStack) args[1]); yield null; }
                    case "getItemInMainHand" -> getItemInMainHand();
                    case "setItemInMainHand" -> { setItemInMainHand((ItemStack) args[0]); yield null; }
                    case "addItem" -> addItem((ItemStack[]) args[0]);
                    default -> null;
                });
        }
    }

    private static Player mockPlayer(UUID uid, String name, Locale locale, MockInventory inv) {
        PlayerInventory invProxy = inv.asProxy();
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
            (p, m, a) -> switch (m.getName()) {
                case "getUniqueId" -> uid;
                case "getName" -> name;
                case "locale" -> locale;
                case "getInventory" -> invProxy;
                case "isOnline" -> true;
                case "hasPermission" -> true;
                case "hashCode" -> uid.hashCode();
                case "equals" -> a[0] == p;
                case "toString" -> "MockPlayer[" + name + "]";
                default -> null;
            });
    }
}
