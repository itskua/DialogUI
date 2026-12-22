import { REPO_ASSETS, REPO_MENUS } from 'virtual:dialogui-repo-assets';
import type { PixelBuffer } from '../engine/types';

export interface ExampleMenuEntry {
  id: string;
  label: string;
  category: 'Showcases' | 'Widgets & Overlays' | 'Layout & Themes' | 'RPG & Skill Trees' | 'Native Dialogs';
  filename: string;
  yaml: string;
}

const EXAMPLE_META: Record<string, { label: string; category: ExampleMenuEntry['category']; order: number }> = {
  showcase_hub: { label: 'Showcase Hub', category: 'Showcases', order: 1 },
  welcome: { label: 'Welcome Menu', category: 'Showcases', order: 2 },
  demo_visuals: { label: 'Visuals, 9-Slice & Animations', category: 'Showcases', order: 3 },
  demo_widgets: { label: 'All Declarative Widgets', category: 'Widgets & Overlays', order: 10 },
  demo_overlays: { label: 'Dropdown & Modal Overlays', category: 'Widgets & Overlays', order: 11 },
  demo_settings: { label: 'Interactive Settings', category: 'Widgets & Overlays', order: 12 },
  demo_layout: { label: 'Responsive Auto-Layout', category: 'Layout & Themes', order: 20 },
  demo_themes: { label: 'Live Theme Swatches', category: 'Layout & Themes', order: 21 },
  demo_skill_tree: { label: 'Pan & Zoom Skill Tree', category: 'RPG & Skill Trees', order: 30 },
  demo_rpg_quest: { label: 'RPG Quest & Typewriter', category: 'RPG & Skill Trees', order: 31 },
  demo_loadout: { label: 'Item Loadout & Rarity Grid', category: 'RPG & Skill Trees', order: 32 },
  class_selector: { label: 'Class Selector', category: 'RPG & Skill Trees', order: 33 },
  class_skills: { label: 'Class Skills', category: 'RPG & Skill Trees', order: 34 },
  wayfinder: { label: 'Wayfinder Compass', category: 'RPG & Skill Trees', order: 35 },
  wayfinder_warps: { label: 'Wayfinder Warps', category: 'RPG & Skill Trees', order: 36 },
  demo_form: { label: 'Native Paper Form', category: 'Native Dialogs', order: 40 },
  demo_native_hub: { label: 'Native Dialog List Hub', category: 'Native Dialogs', order: 41 },
  demo_confirm: { label: 'Native Confirmation', category: 'Native Dialogs', order: 42 },
  demo_links: { label: 'Native Server Links', category: 'Native Dialogs', order: 43 },
};

function prettifyId(id: string): string {
  return id
    .split('_')
    .filter(Boolean)
    .map((w) => w.charAt(0).toUpperCase() + w.slice(1))
    .join(' ');
}

export const EXAMPLE_MENUS: ExampleMenuEntry[] = Object.entries(REPO_MENUS)
  .map(([id, info]) => {
    const meta = EXAMPLE_META[id];
    return {
      id,
      label: meta?.label ?? prettifyId(id),
      category: meta?.category ?? 'Showcases',
      filename: info.filename,
      yaml: info.yaml,
      order: meta?.order ?? 99,
    };
  })
  .sort((a, b) => a.order - b.order || a.label.localeCompare(b.label))
  .map(({ order: _order, ...entry }) => entry);

export const BUNDLED_ASSETS = REPO_ASSETS;

export function decodeDataUrlToPixelBuffer(dataUrl: string): Promise<PixelBuffer> {
  return new Promise((resolve, reject) => {
    if (!dataUrl) {
      reject(new Error('Empty image data URL'));
      return;
    }
    const img = new Image();
    img.onload = () => {
      const c = document.createElement('canvas');
      c.width = img.naturalWidth;
      c.height = img.naturalHeight;
      const ctx = c.getContext('2d');
      if (!ctx) {
        reject(new Error('Could not create 2D canvas context'));
        return;
      }
      ctx.drawImage(img, 0, 0);
      const id = ctx.getImageData(0, 0, c.width, c.height);
      resolve({ width: c.width, height: c.height, data: id.data });
    };
    img.onerror = () => reject(new Error('Failed to decode PNG asset'));
    img.src = dataUrl;
  });
}

export function decodeFileToPixelBuffer(file: File): Promise<PixelBuffer> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => {
      if (typeof reader.result === 'string') {
        decodeDataUrlToPixelBuffer(reader.result).then(resolve, reject);
      } else {
        reject(new Error('Unexpected FileReader result'));
      }
    };
    reader.onerror = () => reject(new Error(`Failed to read ${file.name}`));
    reader.readAsDataURL(file);
  });
}
