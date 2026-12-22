package dev.kowa.dialogui;

import dev.kowa.dialogui.api.DialogEngine;
import dev.kowa.dialogui.bedrock.BedrockMenuJsonGenerator;
import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.pack.PackIO;
import dev.kowa.dialogui.pack.ResourcePackBuilder;
import dev.kowa.dialogui.pack.host.HttpPackHost;
import dev.kowa.dialogui.platform.BedrockFormBridge;
import dev.kowa.dialogui.platform.DialogPlatform;
import dev.kowa.dialogui.platform.JoinGateManager;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verification tests for Phase B2 — Dual-Mode BedrockFormBridge, Anti-Flicker Live Refresh Guard,
 * Bounded Dynamic Bedrock Image Endpoint, and Post-Join Bedrock Join-Gate Fallback.
 */
class BedrockPhaseB2BridgeAndSyncTest {

    @AfterEach
    void tearDown() {
        BedrockFormBridge.clearTestBridge();
        DialogUI.bind(null);
    }

    @Test
    void dualModeJsonUiParityStyledCustomFormAndFallbackMode(@TempDir Path tmpDir) throws Exception {
        Files.createDirectories(tmpDir.resolve("menus"));
        Files.writeString(tmpDir.resolve("menus").resolve("parity_shop.yml"), """
            id: parity_shop
            title: "Server Shop"
            width: 348
            height: 160
            bedrock: auto
            state-defaults:
              price: 50
            elements:
              - type: text
                x: 12
                y: 12
                text: "Daily Deals"
              - type: button
                x: 16
                y: 44
                width: 140
                height: 22
                label: "Buy ({price}g)"
                action: "step_state:price:25"
              - type: sprite
                x: 20
                y: 47
                sprite: star_icon
              - type: button
                x: 168
                y: 44
                width: 100
                height: 22
                label: "Close"
                action: "close"
            """, StandardCharsets.UTF_8);

        Files.writeString(tmpDir.resolve("menus").resolve("fallback_shop.yml"), """
            id: fallback_shop
            title: "Legacy Menu"
            width: 280
            height: 120
            bedrock: fallback
            elements:
              - type: button
                x: 16
                y: 32
                width: 120
                height: 20
                label: "Legacy Action"
                action: "close"
              - type: sprite
                x: 20
                y: 34
                sprite: star_icon
            """, StandardCharsets.UTF_8);

        Files.writeString(tmpDir.resolve("menus").resolve("styled_form.yml"), """
            id: styled_form
            title: "Apply Now"
            width: 300
            height: 120
            inputs:
              - type: text
                key: ign
                label: "Username"
            submit:
              - label: "Submit"
                action: "set_state:applied=true"
            """, StandardCharsets.UTF_8);

        YamlConfiguration cfg = baseConfig();
        AtomicInteger javaShown = new AtomicInteger();
        DialogEngine engine = createEngine(tmpDir, cfg, javaShown, reg -> {
            BufferedImage icon = new BufferedImage(12, 12, BufferedImage.TYPE_INT_ARGB);
            icon.setRGB(6, 6, 0xFFF5C451);
            reg.icon("star_icon", icon);
        });

        UUID beUid = UUID.randomUUID();
        Player bePlayer = fakePlayer("BE_Kowa", beUid, new AtomicBoolean());
        List<BedrockFormBridge.TranslatedForm> sent = new ArrayList<>();
        AtomicReference<BiConsumer<String, Map<String, Object>>> lastHandler = new AtomicReference<>();
        BedrockFormBridge.setTestBridge(new BedrockFormBridge.TestBridge() {
            @Override public boolean isBedrockPlayer(Player p) { return p != null && beUid.equals(p.getUniqueId()); }
            @Override public boolean isBedrockUuid(UUID u) { return beUid.equals(u); }
            @Override public boolean sendForm(Player p, BedrockFormBridge.TranslatedForm form,
                                              BiConsumer<String, Map<String, Object>> onResponse, Runnable onClosed) {
                sent.add(form);
                lastHandler.set(onResponse);
                return true;
            }
        });

        // 1. JSON UI Parity Mode: exact marker, exact slots, live label, pack FormImage PATH
        engine.open(bePlayer, "parity_shop");
        assertEquals(0, javaShown.get());
        assertEquals(1, sent.size());
        BedrockFormBridge.TranslatedForm shopForm = sent.get(0);
        assertTrue(shopForm.jsonUiMode(), "parity_shop must activate JSON UI Parity Mode");
        assertEquals("Server Shop", shopForm.title());
        assertEquals(BedrockMenuJsonGenerator.titleMarkerFor("parity_shop"), shopForm.routingMarker());
        assertEquals(BedrockMenuJsonGenerator.titleMarkerFor("parity_shop") + "Server Shop", shopForm.wireTitle());
        assertEquals(2, shopForm.buttons().size());
        assertEquals("Buy (50g)", shopForm.buttons().get(0).label());
        assertEquals("path", shopForm.buttons().get(0).imageType());
        assertEquals("textures/dialogui/star_icon.png", shopForm.buttons().get(0).imageData());
        assertEquals("Close", shopForm.buttons().get(1).label());

        // Click updates state and re-sends with live label "Buy (75g)" in JSON UI mode
        lastHandler.get().accept("step_state:price:25", Map.of());
        assertEquals(2, sent.size());
        BedrockFormBridge.TranslatedForm updated = sent.get(1);
        assertTrue(updated.jsonUiMode());
        assertEquals("Buy (75g)", updated.buttons().get(0).label());

        // 2. bedrock: fallback forces Zero-Pack Fallback Mode with no pack texture path
        engine.open(bePlayer, "fallback_shop");
        BedrockFormBridge.TranslatedForm fbForm = sent.get(sent.size() - 1);
        assertFalse(fbForm.jsonUiMode(), "bedrock: fallback must stay in Zero-Pack Fallback Mode");
        assertEquals("", fbForm.routingMarker());
        assertEquals("Legacy Menu", fbForm.wireTitle());
        assertFalse(fbForm.buttons().get(0).hasImage(), "Zero-pack fallback must not emit pack texture paths");

        // 3. Menus with inputs: use CustomForm tagged with CUSTOM_FORM_MARKER
        engine.open(bePlayer, "styled_form");
        BedrockFormBridge.TranslatedForm cf = sent.get(sent.size() - 1);
        assertEquals(BedrockFormBridge.FormKind.CUSTOM, cf.kind());
        assertFalse(cf.jsonUiMode());
        assertEquals(BedrockMenuJsonGenerator.CUSTOM_FORM_MARKER, cf.routingMarker());
        assertEquals(BedrockMenuJsonGenerator.CUSTOM_FORM_MARKER + "Apply Now", cf.wireTitle());

        // 4. Disabling bedrock.enable-json-ui-pack forces zero-pack fallback cleanly
        cfg.set("bedrock.enable-json-ui-pack", false);
        engine.rebuildPack();
        assertNull(engine.bedrockPack());
        engine.open(bePlayer, "parity_shop");
        BedrockFormBridge.TranslatedForm noPackForm = sent.get(sent.size() - 1);
        assertFalse(noPackForm.jsonUiMode());
        assertEquals("", noPackForm.routingMarker());
        assertEquals("Server Shop", noPackForm.wireTitle());
    }

