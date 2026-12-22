import { createSearchBackend } from "./core/searchBackend";
import type { ModSearchOrchestrator } from "./core/searchOrchestrator";
import {
  LookupSourceMode,
  ModResourceKind,
  SearchResponse,
  UnifiedModProject,
  VersionsQueryResult
} from "./core/types";
import type { FetchLike } from "./core/upstreamClients";
import { BUILTIN_ZH_DICTIONARY } from "./core/zhDictionary";
import {
  ZhModIndex,
  createZhModIndex,
  mergeDictionaryEntries
} from "./core/zhIndex";
import {
  DEFAULT_BACKEND_AUTH_HEADER,
  DEFAULT_BACKEND_AUTH_QUERY_PARAM,
  ModLookupEnvDefaults,
  ModLookupSettings,
  getDefaultModLookupSettings,
  loadModLookupSettings,
  normalizeBackendAuthMode,
  resetModLookupSettings,
  sanitizeHeaderName,
  sanitizeModLookupSettings,
  sanitizeQueryParamName,
  saveModLookupSettings
} from "./config";
import { loadExternalDictionaryEntries } from "./externalIndexCache";

export interface ModLookupClientStatus {
  hasBackend: boolean;
  backendActive: boolean;
  backendCoolingDown: boolean;
  cooldownRemainingSec: number;
  lastBackendError?: string;
  hasEdgeProxy: boolean;
  hasCustomCfKey: boolean;
  activeMode: LookupSourceMode;
  dictionarySize: number;
}

export interface ModLookupClientOptions {
  initialSettings?: Partial<ModLookupSettings>;
  envDefaults?: ModLookupEnvDefaults;
  fetchImpl?: FetchLike;
  nativeCurseForge?: boolean;
  localFirst?: boolean;
  enableMcimTranslate?: boolean;
  backendTimeoutMs?: number;
  cooldownMs?: number;
  persistSettings?: boolean;
  externalLoader?: (url: string) => Promise<ReturnType<typeof mergeDictionaryEntries>>;
}

export function applyBackendAuth(
  path: string,
  headers: Record<string, string>,
  settings: Pick<
    ModLookupSettings,
    "backendApiKey" | "backendAuthMode" | "backendAuthHeader" | "backendAuthQueryParam"
  >
): { path: string; headers: Record<string, string> } {
  const key = settings.backendApiKey.trim();
  const nextHeaders: Record<string, string> = { ...headers };
  if (!key) {
    return { path, headers: nextHeaders };
  }
  const mode = normalizeBackendAuthMode(settings.backendAuthMode);
  if (mode === "bearer") {
    nextHeaders["Authorization"] = /^Bearer\s+/i.test(key) ? key : `Bearer ${key}`;
    return { path, headers: nextHeaders };
  }
  if (mode === "custom-header") {
    const headerName = sanitizeHeaderName(settings.backendAuthHeader, DEFAULT_BACKEND_AUTH_HEADER);
    nextHeaders[headerName] = key;
    return { path, headers: nextHeaders };
  }
  if (mode === "query") {
    const param = sanitizeQueryParamName(settings.backendAuthQueryParam, DEFAULT_BACKEND_AUTH_QUERY_PARAM);
    const sep = path.includes("?") ? "&" : "?";
    return {
      path: `${path}${sep}${encodeURIComponent(param)}=${encodeURIComponent(key)}`,
      headers: nextHeaders
    };
  }
  nextHeaders["X-API-Key"] = key;
  return { path, headers: nextHeaders };
}

function formatSafeBackendBase(raw: string): string {
  const trimmed = raw.trim();
  if (!trimmed) {
    return "(unset)";
  }
  try {
    const parsed = new URL(trimmed);
    return `${parsed.origin}${parsed.pathname}`.replace(/\/+$/, "");
  } catch {
    return trimmed.split("?")[0].split("#")[0];
  }
}

function normalizeBaseUrl(raw: string): string {
  const trimmed = raw.trim();
  if (!trimmed || trimmed === "/") {
    return "";
  }
  return trimmed.replace(/\/+$/, "");
}

function isEdgeProxyConfigured(raw: string): boolean {
  return Boolean(raw.trim());
}

export class ModLookupClientService {
  private settings: ModLookupSettings;
  private readonly envDefaults: ModLookupEnvDefaults;
  private readonly fetchImpl: FetchLike;
  private readonly nativeCurseForge: boolean;
  private readonly localFirst: boolean;
  private readonly enableMcimTranslate: boolean;
  private readonly backendTimeoutMs: number;
  private readonly cooldownMs: number;
  private readonly persistSettings: boolean;
  private readonly externalLoader: (url: string) => Promise<ReturnType<typeof mergeDictionaryEntries>>;

