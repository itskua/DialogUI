package dev.kowa.dialogui.pack.host;

import dev.kowa.dialogui.pack.ResourcePackBuilder;
import dev.kowa.dialogui.platform.DialogPlatform;
import dev.kowa.dialogui.platform.PaperDialogPlatform;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Zero-dependency S3 / Cloudflare R2 / Backblaze B2 HTTPS resource-pack uploader ({@code pack.hosting: s3}).
 * <p>
 * Implements standard AWS Signature Version 4 ({@code AWS4-HMAC-SHA256}) directly over Java 21's
 * built-in {@link HttpClient} and {@link Mac}, uploading content-addressed {@code <prefix><sha1>.zip}
 * objects with immutable caching headers and zero external SDK dependencies.
 */
public final class S3PackHost implements PackHost {

    public record S3Config(
        String endpoint,
        String bucket,
        String region,
        String accessKey,
        String secretKey,
        String keyPrefix,
        String publicUrlTemplate,
        boolean pathStyle
    ) {
        public boolean isComplete() {
            return !endpoint.isBlank() && !bucket.isBlank() && !accessKey.isBlank() && !secretKey.isBlank();
        }

        public static S3Config fromSection(ConfigurationSection sec) {
            if (sec == null) return new S3Config("", "", "auto", "", "", "dialogui/", "", true);
            String endpoint = resolveEnv(sec.getString("endpoint", "")).trim();
            while (endpoint.endsWith("/")) endpoint = endpoint.substring(0, endpoint.length() - 1);
            String bucket = resolveEnv(sec.getString("bucket", "")).trim();
            String region = resolveEnv(sec.getString("region", "auto")).trim();
            if (region.isEmpty()) region = "auto";
            String accessKey = resolveEnv(sec.getString("access-key", "")).trim();
            String secretKey = resolveEnv(sec.getString("secret-key", "")).trim();
            String prefix = sec.getString("key-prefix", "dialogui/");
            if (prefix == null) prefix = "";
            prefix = prefix.trim();
            while (prefix.startsWith("/")) prefix = prefix.substring(1);
            if (!prefix.isEmpty() && !prefix.endsWith("/")) prefix = prefix + "/";
            String pubUrl = resolveEnv(sec.getString("public-url", "")).trim();
            boolean pathStyle = sec.getBoolean("path-style", true);
            return new S3Config(endpoint, bucket, region, accessKey, secretKey, prefix, pubUrl, pathStyle);
        }

        /** Resolves {@code ${ENV_VAR}} placeholders using {@link System#getenv(String)}. */
        public static String resolveEnv(String raw) {
            if (raw == null || raw.isEmpty()) return "";
            if (!raw.contains("${")) return raw;
            StringBuilder out = new StringBuilder(raw.length());
            int i = 0;
            while (i < raw.length()) {
                int start = raw.indexOf("${", i);
                if (start < 0) { out.append(raw, i, raw.length()); break; }
                int end = raw.indexOf('}', start + 2);
                if (end < 0) { out.append(raw, i, raw.length()); break; }
                out.append(raw, i, start);
                String envName = raw.substring(start + 2, end).trim();
                String val = System.getenv(envName);
                if (val != null) out.append(val);
                i = end + 1;
            }
            return out.toString();
        }
    }

    public record SignedPutRequest(
        URI uri,
        String hostHeader,
        String amzDate,
        String payloadSha256Hex,
        String authorizationHeader
    ) {}

    private static final DateTimeFormatter AMZ_DATE_FMT =
        DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DATE_STAMP_FMT =
        DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private final Plugin plugin;
    private final DialogPlatform platform;
    private final HttpClient httpClient;
    private volatile S3Config config;
    private volatile ResourcePackBuilder.BuiltPack currentPack;
    private volatile UUID currentUuid;
    private volatile String currentPublicUrl;
    private volatile String lastUploadedSha1;
    private volatile String lastError;

    public S3PackHost(Plugin plugin) {
        this(plugin, PaperDialogPlatform.INSTANCE, null);
    }

    public S3PackHost(Plugin plugin, DialogPlatform platform, S3Config explicitConfig) {
        this.plugin = plugin;
        this.platform = platform != null ? platform : PaperDialogPlatform.INSTANCE;
        this.config = explicitConfig;
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    }

    @Override public String id() { return "s3"; }
    @Override public boolean matchesPackUuid(UUID packId) {
        UUID cur = currentUuid;
        return cur != null && (packId == null || cur.equals(packId));
    }

