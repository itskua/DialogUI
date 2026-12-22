import type { PixelBuffer } from '../engine/types';

export const MOJANG_MANIFEST_URL = 'https://piston-meta.mojang.com/mc/game/version_manifest_v2.json';
export const MOJANG_MANIFEST_V1_URL = 'https://piston-meta.mojang.com/mc/game/version_manifest.json';

export interface MojangVersionEntry {
  id: string;
  type: 'release' | 'snapshot' | 'old_beta' | 'old_alpha' | string;
  url: string;
  releaseTime: string;
}

export interface MojangManifestSummary {
  latestRelease: string;
  latestSnapshot: string;
  versions: MojangVersionEntry[];
}

const IDB_NAME = 'dialogui-vanilla-assets';
const IDB_STORE = 'packs';
const IDB_KEY = 'active-vanilla-pack';
const IDB_VERSION = 1;

export type VanillaLoadPhase = 'idle' | 'manifest' | 'downloading' | 'extracting' | 'caching' | 'ready' | 'error';

export interface VanillaLoadProgress {
  phase: VanillaLoadPhase;
  version?: string;
  loadedBytes?: number;
  totalBytes?: number;
  percent?: number;
  message: string;
}

export interface StoredVanillaPack {
  version: string;
  source: 'mojang' | 'local';
  fetchedAt: number;
  files: Record<string, ArrayBuffer>;
}

export interface VanillaGuiUrls {
  button?: string;
  buttonHighlighted?: string;
  buttonDisabled?: string;
  checkbox?: string;
  checkboxSelected?: string;
  slider?: string;
  sliderHandle?: string;
  sliderHandleHighlighted?: string;
  textField?: string;
  textFieldHighlighted?: string;
  warningButton?: string;
  warningButtonHighlighted?: string;
}

export interface VanillaAssetPack {
  version: string;
  source: 'mojang' | 'local';
  fetchedAt: number;
  textureCount: number;
  asciiFont: PixelBuffer | null;
  steveFace: PixelBuffer | null;
  steveHat: PixelBuffer | null;
  guiUrls: VanillaGuiUrls;
  /** Synchronously returns a decoded PixelBuffer for a sprite/material id, or triggers lazy decode and returns null until ready. */
  getSpriteBuffer: (rawId: string, onDecoded?: () => void) => PixelBuffer | null;
  /** Synchronously returns a Blob/object URL for a sprite/material id, or triggers lazy creation and returns null until ready. */
  getSpriteUrl: (rawId: string, onReady?: () => void) => string | null;
  /** Checks whether a matching raw PNG exists in the pack. */
  hasSprite: (rawId: string) => boolean;
  /** Releases object URLs when replacing or clearing the pack. */
  dispose: () => void;
}

export interface ZipEntryMeta {
  name: string;
  compressionMethod: number;
  compressedSize: number;
  uncompressedSize: number;
  localHeaderOffset: number;
}

const WANTED_GUI_FILES = new Set([
  'assets/minecraft/textures/gui/sprites/widget/button.png',
  'assets/minecraft/textures/gui/sprites/widget/button_highlighted.png',
  'assets/minecraft/textures/gui/sprites/widget/button_disabled.png',
  'assets/minecraft/textures/gui/sprites/widget/checkbox.png',
  'assets/minecraft/textures/gui/sprites/widget/checkbox_selected.png',
  'assets/minecraft/textures/gui/sprites/widget/slider.png',
  'assets/minecraft/textures/gui/sprites/widget/slider_handle.png',
  'assets/minecraft/textures/gui/sprites/widget/slider_handle_highlighted.png',
  'assets/minecraft/textures/gui/sprites/widget/text_field.png',
  'assets/minecraft/textures/gui/sprites/widget/text_field_highlighted.png',
  'assets/minecraft/textures/gui/sprites/dialog/warning_button.png',
  'assets/minecraft/textures/gui/sprites/dialog/warning_button_highlighted.png',
]);

