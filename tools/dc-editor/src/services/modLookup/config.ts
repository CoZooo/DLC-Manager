export const MOD_LOOKUP_SETTINGS_KEY = "dlc-manager-dc-editor-mod-lookup-settings-v1";
export const MOD_LOOKUP_ENV_PREF_KEY = "dlc-manager-dc-editor-mod-lookup-env-v1";

export interface ModLookupEnvPreference {
  gameVersion?: string;
  modLoader?: string;
}

export function loadPreferredMcEnvironment(): ModLookupEnvPreference {
  if (typeof window === "undefined") {
    return {};
  }
  try {
    const raw = window.localStorage.getItem(MOD_LOOKUP_ENV_PREF_KEY);
    if (!raw) {
      return {};
    }
    const parsed = JSON.parse(raw) as Partial<ModLookupEnvPreference>;
    const gameVersion =
      typeof parsed.gameVersion === "string" && parsed.gameVersion.trim() && parsed.gameVersion.trim() !== "all"
        ? parsed.gameVersion.trim()
        : undefined;
    const modLoader =
      typeof parsed.modLoader === "string" && parsed.modLoader.trim() && parsed.modLoader.trim() !== "all"
        ? parsed.modLoader.trim().toLowerCase()
        : undefined;
    return { gameVersion, modLoader };
  } catch {
    return {};
  }
}

export function savePreferredMcEnvironment(next: ModLookupEnvPreference): ModLookupEnvPreference {
  const prev = loadPreferredMcEnvironment();
  const gameVersion =
    next.gameVersion !== undefined
      ? (next.gameVersion.trim() && next.gameVersion.trim() !== "all" ? next.gameVersion.trim() : prev.gameVersion)
      : prev.gameVersion;
  const modLoader =
    next.modLoader !== undefined
      ? (next.modLoader.trim() && next.modLoader.trim() !== "all" ? next.modLoader.trim().toLowerCase() : prev.modLoader)
      : prev.modLoader;
  const merged: ModLookupEnvPreference = {
    ...(gameVersion ? { gameVersion } : {}),
    ...(modLoader ? { modLoader } : {})
  };
  if (typeof window !== "undefined") {
    try {
      window.localStorage.setItem(MOD_LOOKUP_ENV_PREF_KEY, JSON.stringify(merged));
    } catch {
      // Ignore storage quota errors
    }
  }
  return merged;
}

export type BackendAuthMode = "x-api-key" | "bearer" | "custom-header" | "query";

export const DEFAULT_BACKEND_AUTH_MODE: BackendAuthMode = "x-api-key";
export const DEFAULT_BACKEND_AUTH_HEADER = "X-API-Key";
export const DEFAULT_BACKEND_AUTH_QUERY_PARAM = "api_key";