  private backendCooldownUntil = 0;
  private lastBackendError: string | undefined;
  private lastActiveMode: LookupSourceMode;
  private zhIndex: ZhModIndex = createZhModIndex(BUILTIN_ZH_DICTIONARY);
  private loadedExternalUrl = "";
  private loadingExternalPromise: Promise<void> | null = null;
  private localOrchestrator: ModSearchOrchestrator | null = null;

  constructor(options: ModLookupClientOptions = {}) {
    this.envDefaults = options.envDefaults ?? {};
    this.settings = options.initialSettings
      ? sanitizeModLookupSettings({
          ...getDefaultModLookupSettings(this.envDefaults),
          ...options.initialSettings
        })
      : loadModLookupSettings(this.envDefaults);
    this.fetchImpl = options.fetchImpl ?? fetch;
    this.nativeCurseForge = options.nativeCurseForge ?? false;
    this.localFirst = options.localFirst ?? false;
    this.enableMcimTranslate = options.enableMcimTranslate ?? false;
    this.backendTimeoutMs = options.backendTimeoutMs ?? 10000;
    this.cooldownMs = options.cooldownMs ?? 90_000;
    this.persistSettings = options.persistSettings ?? true;
    this.externalLoader =
      options.externalLoader
      ?? ((url) => loadExternalDictionaryEntries(url, this.fetchImpl));
    this.lastActiveMode = this.inferDefaultMode();
  }

  private inferDefaultMode(): LookupSourceMode {
    if (this.nativeCurseForge || this.isBackendReady()) {
      return "backend";
    }
    if (this.settings.customCurseForgeApiKey.trim()) {
      return "local-custom-key";
    }
    if (isEdgeProxyConfigured(this.settings.edgeCfProxyBaseUrl)) {
      return "local-edge";
    }
    return "local-mcim";
  }

  getSettings(): ModLookupSettings {
    return { ...this.settings };
  }

  updateSettings(next: ModLookupSettings): ModLookupSettings {
    const sanitized = sanitizeModLookupSettings(next);
    this.settings = this.persistSettings ? saveModLookupSettings(sanitized) : sanitized;
    this.backendCooldownUntil = 0;
    this.lastBackendError = undefined;
    this.localOrchestrator = null;
    if (this.settings.externalIndexUrl !== this.loadedExternalUrl) {
      this.loadedExternalUrl = "";
      this.loadingExternalPromise = null;
      this.zhIndex = createZhModIndex(BUILTIN_ZH_DICTIONARY);
    }
    this.lastActiveMode = this.inferDefaultMode();
    return this.getSettings();
  }

  resetSettings(): ModLookupSettings {
    this.settings = this.persistSettings ? resetModLookupSettings(this.envDefaults) : this.settings;
    this.backendCooldownUntil = 0;
    this.lastBackendError = undefined;
    this.localOrchestrator = null;
    this.loadedExternalUrl = "";
    this.loadingExternalPromise = null;
    this.zhIndex = createZhModIndex(BUILTIN_ZH_DICTIONARY);
    this.lastActiveMode = this.inferDefaultMode();
    return this.getSettings();
  }

  retryPrimaryBackend(): void {
    this.backendCooldownUntil = 0;
    this.lastBackendError = undefined;
    this.lastActiveMode = this.inferDefaultMode();
  }

  getStatus(): ModLookupClientStatus {
    const now = Date.now();
    const hasBackend = this.nativeCurseForge || Boolean(this.settings.backendBaseUrl.trim());
    const backendCoolingDown = hasBackend && now < this.backendCooldownUntil;
    const cooldownRemainingSec = backendCoolingDown
      ? Math.max(1, Math.ceil((this.backendCooldownUntil - now) / 1000))
      : 0;
    return {
      hasBackend,
      backendActive: hasBackend && !backendCoolingDown,
      backendCoolingDown,
      cooldownRemainingSec,
      lastBackendError: this.lastBackendError,
      hasEdgeProxy: isEdgeProxyConfigured(this.settings.edgeCfProxyBaseUrl),
      hasCustomCfKey: Boolean(this.settings.customCurseForgeApiKey.trim()),
      activeMode: this.lastActiveMode,
      dictionarySize: this.zhIndex.size
    };
  }

  private isBackendReady(): boolean {
    return Boolean(this.settings.backendBaseUrl.trim()) && Date.now() >= this.backendCooldownUntil;
  }

