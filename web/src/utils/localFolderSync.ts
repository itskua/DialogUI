/**
 * Chrome / Edge File System Access API bridge for DialogUI Studio.
 * Opens a real local `plugins/DialogUI/` folder, reads menus/themes/partials/lang/export files,
 * and saves YAML menu edits directly back to disk with one click.
 */

export interface LocalFolderMenuFile {
  id: string;
  filename: string;
  relativePath: string;
  yaml: string;
  handle: FileSystemFileHandle;
}

export interface LocalFolderScanResult {
  folderName: string;
  rootHandle: FileSystemDirectoryHandle;
  menus: LocalFolderMenuFile[];
  themes: { filename: string; text: string }[];
  partials: { filename: string; text: string }[];
  langFiles: { locale: string; text: string }[];
  studioExportJson: string | null;
}

declare global {
  interface Window {
    showDirectoryPicker?: (options?: { id?: string; mode?: 'read' | 'readwrite' }) => Promise<FileSystemDirectoryHandle>;
  }
}

export function isLocalFolderSupported(): boolean {
  return typeof window !== 'undefined' && typeof window.showDirectoryPicker === 'function';
}

async function readSubdirYamlFiles(
  dir: FileSystemDirectoryHandle,
  subdirName: string
): Promise<{ filename: string; text: string; handle: FileSystemFileHandle }[]> {
  const out: { filename: string; text: string; handle: FileSystemFileHandle }[] = [];
  let sub: FileSystemDirectoryHandle;
  try {
    sub = await dir.getDirectoryHandle(subdirName);
  } catch {
    return out;
  }
  const iter = (sub as unknown as { values(): AsyncIterable<FileSystemHandle> }).values();
  for await (const entry of iter) {
    if (entry.kind === 'file' && /\.ya?ml$/i.test(entry.name)) {
      const fh = entry as FileSystemFileHandle;
      const file = await fh.getFile();
      const text = await file.text();
      out.push({ filename: entry.name, text, handle: fh });
    }
  }
  out.sort((a, b) => a.filename.localeCompare(b.filename));
  return out;
}

export async function pickAndScanLocalFolder(): Promise<LocalFolderScanResult | null> {
  if (!isLocalFolderSupported() || !window.showDirectoryPicker) {
    throw new Error('Local Folder Sync requires Chrome, Edge, or another File System Access API browser.');
  }
  let rootHandle: FileSystemDirectoryHandle;
  try {
    rootHandle = await window.showDirectoryPicker({ id: 'dialogui-studio', mode: 'readwrite' });
  } catch (err) {
    if (err instanceof DOMException && err.name === 'AbortError') return null;
    throw err;
  }

  const menuFiles = await readSubdirYamlFiles(rootHandle, 'menus');
  const menus: LocalFolderMenuFile[] = menuFiles.map((f) => ({
    id: f.filename.replace(/\.ya?ml$/i, '').toLowerCase(),
    filename: f.filename,
    relativePath: `menus/${f.filename}`,
    yaml: f.text,
    handle: f.handle,
  }));

  // If user selected the menus/ folder directly, scan root *.yml files
  if (menus.length === 0) {
    const iter = (rootHandle as unknown as { values(): AsyncIterable<FileSystemHandle> }).values();
    for await (const entry of iter) {
      if (entry.kind === 'file' && /\.ya?ml$/i.test(entry.name) && entry.name.toLowerCase() !== 'config.yml') {
        const fh = entry as FileSystemFileHandle;
        const text = await (await fh.getFile()).text();
        menus.push({
          id: entry.name.replace(/\.ya?ml$/i, '').toLowerCase(),
          filename: entry.name,
          relativePath: entry.name,
          yaml: text,
          handle: fh,
        });
      }
    }
    menus.sort((a, b) => a.filename.localeCompare(b.filename));
  }

  const themesRaw = await readSubdirYamlFiles(rootHandle, 'themes');
  const partialsRaw = await readSubdirYamlFiles(rootHandle, 'partials');
  const langRaw = await readSubdirYamlFiles(rootHandle, 'lang');

  let studioExportJson: string | null = null;
  try {
    const expHandle = await rootHandle.getFileHandle('studio-export.json');
    studioExportJson = await (await expHandle.getFile()).text();
  } catch {
    // optional
  }

  return {
    folderName: rootHandle.name,
    rootHandle,
    menus,
    themes: themesRaw.map((t) => ({ filename: t.filename, text: t.text })),
    partials: partialsRaw.map((p) => ({ filename: p.filename, text: p.text })),
    langFiles: langRaw.map((l) => ({
      locale: l.filename.replace(/\.ya?ml$/i, '').toLowerCase(),
      text: l.text,
    })),
    studioExportJson,
  };
}

export async function saveLocalMenuFile(handle: FileSystemFileHandle, content: string): Promise<void> {
  const writable = await handle.createWritable();
  await writable.write(content);
  await writable.close();
}
