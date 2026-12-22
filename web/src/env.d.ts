/// <reference types="vite/client" />

declare module 'virtual:dialogui-repo-assets' {
  export const REPO_MENUS: Record<string, { filename: string; yaml: string }>;
  export const REPO_ASSETS: {
    microCaps: string;
    microIcons: string;
    warningSeal: string;
    warningSealHighlighted: string;
  };
}