export function isWantedVanillaEntry(name: string): boolean {
  if (name === 'assets/minecraft/textures/font/ascii.png') return true;
  if (name === 'assets/minecraft/textures/entity/player/wide/steve.png') return true;
  if (WANTED_GUI_FILES.has(name)) return true;
  if (name.startsWith('assets/minecraft/textures/item/') && name.endsWith('.png')) return true;
  if (name.startsWith('assets/minecraft/textures/block/') && name.endsWith('.png')) return true;
  return false;
}

/** Parses ZIP Central Directory from an in-memory Uint8Array. */
export function parseZipCentralDirectory(bytes: Uint8Array): ZipEntryMeta[] {
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  // Locate End of Central Directory (EOCD) signature 0x06054b50 from end
  const minOffset = Math.max(0, bytes.length - 65557);
  let eocdOffset = -1;
  for (let i = bytes.length - 22; i >= minOffset; i--) {
    if (view.getUint32(i, true) === 0x06054b50) {
      eocdOffset = i;
      break;
    }
  }
  if (eocdOffset < 0) {
    throw new Error('Invalid ZIP/JAR archive: EOCD header not found');
  }

  const cdSize = view.getUint32(eocdOffset + 12, true);
  const cdOffset = view.getUint32(eocdOffset + 16, true);
  if (cdOffset + cdSize > bytes.length) {
    throw new Error('Corrupt ZIP/JAR archive: Central Directory out of bounds');
  }

  const decoder = new TextDecoder('utf-8');
  const entries: ZipEntryMeta[] = [];
  let p = cdOffset;
  const end = cdOffset + cdSize;

  while (p + 46 <= end) {
    if (view.getUint32(p, true) !== 0x02014b50) break;
    const compressionMethod = view.getUint16(p + 10, true);
    const compressedSize = view.getUint32(p + 20, true);
    const uncompressedSize = view.getUint32(p + 24, true);
    const nameLen = view.getUint16(p + 28, true);
    const extraLen = view.getUint16(p + 30, true);
    const commentLen = view.getUint16(p + 32, true);
    const localHeaderOffset = view.getUint32(p + 42, true);
    const name = decoder.decode(bytes.subarray(p + 46, p + 46 + nameLen));
    entries.push({
      name,
      compressionMethod,
      compressedSize,
      uncompressedSize,
      localHeaderOffset,
    });
    p += 46 + nameLen + extraLen + commentLen;
  }

  return entries;
}

async function inflateRawBytes(compressed: Uint8Array): Promise<Uint8Array> {
  if (typeof DecompressionStream === 'undefined') {
    throw new Error('Browser does not support DecompressionStream("deflate-raw")');
  }
  const ds = new DecompressionStream('deflate-raw');
  const writer = ds.writable.getWriter();
  const copy = new Uint8Array(compressed.byteLength);
  copy.set(compressed);
  const writePromise = writer.write(copy).then(() => writer.close());

  const reader = ds.readable.getReader();
  const chunks: Uint8Array[] = [];
  let total = 0;
  for (;;) {
    const { value, done } = await reader.read();
    if (done) break;
    if (value) {
      chunks.push(value);
      total += value.byteLength;
    }
  }
  await writePromise;

  const out = new Uint8Array(total);
  let offset = 0;
  for (const chunk of chunks) {
    out.set(chunk, offset);
    offset += chunk.byteLength;
  }
  return out;
}

/** Extracts a single entry from a ZIP/JAR Uint8Array (supports stored=0 and deflate=8). */
export async function extractZipEntry(bytes: Uint8Array, entry: ZipEntryMeta): Promise<Uint8Array> {
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  const off = entry.localHeaderOffset;
  if (off + 30 > bytes.length || view.getUint32(off, true) !== 0x04034b50) {
    throw new Error(`Invalid local file header for ${entry.name}`);
  }
  const nameLen = view.getUint16(off + 26, true);
  const extraLen = view.getUint16(off + 28, true);
  const dataStart = off + 30 + nameLen + extraLen;
  const compressed = bytes.subarray(dataStart, dataStart + entry.compressedSize);

  if (entry.compressionMethod === 0) {
    return compressed.slice();
  }
  if (entry.compressionMethod === 8) {
    return inflateRawBytes(compressed);
  }
  throw new Error(`Unsupported ZIP compression method ${entry.compressionMethod} for ${entry.name}`);
}

