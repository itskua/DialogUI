package dev.kowa.dialogui;

import com.sun.net.httpserver.HttpServer;
import dev.kowa.dialogui.pack.ResourcePackBuilder;
import dev.kowa.dialogui.pack.SpriteAtlas;
import dev.kowa.dialogui.pack.host.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** Phase 5 verification: ItemsAdder, Oraxen, CraftEngine overlay sync & S3/R2 SigV4 HTTPS uploader. */
class Phase5PackHostsTest {

    private static ResourcePackBuilder.BuiltPack buildSamplePack() throws Exception {
        return ResourcePackBuilder.build(
            new ResourcePackBuilder.Options(true, true, true),
            null,
            java.util.List.of(atlas -> {
                atlas.registerSmoothBarIcons();
                atlas.registerIconYs(10);
            }),
            java.util.Map.of()
        );
    }

    @Test
    void itemsAdderOraxenAndCraftEngineSyncDialogAssetsAndPruneStaleFiles(@TempDir Path tempDir) throws Exception {
        ResourcePackBuilder.BuiltPack bp = buildSamplePack();

        // Pre-create a third-party file outside assets/dialogui AND a stale file inside assets/dialogui
        Path iaRoot = tempDir.resolve("ItemsAdder/contents/dialogui/resourcepack");
        Path thirdParty = iaRoot.resolve("assets/customplugin/textures/keep.png");
        Path staleFile = iaRoot.resolve("assets/dialogui/textures/stale_old.png");
        Files.createDirectories(thirdParty.getParent());
        Files.createDirectories(staleFile.getParent());
        Files.writeString(thirdParty, "keep");
        Files.writeString(staleFile, "stale");

        ItemsAdderPackHost ia = new ItemsAdderPackHost(null, iaRoot);
        ia.start(bp, null);
        assertTrue(ia.lastSyncedFiles() > 0);
        assertTrue(Files.isRegularFile(iaRoot.resolve("assets/dialogui/font/t0.json")));
        assertTrue(Files.isRegularFile(thirdParty), "Third-party plugin files must never be deleted");
        assertFalse(Files.exists(staleFile), "Stale files inside assets/dialogui/ must be pruned");
        assertFalse(Files.exists(iaRoot.resolve("pack.mcmeta")), "Host plugin pack.mcmeta must not be overwritten");

        Path oraxenRoot = tempDir.resolve("Oraxen/pack");
        OraxenPackHost oraxen = new OraxenPackHost(null, oraxenRoot);
        oraxen.start(bp, null);
        assertTrue(oraxen.lastSyncedFiles() > 0);
        assertTrue(Files.isRegularFile(oraxenRoot.resolve("assets/dialogui/font/t0.json")));
        assertTrue(oraxen.statusSummary().contains("Oraxen"));

        Path ceRoot = tempDir.resolve("CraftEngine/resources/dialogui/resourcepack");
        CraftEnginePackHost ce = new CraftEnginePackHost(null, ceRoot);
        ce.start(bp, null);
        assertTrue(ce.lastSyncedFiles() > 0);
        assertTrue(Files.isRegularFile(ceRoot.resolve("assets/dialogui/font/t0.json")));
        assertTrue(ce.statusSummary().contains("CraftEngine"));
    }

    @Test
    void s3PackHostComputesValidAwsSigV4AndUploadsOverHttp() throws Exception {
        ResourcePackBuilder.BuiltPack bp = buildSamplePack();

        // Deterministic AWS SigV4 signature vector verification
        S3PackHost.S3Config sampleCfg = new S3PackHost.S3Config(
            "https://s3.us-east-1.amazonaws.com", "demo-bucket", "us-east-1",
            "AKIAIOSFODNN7EXAMPLE", "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY",
            "dialogui/", "https://cdn.example.com/dialogui/{sha1}.zip", true
        );
        S3PackHost.SignedPutRequest signed = S3PackHost.signPutRequest(
            sampleCfg, "dialogui/test.zip", "hello".getBytes(), Instant.parse("2026-01-15T12:00:00Z")
        );
        assertEquals("https://s3.us-east-1.amazonaws.com/demo-bucket/dialogui/test.zip", signed.uri().toString());
        assertEquals("20260115T120000Z", signed.amzDate());
        assertTrue(signed.authorizationHeader().startsWith(
            "AWS4-HMAC-SHA256 Credential=AKIAIOSFODNN7EXAMPLE/20260115/us-east-1/s3/aws4_request, SignedHeaders=host;x-amz-content-sha256;x-amz-date, Signature="));
        assertEquals(64, signed.payloadSha256Hex().length());

        // Live PUT upload verification against an ephemeral loopback HTTP server
        AtomicReference<String> receivedMethod = new AtomicReference<>();
        AtomicReference<String> receivedPath = new AtomicReference<>();
        AtomicReference<String> receivedAuth = new AtomicReference<>();
        AtomicReference<byte[]> receivedBody = new AtomicReference<>();

        HttpServer stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        stub.createContext("/", ex -> {
            receivedMethod.set(ex.getRequestMethod());
            receivedPath.set(ex.getRequestURI().getRawPath());
            receivedAuth.set(ex.getRequestHeaders().getFirst("Authorization"));
            receivedBody.set(ex.getRequestBody().readAllBytes());
            ex.sendResponseHeaders(200, -1);
            ex.close();
        });
        stub.start();
        try {
            int port = stub.getAddress().getPort();
            S3PackHost.S3Config liveCfg = new S3PackHost.S3Config(
                "http://127.0.0.1:" + port, "packs", "auto",
                "test-access", "test-secret", "dialogui/",
                "https://packs.example.com/dialogui/{sha1}.zip", true
            );
            S3PackHost host = new S3PackHost(null, null, liveCfg);
            assertTrue(host.uploadPackSync(bp, liveCfg));
            assertEquals("PUT", receivedMethod.get());
            assertEquals("/packs/dialogui/" + bp.sha1Hex() + ".zip", receivedPath.get());
            assertNotNull(receivedAuth.get());
            assertTrue(receivedAuth.get().startsWith("AWS4-HMAC-SHA256 Credential=test-access/"));
            assertArrayEquals(bp.zipBytes(), receivedBody.get());
            assertEquals("https://packs.example.com/dialogui/" + bp.sha1Hex() + ".zip", host.currentPublicUrl());
            assertEquals(bp.sha1Hex(), host.lastUploadedSha1());
            assertNull(host.lastError());
        } finally {
            stub.stop(0);
        }
    }

    @Test
    void packHostResolveIdSupportsS3AndAliases() {
        assertEquals("s3", PackHost.resolveId("s3"));
        assertEquals("s3", PackHost.resolveId("r2"));
        assertEquals("s3", PackHost.resolveId("cloudflare"));
        assertEquals("s3", PackHost.resolveId("b2"));
        assertEquals("embedded", PackHost.resolveId("embedded"));
        assertEquals("external", PackHost.resolveId("external"));
        assertEquals("none", PackHost.resolveId("none"));
    }
}
