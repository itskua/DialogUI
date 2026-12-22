import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import path from 'node:path';
import fs from 'node:fs';

const repoRoot = path.resolve(__dirname, '..');
const examplesDir = path.resolve(repoRoot, 'dialogui/examples');
const resourcesDir = path.resolve(repoRoot, 'dialogui/src/main/resources');

function dialoguiRepoAssetsPlugin() {
  const virtualId = 'virtual:dialogui-repo-assets';
  const resolvedVirtualId = '\0' + virtualId;

  return {
    name: 'dialogui-repo-assets',
    resolveId(id: string) {
      if (id === virtualId) return resolvedVirtualId;
    },
    load(id: string) {
      if (id !== resolvedVirtualId) return;

      const menus: Record<string, { filename: string; yaml: string }> = {};

      const normalizeLf = (s: string) => s.replace(/\r\n/g, '\n');

      const welcomePath = path.join(resourcesDir, 'menus/welcome.yml');
      if (fs.existsSync(welcomePath)) {
        menus['welcome'] = {
          filename: 'welcome.yml',
          yaml: normalizeLf(fs.readFileSync(welcomePath, 'utf8')),
        };
      }

      if (fs.existsSync(examplesDir)) {
        const files = fs
          .readdirSync(examplesDir)
          .filter((f) => f.endsWith('.yml') || f.endsWith('.yaml'))
          .sort();
        for (const file of files) {
          const stem = file.replace(/\.(yml|yaml)$/i, '').toLowerCase();
          menus[stem] = {
            filename: file,
            yaml: normalizeLf(fs.readFileSync(path.join(examplesDir, file), 'utf8')),
          };
        }
      }

      const readPngDataUrl = (relPath: string): string => {
        const full = path.join(resourcesDir, relPath);
        if (!fs.existsSync(full)) return '';
        const buf = fs.readFileSync(full);
        return `data:image/png;base64,${buf.toString('base64')}`;
      };

      const assets = {
        microCaps: readPngDataUrl('assets/micro_caps.png'),
        microIcons: readPngDataUrl('assets/micro_icons.png'),
        warningSeal: readPngDataUrl('assets/warning_seal.png'),
        warningSealHighlighted: readPngDataUrl('assets/warning_seal_highlighted.png'),
      };

      return `
export const REPO_MENUS = ${JSON.stringify(menus)};
export const REPO_ASSETS = ${JSON.stringify(assets)};
`;
    },
  };
}

export default defineConfig({
  base: './',
  plugins: [react(), dialoguiRepoAssetsPlugin()],
  resolve: {
    alias: {
      '@': path.resolve(__dirname, 'src'),
    },
  },
  server: {
    port: 5173,
    fs: {
      allow: [repoRoot],
    },
  },
  test: {
    environment: 'node',
    include: ['src/**/*.test.ts'],
  },
});