/** Extracts all DialogUI-relevant vanilla textures from a client.jar or resource pack zip. */
export async function extractVanillaFilesFromZip(
  zipBytes: Uint8Array,
  onProgress?: (extracted: number, total: number) => void
): Promise<Record<string, ArrayBuffer>> {
  const entries = parseZipCentralDirectory(zipBytes).filter((e) => isWantedVanillaEntry(e.name));
  const files: Record<string, ArrayBuffer> = {};
  const batchSize = 32;

  for (let i = 0; i < entries.length; i += batchSize) {
    const slice = entries.slice(i, i + batchSize);
    const decoded = await Promise.all(
      slice.map(async (entry) => {
        const raw = await extractZipEntry(zipBytes, entry);
        const ab = raw.buffer.slice(raw.byteOffset, raw.byteOffset + raw.byteLength) as ArrayBuffer;
        return [entry.name, ab] as const;
      })
    );
    for (const [name, ab] of decoded) {
      files[name] = ab;
    }
    onProgress?.(Math.min(entries.length, i + slice.length), entries.length);
  }

  return files;
}

/** Normalizes any DialogUI item/sprite identifier and finds the best matching key in the extracted file map. */
export function resolveVanillaTexturePath(rawId: string, files: Record<string, unknown>): string | null {
  if (!rawId) return null;
  let clean = rawId.trim().toLowerCase();
  if (clean.startsWith('minecraft:')) clean = clean.slice('minecraft:'.length);
  if (clean.endsWith('.png')) clean = clean.slice(0, -4);

  const candidates: string[] = [];
  if (clean.startsWith('item/')) {
    const stem = clean.slice(5);
    candidates.push(`assets/minecraft/textures/item/${stem}.png`);
    candidates.push(`assets/minecraft/textures/item/${stem}_16.png`);
    candidates.push(`assets/minecraft/textures/item/${stem}_00.png`);
    candidates.push(`assets/minecraft/textures/block/${stem}.png`);
    candidates.push(`assets/minecraft/textures/block/${stem}_front.png`);
    candidates.push(`assets/minecraft/textures/block/${stem}_side.png`);
    candidates.push(`assets/minecraft/textures/block/${stem}_top.png`);
  } else if (clean.startsWith('block/')) {
    const stem = clean.slice(6);
    candidates.push(`assets/minecraft/textures/block/${stem}.png`);
    candidates.push(`assets/minecraft/textures/block/${stem}_front.png`);
    candidates.push(`assets/minecraft/textures/block/${stem}_side.png`);
    candidates.push(`assets/minecraft/textures/block/${stem}_top.png`);
    candidates.push(`assets/minecraft/textures/item/${stem}.png`);
  } else {
    // Strip any namespace prefix if present
    const slashIdx = clean.lastIndexOf('/');
    const stem = slashIdx >= 0 ? clean.slice(slashIdx + 1) : clean;
    candidates.push(`assets/minecraft/textures/item/${stem}.png`);
    candidates.push(`assets/minecraft/textures/item/${stem}_16.png`);
    candidates.push(`assets/minecraft/textures/item/${stem}_00.png`);
    candidates.push(`assets/minecraft/textures/block/${stem}.png`);
    candidates.push(`assets/minecraft/textures/block/${stem}_front.png`);
    candidates.push(`assets/minecraft/textures/block/${stem}_side.png`);
    candidates.push(`assets/minecraft/textures/block/${stem}_top.png`);
    candidates.push(`assets/minecraft/textures/block/${stem}_stage0.png`);
  }

  for (const path of candidates) {
    if (Object.prototype.hasOwnProperty.call(files, path)) {
      return path;
    }
  }
  return null;
}