  private tripBackendBreaker(error: unknown): void {
    this.backendCooldownUntil = Date.now() + this.cooldownMs;
    const reason = error instanceof Error ? error.message : String(error);
    this.lastBackendError = reason;
    this.lastActiveMode = this.inferDefaultMode();
    if (typeof console !== "undefined") {
      const safeBase = formatSafeBackendBase(this.settings.backendBaseUrl);
      console.warn(
        `[mod-lookup] Primary backend (${safeBase}) failed (${reason}); falling back to local mode for ${Math.round(this.cooldownMs / 1000)}s.`
      );
    }
  }

  private async ensureExternalIndexReady(): Promise<void> {
    const targetUrl = this.settings.externalIndexUrl.trim();
    if (!targetUrl || this.loadedExternalUrl === targetUrl) {
      return;
    }
    if (!this.loadingExternalPromise) {
      this.loadingExternalPromise = this.externalLoader(targetUrl)
        .then((extra) => {
          if (extra.length > 0) {
            this.zhIndex = createZhModIndex(mergeDictionaryEntries(BUILTIN_ZH_DICTIONARY, extra));
          }
          this.loadedExternalUrl = targetUrl;
        })
        .catch(() => {
          this.loadedExternalUrl = targetUrl;
        })
        .finally(() => {
          this.loadingExternalPromise = null;
        });
    }
    await this.loadingExternalPromise;
  }

  private getOrCreateLocalOrchestrator(): ModSearchOrchestrator {
    if (this.localOrchestrator) {
      return this.localOrchestrator;
    }

    this.localOrchestrator = createSearchBackend({
      fetchImpl: this.fetchImpl,
      preferModrinthMirror: this.settings.preferModrinthMirror,
      allowMcimFallback: this.settings.allowMcimCfFallback,
      enableMcimTranslate: this.enableMcimTranslate,
      nativeCurseForge: this.nativeCurseForge,
      curseforgeApiKey: this.settings.customCurseForgeApiKey,
      edgeBase: this.settings.edgeCfProxyBaseUrl,
      edgeKey: this.settings.edgeCfProxyApiKey,
      getZhIndex: () => this.zhIndex,
      sourceModeForClient: (client) => {
        if (client.transport === "direct") return this.nativeCurseForge ? "backend" : "local-custom-key";
        return client.transport === "edge-proxy" ? "local-edge" : "local-mcim";
      }
    });
    return this.localOrchestrator;
  }

  private async fetchBackendJson<T>(
    path: string,
    init: RequestInit = {},
    externalSignal?: AbortSignal
  ): Promise<T> {
    const base = normalizeBaseUrl(this.settings.backendBaseUrl);
    const controller = new AbortController();
    const onExternalAbort = () => controller.abort();
    if (externalSignal) {
      if (externalSignal.aborted) {
        throw new Error("Aborted");
      }
      externalSignal.addEventListener("abort", onExternalAbort, { once: true });
    }
    const timer = setTimeout(() => controller.abort(), this.backendTimeoutMs);
    try {
      const mergedHeaders: Record<string, string> = {};
      if (init.headers) {
        if (init.headers instanceof Headers) {
          init.headers.forEach((value, key) => {
            mergedHeaders[key] = value;
          });
        } else if (Array.isArray(init.headers)) {
          for (const [key, value] of init.headers) {
            mergedHeaders[key] = value;
          }
        } else {
          Object.assign(mergedHeaders, init.headers);
        }
      }
      const authed = applyBackendAuth(path, mergedHeaders, this.settings);

      const response = await this.fetchImpl(`${base}${authed.path}`, {
        ...init,
        headers: authed.headers,
        signal: controller.signal
      });
      if (!response.ok) {
        if (response.status === 401 || response.status === 403) {
          throw new Error(`Backend HTTP ${response.status} (API Key rejected)`);
        }
        throw new Error(`Backend HTTP ${response.status}`);
      }
      return (await response.json()) as T;
    } catch (error) {
      if (!externalSignal?.aborted && controller.signal.aborted) {
        throw new Error(`Backend timeout after ${this.backendTimeoutMs}ms`);
      }
      throw error;
    } finally {
      clearTimeout(timer);
      if (externalSignal) {
        externalSignal.removeEventListener("abort", onExternalAbort);
      }
    }
  }

