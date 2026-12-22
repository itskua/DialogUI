package dev.kowa.dialogui;

import dev.kowa.dialogui.api.DialogEngine;
import dev.kowa.dialogui.dev.LiveDevBridge;
import dev.kowa.dialogui.menu.YamlMenu;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.lang.reflect.Proxy;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

/** Phase 6 verification: localhost RFC 6455 LiveDevBridge auth, handshake, and YAML hot-reload. */
class Phase6DevBridgeTest {

    private static Plugin mockPlugin(Path dataDir) {
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("pack.hosting", "none");
        return (Plugin) Proxy.newProxyInstance(
            Plugin.class.getClassLoader(),
            new Class<?>[]{Plugin.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getDataFolder" -> dataDir.toFile();
                case "getLogger" -> Logger.getLogger("DialogUI-Phase6Test");
                case "getConfig" -> cfg;
                case "getName" -> "DialogUI";
                default -> null;
            }
        );
    }

    @Test
    void devBridgeRejectsInvalidTokenAndHotReloadsYamlOverWebSocket(@TempDir Path tempDir) throws Exception {
        DialogEngine engine = new DialogEngine(mockPlugin(tempDir));
        LiveDevBridge bridge = new LiveDevBridge(null, engine);
        String url = bridge.start(0, null);
        try {
            assertTrue(bridge.isRunning());
            assertTrue(url.startsWith("ws://127.0.0.1:" + bridge.port() + "/?token="));

            // 1. Invalid token must be rejected with 401 Unauthorized
            try (Socket bad = new Socket("127.0.0.1", bridge.port())) {
                OutputStream out = bad.getOutputStream();
                out.write(("GET /?token=wrong HTTP/1.1\r\nHost: 127.0.0.1\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
                out.flush();
                BufferedReader br = new BufferedReader(new InputStreamReader(bad.getInputStream(), StandardCharsets.US_ASCII));
                String status = br.readLine();
                assertNotNull(status);
                assertTrue(status.contains("401"), "Wrong token should return 401: " + status);
            }

            // 2. Valid token upgrades to RFC 6455 WebSocket and hot-reloads pushed YAML menu
            try (Socket ws = new Socket("127.0.0.1", bridge.port())) {
                ws.setSoTimeout(5000);
                OutputStream out = ws.getOutputStream();
                InputStream in = ws.getInputStream();
                String key = Base64.getEncoder().encodeToString("0123456789abcdef".getBytes(StandardCharsets.US_ASCII));
                out.write(("GET /?token=" + bridge.token() + " HTTP/1.1\r\nHost: 127.0.0.1\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: " + key + "\r\nSec-WebSocket-Version: 13\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
                out.flush();

                StringBuilder respHeaders = new StringBuilder();
                int prev = -1, cur;
                int crlfCount = 0;
                while ((cur = in.read()) != -1) {
                    respHeaders.append((char) cur);
                    if (cur == '\n' && prev == '\r') {
                        crlfCount++;
                        if (crlfCount == 2) break;
                    } else if (cur != '\r') {
                        crlfCount = 0;
                    }
                    prev = cur;
                }
                String hdr = respHeaders.toString();
                assertTrue(hdr.startsWith("HTTP/1.1 101"), "Valid token should upgrade to 101: " + hdr);
                assertTrue(hdr.contains(LiveDevBridge.computeAcceptKey(key)));

                // Read initial hello frame
                String hello = readServerTextFrame(in);
                assertTrue(hello.contains("\"type\":\"hello\""), "Expected hello frame: " + hello);

                // Send masked push_yaml frame
                String yamlPayload = "id: live_hot\\nwidth: 240\\nheight: 90\\nelements:\\n  - { type: text, x: 10, y: 10, text: \\\"Hot Reloaded!\\\" }";
                String msg = "{\"type\":\"push_yaml\",\"menuId\":\"live_hot\",\"yaml\":\"" + yamlPayload + "\"}";
                writeMaskedClientTextFrame(out, msg);

                String ack = readServerTextFrame(in);
                assertTrue(ack.contains("\"type\":\"ack\""), "Expected ack frame: " + ack);
                assertTrue(ack.contains("\"menuId\":\"live_hot\""), "Expected menuId in ack: " + ack);

                YamlMenu loaded = engine.yamlMenu("live_hot");
                assertNotNull(loaded, "Hot-reloaded menu should immediately exist in DialogEngine");
                assertEquals(240, loaded.width());
                assertEquals(90, loaded.height());
            }
        } finally {
            bridge.stop();
            assertFalse(bridge.isRunning());
        }
    }

    private static void writeMaskedClientTextFrame(OutputStream out, String text) throws IOException {
        byte[] payload = text.getBytes(StandardCharsets.UTF_8);
        byte[] mask = {0x12, 0x34, 0x56, 0x78};
        out.write(0x81);
        if (payload.length < 126) {
            out.write(0x80 | payload.length);
        } else {
            out.write(0x80 | 126);
            out.write((payload.length >>> 8) & 0xFF);
            out.write(payload.length & 0xFF);
        }
        out.write(mask);
        for (int i = 0; i < payload.length; i++) {
            out.write(payload[i] ^ mask[i & 3]);
        }
        out.flush();
    }

    private static String readServerTextFrame(InputStream in) throws IOException {
        int b0 = in.read();
        int b1 = in.read();
        assertTrue(b0 >= 0 && b1 >= 0);
        int len = b1 & 0x7F;
        if (len == 126) {
            len = ((in.read() & 0xFF) << 8) | (in.read() & 0xFF);
        }
        byte[] data = in.readNBytes(len);
        return new String(data, StandardCharsets.UTF_8);
    }
}