async function decodePngArrayBuffer(ab: ArrayBuffer): Promise<PixelBuffer> {
  const blob = new Blob([ab], { type: 'image/png' });
  const url = URL.createObjectURL(blob);
  try {
    const img = await new Promise<HTMLImageElement>((resolve, reject) => {
      const el = new Image();
      el.onload = () => resolve(el);
      el.onerror = (e) => reject(e);
      el.src = url;
    });
    const w = img.naturalWidth || img.width;
    const h = img.naturalHeight || img.height;
    const canvas = document.createElement('canvas');
    canvas.width = w;
    canvas.height = h;
    const ctx = canvas.getContext('2d');
    if (!ctx) throw new Error('2D context unavailable');
    ctx.drawImage(img, 0, 0);
    const imgData = ctx.getImageData(0, 0, w, h);
    return { width: w, height: h, data: new Uint8ClampedArray(imgData.data) };
  } finally {
    URL.revokeObjectURL(url);
  }
}

/** Crops an animated vertical sprite strip (e.g., 16×512) to its first square frame (16×16). */
function cropSquareFirstFrame(buf: PixelBuffer): PixelBuffer {
  if (buf.height <= buf.width || buf.width <= 0) return buf;
  const side = buf.width;
  const out = new Uint8ClampedArray(side * side * 4);
  out.set(buf.data.subarray(0, side * side * 4));
  return { width: side, height: side, data: out };
}

function cropRegion(buf: PixelBuffer, sx: number, sy: number, sw: number, sh: number): PixelBuffer {
  const out = new Uint8ClampedArray(sw * sh * 4);
  for (let y = 0; y < sh; y++) {
    for (let x = 0; x < sw; x++) {
      const rx = sx + x;
      const ry = sy + y;
      if (rx < 0 || ry < 0 || rx >= buf.width || ry >= buf.height) continue;
      const si = (ry * buf.width + rx) * 4;
      const di = (y * sw + x) * 4;
      out[di] = buf.data[si];
      out[di + 1] = buf.data[si + 1];
      out[di + 2] = buf.data[si + 2];
      out[di + 3] = buf.data[si + 3];
    }
  }
  return { width: sw, height: sh, data: out };
}

function openAssetsDb(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    if (typeof indexedDB === 'undefined') {
      reject(new Error('IndexedDB unavailable'));
      return;
    }
    const req = indexedDB.open(IDB_NAME, IDB_VERSION);
    req.onupgradeneeded = () => {
      const db = req.result;
      if (!db.objectStoreNames.contains(IDB_STORE)) {
        db.createObjectStore(IDB_STORE);
      }
    };
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error ?? new Error('Failed to open IndexedDB'));
  });
}

export async function saveVanillaPackToCache(pack: StoredVanillaPack): Promise<void> {
  try {
    const db = await openAssetsDb();
    await new Promise<void>((resolve, reject) => {
      const tx = db.transaction(IDB_STORE, 'readwrite');
      tx.objectStore(IDB_STORE).put(pack, IDB_KEY);
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error ?? new Error('Failed to write IndexedDB'));
    });
    db.close();
  } catch {
    // Non-fatal in private browsing / restricted environments
  }
}

export async function loadVanillaPackFromCache(): Promise<StoredVanillaPack | null> {
  try {
    const db = await openAssetsDb();
    const res = await new Promise<StoredVanillaPack | null>((resolve, reject) => {
      const tx = db.transaction(IDB_STORE, 'readonly');
      const req = tx.objectStore(IDB_STORE).get(IDB_KEY);
      req.onsuccess = () => resolve((req.result as StoredVanillaPack | undefined) ?? null);
      req.onerror = () => reject(req.error ?? new Error('Failed to read IndexedDB'));
    });
    db.close();
    if (res && res.files && typeof res.version === 'string') return res;
    return null;
  } catch {
    return null;
  }
}