    public String currentPublicUrl() { return currentPublicUrl; }
    public String lastUploadedSha1() { return lastUploadedSha1; }
    public String lastError() { return lastError; }

    @Override
    public String statusSummary() {
        if (lastError != null) return "S3/R2 (error: " + lastError + ")";
        String sha = (lastUploadedSha1 != null && lastUploadedSha1.length() >= 8)
            ? lastUploadedSha1.substring(0, 8) : "pending";
        S3Config cfg = activeConfig();
        return "S3/R2 (" + cfg.bucket() + ", " + sha + ")";
    }

    private S3Config activeConfig() {
        if (config != null) return config;
        if (plugin == null) return new S3Config("", "", "auto", "", "", "dialogui/", "", true);
        return S3Config.fromSection(plugin.getConfig().getConfigurationSection("pack.s3"));
    }

    @Override
    public void start(ResourcePackBuilder.BuiltPack bp, Path zip) {
        if (bp == null) return;
        this.currentPack = bp;
        this.currentUuid = UUID.nameUUIDFromBytes(("dialogui:" + bp.sha1Hex()).getBytes(StandardCharsets.UTF_8));
        S3Config cfg = activeConfig();
        this.currentPublicUrl = resolvePublicUrl(cfg, bp.sha1Hex());
        if (!cfg.isComplete()) {
            lastError = "incomplete pack.s3 config";
            if (plugin != null) plugin.getLogger().warning("[S3] pack.s3 config is incomplete (endpoint, bucket, access-key, secret-key required).");
            return;
        }
        if (bp.sha1Hex().equals(lastUploadedSha1)) return;
        Thread.ofVirtual().name("dialogui-s3-upload").start(() -> uploadPackSync(bp, cfg));
    }

