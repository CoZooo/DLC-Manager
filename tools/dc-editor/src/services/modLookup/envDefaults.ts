export interface ModLookupBuildEnvDefaults {
  backendBaseUrl: string;
  backendApiKey: string;
  backendAuthMode: string;
  backendAuthHeader: string;
  backendAuthQueryParam: string;
  edgeCfProxyBaseUrl: string;
  edgeCfProxyApiKey: string;
  externalIndexUrl: string;
}

export function getBuildEnvDefaults(): ModLookupBuildEnvDefaults {
  return {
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
