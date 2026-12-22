/// <reference types="vite/client" />

interface ImportMetaEnv {
  readonly DC_EDITOR_NATIVE_CF?: boolean;
  readonly ALLOW_MCIM_FALLBACK?: boolean;
  readonly ENABLE_MCIM_TRANSLATE?: boolean;
  readonly PREFER_MODRINTH_MIRROR?: boolean;
  readonly VITE_MOD_SEARCH_API_BASE?: string;
  readonly VITE_MOD_SEARCH_API_KEY?: string;
  readonly VITE_MOD_SEARCH_AUTH_MODE?: string;
  readonly VITE_MOD_SEARCH_AUTH_HEADER?: string;
  readonly VITE_MOD_SEARCH_AUTH_QUERY_PARAM?: string;
  readonly VITE_CF_EDGE_PROXY_BASE?: string;
  readonly VITE_CF_EDGE_PROXY_KEY?: string;
  readonly VITE_MOD_INDEX_URL?: string;
}

interface ImportMeta {
  readonly env: ImportMetaEnv;
}
