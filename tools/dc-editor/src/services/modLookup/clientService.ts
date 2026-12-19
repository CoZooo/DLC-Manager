import { ModSearchOrchestrator } from "./core/searchOrchestrator";
import {
  LookupSourceMode,
  ModResourceKind,
  SearchResponse,
  UnifiedModProject,
  VersionsQueryResult
} from "./core/types";
import {
  CurseForgeClient,
  FetchLike,
  ModrinthClient
} from "./core/upstreamClients";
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

function isAbortError(_error: unknown, externalSignal?: AbortSignal): boolean {
  return Boolean(externalSignal?.aborted);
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
  private readonly backendTimeoutMs: number;
  private readonly cooldownMs: number;
  private readonly persistSettings: boolean;
  private readonly externalLoader: (url: string) => Promise<ReturnType<typeof mergeDictionaryEntries>>;

  private backendCooldownUntil = 0;
  private lastBackendError: string | undefined;
  private lastActiveMode: LookupSourceMode;
  private loggedMissingBackend = false;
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
    this.backendTimeoutMs = options.backendTimeoutMs ?? 10000;
    this.cooldownMs = options.cooldownMs ?? 90_000;
    this.persistSettings = options.persistSettings ?? true;
    this.externalLoader =
      options.externalLoader
      ?? ((url) => loadExternalDictionaryEntries(url, this.fetchImpl));
    this.lastActiveMode = this.inferDefaultMode();
  }

  private inferDefaultMode(): LookupSourceMode {
    if (this.settings.backendBaseUrl.trim() && Date.now() >= this.backendCooldownUntil) {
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
    const hasBackend = Boolean(this.settings.backendBaseUrl.trim());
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

    const mrBaseUrls = this.settings.preferModrinthMirror
      ? ["https://mod.mcimirror.top/modrinth/v2", "https://api.modrinth.com/v2"]
      : ["https://api.modrinth.com/v2", "https://mod.mcimirror.top/modrinth/v2"];

    const modrinth = new ModrinthClient({
      baseUrls: mrBaseUrls,
      fetchImpl: this.fetchImpl
    });

    const curseforgeClients: CurseForgeClient[] = [];
    if (this.settings.customCurseForgeApiKey.trim()) {
      curseforgeClients.push(
        new CurseForgeClient({
          transport: "direct",
          apiKey: this.settings.customCurseForgeApiKey.trim(),
          fetchImpl: this.fetchImpl
        })
      );
    }
    if (isEdgeProxyConfigured(this.settings.edgeCfProxyBaseUrl)) {
      curseforgeClients.push(
        new CurseForgeClient({
          transport: "edge-proxy",
          baseUrl: this.settings.edgeCfProxyBaseUrl.trim(),
          apiKey: this.settings.edgeCfProxyApiKey.trim() || undefined,
          fetchImpl: this.fetchImpl
        })
      );
    }
    if (curseforgeClients.length === 0 || this.settings.allowMcimCfFallback) {
      curseforgeClients.push(
        new CurseForgeClient({
          transport: "mcim",
          fetchImpl: this.fetchImpl
        })
      );
    }

    const sourceModeForClient = (client: CurseForgeClient): LookupSourceMode => {
      if (client.transport === "direct") {
        return "local-custom-key";
      }
      if (client.transport === "edge-proxy") {
        return "local-edge";
      }
      return "local-mcim";
    };

    const defaultSourceMode: LookupSourceMode = curseforgeClients.length > 0
      ? sourceModeForClient(curseforgeClients[0])
      : "local-mcim";

    this.localOrchestrator = new ModSearchOrchestrator({
      modrinth,
      curseforgeClients,
      getZhIndex: () => this.zhIndex,
      sourceModeForClient,
      defaultSourceMode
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

  async search(
    query: string,
    kind: ModResourceKind = "all",
    limit = 12,
    signal?: AbortSignal
  ): Promise<SearchResponse> {
    if (!this.settings.backendBaseUrl.trim() && !this.loggedMissingBackend) {
      this.loggedMissingBackend = true;
      if (typeof console !== "undefined") {
        console.info("[mod-lookup] VITE_MOD_SEARCH_API_BASE is not set; using local lookup mode.");
      }
    }
    if (this.isBackendReady()) {
      try {
        const params = new URLSearchParams({
          q: query,
          kind,
          limit: String(limit)
        });
        const res = await this.fetchBackendJson<SearchResponse>(
          `/v1/search?${params.toString()}`,
          { method: "GET" },
          signal
        );
        this.lastActiveMode = res.source || "backend";
        return res;
      } catch (error) {
        if (isAbortError(error, signal)) {
          throw error;
        }
        this.tripBackendBreaker(error);
      }
    }

    await this.ensureExternalIndexReady();
    const orchestrator = this.getOrCreateLocalOrchestrator();
    const res = await orchestrator.search(query, kind, limit, signal);
    this.lastActiveMode = res.source;
    return res;
  }

  async resolveProjectPair(
    project: UnifiedModProject,
    signal?: AbortSignal
  ): Promise<UnifiedModProject> {
    if (project.curseforge && project.modrinth) {
      return project;
    }
    if (this.isBackendReady()) {
      try {
        const res = await this.fetchBackendJson<{ project: UnifiedModProject; source?: LookupSourceMode }>(
          "/v1/resolve",
          {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ project })
          },
          signal
        );
        this.lastActiveMode = res.source || "backend";
        return res.project;
      } catch (error) {
        if (isAbortError(error, signal)) {
          throw error;
        }
        this.tripBackendBreaker(error);
      }
    }

    await this.ensureExternalIndexReady();
    const orchestrator = this.getOrCreateLocalOrchestrator();
    const res = await orchestrator.resolveProjectPair(project, signal);
    this.lastActiveMode = res.sourceMode;
    return res.project;
  }

  async resolveExistingIds(
    ids: { cfId?: string; mrId?: string },
    signal?: AbortSignal
  ): Promise<UnifiedModProject | null> {
    if (this.isBackendReady()) {
      try {
        const res = await this.fetchBackendJson<{ project: UnifiedModProject; source?: LookupSourceMode }>(
          "/v1/resolve",
          {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify(ids)
          },
          signal
        );
        this.lastActiveMode = res.source || "backend";
        return res.project;
      } catch (error) {
        if (isAbortError(error, signal)) {
          throw error;
        }
        if (!(error instanceof Error && error.message === "Backend HTTP 404")) {
          this.tripBackendBreaker(error);
        } else {
          return null;
        }
      }
    }

    await this.ensureExternalIndexReady();
    const orchestrator = this.getOrCreateLocalOrchestrator();
    return orchestrator.resolveFromExistingIds(ids, signal);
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
    if (this.isBackendReady()) {
      try {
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
        const res = await this.fetchBackendJson<VersionsQueryResult>(
          `/v1/versions?${params.toString()}`,
          { method: "GET" },
          signal
        );
        this.lastActiveMode = res.source || "backend";
        return res;
      } catch (error) {
        if (isAbortError(error, signal)) {
          throw error;
        }
        this.tripBackendBreaker(error);
      }
    }

    await this.ensureExternalIndexReady();
    const orchestrator = this.getOrCreateLocalOrchestrator();
    const res = await orchestrator.fetchPairedVersions(project, options, signal);
    this.lastActiveMode = res.source;
    return res;
  }
}

export function createBrowserModLookupClient(envDefaults: ModLookupEnvDefaults = {}): ModLookupClientService {
  return new ModLookupClientService({ envDefaults });
}
