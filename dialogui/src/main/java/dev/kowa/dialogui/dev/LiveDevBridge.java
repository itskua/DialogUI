package dev.kowa.dialogui.dev;

import dev.kowa.dialogui.api.DialogEngine;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.*;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

/**
 * Opt-in, localhost-only ({@code 127.0.0.1}) RFC 6455 WebSocket live dev bridge for DialogUI Studio.
 * <p>
 * Started via {@code /dialogui dev start [port]} (admin-only), authenticated with a one-time
 * cryptographically random session token, allowing DialogUI Studio in the browser to hot-reload
 * YAML menus directly onto the admin's Minecraft client in &lt;1 second with zero external libraries.
 */
public final class LiveDevBridge {

    private static final String WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final int MAX_FRAME_BYTES = 512 * 1024;
    private static final SecureRandom RNG = new SecureRandom();

    private final Plugin plugin;
    private final DialogEngine engine;
    private final Logger logger;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile ServerSocket serverSocket;
    private volatile ExecutorService executor;
    private volatile String sessionToken;
    private volatile int boundPort;
    private volatile UUID ownerPlayerUuid;
    private final List<Socket> clients = new CopyOnWriteArrayList<>();

    public LiveDevBridge(Plugin plugin, DialogEngine engine) {
        this.plugin = plugin;
        this.engine = engine;
        this.logger = plugin != null ? plugin.getLogger() : Logger.getLogger("DialogUI");
    }

    public boolean isRunning() { return running.get(); }
    public int port() { return boundPort; }
    public String token() { return sessionToken; }
    public int connectedClients() { return clients.size(); }

    public String wsUrl() {
        return "ws://127.0.0.1:" + boundPort + "/?token=" + sessionToken;
    }

    /** Starts the localhost WebSocket server on {@code port} (use {@code 0} for an ephemeral port). */
    public synchronized String start(int port, UUID ownerUuid) throws IOException {
        stop();
        int safePort = (port < 0 || port > 65535) ? 8766 : port;
        byte[] raw = new byte[18];
        RNG.nextBytes(raw);
        this.sessionToken = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        this.ownerPlayerUuid = ownerUuid;

        ServerSocket ss = new ServerSocket(safePort, 8, InetAddress.getByName("127.0.0.1"));
        this.serverSocket = ss;
        this.boundPort = ss.getLocalPort();
        this.executor = Executors.newVirtualThreadPerTaskExecutor();
        this.running.set(true);

        executor.submit(() -> acceptLoop(ss));
        return wsUrl();
    }

    /** Stops the WebSocket server and disconnects all active Studio clients. */
    public synchronized void stop() {
        running.set(false);
        ServerSocket ss = this.serverSocket;
        this.serverSocket = null;
        if (ss != null) {
            try { ss.close(); } catch (IOException ignored) {}
        }
        for (Socket client : clients) {
            try { client.close(); } catch (IOException ignored) {}
        }
        clients.clear();
        ExecutorService exec = this.executor;
        this.executor = null;
        if (exec != null) exec.shutdownNow();
    }

    private void acceptLoop(ServerSocket ss) {
        while (running.get() && !ss.isClosed()) {
            try {
                Socket client = ss.accept();
                client.setTcpNoDelay(true);
                ExecutorService exec = this.executor;
                if (exec != null) exec.submit(() -> handleClient(client));
                else client.close();
            } catch (SocketException ignored) {
                break;
            } catch (IOException ex) {
                if (running.get()) logger.warning("[DialogUI Dev] Accept error: " + ex.getMessage());
            }
        }
    }

    private void handleClient(Socket socket) {
        try (Socket s = socket) {
            InputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = new BufferedOutputStream(s.getOutputStream());

            String requestLine = readLine(in);
            if (requestLine == null || !requestLine.startsWith("GET ")) {
                writeHttpError(out, "400 Bad Request");
                return;
            }
            String[] parts = requestLine.split(" ");
            String target = parts.length >= 2 ? parts[1] : "/";
            Map<String, String> headers = new LinkedHashMap<>();
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon > 0) {
                    headers.put(line.substring(0, colon).trim().toLowerCase(Locale.ROOT),
                        line.substring(colon + 1).trim());
                }
            }

            String providedToken = extractQueryParam(target, "token");
            if (providedToken == null || !constantTimeEquals(providedToken, sessionToken)) {
                writeHttpError(out, "401 Unauthorized");
                return;
            }

