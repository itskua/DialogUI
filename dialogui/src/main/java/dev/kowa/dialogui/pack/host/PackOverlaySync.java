package dev.kowa.dialogui.pack.host;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Shared safe ZIP-to-directory overlay synchronizer used by reflection-only external pack hosts
 * ({@link ItemsAdderPackHost}, {@link OraxenPackHost}, {@link CraftEnginePackHost}).
 * Extracts {@code assets/dialogui/**} and versioned shader overlays while preventing zip-slip
 * and cleaning up stale previously synced DialogUI files without touching third-party assets.
 */
final class PackOverlaySync {

    private PackOverlaySync() {}

    /**
     * Synchronizes DialogUI's unified pack ZIP bytes into {@code targetRoot}.
     *
     * @param zipBytes   built DialogUI pack ZIP bytes
     * @param targetRoot root directory receiving {@code assets/dialogui/...} (and overlays)
     * @param includeOverlays whether to extract top-level {@code oath_v*\/} overlay folders
     * @return number of extracted files
     */
    static int syncZip(byte[] zipBytes, Path targetRoot, boolean includeOverlays) throws IOException {
        if (zipBytes == null || zipBytes.length == 0 || targetRoot == null) return 0;
        Path normRoot = targetRoot.toAbsolutePath().normalize();
        Files.createDirectories(normRoot);

        Set<Path> written = new HashSet<>();
        int count = 0;

        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                String name = entry.getName().replace('\\', '/');
                if (name.equals("pack.mcmeta") || name.equals("pack.png")) continue;
                boolean isDialogAsset = name.startsWith("assets/dialogui/");
                boolean isOverlay = includeOverlays && (name.startsWith("oath_v") || name.startsWith("assets/minecraft/shaders/"));
                if (!isDialogAsset && !isOverlay) continue;

                Path dest = normRoot.resolve(name).normalize();
                if (!dest.startsWith(normRoot)) {
                    throw new IOException("Refusing unsafe zip entry path: " + name);
                }
                Files.createDirectories(dest.getParent());
                byte[] data = zis.readAllBytes();
                Files.write(dest, data);
                written.add(dest);
                count++;
            }
        }

        // Prune stale files strictly inside assets/dialogui/ so third-party plugin assets are never touched.
        Path dialogNs = normRoot.resolve("assets").resolve("dialogui");
        if (Files.isDirectory(dialogNs)) {
            try (Stream<Path> walk = Files.walk(dialogNs)) {
                walk.filter(Files::isRegularFile).forEach(p -> {
                    Path norm = p.toAbsolutePath().normalize();
                    if (!written.contains(norm)) {
                        try { Files.deleteIfExists(norm); } catch (IOException ignored) {}
                    }
                });
            }
        }
        return count;
    }
}