export async function clearVanillaPackCache(): Promise<void> {
  try {
    const db = await openAssetsDb();
    await new Promise<void>((resolve, reject) => {
      const tx = db.transaction(IDB_STORE, 'readwrite');
      tx.objectStore(IDB_STORE).delete(IDB_KEY);
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error ?? new Error('Failed to clear IndexedDB'));
    });
    db.close();
  } catch {
    // Ignore
  }
}

/** Builds a runtime VanillaAssetPack with eager font/Steve/GUI decode and lazy on-demand item/block PNG decode. */
export async function hydrateVanillaPack(stored: StoredVanillaPack): Promise<VanillaAssetPack> {
  const { files } = stored;
  let asciiFont: PixelBuffer | null = null;
  let steveFace: PixelBuffer | null = null;
  let steveHat: PixelBuffer | null = null;

  const asciiAb = files['assets/minecraft/textures/font/ascii.png'];
  if (asciiAb) {
    try {
      asciiFont = await decodePngArrayBuffer(asciiAb);
    } catch {
      asciiFont = null;
    }
  }

  const steveAb = files['assets/minecraft/textures/entity/player/wide/steve.png'];
  if (steveAb) {
    try {
      const steveFull = await decodePngArrayBuffer(steveAb);
      const scale = Math.max(1, Math.floor(steveFull.width / 64));
      steveFace = cropRegion(steveFull, 8 * scale, 8 * scale, 8 * scale, 8 * scale);
      steveHat = cropRegion(steveFull, 40 * scale, 8 * scale, 8 * scale, 8 * scale);
    } catch {
      steveFace = null;
      steveHat = null;
    }
  }

  const createdUrls: string[] = [];
  const makeGuiUrl = (path: string): string | undefined => {
    const ab = files[path];
    if (!ab) return undefined;
    const url = URL.createObjectURL(new Blob([ab], { type: 'image/png' }));
    createdUrls.push(url);
    return url;
  };

  const guiUrls: VanillaGuiUrls = {
    button: makeGuiUrl('assets/minecraft/textures/gui/sprites/widget/button.png'),
    buttonHighlighted: makeGuiUrl('assets/minecraft/textures/gui/sprites/widget/button_highlighted.png'),
    buttonDisabled: makeGuiUrl('assets/minecraft/textures/gui/sprites/widget/button_disabled.png'),
    checkbox: makeGuiUrl('assets/minecraft/textures/gui/sprites/widget/checkbox.png'),
    checkboxSelected: makeGuiUrl('assets/minecraft/textures/gui/sprites/widget/checkbox_selected.png'),
    slider: makeGuiUrl('assets/minecraft/textures/gui/sprites/widget/slider.png'),
    sliderHandle: makeGuiUrl('assets/minecraft/textures/gui/sprites/widget/slider_handle.png'),
    sliderHandleHighlighted: makeGuiUrl('assets/minecraft/textures/gui/sprites/widget/slider_handle_highlighted.png'),
    textField: makeGuiUrl('assets/minecraft/textures/gui/sprites/widget/text_field.png'),
    textFieldHighlighted: makeGuiUrl('assets/minecraft/textures/gui/sprites/widget/text_field_highlighted.png'),
    warningButton: makeGuiUrl('assets/minecraft/textures/gui/sprites/dialog/warning_button.png'),
    warningButtonHighlighted: makeGuiUrl('assets/minecraft/textures/gui/sprites/dialog/warning_button_highlighted.png'),
  };

  const bufferCache = new Map<string, PixelBuffer | null>();
  const pendingDecodes = new Set<string>();
  const spriteUrlCache = new Map<string, string>();
  const pathLookupCache = new Map<string, string | null>();

  const resolvePath = (rawId: string): string | null => {
    const key = rawId.trim().toLowerCase();
    if (pathLookupCache.has(key)) return pathLookupCache.get(key) ?? null;
    const found = resolveVanillaTexturePath(key, files);
    pathLookupCache.set(key, found);
    return found;
  };

  const textureCount = Object.keys(files).filter(
    (k) => k.startsWith('assets/minecraft/textures/item/') || k.startsWith('assets/minecraft/textures/block/')
  ).length;

  return {
    version: stored.version,
    source: stored.source,
    fetchedAt: stored.fetchedAt,
    textureCount,
    asciiFont,
    steveFace,
    steveHat,
    guiUrls,
    hasSprite: (rawId: string) => resolvePath(rawId) !== null,
    getSpriteBuffer: (rawId: string, onDecoded?: () => void) => {
      const path = resolvePath(rawId);
      if (!path) return null;
      if (bufferCache.has(path)) return bufferCache.get(path) ?? null;
      if (!pendingDecodes.has(path)) {
        pendingDecodes.add(path);
        const ab = files[path];
        decodePngArrayBuffer(ab)
          .then((buf) => {
            bufferCache.set(path, cropSquareFirstFrame(buf));
            pendingDecodes.delete(path);
            onDecoded?.();
          })
          .catch(() => {
            bufferCache.set(path, null);
            pendingDecodes.delete(path);
          });
      }
      return null;
    },
    getSpriteUrl: (rawId: string, onReady?: () => void) => {
      const path = resolvePath(rawId);
      if (!path) return null;
      const existing = spriteUrlCache.get(path);
      if (existing) return existing;
      const ab = files[path];
      if (!ab) return null;
      // Crop animated tall strips onto a clean 16x16 canvas URL only if needed, otherwise instant Blob URL
      const url = URL.createObjectURL(new Blob([ab], { type: 'image/png' }));
      spriteUrlCache.set(path, url);
      createdUrls.push(url);
      if (onReady) queueMicrotask(onReady);
      return url;
    },
    dispose: () => {
      for (const u of createdUrls) {
        URL.revokeObjectURL(u);
      }
      createdUrls.length = 0;
    },
  };
}