const HEADER_NAME_PATTERN = /^[!#$%&'*+\-.^_`|~0-9A-Za-z]+$/;
const QUERY_PARAM_PATTERN = /^[^\s\u0000-\u001f]+$/;

export function sanitizeHeaderName(raw?: string, fallback = DEFAULT_BACKEND_AUTH_HEADER): string {
  const trimmed = (raw || "").trim();
  if (trimmed && HEADER_NAME_PATTERN.test(trimmed)) {
    return trimmed;
  }
  return fallback;
}

export function sanitizeQueryParamName(raw?: string, fallback = DEFAULT_BACKEND_AUTH_QUERY_PARAM): string {
  const trimmed = (raw || "").trim();
  if (trimmed && QUERY_PARAM_PATTERN.test(trimmed)) {
    return trimmed;
  }
  return fallback;
}

export function normalizeBackendAuthMode(
  raw?: string,
  headerHint?: string,
  queryHint?: string
): BackendAuthMode {
  const normalized = (raw || "").trim().toLowerCase();
  if (normalized === "x-api-key" || normalized === "x_api_key" || normalized === "api-key") {
    return "x-api-key";
  }
  if (normalized === "bearer" || normalized === "authorization" || normalized === "auth") {
    return "bearer";
  }
  if (
    normalized === "custom-header"
    || normalized === "custom_header"
    || normalized === "header"
    || normalized === "custom"
  ) {
    return "custom-header";
  }
  if (normalized === "query" || normalized === "query-param" || normalized === "query_param") {
    return "query";
  }
  const trimmedHeader = (headerHint || "").trim();
  if (trimmedHeader && trimmedHeader.toLowerCase() !== DEFAULT_BACKEND_AUTH_HEADER.toLowerCase()) {
    return "custom-header";
  }
  if ((queryHint || "").trim()) {
    return "query";
  }
  return DEFAULT_BACKEND_AUTH_MODE;
}

export interface ModLookupSettings {
  backendBaseUrl: string;
  backendApiKey: string;
  backendAuthMode: BackendAuthMode;
  backendAuthHeader: string;
  backendAuthQueryParam: string;
  edgeCfProxyBaseUrl: string;
  edgeCfProxyApiKey: string;
  externalIndexUrl: string;
  customCurseForgeApiKey: string;
  preferModrinthMirror: boolean;
  allowMcimCfFallback: boolean;
}

export interface ModLookupEnvDefaults {
  nativeCurseForge?: boolean;
  allowMcimCfFallback?: boolean;
  enableMcimTranslate?: boolean;
  preferModrinthMirror?: boolean;
  backendBaseUrl?: string;
  backendApiKey?: string;
  backendAuthMode?: string;
  backendAuthHeader?: string;
  backendAuthQueryParam?: string;
  edgeCfProxyBaseUrl?: string;
  edgeCfProxyApiKey?: string;
  externalIndexUrl?: string;
}

export function sanitizeModLookupSettings(next: ModLookupSettings): ModLookupSettings {
  const backendAuthHeader = sanitizeHeaderName(next.backendAuthHeader, DEFAULT_BACKEND_AUTH_HEADER);
  const backendAuthQueryParam = sanitizeQueryParamName(next.backendAuthQueryParam, DEFAULT_BACKEND_AUTH_QUERY_PARAM);
  return {
    backendBaseUrl: next.backendBaseUrl.trim(),
    backendApiKey: next.backendApiKey.trim(),
    backendAuthMode: normalizeBackendAuthMode(next.backendAuthMode, backendAuthHeader, backendAuthQueryParam),
    backendAuthHeader,
    backendAuthQueryParam,
    edgeCfProxyBaseUrl: next.edgeCfProxyBaseUrl.trim(),
    edgeCfProxyApiKey: next.edgeCfProxyApiKey.trim(),
    externalIndexUrl: next.externalIndexUrl.trim(),
    customCurseForgeApiKey: next.customCurseForgeApiKey.trim(),
    preferModrinthMirror: Boolean(next.preferModrinthMirror),
    allowMcimCfFallback: Boolean(next.allowMcimCfFallback)
  };
}

export function getDefaultModLookupSettings(envDefaults: ModLookupEnvDefaults = {}): ModLookupSettings {
  return {
    backendBaseUrl: (envDefaults.backendBaseUrl || "").trim(),
    backendApiKey: (envDefaults.backendApiKey || "").trim(),
    backendAuthMode: normalizeBackendAuthMode(
      envDefaults.backendAuthMode,
      envDefaults.backendAuthHeader,
      envDefaults.backendAuthQueryParam
    ),
    backendAuthHeader: sanitizeHeaderName(envDefaults.backendAuthHeader, DEFAULT_BACKEND_AUTH_HEADER),
    backendAuthQueryParam: sanitizeQueryParamName(envDefaults.backendAuthQueryParam, DEFAULT_BACKEND_AUTH_QUERY_PARAM),
    edgeCfProxyBaseUrl: (envDefaults.edgeCfProxyBaseUrl || "").trim(),
    edgeCfProxyApiKey: (envDefaults.edgeCfProxyApiKey || "").trim(),
    externalIndexUrl: (envDefaults.externalIndexUrl || "").trim(),
    customCurseForgeApiKey: "",
    preferModrinthMirror: envDefaults.preferModrinthMirror ?? false,
    allowMcimCfFallback: envDefaults.allowMcimCfFallback ?? true
  };
}

export function loadModLookupSettings(envDefaults: ModLookupEnvDefaults = {}): ModLookupSettings {
  const defaults = getDefaultModLookupSettings(envDefaults);
  if (typeof window === "undefined") {
    return defaults;
  }
  try {
    const raw = window.localStorage.getItem(MOD_LOOKUP_SETTINGS_KEY);
    if (!raw) {
      return defaults;
    }
    const parsed = JSON.parse(raw) as Partial<ModLookupSettings>;
    const backendAuthHeader =
      typeof parsed.backendAuthHeader === "string" && parsed.backendAuthHeader.trim()
        ? sanitizeHeaderName(parsed.backendAuthHeader, defaults.backendAuthHeader)
        : defaults.backendAuthHeader;
    const backendAuthQueryParam =
      typeof parsed.backendAuthQueryParam === "string" && parsed.backendAuthQueryParam.trim()
        ? sanitizeQueryParamName(parsed.backendAuthQueryParam, defaults.backendAuthQueryParam)
        : defaults.backendAuthQueryParam;
    const backendAuthMode =
      typeof parsed.backendAuthMode === "string" && parsed.backendAuthMode.trim()
        ? normalizeBackendAuthMode(parsed.backendAuthMode, backendAuthHeader, backendAuthQueryParam)
        : defaults.backendAuthMode;
    return {
      backendBaseUrl: typeof parsed.backendBaseUrl === "string" ? parsed.backendBaseUrl.trim() : defaults.backendBaseUrl,
      backendApiKey: typeof parsed.backendApiKey === "string" ? parsed.backendApiKey.trim() : defaults.backendApiKey,
      backendAuthMode,
      backendAuthHeader,
      backendAuthQueryParam,
      edgeCfProxyBaseUrl: typeof parsed.edgeCfProxyBaseUrl === "string" ? parsed.edgeCfProxyBaseUrl.trim() : defaults.edgeCfProxyBaseUrl,
      edgeCfProxyApiKey: typeof parsed.edgeCfProxyApiKey === "string" ? parsed.edgeCfProxyApiKey.trim() : defaults.edgeCfProxyApiKey,
      externalIndexUrl: typeof parsed.externalIndexUrl === "string" ? parsed.externalIndexUrl.trim() : defaults.externalIndexUrl,
      customCurseForgeApiKey: typeof parsed.customCurseForgeApiKey === "string" ? parsed.customCurseForgeApiKey.trim() : "",
      preferModrinthMirror: typeof parsed.preferModrinthMirror === "boolean" ? parsed.preferModrinthMirror : defaults.preferModrinthMirror,
      allowMcimCfFallback: typeof parsed.allowMcimCfFallback === "boolean" ? parsed.allowMcimCfFallback : defaults.allowMcimCfFallback
    };
  } catch {
    return defaults;
  }
}

export function saveModLookupSettings(next: ModLookupSettings): ModLookupSettings {
  const sanitized = sanitizeModLookupSettings(next);
  if (typeof window !== "undefined") {
    try {
      window.localStorage.setItem(MOD_LOOKUP_SETTINGS_KEY, JSON.stringify(sanitized));
    } catch {
      // Ignore storage quota errors
    }
  }
  return sanitized;
}

export function resetModLookupSettings(envDefaults: ModLookupEnvDefaults = {}): ModLookupSettings {
  if (typeof window !== "undefined") {
    try {
      window.localStorage.removeItem(MOD_LOOKUP_SETTINGS_KEY);
    } catch {
      // Ignore
    }
  }
  return getDefaultModLookupSettings(envDefaults);
}
