import type { ModLookupEnvDefaults } from "./config";

export function getBuildEnvDefaults(): ModLookupEnvDefaults {
  return {
    nativeCurseForge: import.meta.env.DC_EDITOR_NATIVE_CF,
    allowMcimCfFallback: import.meta.env.ALLOW_MCIM_FALLBACK,
    enableMcimTranslate: import.meta.env.ENABLE_MCIM_TRANSLATE,
    preferModrinthMirror: import.meta.env.PREFER_MODRINTH_MIRROR,
    backendBaseUrl: (import.meta.env.VITE_MOD_SEARCH_API_BASE || "").trim(),
    backendApiKey: (import.meta.env.VITE_MOD_SEARCH_API_KEY || "").trim(),
    backendAuthMode: (import.meta.env.VITE_MOD_SEARCH_AUTH_MODE || "").trim(),
    backendAuthHeader: (import.meta.env.VITE_MOD_SEARCH_AUTH_HEADER || "").trim(),
    backendAuthQueryParam: (import.meta.env.VITE_MOD_SEARCH_AUTH_QUERY_PARAM || "").trim(),
    edgeCfProxyBaseUrl: (import.meta.env.VITE_CF_EDGE_PROXY_BASE || "").trim(),
    edgeCfProxyApiKey: (import.meta.env.VITE_CF_EDGE_PROXY_KEY || "").trim(),
    externalIndexUrl: (import.meta.env.VITE_MOD_INDEX_URL || "").trim()
  };
}