    @Test
    void antiFlickerLiveRefreshGuardSkipsBedrockTicksButAllowsJavaTicksAndExplicitClicks(@TempDir Path tmpDir) throws Exception {
        Files.createDirectories(tmpDir.resolve("menus"));
        Files.writeString(tmpDir.resolve("menus").resolve("live_hud.yml"), """
            id: live_hud
            title: "Live HUD"
            width: 300
            height: 120
            refresh-ticks: 5
            state-defaults:
              clicks: 0
            elements:
              - type: text
                x: 12
                y: 12
                text: "Tick {tick} | Clicks {clicks}"
              - type: button
                x: 12
                y: 40
                width: 120
                height: 20
                label: "Increment ({clicks})"
                action: "step_state:clicks:1"
            """, StandardCharsets.UTF_8);

        AtomicInteger javaShown = new AtomicInteger();
        DialogEngine engine = createEngine(tmpDir, baseConfig(), javaShown, null);

        UUID beUid = UUID.randomUUID();
        UUID jeUid = UUID.randomUUID();
        Player bePlayer = fakePlayer("BE_Steve", beUid, new AtomicBoolean());
        Player jePlayer = fakePlayer("JE_Alex", jeUid, new AtomicBoolean());

        List<BedrockFormBridge.TranslatedForm> beForms = new ArrayList<>();
        AtomicReference<BiConsumer<String, Map<String, Object>>> beHandler = new AtomicReference<>();
        BedrockFormBridge.setTestBridge(new BedrockFormBridge.TestBridge() {
            @Override public boolean isBedrockPlayer(Player p) { return p != null && beUid.equals(p.getUniqueId()); }
            @Override public boolean sendForm(Player p, BedrockFormBridge.TranslatedForm form,
                                              BiConsumer<String, Map<String, Object>> onResponse, Runnable onClosed) {
                beForms.add(form);
                beHandler.set(onResponse);
                return true;
            }
        });

        engine.open(bePlayer, "live_hud");
        engine.open(jePlayer, "live_hud");
        assertEquals(1, beForms.size());
        assertEquals(1, javaShown.get());

        // Advance 20 ticks: Java player gets live refreshes, Bedrock player gets ZERO tick-driven resends
        for (int t = 0; t < 20; t++) {
            engine.tickLiveSessions();
        }
        assertEquals(1, beForms.size(), "Periodic refresh-ticks must never resend Bedrock forms (anti-flicker)");
        assertTrue(javaShown.get() > 1, "Java player should still receive live refresh-ticks updates");

        // Explicit user click on Bedrock MUST refresh immediately
        beHandler.get().accept("step_state:clicks:1", Map.of());
        assertEquals(2, beForms.size(), "Explicit Bedrock click must immediately refresh the form");
        assertEquals("Increment (1)", beForms.get(1).buttons().get(0).label());
    }

