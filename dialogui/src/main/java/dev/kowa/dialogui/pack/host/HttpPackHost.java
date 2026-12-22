package dev.kowa.dialogui.pack.host;

import com.sun.net.httpserver.*;
import dev.kowa.dialogui.pack.ResourcePackBuilder;
import dev.kowa.dialogui.platform.DialogPlatform;
import dev.kowa.dialogui.platform.PaperDialogPlatform;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;

/** Unified HTTP pack host supporting {@code embedded} (virtual-thread HTTP + atomic ETag 304) and {@code external} URL modes. */
public final class HttpPackHost implements PackHost {

    public record PackSnapshot(ResourcePackBuilder.BuiltPack pack, UUID packUuid, String resolvedUrl) {}

    private static final int MAX_CONCURRENT_REQUESTS = 64;
    private static final int MAX_IF_NONE_MATCH_LENGTH = 4096;
    private static final int MAX_IF_NONE_MATCH_TAGS = 64;
    public static final int MAX_BEDROCK_IMAGES = 64;
    public static final String BEDROCK_IMAGE_PATH_PREFIX = "/bedrock-img/";
    private static final Pattern SAFE_BEDROCK_IMAGE_KEY = Pattern.compile("^[a-f0-9]{8,64}\\.png$");

    private final Plugin plugin;
    private final boolean embedded;
    private final DialogPlatform platform;
    private final Semaphore inflight = new Semaphore(MAX_CONCURRENT_REQUESTS);
    private final Map<String, byte[]> bedrockImages = Collections.synchronizedMap(
        new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) {
                return size() > MAX_BEDROCK_IMAGES;
            }
        }
    );
    private HttpServer server;
    private volatile PackSnapshot snapshot;
    private volatile String bindAddress = "0.0.0.0";
    private volatile int port = 8765;

    public HttpPackHost(Plugin plugin, boolean embedded) { this(plugin, embedded, PaperDialogPlatform.INSTANCE); }

    public HttpPackHost(Plugin plugin, boolean embedded, DialogPlatform platform) {
        this.plugin = plugin;
        this.embedded = embedded;
        this.platform = platform != null ? platform : PaperDialogPlatform.INSTANCE;
    }

    @Override public String id() { return embedded ? "embedded" : "external"; }
    @Override public synchronized void stop() { if (server != null) { server.stop(0); server = null; } }
    public int boundPort() { return server != null ? server.getAddress().getPort() : port; }
    @Override public String statusSummary() { PackSnapshot s = snapshot; return embedded ? ("Embedded HTTP (" + bindAddress + ":" + port + ")") : ("External URL (" + (s != null ? s.resolvedUrl() : null) + ")"); }
    @Override public boolean matchesPackUuid(UUID id) { PackSnapshot s = snapshot; return s != null && (id == null || s.packUuid().equals(id)); }

    private PackSnapshot snapshotOf(ResourcePackBuilder.BuiltPack pack) {
        UUID uuid = UUID.nameUUIDFromBytes(("dialogui:" + pack.sha1Hex()).getBytes(StandardCharsets.UTF_8));
        String url = plugin != null ? plugin.getConfig().getString("pack.url", "http://127.0.0.1:8765/{sha1}.zip").replace("{sha1}", pack.sha1Hex()) : null;
        return new PackSnapshot(pack, uuid, url);
    }

    public void updatePack(ResourcePackBuilder.BuiltPack pack) { snapshot = snapshotOf(pack); }

    /**
     * Stores a dynamic PNG frame in the bounded in-memory cache (max {@value #MAX_BEDROCK_IMAGES} entries)
     * served at {@code GET /bedrock-img/<sha1-16>.png}, returning the generated filename.
     */
    public String registerBedrockImage(byte[] pngBytes) {
        if (pngBytes == null || pngBytes.length == 0) return null;
        String hash = shortSha1Hex(pngBytes);
        String key = hash + ".png";
        bedrockImages.put(key, pngBytes.clone());
        return key;
    }

    /** Returns the number of currently cached dynamic Bedrock PNG frames. */
    public int bedrockImageCount() {
        return bedrockImages.size();
    }

    /**
     * Builds a cache-busted HTTPS URL pointing at this host's {@code /bedrock-img/<fileName>} endpoint.
     * Returns {@code null} if {@code publicBaseUrl} is not HTTPS or {@code fileName} is invalid.
     */
    public static String buildBedrockImageUrl(String publicBaseUrl, String fileName) {
        if (publicBaseUrl == null || fileName == null) return null;
        String base = publicBaseUrl.trim();
        if (base.length() <= 8 || !base.regionMatches(true, 0, "https://", 0, 8)) return null;
        if (!SAFE_BEDROCK_IMAGE_KEY.matcher(fileName).matches()) return null;
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        String versionToken = fileName.substring(0, fileName.length() - 4);
        return base + BEDROCK_IMAGE_PATH_PREFIX + fileName + "?v=" + versionToken;
    }

    private static String shortSha1Hex(byte[] data) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-1").digest(data);
            StringBuilder sb = new StringBuilder(16);
            for (int i = 0; i < 8 && i < d.length; i++) {
                sb.append(String.format(Locale.ROOT, "%02x", d[i] & 0xFF));
            }
            return sb.toString();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    public synchronized void startStandalone(ResourcePackBuilder.BuiltPack pack, String bind, int bindPort) throws IOException {
        snapshot = snapshotOf(pack);
        if (server != null && bind.equals(bindAddress) && bindPort > 0 && bindPort == port) return;
        stop(); bindAddress = bind;
        server = HttpServer.create(new InetSocketAddress(bind, bindPort), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::handle);
        server.start();
        port = server.getAddress().getPort();
    }

    @Override
    public synchronized void start(ResourcePackBuilder.BuiltPack pack, Path zip) {
        snapshot = snapshotOf(pack);
        if (!embedded) return;
        String newBind = plugin.getConfig().getString("pack.bind", "0.0.0.0");
        int newPort = plugin.getConfig().getInt("pack.port", 8765);
        if (server != null && newBind.equals(bindAddress) && newPort == port) return;
        try {
            startStandalone(pack, newBind, newPort);
            plugin.getLogger().info("Embedded pack HTTP listening on " + bindAddress + ":" + port + " (/" + pack.sha1Hex() + ".zip)");
        } catch (IOException ex) { plugin.getLogger().warning("Embedded HTTP bind failed: " + ex.getMessage()); }
    }

    @Override
    public PackDelivery packDelivery() {
        PackSnapshot s = snapshot;
        if (s == null || s.pack() == null || s.resolvedUrl() == null || s.resolvedUrl().isBlank()) return null;
        String prompt = plugin != null
            ? plugin.getConfig().getString("pack.prompt-message", "Load the DialogUI custom UI resource pack")
            : "Load the DialogUI custom UI resource pack";
        boolean required = plugin != null && plugin.getConfig().getBoolean("pack.required", false);
        return new PackDelivery(
            s.packUuid(),
            s.resolvedUrl(),
            s.pack().sha1Hex(),
            s.pack().sha1Bytes(),
            Component.text(prompt, TextColor.color(0xF4CE6A)),
            required
        );
    }

    @Override
    public void sendToPlayer(Player player) {
        PackDelivery d = packDelivery();
        if (d == null) return;
        platform.setResourcePack(player, d.packUuid(), d.url(), d.sha1Bytes(), d.prompt(), d.required());
    }

    private void handle(HttpExchange ex) throws IOException {
        if (!inflight.tryAcquire()) {
            try { ex.getResponseHeaders().set("Retry-After", "2"); ex.sendResponseHeaders(503, -1); }
            finally { ex.close(); }
            return;
        }
        try {
            String method = ex.getRequestMethod(); boolean isHead = "HEAD".equalsIgnoreCase(method);
            if (!isHead && !"GET".equalsIgnoreCase(method)) { ex.getResponseHeaders().set("Allow", "GET, HEAD"); ex.sendResponseHeaders(405, -1); return; }
            String path = ex.getRequestURI().getRawPath();
            if (path != null && path.startsWith(BEDROCK_IMAGE_PATH_PREFIX)) {
                handleBedrockImage(ex, path.substring(BEDROCK_IMAGE_PATH_PREFIX.length()), isHead);
                return;
            }
            PackSnapshot s = snapshot; ResourcePackBuilder.BuiltPack bp = s != null ? s.pack() : null;
            if (bp == null) { ex.sendResponseHeaders(503, -1); return; }
            boolean immutable = ("/" + bp.sha1Hex() + ".zip").equals(path);
            if (!immutable && !"/dialogui-pack.zip".equals(path)) { ex.sendResponseHeaders(404, -1); return; }
            byte[] payload = bp.zipBytes(); String etag = "\"" + bp.sha1Hex() + "\"";
            String fileName = immutable ? (bp.sha1Hex() + ".zip") : "dialogui-pack.zip";
            ex.getResponseHeaders().set("Content-Type", "application/zip");
            ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"" + fileName + "\"");
            ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
            ex.getResponseHeaders().set("Cache-Control", immutable ? "public, max-age=31536000, immutable" : "no-cache");
            ex.getResponseHeaders().set("ETag", etag);
            if (matchesIfNoneMatch(ex.getRequestHeaders().get("If-None-Match"), etag)) { ex.sendResponseHeaders(304, -1); return; }
            if (isHead) { ex.getResponseHeaders().set("Content-Length", String.valueOf(payload.length)); ex.sendResponseHeaders(200, -1); return; }
            ex.sendResponseHeaders(200, payload.length);
            try (OutputStream out = ex.getResponseBody()) { out.write(payload); }
        } finally {
            inflight.release();
            ex.close();
        }
    }

    private void handleBedrockImage(HttpExchange ex, String key, boolean isHead) throws IOException {
        if (key == null || !SAFE_BEDROCK_IMAGE_KEY.matcher(key).matches()) {
            ex.sendResponseHeaders(404, -1);
            return;
        }
        byte[] payload = bedrockImages.get(key);
        if (payload == null) {
            ex.sendResponseHeaders(404, -1);
            return;
        }
        String etag = "\"" + key + "\"";
        ex.getResponseHeaders().set("Content-Type", "image/png");
        ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        ex.getResponseHeaders().set("Cache-Control", "public, max-age=300");
        ex.getResponseHeaders().set("ETag", etag);
        if (matchesIfNoneMatch(ex.getRequestHeaders().get("If-None-Match"), etag)) {
            ex.sendResponseHeaders(304, -1);
            return;
        }
        if (isHead) {
            ex.getResponseHeaders().set("Content-Length", String.valueOf(payload.length));
            ex.sendResponseHeaders(200, -1);
            return;
        }
        ex.sendResponseHeaders(200, payload.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(payload);
        }
    }

    public static boolean matchesIfNoneMatch(List<String> headers, String strongEtag) {
        if (headers == null) return false;
        int checked = 0;
        for (String h : headers) if (h != null && h.length() <= MAX_IF_NONE_MATCH_LENGTH) for (String raw : h.split(",")) {
            if (++checked > MAX_IF_NONE_MATCH_TAGS) return false;
            String tag = raw.trim();
            if ("*".equals(tag) || strongEtag.equals(tag.startsWith("W/") ? tag.substring(2).trim() : tag)) return true;
        }
        return false;
    }
}
