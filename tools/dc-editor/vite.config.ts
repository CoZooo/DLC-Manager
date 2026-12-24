import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

const repoName = process.env.GITHUB_PAGES_REPO || "";
const embedded = process.env.DC_EDITOR_EMBEDDED === "true";
const tauri = process.env.DC_EDITOR_TAURI === "true" || Boolean(process.env.TAURI_ENV_PLATFORM);

export default defineConfig({
  base: embedded ? "./" : repoName ? `/${repoName}/` : "/",
  envPrefix: embedded || tauri ? [] : "VITE_",
  define: tauri ? {
    "import.meta.env.VITE_MOD_SEARCH_API_BASE": JSON.stringify(process.env.VITE_MOD_SEARCH_API_BASE ?? ""),
    "import.meta.env.VITE_CF_EDGE_PROXY_BASE": JSON.stringify(process.env.VITE_CF_EDGE_PROXY_BASE ?? ""),
    "import.meta.env.VITE_MOD_INDEX_URL": JSON.stringify(process.env.VITE_MOD_INDEX_URL ?? ""),
    "import.meta.env.DC_EDITOR_NATIVE_CF": Boolean(process.env.DC_EDITOR_CURSEFORGE_API_KEY?.trim()),
    "import.meta.env.ALLOW_MCIM_FALLBACK": process.env.ALLOW_MCIM_FALLBACK !== "false",
    "import.meta.env.ENABLE_MCIM_TRANSLATE": process.env.ENABLE_MCIM_TRANSLATE === "true",
    "import.meta.env.PREFER_MODRINTH_MIRROR": process.env.PREFER_MODRINTH_MIRROR === "true"
  } : undefined,
  plugins: [react(), embedded && {
    name: "embedded-editor-assets",
    transformIndexHtml(html) {
      return html.replace('type="module" crossorigin', "defer").replace('rel="stylesheet" crossorigin', 'rel="stylesheet"');
    }
  }],
  build: embedded ? {
    modulePreload: false,
    cssCodeSplit: false,
    rollupOptions: { output: { format: "iife", inlineDynamicImports: true } }
  } : undefined,
  server: {
    port: 4176
  }
});