    @Test
    void httpPackHostServesBoundedBedrockImagesAndShowImageUsesHttpsUrl(@TempDir Path tmpDir) throws Exception {
        ResourcePackBuilder.BuiltPack builtPack = ResourcePackBuilder.build(
            ResourcePackBuilder.Options.defaults(), null, List.of(), Map.of());

        HttpPackHost host = new HttpPackHost(null, true);
        host.startStandalone(builtPack, "127.0.0.1", 0);
        try {
            int port = host.boundPort();
            BufferedImage img = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
            img.setRGB(4, 4, Color.CYAN.getRGB());
            byte[] png = PackIO.encodePng(img);

            String key = host.registerBedrockImage(png);
            assertNotNull(key);
            assertTrue(key.endsWith(".png"));

            // HTTPS URL validation + cache-busting query token
            String httpsUrl = HttpPackHost.buildBedrockImageUrl("https://cdn.example.com/", key);
            assertNotNull(httpsUrl);
            assertTrue(httpsUrl.startsWith("https://cdn.example.com/bedrock-img/" + key + "?v="));
            assertNull(HttpPackHost.buildBedrockImageUrl("http://insecure.example.com", key),
                "Non-HTTPS base URL must be rejected for Bedrock URL images");

            HttpClient client = HttpClient.newHttpClient();
            URI uri = URI.create("http://127.0.0.1:" + port + "/bedrock-img/" + key);

            // 1. GET returns 200 + image/png + exact bytes
            HttpResponse<byte[]> getResp = client.send(HttpRequest.newBuilder(uri).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
            assertEquals(200, getResp.statusCode());
            assertEquals("image/png", getResp.headers().firstValue("Content-Type").orElse(""));
            assertArrayEquals(png, getResp.body());
            String etag = getResp.headers().firstValue("ETag").orElse("");
            assertFalse(etag.isBlank());

            // 2. Conditional GET with ETag returns 304 Not Modified
            HttpResponse<Void> condResp = client.send(
                HttpRequest.newBuilder(uri).GET().header("If-None-Match", etag).build(),
                HttpResponse.BodyHandlers.discarding());
            assertEquals(304, condResp.statusCode());

            // 3. Missing key and traversal attempts return 404
            HttpResponse<Void> missing = client.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/bedrock-img/deadbeef12345678.png")).GET().build(),
                HttpResponse.BodyHandlers.discarding());
            assertEquals(404, missing.statusCode());

            HttpResponse<Void> traversal = client.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/bedrock-img/..%2Fsecret.png")).GET().build(),
                HttpResponse.BodyHandlers.discarding());
            assertEquals(404, traversal.statusCode());

            // 4. Bounded LRU eviction caps cache at MAX_BEDROCK_IMAGES (64)
            for (int i = 0; i < 72; i++) {
                host.registerBedrockImage(("img-payload-" + i).getBytes(StandardCharsets.UTF_8));
            }
            assertEquals(HttpPackHost.MAX_BEDROCK_IMAGES, host.bedrockImageCount());
        } finally {
            host.stop();
        }

        // 5. DialogEngine.showImage sends Bedrock SimpleForm with HTTPS FormImage URL when configured
        YamlConfiguration cfg = baseConfig();
        cfg.set("pack.hosting", "external");
        cfg.set("bedrock.public-image-base-url", "https://images.example.org/");
        AtomicInteger javaShown = new AtomicInteger();
        DialogEngine engine = createEngine(tmpDir, cfg, javaShown, null);