            String wsKey = headers.get("sec-websocket-key");
            if (wsKey == null || wsKey.isBlank()) {
                writeHttpError(out, "400 Bad Request");
                return;
            }

            String accept = computeAcceptKey(wsKey);
            String handshake = "HTTP/1.1 101 Switching Protocols\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n";
            out.write(handshake.getBytes(StandardCharsets.US_ASCII));
            out.flush();

            clients.add(s);
            writeTextFrame(out, "{\"type\":\"hello\",\"menus\":" + jsonStringArray(engine.menuIds()) + "}");

            while (running.get() && !s.isClosed()) {
                WsFrame frame = readFrame(in);
                if (frame == null) break;
                int opcode = frame.opcode();
                if (opcode == 0x8) {
                    writeControlFrame(out, 0x8, new byte[0]);
                    break;
                } else if (opcode == 0x9) {
                    writeControlFrame(out, 0xA, frame.payload());
                } else if (opcode == 0x1) {
                    String text = new String(frame.payload(), StandardCharsets.UTF_8);
                    String reply = handleJsonMessage(text);
                    if (reply != null) writeTextFrame(out, reply);
                }
            }
        } catch (IOException ignored) {
            // Normal disconnect
        } finally {
            clients.remove(socket);
        }
    }

    private String handleJsonMessage(String json) {
        String type = jsonStringField(json, "type");
        if ("ping".equalsIgnoreCase(type)) {
            return "{\"type\":\"pong\"}";
        }
        if ("push_yaml".equalsIgnoreCase(type)) {
            String menuId = jsonStringField(json, "menuId");
            String yaml = jsonStringField(json, "yaml");
            boolean save = jsonBoolField(json, "save", false);
            if (yaml == null || yaml.isBlank()) {
                return "{\"type\":\"error\",\"message\":\"Empty YAML payload\"}";
            }
            String fallbackId = (menuId == null || menuId.isBlank()) ? "dev_preview" : menuId.trim().toLowerCase(Locale.ROOT);
            long t0 = System.nanoTime();
            try {
                String loadedId = engine.hotReloadYamlMenu(fallbackId, yaml, save);
                double ms = (System.nanoTime() - t0) / 1e6;
                reopenForOwner(loadedId);
                return String.format(Locale.ROOT,
                    "{\"type\":\"ack\",\"menuId\":%s,\"ms\":%.1f}", jsonQuote(loadedId), ms);
            } catch (Exception ex) {
                String msg = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
                return "{\"type\":\"error\",\"message\":" + jsonQuote(msg) + "}";
            }
        }
        return "{\"type\":\"error\",\"message\":\"Unsupported message type\"}";
    }

    private void reopenForOwner(String menuId) {
        UUID uid = ownerPlayerUuid;
        if (uid == null || plugin == null) return;
        try {
            if (Bukkit.getServer() == null) return;
            Bukkit.getScheduler().runTask(plugin, () -> {
                Player p = Bukkit.getPlayer(uid);
                if (p != null && p.isOnline()) {
                    try { engine.open(p, menuId); } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}
    }

    // ---- RFC 6455 Framing Helpers ----

    private record WsFrame(int opcode, byte[] payload) {}

    public static String computeAcceptKey(String secWebSocketKey) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] hash = md.digest((secWebSocketKey.trim() + WS_GUID).getBytes(StandardCharsets.US_ASCII));
            return Base64.getEncoder().encodeToString(hash);
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-1 unavailable", ex);
        }
    }

    private static WsFrame readFrame(InputStream in) throws IOException {
        int b0 = in.read();
        if (b0 < 0) return null;
        int b1 = in.read();
        if (b1 < 0) return null;
        int opcode = b0 & 0x0F;
        boolean masked = (b1 & 0x80) != 0;
        long len = b1 & 0x7F;
        if (len == 126) {
            int hi = in.read(), lo = in.read();
            if (hi < 0 || lo < 0) return null;
            len = ((hi & 0xFF) << 8) | (lo & 0xFF);
        } else if (len == 127) {
            len = 0;
            for (int i = 0; i < 8; i++) {
                int b = in.read();
                if (b < 0) return null;
                len = (len << 8) | (b & 0xFF);
            }
        }
        if (len < 0 || len > MAX_FRAME_BYTES) throw new IOException("Frame exceeds max size: " + len);
        byte[] mask = new byte[4];
        if (masked && !readFully(in, mask)) return null;
        byte[] data = new byte[(int) len];
        if (!readFully(in, data)) return null;
        if (masked) {
            for (int i = 0; i < data.length; i++) data[i] ^= mask[i & 3];
        }
        return new WsFrame(opcode, data);
    }

    private static void writeTextFrame(OutputStream out, String text) throws IOException {
        writeControlFrame(out, 0x1, text.getBytes(StandardCharsets.UTF_8));
    }

    private static void writeControlFrame(OutputStream out, int opcode, byte[] payload) throws IOException {
        synchronized (out) {
            out.write(0x80 | (opcode & 0x0F));
            int len = payload.length;
            if (len < 126) {
                out.write(len);
            } else if (len < 65536) {
                out.write(126);
                out.write((len >>> 8) & 0xFF);
                out.write(len & 0xFF);
            } else {
                out.write(127);
                for (int shift = 56; shift >= 0; shift -= 8) out.write((int) (((long) len >>> shift) & 0xFF));
            }
            out.write(payload);
            out.flush();
        }
    }

    private static boolean readFully(InputStream in, byte[] buf) throws IOException {
        int off = 0;
        while (off < buf.length) {
            int n = in.read(buf, off, buf.length - off);
            if (n < 0) return false;
            off += n;
        }
        return true;
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(128);
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r') baos.write(b);
            if (baos.size() > 8192) throw new IOException("Header line too long");
        }
        if (b == -1 && baos.size() == 0) return null;
        return baos.toString(StandardCharsets.UTF_8);
    }

    private static void writeHttpError(OutputStream out, String status) throws IOException {
        String resp = "HTTP/1.1 " + status + "\r\nConnection: close\r\nContent-Length: 0\r\n\r\n";
        out.write(resp.getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    private static String extractQueryParam(String target, String key) {
        int q = target.indexOf('?');
        if (q < 0) return null;
        String query = target.substring(q + 1);
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && pair.substring(0, eq).equals(key)) {
                return pair.substring(eq + 1);
            }
        }
        return null;
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null || a.length() != b.length()) return false;
        int diff = 0;
        for (int i = 0; i < a.length(); i++) diff |= a.charAt(i) ^ b.charAt(i);
        return diff == 0;
    }

    // ---- Minimal Zero-Dependency JSON Helpers ----

    static String jsonStringField(String json, String field) {
        if (json == null || field == null) return null;
        String needle = "\"" + field + "\"";
        int idx = json.indexOf(needle);
        if (idx < 0) return null;
        int colon = json.indexOf(':', idx + needle.length());
        if (colon < 0) return null;
        int i = colon + 1;
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) i++;
        if (i >= json.length() || json.charAt(i) != '"') return null;
        i++;
        StringBuilder sb = new StringBuilder();
        while (i < json.length()) {
            char c = json.charAt(i++);
            if (c == '"') return sb.toString();
            if (c == '\\' && i < json.length()) {
                char esc = json.charAt(i++);
                switch (esc) {
                    case '"' -> sb.append('"');
                    case '\\' -> sb.append('\\');
                    case '/' -> sb.append('/');
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'u' -> {
                        if (i + 4 <= json.length()) {
                            try { sb.append((char) Integer.parseInt(json.substring(i, i + 4), 16)); i += 4; }
                            catch (NumberFormatException ignored) {}
                        }
                    }
                    default -> sb.append(esc);
                }
            } else {
                sb.append(c);
            }
        }
        return null;
    }

    static boolean jsonBoolField(String json, String field, boolean def) {
        if (json == null || field == null) return def;
        String needle = "\"" + field + "\"";
        int idx = json.indexOf(needle);
        if (idx < 0) return def;
        int colon = json.indexOf(':', idx + needle.length());
        if (colon < 0) return def;
        int i = colon + 1;
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) i++;
        if (json.regionMatches(true, i, "true", 0, 4)) return true;
        if (json.regionMatches(true, i, "false", 0, 5)) return false;
        return def;
    }

    private static String jsonQuote(String s) {
        if (s == null) return "null";
        StringBuilder sb = new StringBuilder(s.length() + 4);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    private static String jsonStringArray(Collection<String> items) {
        StringBuilder sb = new StringBuilder("[");
        boolean first = true;
        for (String item : items) {
            if (!first) sb.append(',');
            sb.append(jsonQuote(item));
            first = false;
        }
        return sb.append(']').toString();
    }
}
