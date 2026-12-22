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
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

/** Unified HTTP pack host supporting {@code embedded} (virtual-thread HTTP + atomic ETag 304) and {@code external} URL modes. */
public final class HttpPackHost implements PackHost {

    public record PackSnapshot(ResourcePackBuilder.BuiltPack pack, UUID packUuid, String resolvedUrl) {}

    private static final int MAX_CONCURRENT_REQUESTS = 64;
    private static final int MAX_IF_NONE_MATCH_LENGTH = 4096;
    private static final int MAX_IF_NONE_MATCH_TAGS = 64;

    private final Plugin plugin;
    private final boolean embedded;
    private final DialogPlatform platform;
    private final Semaphore inflight = new Semaphore(MAX_CONCURRENT_REQUESTS);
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
            PackSnapshot s = snapshot; ResourcePackBuilder.BuiltPack bp = s != null ? s.pack() : null;
            if (bp == null) { ex.sendResponseHeaders(503, -1); return; }
            String path = ex.getRequestURI().getRawPath(); boolean immutable = ("/" + bp.sha1Hex() + ".zip").equals(path);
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