        UUID beUid = UUID.randomUUID();
        Player bePlayer = fakePlayer("BE_Artist", beUid, new AtomicBoolean());
        List<BedrockFormBridge.TranslatedForm> sent = new ArrayList<>();
        BedrockFormBridge.setTestBridge(new BedrockFormBridge.TestBridge() {
            @Override public boolean isBedrockPlayer(Player p) { return p != null && beUid.equals(p.getUniqueId()); }
            @Override public boolean sendForm(Player p, BedrockFormBridge.TranslatedForm form,
                                              BiConsumer<String, Map<String, Object>> onResponse, Runnable onClosed) {
                sent.add(form);
                return true;
            }
        });

        BufferedImage mapImg = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        mapImg.setRGB(10, 10, Color.MAGENTA.getRGB());
        engine.showImage(bePlayer, "Spawn Map", mapImg);

        assertEquals(0, javaShown.get(), "Bedrock showImage must not send Java Dialog");
        assertEquals(1, sent.size());
        BedrockFormBridge.TranslatedForm imgForm = sent.get(0);
        assertEquals("Spawn Map", imgForm.title());
        assertEquals(1, imgForm.buttons().size());
        assertEquals("url", imgForm.buttons().get(0).imageType());
        assertTrue(imgForm.buttons().get(0).imageData().startsWith("https://images.example.org/bedrock-img/"));
        assertTrue(imgForm.buttons().get(0).imageData().contains("?v="));
    }

    @Test
    void postJoinGateFallbackOpensForBedrockTracksAcceptDenyAndDismissal(@TempDir Path tmpDir) throws Exception {
        Files.createDirectories(tmpDir.resolve("menus"));
        Files.writeString(tmpDir.resolve("menus").resolve("rules_gate.yml"), """
            id: rules_gate
            title: "Server Rules"
            width: 300
            height: 140
            elements:
              - type: text
                x: 12
                y: 12
                text: "Please accept the server rules"
              - type: button
                x: 16
                y: 44
                width: 110
                height: 20
                label: "Accept"
                action: "accept"
              - type: button
                x: 140
                y: 44
                width: 110
                height: 20
                label: "Decline"
                action: "deny"
            """, StandardCharsets.UTF_8);

        DialogEngine engine = createEngine(tmpDir, baseConfig(), new AtomicInteger(), null);
        YamlConfiguration gateCfg = new YamlConfiguration();
        gateCfg.set("enabled", true);
        gateCfg.set("menu", "rules_gate");
        gateCfg.set("once-per-player", true);
        gateCfg.set("kick-message", "You must accept rules.");
        JoinGateManager gate = new JoinGateManager(tmpDir, Logger.getLogger("GateTest"));
        gate.reload(gateCfg);

        UUID beUid1 = UUID.randomUUID();
        UUID beUid2 = UUID.randomUUID();
        UUID beUid3 = UUID.randomUUID();
        UUID jeUid = UUID.randomUUID();
        Set<UUID> bedrockUids = Set.of(beUid1, beUid2, beUid3);

        AtomicBoolean kicked1 = new AtomicBoolean();
        AtomicBoolean kicked2 = new AtomicBoolean();
        AtomicBoolean kicked3 = new AtomicBoolean();
        Player be1 = fakePlayer("BE_One", beUid1, kicked1);
        Player be2 = fakePlayer("BE_Two", beUid2, kicked2);
        Player be3 = fakePlayer("BE_Three", beUid3, kicked3);
        Player je = fakePlayer("JE_One", jeUid, new AtomicBoolean());

        List<BedrockFormBridge.TranslatedForm> sent = new ArrayList<>();
        BedrockFormBridge.setTestBridge(new BedrockFormBridge.TestBridge() {
            @Override public boolean isBedrockPlayer(Player p) { return p != null && bedrockUids.contains(p.getUniqueId()); }
            @Override public boolean isBedrockUuid(UUID u) { return bedrockUids.contains(u); }
            @Override public boolean sendForm(Player p, BedrockFormBridge.TranslatedForm form,
                                              BiConsumer<String, Map<String, Object>> onResponse, Runnable onClosed) {
                sent.add(form);
                return true;
            }
        });

        // 1. Java players are NOT scheduled for post-join Bedrock fallback
        List<Runnable> scheduled = new ArrayList<>();
        assertFalse(DialogUiPlugin.tryScheduleBedrockPostJoinGate(je, engine, gate, true, scheduled::add));
        assertTrue(scheduled.isEmpty());

        // 2. Disabled config flag skips scheduling
        assertFalse(DialogUiPlugin.tryScheduleBedrockPostJoinGate(be1, engine, gate, false, scheduled::add));

        // 3. Bedrock player IS scheduled and opens rules_gate post-join
        assertTrue(DialogUiPlugin.tryScheduleBedrockPostJoinGate(be1, engine, gate, true, scheduled::add));
        assertEquals(1, scheduled.size());
        scheduled.remove(0).run();
        assertTrue(gate.isInPostJoinGate(beUid1));
        assertEquals(1, sent.size());
        assertEquals("Server Rules", sent.get(0).title());

        // Non-terminal action leaves gate active and does not kick
        assertNull(gate.handlePostJoinAction(be1, "set_state:read=true"));
        assertTrue(gate.isInPostJoinGate(beUid1));
        assertFalse(kicked1.get());

        // Accept marks persisted acceptance and clears active gate
        assertEquals(JoinGateManager.Decision.ACCEPTED, gate.handlePostJoinAction(be1, "accept"));
        assertFalse(gate.isInPostJoinGate(beUid1));
        assertTrue(gate.hasAccepted(beUid1));
        assertFalse(kicked1.get());

        // Rejoining once-per-player does NOT re-trigger gate
        assertFalse(DialogUiPlugin.tryScheduleBedrockPostJoinGate(be1, engine, gate, true, scheduled::add));

        // 4. Deny kicks player immediately
        assertTrue(DialogUiPlugin.tryScheduleBedrockPostJoinGate(be2, engine, gate, true, scheduled::add));
        scheduled.remove(0).run();
        assertEquals(JoinGateManager.Decision.DENIED, gate.handlePostJoinAction(be2, "deny"));
        assertTrue(kicked2.get());
        assertFalse(gate.hasAccepted(beUid2));

        // 5. Dismissing form without deciding kicks player
        assertTrue(DialogUiPlugin.tryScheduleBedrockPostJoinGate(be3, engine, gate, true, scheduled::add));
        scheduled.remove(0).run();
        assertTrue(gate.handlePostJoinClosedWithoutDecision(be3));
        assertTrue(kicked3.get());
    }

    // ---- Test Helpers ----

    private static YamlConfiguration baseConfig() {
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("pack.hosting", "none");
        cfg.set("clicks.min-interval-ms", 0);
        cfg.set("bedrock.enable-json-ui-pack", true);
        return cfg;
    }

    private static DialogEngine createEngine(Path dataDir, YamlConfiguration cfg, AtomicInteger shownCounter,
                                             java.util.function.Consumer<DialogEngine.AssetRegistrar> assets) {
        Plugin plugin = (Plugin) Proxy.newProxyInstance(Plugin.class.getClassLoader(), new Class<?>[]{Plugin.class}, (p, m, a) -> switch (m.getName()) {
            case "getDataFolder" -> dataDir.toFile();
            case "getConfig" -> cfg;
            case "getLogger" -> Logger.getLogger("DialogUIBedrockTest");
            case "getName" -> "DialogUI";
            case "isEnabled" -> true;
            default -> null;
        });
        DialogPlatform platform = new DialogPlatform() {
            @Override public Dialog compileCanvas(PixelCanvas canvas, boolean hideFooter) {
                return compileCanvas(canvas, hideFooter, List.of());
            }
            @Override public Dialog compileCanvas(PixelCanvas canvas, boolean hideFooter, List<Dialog> resolvedChildDialogs) {
                return null;
            }
            @Override public void showDialog(Player player, Dialog dialog) { shownCounter.incrementAndGet(); }
            @Override public void closeDialog(Player player) {}
            @Override public void setResourcePack(Player player, UUID packId, String url, byte[] sha1, Component prompt, boolean required) {}
            @Override public String extractClickAction(PlayerCustomClickEvent event) { return null; }
        };
        DialogEngine engine = new DialogEngine(plugin, platform);
        if (assets != null) engine.registerAssets("test", assets);
        engine.initAndAttachHost();
        engine.finalizeStartup();
        return engine;
    }

    private static Player fakePlayer(String name, UUID uuid, AtomicBoolean kickedFlag) {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class}, (p, m, a) -> switch (m.getName()) {
            case "getUniqueId" -> uuid;
            case "getName" -> name;
            case "isOnline" -> true;
            case "hasPermission" -> true;
            case "kick" -> { kickedFlag.set(true); yield null; }
            case "equals" -> p == a[0];
            case "hashCode" -> uuid.hashCode();
            case "toString" -> "Player{" + name + "}";
            default -> {
                Class<?> rt = m.getReturnType();
                if (rt == boolean.class) yield false;
                if (rt == int.class) yield 0;
                if (rt == long.class) yield 0L;
                if (rt == double.class) yield 0.0;
                if (rt == float.class) yield 0f;
                yield null;
            }
        });
    }
}