  private async lookup<T>(
    signal: AbortSignal | undefined,
    local: (backend: ModSearchOrchestrator, failed: () => void) => Promise<T>,
    remote: () => Promise<T>
  ): Promise<T> {
    if (signal?.aborted) throw new DOMException("Aborted", "AbortError");
    const useRemote = this.isBackendReady();
    if (useRemote && !this.localFirst) {
      try {
        return await remote();
      } catch (error) {
        if (signal?.aborted) throw error;
        this.tripBackendBreaker(error);
      }
    }

    await this.ensureExternalIndexReady();
    if (signal?.aborted) throw new DOMException("Aborted", "AbortError");
    let failed = false;
    let result: T;
    try {
      result = await local(this.getOrCreateLocalOrchestrator(), () => { failed = true; });
    } catch (error) {
      if (!useRemote || !this.localFirst || signal?.aborted) throw error;
      return remote();
    }
    if (signal?.aborted) throw new DOMException("Aborted", "AbortError");
    if (failed && useRemote && this.localFirst) {
      try {
        return await remote() ?? result;
      } catch (error) {
        if (signal?.aborted) throw error;
      }
    }
    return result;
  }

  async search(
    query: string,
    kind: ModResourceKind = "all",
    limit = 12,
    signal?: AbortSignal
  ): Promise<SearchResponse> {
    const result = await this.lookup(signal, async (backend, failed) => {
      const response = await backend.search(query, kind, limit, signal);
      if (response.warnings.length) failed();
      return response;
    }, () => {
      const params = new URLSearchParams({ q: query, kind, limit: String(limit) });
      return this.fetchBackendJson<SearchResponse>(`/v1/search?${params}`, { method: "GET" }, signal);
    });
    this.lastActiveMode = result.source || "backend";
    return result;
  }

  private async resolveRemote(
    request: { project: UnifiedModProject } | { cfId?: string; mrId?: string },
    signal?: AbortSignal
  ): Promise<UnifiedModProject> {
    const response = await this.fetchBackendJson<{ project: UnifiedModProject; source?: LookupSourceMode }>(
      "/v1/resolve",
      {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(request)
      },
      signal
    );
    this.lastActiveMode = response.source || "backend";
    return response.project;
  }

  async resolveProjectPair(
    project: UnifiedModProject,
    signal?: AbortSignal
  ): Promise<UnifiedModProject> {
    if (project.curseforge && project.modrinth) return project;
    return this.lookup(signal, async (backend, failed) => {
      const result = await backend.resolveProjectPair(project, signal, failed);
      this.lastActiveMode = result.sourceMode;
      return result.project;
    }, () => this.resolveRemote({ project }, signal));
  }

  async resolveExistingIds(
    ids: { cfId?: string; mrId?: string },
    signal?: AbortSignal
  ): Promise<UnifiedModProject | null> {
    return this.lookup(signal, (backend, failed) => backend.resolveFromExistingIds(ids, signal, failed), async () => {
      try {
        return await this.resolveRemote(ids, signal);
      } catch (error) {
        if (error instanceof Error && error.message === "Backend HTTP 404") return null;
        throw error;
      }
    });
  }

  async fetchPairedVersions(
    project: UnifiedModProject,
    options: {
      gameVersion?: string;
      loader?: string;
      includePreRelease?: boolean;
      skipResolve?: boolean;
    } = {},
    signal?: AbortSignal
  ): Promise<VersionsQueryResult> {
    const result = await this.lookup(signal, async (backend, failed) => {
      const response = await backend.fetchPairedVersions(project, options, signal, failed);
      if (response.warnings.length) failed();
      return response;
    }, () => {
      const params = new URLSearchParams({
        kind: project.kind,
        slug: project.slug,
        title: project.title
      });
      if (project.curseforge?.id) {
        params.set("cfId", project.curseforge.id);
      }
      if (project.modrinth?.id) {
        params.set("mrId", project.modrinth.id);
      }
      if (options.gameVersion && options.gameVersion !== "all") {
        params.set("mcVersion", options.gameVersion);
      }
      if (options.loader && options.loader !== "all") {
        params.set("loader", options.loader);
      }
      if (options.includePreRelease === false) {
        params.set("includePreRelease", "false");
      }
      if (options.skipResolve) {
        params.set("skipResolve", "1");
      }
      return this.fetchBackendJson<VersionsQueryResult>(`/v1/versions?${params}`, { method: "GET" }, signal);
    });
    this.lastActiveMode = result.source || "backend";
    return result;
  }
}

export function createBrowserModLookupClient(envDefaults: ModLookupEnvDefaults = {}): ModLookupClientService {
  return new ModLookupClientService({ envDefaults });
}