/** Fetches Mojang's version_manifest_v2.json (with automatic fallback to v1 version_manifest.json). */
export async function fetchMojangManifest(): Promise<MojangManifestSummary> {
  let res = await fetch(MOJANG_MANIFEST_URL).catch(() => null);
  if (!res || !res.ok) {
    res = await fetch(MOJANG_MANIFEST_V1_URL);
  }
  if (!res.ok) {
    throw new Error(`Mojang manifest HTTP ${res.status}`);
  }
  const raw = (await res.json()) as {
    latest?: { release?: string; snapshot?: string };
    versions?: MojangVersionEntry[];
  };
  const versions = Array.isArray(raw.versions) ? raw.versions : [];
  return {
    latestRelease: raw.latest?.release ?? versions[0]?.id ?? 'latest',
    latestSnapshot: raw.latest?.snapshot ?? versions[0]?.id ?? 'latest',
    versions,
  };
}

/** Downloads Minecraft's official client.jar from Mojang's CDN via version_manifest_v2.json and caches extracted textures. */
export async function fetchVanillaAssetsFromMojang(
  onProgress?: (p: VanillaLoadProgress) => void,
  preferredVersion?: string
): Promise<VanillaAssetPack> {
  onProgress?.({ phase: 'manifest', percent: 2, message: 'Fetching Mojang version manifest…' });
  const manifest = await fetchMojangManifest();

  const targetId = preferredVersion || manifest.latestRelease || manifest.versions[0]?.id;
  const versionEntry = manifest.versions.find((v) => v.id === targetId) ?? manifest.versions[0];
  if (!versionEntry?.url) {
    throw new Error('Could not find a Minecraft version entry in version_manifest_v2.json');
  }

  onProgress?.({
    phase: 'manifest',
    version: versionEntry.id,
    percent: 6,
    message: `Resolving MC ${versionEntry.id} package…`,
  });
  const versionRes = await fetch(versionEntry.url);
  if (!versionRes.ok) {
    throw new Error(`Version metadata HTTP ${versionRes.status}`);
  }
  const versionJson = (await versionRes.json()) as {
    downloads?: { client?: { url?: string; size?: number } };
  };
  const clientUrl = versionJson.downloads?.client?.url;
  const expectedSize = versionJson.downloads?.client?.size ?? 0;
  if (!clientUrl) {
    throw new Error(`No client.jar URL found for MC ${versionEntry.id}`);
  }

  onProgress?.({
    phase: 'downloading',
    version: versionEntry.id,
    loadedBytes: 0,
    totalBytes: expectedSize,
    percent: 8,
    message: `Downloading MC ${versionEntry.id} client.jar…`,
  });

  const jarRes = await fetch(clientUrl);
  if (!jarRes.ok) {
    throw new Error(`client.jar download HTTP ${jarRes.status}`);
  }
  const contentLength = Number(jarRes.headers.get('content-length')) || expectedSize;

  let jarBytes: Uint8Array;
  if (jarRes.body) {
    const reader = jarRes.body.getReader();
    const chunks: Uint8Array[] = [];
    let received = 0;
    let lastReport = 0;
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      if (value) {
        chunks.push(value);
        received += value.byteLength;
        const now = performance.now();
        if (now - lastReport > 90) {
          lastReport = now;
          const pct = contentLength > 0 ? Math.min(82, 8 + Math.round((received / contentLength) * 74)) : 45;
          onProgress?.({
            phase: 'downloading',
            version: versionEntry.id,
            loadedBytes: received,
            totalBytes: contentLength,
            percent: pct,
            message: `Downloading MC ${versionEntry.id} (${(received / 1048576).toFixed(1)}${contentLength > 0 ? ` / ${(contentLength / 1048576).toFixed(1)}` : ''} MB)…`,
          });
        }
      }
    }
    jarBytes = new Uint8Array(received);
    let offset = 0;
    for (const c of chunks) {
      jarBytes.set(c, offset);
      offset += c.byteLength;
    }
  } else {
    jarBytes = new Uint8Array(await jarRes.arrayBuffer());
  }

  return loadVanillaAssetsFromZipBytes(jarBytes, versionEntry.id, 'mojang', onProgress);
}