    /** Uploads a built pack synchronously using AWS SigV4 PUT; returns {@code true} on HTTP 2xx. */
    public boolean uploadPackSync(ResourcePackBuilder.BuiltPack bp, S3Config cfg) {
        if (bp == null || cfg == null || !cfg.isComplete()) return false;
        this.currentPack = bp;
        this.currentUuid = UUID.nameUUIDFromBytes(("dialogui:" + bp.sha1Hex()).getBytes(StandardCharsets.UTF_8));
        this.currentPublicUrl = resolvePublicUrl(cfg, bp.sha1Hex());
        try {
            String objectKey = cfg.keyPrefix() + bp.sha1Hex() + ".zip";
            SignedPutRequest signed = signPutRequest(cfg, objectKey, bp.zipBytes(), Instant.now());
            HttpRequest req = HttpRequest.newBuilder(signed.uri())
                .timeout(Duration.ofSeconds(45))
                .header("Content-Type", "application/zip")
                .header("Cache-Control", "public, max-age=31536000, immutable")
                .header("x-amz-content-sha256", signed.payloadSha256Hex())
                .header("x-amz-date", signed.amzDate())
                .header("Authorization", signed.authorizationHeader())
                .PUT(HttpRequest.BodyPublishers.ofByteArray(bp.zipBytes()))
                .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                lastUploadedSha1 = bp.sha1Hex();
                lastError = null;
                if (plugin != null) {
                    plugin.getLogger().info("[S3] Uploaded " + objectKey + " (" + (bp.zipBytes().length / 1024)
                        + " KB) -> " + currentPublicUrl);
                }
                return true;
            }
            lastError = "HTTP " + resp.statusCode();
            if (plugin != null) {
                plugin.getLogger().warning("[S3] Upload failed with HTTP " + resp.statusCode() + ": " + resp.body());
            }
            return false;
        } catch (Exception ex) {
            lastError = ex.getMessage();
            if (plugin != null) plugin.getLogger().warning("[S3] Upload exception: " + ex.getMessage());
            return false;
        }
    }

    @Override
    public PackDelivery packDelivery() {
        ResourcePackBuilder.BuiltPack bp = currentPack;
        String url = currentPublicUrl;
        UUID uid = currentUuid;
        if (bp == null || url == null || url.isBlank() || uid == null) return null;
        String prompt = plugin != null
            ? plugin.getConfig().getString("pack.prompt-message", "Load the DialogUI custom UI resource pack")
            : "Load the DialogUI custom UI resource pack";
        boolean required = plugin != null && plugin.getConfig().getBoolean("pack.required", false);
        return new PackDelivery(
            uid,
            url,
            bp.sha1Hex(),
            bp.sha1Bytes(),
            Component.text(prompt, TextColor.color(0xF4CE6A)),
            required
        );
    }

    @Override
    public void sendToPlayer(Player player) {
        PackDelivery d = packDelivery();
        if (player == null || d == null) return;
        platform.setResourcePack(player, d.packUuid(), d.url(), d.sha1Bytes(), d.prompt(), d.required());
    }

    public static String resolvePublicUrl(S3Config cfg, String sha1Hex) {
        String key = cfg.keyPrefix() + sha1Hex + ".zip";
        if (cfg.publicUrlTemplate() != null && !cfg.publicUrlTemplate().isBlank()) {
            String tpl = cfg.publicUrlTemplate();
            if (tpl.contains("{sha1}")) return tpl.replace("{sha1}", sha1Hex);
            return tpl.endsWith("/") ? tpl + key : tpl + "/" + key;
        }
        return buildObjectUri(cfg, key).toString();
    }

    public static URI buildObjectUri(S3Config cfg, String objectKey) {
        URI base = URI.create(cfg.endpoint());
        String encodedKey = encodePathSegments(objectKey);
        if (cfg.pathStyle()) {
            String path = "/" + encodeSegment(cfg.bucket()) + "/" + encodedKey;
            return URI.create(base.getScheme() + "://" + base.getRawAuthority() + path);
        }
        String host = cfg.bucket() + "." + base.getHost() + (base.getPort() > 0 ? ":" + base.getPort() : "");
        return URI.create(base.getScheme() + "://" + host + "/" + encodedKey);
    }

    /** Computes a complete AWS Signature Version 4 ({@code AWS4-HMAC-SHA256}) PUT request signature. */
    public static SignedPutRequest signPutRequest(S3Config cfg, String objectKey, byte[] payload, Instant now) {
        URI uri = buildObjectUri(cfg, objectKey);
        String amzDate = AMZ_DATE_FMT.format(now);
        String dateStamp = DATE_STAMP_FMT.format(now);
        String payloadHash = sha256Hex(payload == null ? new byte[0] : payload);

        String hostHeader = uri.getHost() + (uri.getPort() > 0 ? ":" + uri.getPort() : "");
        String canonicalUri = uri.getRawPath();
        if (canonicalUri == null || canonicalUri.isEmpty()) canonicalUri = "/";
        String canonicalHeaders = "host:" + hostHeader + "\n"
            + "x-amz-content-sha256:" + payloadHash + "\n"
            + "x-amz-date:" + amzDate + "\n";
        String signedHeaders = "host;x-amz-content-sha256;x-amz-date";
        String canonicalRequest = "PUT\n" + canonicalUri + "\n\n"
            + canonicalHeaders + "\n"
            + signedHeaders + "\n"
            + payloadHash;

        String credentialScope = dateStamp + "/" + cfg.region() + "/s3/aws4_request";
        String stringToSign = "AWS4-HMAC-SHA256\n"
            + amzDate + "\n"
            + credentialScope + "\n"
            + sha256Hex(canonicalRequest.getBytes(StandardCharsets.UTF_8));

        byte[] kDate = hmacSha256(("AWS4" + cfg.secretKey()).getBytes(StandardCharsets.UTF_8), dateStamp);
        byte[] kRegion = hmacSha256(kDate, cfg.region());
        byte[] kService = hmacSha256(kRegion, "s3");
        byte[] kSigning = hmacSha256(kService, "aws4_request");
        String signature = hex(hmacSha256(kSigning, stringToSign));

        String authHeader = "AWS4-HMAC-SHA256 Credential=" + cfg.accessKey() + "/" + credentialScope
            + ", SignedHeaders=" + signedHeaders
            + ", Signature=" + signature;
        return new SignedPutRequest(uri, hostHeader, amzDate, payloadHash, authHeader);
    }

    private static String encodePathSegments(String key) {
        String[] parts = key.split("/");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) sb.append('/');
            sb.append(encodeSegment(parts[i]));
        }
        return sb.toString();
    }

    private static String encodeSegment(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20").replace("%7E", "~");
    }

    private static byte[] hmacSha256(byte[] key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ex) {
            throw new IllegalStateException("HmacSHA256 unavailable", ex);
        }
    }

    static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return hex(md.digest(bytes));
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static String hex(byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = HEX[v >>> 4];
            out[i * 2 + 1] = HEX[v & 0x0F];
        }
        return new String(out);
    }
}