/** Extracts, caches, and hydrates vanilla Minecraft textures from any local client.jar or resource pack .zip. */
export async function loadVanillaAssetsFromZipBytes(
  zipBytes: Uint8Array,
  versionLabel: string,
  source: 'mojang' | 'local',
  onProgress?: (p: VanillaLoadProgress) => void
): Promise<VanillaAssetPack> {
  onProgress?.({
    phase: 'extracting',
    version: versionLabel,
    percent: 84,
    message: `Extracting textures from ${versionLabel}…`,
  });

  const files = await extractVanillaFilesFromZip(zipBytes, (done, total) => {
    const pct = total > 0 ? 84 + Math.round((done / total) * 11) : 90;
    onProgress?.({
      phase: 'extracting',
      version: versionLabel,
      percent: pct,
      message: `Extracting textures (${done}/${total})…`,
    });
  });

  if (Object.keys(files).length === 0) {
    throw new Error('Archive contained no Minecraft textures (expected assets/minecraft/textures/...)');
  }

  const stored: StoredVanillaPack = {
    version: versionLabel,
    source,
    fetchedAt: Date.now(),
    files,
  };

  onProgress?.({
    phase: 'caching',
    version: versionLabel,
    percent: 96,
    message: 'Caching textures in browser storage…',
  });
  await saveVanillaPackToCache(stored);

  const pack = await hydrateVanillaPack(stored);
  onProgress?.({
    phase: 'ready',
    version: versionLabel,
    percent: 100,
    message: `Loaded MC ${versionLabel} (${pack.textureCount} textures)`,
  });
  return pack;
}
