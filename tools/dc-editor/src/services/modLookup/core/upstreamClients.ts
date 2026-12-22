import {
  CF_CLASS_ID_BY_KIND,
  CF_MOD_LOADER_BY_TYPE,
  extractCfGameVersionsAndLoaders,
  loaderToCfType,
  mapCfClassIdToKind,
  normalizeLoader
} from "./crossPlatformMatcher";
import {
  ConcreteResourceKind,
  CurseForgeFileInfo,
  CurseForgeLatestFileIndex,
  CurseForgeModSummary,
  ModResourceKind,
  ModrinthProjectSummary,
  ModrinthVersionFile,
  ModrinthVersionInfo,
  ReleaseChannel
} from "./types";

export type FetchLike = typeof fetch;

export class UpstreamHttpError extends Error {
  constructor(
    public readonly status: number,
    public readonly url: string,
    message?: string
  ) {
    super(message || `HTTP ${status} for ${url}`);
    this.name = "UpstreamHttpError";
  }
}

async function fetchJsonWithTimeout<T>(
  fetchImpl: FetchLike,
  url: string,
  init: RequestInit,
  timeoutMs: number
): Promise<T> {
  const controller = new AbortController();
  const externalSignal = init.signal;
  const onExternalAbort = () => controller.abort();
  if (externalSignal) {
    if (externalSignal.aborted) {
      throw new Error("Aborted");
    }
    externalSignal.addEventListener("abort", onExternalAbort, { once: true });
  }
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const response = await fetchImpl(url, {
      ...init,
      signal: controller.signal
    });
    if (!response.ok) {
      throw new UpstreamHttpError(response.status, url);
    }
    return (await response.json()) as T;
  } finally {
    clearTimeout(timer);
    if (externalSignal) {
      externalSignal.removeEventListener("abort", onExternalAbort);
    }
  }
}

function mapModrinthProjectType(raw: string | undefined): ConcreteResourceKind {
  if (raw === "resourcepack") {
    return "resourcepack";
  }
  if (raw === "datapack") {
    return "datapack";
  }
  if (raw === "shader") {
    return "shader";
  }
  return "mod";
}

function mapModrinthReleaseChannel(raw: string | undefined): ReleaseChannel {
  if (raw === "beta") {
    return "beta";
  }
  if (raw === "alpha") {
    return "alpha";
  }
  return "release";
}

function parseModrinthVersionObject(raw: Record<string, unknown>): ModrinthVersionInfo | null {
  const id = typeof raw.id === "string" ? raw.id : "";
  const projectId = typeof raw.project_id === "string" ? raw.project_id : "";
  if (!id || !projectId) {
    return null;
  }
  const rawFiles = Array.isArray(raw.files) ? raw.files : [];
  const files: ModrinthVersionFile[] = rawFiles
    .filter((f): f is Record<string, unknown> => Boolean(f && typeof f === "object"))
    .map((f) => {
      const hashes = (f.hashes && typeof f.hashes === "object" ? f.hashes : {}) as Record<string, unknown>;
      return {
        url: typeof f.url === "string" ? f.url : "",
        filename: typeof f.filename === "string" ? f.filename : "",
        primary: Boolean(f.primary),
        size: typeof f.size === "number" ? f.size : 0,
        sha1: typeof hashes.sha1 === "string" ? hashes.sha1.toLowerCase() : undefined,
        sha512: typeof hashes.sha512 === "string" ? hashes.sha512.toLowerCase() : undefined
      };
    });
  const primaryFile = files.find((f) => f.primary) || files[0];
  const gameVersions = Array.isArray(raw.game_versions)
    ? raw.game_versions.filter((v): v is string => typeof v === "string")
    : [];
  const loaders = Array.isArray(raw.loaders)
    ? raw.loaders
        .filter((v): v is string => typeof v === "string")
        .map((v) => normalizeLoader(v) || v.toLowerCase())
    : [];

  return {
    id,
    projectId,
    name: typeof raw.name === "string" ? raw.name : "",
    versionNumber: typeof raw.version_number === "string" ? raw.version_number : "",
    versionType: mapModrinthReleaseChannel(typeof raw.version_type === "string" ? raw.version_type : undefined),
    datePublished: typeof raw.date_published === "string" ? raw.date_published : "",
    gameVersions,
    loaders: Array.from(new Set(loaders)),
    files,
    primaryFile,
    sha1: primaryFile?.sha1
  };
}

export function parseCurseForgeFileObject(raw: Record<string, unknown>): CurseForgeFileInfo | null {
  const idRaw = raw.id;
  const id = typeof idRaw === "number" || typeof idRaw === "string" ? String(idRaw) : "";
  if (!id) {
    return null;
  }
  const rawHashes = Array.isArray(raw.hashes) ? raw.hashes : [];
  let sha1: string | undefined;
  for (const h of rawHashes) {
    if (h && typeof h === "object") {
      const rec = h as Record<string, unknown>;
      if (rec.algo === 1 && typeof rec.value === "string" && rec.value.trim()) {
        sha1 = rec.value.trim().toLowerCase();
        break;
      }
    }
  }
  const rawGameVersions = Array.isArray(raw.gameVersions)
    ? raw.gameVersions.filter((v): v is string => typeof v === "string")
    : [];
  const extracted = extractCfGameVersionsAndLoaders(rawGameVersions);
  const directLoaders = Array.isArray(raw.loaders)
    ? raw.loaders
        .filter((v): v is string => typeof v === "string")
        .map((v) => normalizeLoader(v) || v.toLowerCase())
    : [];
  const loaders = Array.from(new Set([...extracted.loaders, ...directLoaders]));
  const gameVersions = Array.isArray(raw.parsedGameVersions)
    ? raw.parsedGameVersions.filter((v): v is string => typeof v === "string")
    : extracted.gameVersions;

  return {
    id,
    displayName: typeof raw.displayName === "string" ? raw.displayName : "",
    fileName: typeof raw.fileName === "string" ? raw.fileName : "",
    fileDate: typeof raw.fileDate === "string" ? raw.fileDate : "",
    releaseType: typeof raw.releaseType === "number" ? raw.releaseType : 1,
    downloadUrl: typeof raw.downloadUrl === "string" || raw.downloadUrl === null ? raw.downloadUrl : undefined,
    fileLength: typeof raw.fileLength === "number" ? raw.fileLength : undefined,
    gameVersions,
    loaders,
    sha1
  };
}

export function parseCurseForgeModObject(raw: Record<string, unknown>): CurseForgeModSummary | null {
  const idRaw = raw.id;
  const id = typeof idRaw === "number" || typeof idRaw === "string" ? String(idRaw) : "";
  if (!id) {
    return null;
  }
  const classId = typeof raw.classId === "number" ? raw.classId : 6;
  const links = (raw.links && typeof raw.links === "object" ? raw.links : {}) as Record<string, unknown>;
  const logo = (raw.logo && typeof raw.logo === "object" ? raw.logo : {}) as Record<string, unknown>;
  const rawAuthors = Array.isArray(raw.authors) ? raw.authors : [];
  const authors = rawAuthors
    .filter((a): a is Record<string, unknown> => Boolean(a && typeof a === "object"))
    .map((a) => (typeof a.name === "string" ? a.name.trim() : ""))
    .filter(Boolean);

  const rawLatestFiles = Array.isArray(raw.latestFiles) ? raw.latestFiles : [];
  const latestFiles = rawLatestFiles
    .filter((f): f is Record<string, unknown> => Boolean(f && typeof f === "object"))
    .map(parseCurseForgeFileObject)
    .filter((f): f is CurseForgeFileInfo => Boolean(f));

  const rawIndexes = Array.isArray(raw.latestFilesIndexes) ? raw.latestFilesIndexes : [];
  const latestFilesIndexes: CurseForgeLatestFileIndex[] = rawIndexes
    .filter((item): item is Record<string, unknown> => Boolean(item && typeof item === "object"))
    .map((item) => ({
      gameVersion: typeof item.gameVersion === "string" ? item.gameVersion : "",
      fileId: typeof item.fileId === "number" ? item.fileId : 0,
      filename: typeof item.filename === "string" ? item.filename : "",
      releaseType: typeof item.releaseType === "number" ? item.releaseType : 1,
      modLoader: typeof item.modLoader === "number" ? item.modLoader : undefined
    }))
    .filter((item) => Boolean(item.gameVersion));

  return {
    id,
    slug: typeof raw.slug === "string" ? raw.slug : "",
    name: typeof raw.name === "string" ? raw.name : "",
    summary: typeof raw.summary === "string" ? raw.summary : "",
    classId,
    kind: mapCfClassIdToKind(classId),
    downloadCount: typeof raw.downloadCount === "number" ? raw.downloadCount : 0,
    iconUrl: typeof logo.thumbnailUrl === "string"
      ? logo.thumbnailUrl
      : typeof logo.url === "string"
        ? logo.url
        : undefined,
    authors,
    websiteUrl: typeof links.websiteUrl === "string" ? links.websiteUrl : undefined,
    sourceUrl: typeof links.sourceUrl === "string" ? links.sourceUrl : undefined,
    issuesUrl: typeof links.issuesUrl === "string" ? links.issuesUrl : undefined,
    wikiUrl: typeof links.wikiUrl === "string" ? links.wikiUrl : undefined,
    latestFiles,
    latestFilesIndexes
  };
}

export interface ModrinthClientOptions {
  baseUrls?: string[];
  timeoutMs?: number;
  userAgent?: string;
  fetchImpl?: FetchLike;
}

export class ModrinthClient {
  private readonly baseUrls: string[];
  private readonly timeoutMs: number;
  private readonly userAgent?: string;
  private readonly fetchImpl: FetchLike;

  constructor(options: ModrinthClientOptions = {}) {
    this.baseUrls = (options.baseUrls && options.baseUrls.length > 0
      ? options.baseUrls
      : ["https://api.modrinth.com/v2", "https://mod.mcimirror.top/modrinth/v2"]
    ).map((u) => u.replace(/\/+$/, ""));
    this.timeoutMs = options.timeoutMs ?? 8000;
    this.userAgent = options.userAgent;
    this.fetchImpl = options.fetchImpl ?? fetch;
  }

  private headers(extra?: Record<string, string>): Record<string, string> {
    return {
      ...(this.userAgent ? { "User-Agent": this.userAgent } : {}),
      ...(extra || {})
    };
  }

  private async requestJson<T>(
    path: string,
    init: RequestInit = {},
    timeoutOverrideMs?: number
  ): Promise<T> {
    let lastError: unknown;
    for (const base of this.baseUrls) {
      try {
        return await fetchJsonWithTimeout<T>(
          this.fetchImpl,
          `${base}${path}`,
          {
            ...init,
            headers: {
              ...this.headers(),
              ...((init.headers as Record<string, string> | undefined) || {})
            }
          },
          timeoutOverrideMs ?? this.timeoutMs
        );
      } catch (error) {
        if (error instanceof UpstreamHttpError && error.status === 404) {
          throw error;
        }
        if (init.signal?.aborted) {
          throw error;
        }
        lastError = error;
      }
    }
    throw lastError instanceof Error ? lastError : new Error("Modrinth request failed");
  }

  async search(
    query: string,
    options: { kind?: ModResourceKind; limit?: number } = {},
    signal?: AbortSignal
  ): Promise<ModrinthProjectSummary[]> {
    const limit = Math.min(Math.max(options.limit ?? 20, 1), 50);
    const kind = options.kind ?? "all";
    const facets: string[][] =
      kind === "all"
        ? [["project_type:mod", "project_type:resourcepack", "project_type:datapack", "project_type:shader"]]
        : [[`project_type:${kind}`]];

    const params = new URLSearchParams({
      query,
      limit: String(limit),
      facets: JSON.stringify(facets)
    });
    const data = await this.requestJson<{ hits?: Array<Record<string, unknown>> }>(
      `/search?${params.toString()}`,
      { method: "GET", signal }
    );
    const hits = Array.isArray(data.hits) ? data.hits : [];
    const results: ModrinthProjectSummary[] = [];
    for (const hit of hits) {
      const id = typeof hit.project_id === "string" ? hit.project_id : "";
      if (!id) {
        continue;
      }
      const categories = Array.isArray(hit.categories)
        ? hit.categories.filter((c): c is string => typeof c === "string")
        : [];
      const loaders = Array.from(
        new Set(categories.map((c) => normalizeLoader(c)).filter((l): l is string => Boolean(l)))
      );
      const versions = Array.isArray(hit.versions)
        ? hit.versions.filter((v): v is string => typeof v === "string")
        : [];
      const projectType = mapModrinthProjectType(typeof hit.project_type === "string" ? hit.project_type : undefined);
      const slug = typeof hit.slug === "string" ? hit.slug : id;
      results.push({
        id,
        slug,
        title: typeof hit.title === "string" ? hit.title : slug,
        description: typeof hit.description === "string" ? hit.description : "",
        projectType,
        downloads: typeof hit.downloads === "number" ? hit.downloads : 0,
        iconUrl: typeof hit.icon_url === "string" ? hit.icon_url : undefined,
        authors: typeof hit.author === "string" && hit.author.trim() ? [hit.author.trim()] : [],
        websiteUrl: `https://modrinth.com/${projectType}/${slug}`,
        gameVersions: versions,
        loaders
      });
    }
    return results;
  }

  async getProject(idOrSlug: string, signal?: AbortSignal): Promise<ModrinthProjectSummary | null> {
    const encoded = encodeURIComponent(idOrSlug.trim());
    try {
      const raw = await this.requestJson<Record<string, unknown>>(
        `/project/${encoded}`,
        { method: "GET", signal }
      );
      const id = typeof raw.id === "string" ? raw.id : "";
      if (!id) {
        return null;
      }
      const slug = typeof raw.slug === "string" ? raw.slug : id;
      const projectType = mapModrinthProjectType(typeof raw.project_type === "string" ? raw.project_type : undefined);
      const loaders = Array.isArray(raw.loaders)
        ? Array.from(
            new Set(
              raw.loaders
                .filter((l): l is string => typeof l === "string")
                .map((l) => normalizeLoader(l) || l.toLowerCase())
            )
          )
        : [];
      const gameVersions = Array.isArray(raw.game_versions)
        ? raw.game_versions.filter((v): v is string => typeof v === "string")
        : [];
      return {
        id,
        slug,
        title: typeof raw.title === "string" ? raw.title : slug,
        description: typeof raw.description === "string" ? raw.description : "",
        projectType,
        downloads: typeof raw.downloads === "number" ? raw.downloads : 0,
        iconUrl: typeof raw.icon_url === "string" ? raw.icon_url : undefined,
        authors: [],
        websiteUrl: `https://modrinth.com/${projectType}/${slug}`,
        sourceUrl: typeof raw.source_url === "string" ? raw.source_url : undefined,
        issuesUrl: typeof raw.issues_url === "string" ? raw.issues_url : undefined,
        wikiUrl: typeof raw.wiki_url === "string" ? raw.wiki_url : undefined,
        gameVersions,
        loaders
      };
    } catch (error) {
      if (error instanceof UpstreamHttpError && error.status === 404) {
        return null;
      }
      throw error;
    }
  }

  async getProjectVersions(idOrSlug: string, signal?: AbortSignal): Promise<ModrinthVersionInfo[]> {
    const encoded = encodeURIComponent(idOrSlug.trim());
    try {
      const rawList = await this.requestJson<Array<Record<string, unknown>>>(
        `/project/${encoded}/version`,
        { method: "GET", signal }
      );
      if (!Array.isArray(rawList)) {
        return [];
      }
      const parsed = rawList
        .map(parseModrinthVersionObject)
        .filter((v): v is ModrinthVersionInfo => Boolean(v));
      parsed.sort((a, b) => Date.parse(b.datePublished) - Date.parse(a.datePublished));
      return parsed;
    } catch (error) {
      if (error instanceof UpstreamHttpError && error.status === 404) {
        return [];
      }
      throw error;
    }
  }

  async lookupVersionsBySha1(
    sha1Hashes: string[],
    signal?: AbortSignal
  ): Promise<Record<string, ModrinthVersionInfo>> {
    const cleanHashes = Array.from(
      new Set(
        sha1Hashes
          .map((h) => h.trim().toLowerCase())
          .filter((h) => /^[a-f0-9]{40}$/.test(h))
      )
    );
    if (cleanHashes.length === 0) {
      return {};
    }
    const result: Record<string, ModrinthVersionInfo> = {};
    for (let i = 0; i < cleanHashes.length; i += 50) {
      const batch = cleanHashes.slice(i, i + 50);
      const payload = await this.requestJson<Record<string, Record<string, unknown>>>(
        "/version_files",
        {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ hashes: batch, algorithm: "sha1" }),
          signal
        }
      );
      if (payload && typeof payload === "object") {
        for (const [hash, rawVersion] of Object.entries(payload)) {
          if (rawVersion && typeof rawVersion === "object") {
            const parsed = parseModrinthVersionObject(rawVersion);
            if (parsed) {
              result[hash.toLowerCase()] = parsed;
            }
          }
        }
      }
    }
    return result;
  }
}

export interface CurseForgeClientOptions {
  transport: "direct" | "edge-proxy" | "mcim";
  baseUrl?: string;
  apiKey?: string;
  timeoutMs?: number;
  fetchImpl?: FetchLike;
}

export class CurseForgeClient {
  readonly transport: "direct" | "edge-proxy" | "mcim";
  private readonly baseUrl: string;
  private readonly apiKey?: string;
  private readonly timeoutMs: number;
  private readonly fetchImpl: FetchLike;

  constructor(options: CurseForgeClientOptions) {
    this.transport = options.transport;
    this.baseUrl = (
      options.baseUrl
      || (options.transport === "direct"
        ? "https://api.curseforge.com/v1"
        : options.transport === "mcim"
          ? "https://mod.mcimirror.top/curseforge/v1"
          : "")
    ).replace(/\/+$/, "");
    this.apiKey = options.apiKey?.trim() || undefined;
    this.timeoutMs = options.timeoutMs ?? 8000;
    this.fetchImpl = options.fetchImpl ?? fetch;
  }

  private headers(): Record<string, string> {
    if ((this.transport === "direct" || this.transport === "edge-proxy") && this.apiKey) {
      return {
        Accept: "application/json",
        "x-api-key": this.apiKey
      };
    }
    return { Accept: "application/json" };
  }

  async search(
    query: string,
    options: { kind?: ModResourceKind; slug?: string; limit?: number } = {},
    signal?: AbortSignal
  ): Promise<CurseForgeModSummary[]> {
    const kind = options.kind ?? "all";
    const classId = kind === "all" ? undefined : CF_CLASS_ID_BY_KIND[kind];
    const limit = Math.min(Math.max(options.limit ?? 20, 1), 50);

    if (this.transport === "edge-proxy") {
      const params = new URLSearchParams({
        pageSize: String(limit)
      });
      if (query.trim()) {
        params.set("q", query.trim());
      }
      if (options.slug?.trim()) {
        params.set("slug", options.slug.trim());
      }
      if (classId) {
        params.set("classId", String(classId));
      }
      const payload = await fetchJsonWithTimeout<{ data?: Array<Record<string, unknown>> }>(
        this.fetchImpl,
        `${this.baseUrl}/api/cf/search?${params.toString()}`,
        { method: "GET", headers: this.headers(), signal },
        this.timeoutMs
      );
      return (Array.isArray(payload.data) ? payload.data : [])
        .map(parseCurseForgeModObject)
        .filter((m): m is CurseForgeModSummary => Boolean(m));
    }

    const fetchModsList = async (extraParams: Record<string, string>) => {
      const params = new URLSearchParams({
        gameId: "432",
        sortField: "2",
        sortOrder: "desc",
        pageSize: String(limit),
        ...(classId ? { classId: String(classId) } : {}),
        ...extraParams
      });
      const payload = await fetchJsonWithTimeout<{ data?: Array<Record<string, unknown>> }>(
        this.fetchImpl,
        `${this.baseUrl}/mods/search?${params.toString()}`,
        { method: "GET", headers: this.headers(), signal },
        this.timeoutMs
      );
      return (Array.isArray(payload.data) ? payload.data : [])
        .map(parseCurseForgeModObject)
        .filter((m): m is CurseForgeModSummary => Boolean(m));
    };

    const requests: Array<Promise<CurseForgeModSummary[]>> = [];
    if (query.trim()) {
      requests.push(fetchModsList({ searchFilter: query.trim() }));
    }
    if (options.slug?.trim()) {
      const bySlug = fetchModsList({ slug: options.slug.trim().toLowerCase() });
      requests.push(requests.length ? bySlug.catch(() => []) : bySlug);
    }
    if (requests.length === 0) {
      return [];
    }

    const lists = await Promise.all(requests);
    const seen = new Map<string, CurseForgeModSummary>();
    for (const list of lists) {
      for (const item of list) {
        if (!seen.has(item.id)) {
          seen.set(item.id, item);
        }
      }
    }
    return Array.from(seen.values());
  }

  async getModBundle(
    modId: string,
    options: {
      gameVersion?: string;
      loader?: string;
      pageSize?: number;
      index?: number;
      includeMod?: boolean;
    } = {},
    signal?: AbortSignal
  ): Promise<{ mod: CurseForgeModSummary | null; files: CurseForgeFileInfo[] }> {
    const cleanId = modId.trim();
    if (!/^\d+$/.test(cleanId)) {
      return { mod: null, files: [] };
    }
    const pageSize = Math.min(Math.max(options.pageSize ?? 50, 1), 50);
    const index = Math.max(options.index ?? 0, 0);
    const modLoaderType = loaderToCfType(options.loader);

    if (this.transport === "edge-proxy") {
      const params = new URLSearchParams({
        modId: cleanId,
        pageSize: String(pageSize),
        index: String(index),
        includeMod: options.includeMod === false ? "0" : "1"
      });
      if (options.gameVersion && options.gameVersion !== "all") {
        params.set("gameVersion", options.gameVersion);
      }
      if (modLoaderType !== undefined) {
        params.set("modLoaderType", String(modLoaderType));
      }
      const payload = await fetchJsonWithTimeout<{
        mod?: Record<string, unknown> | null;
        files?: Array<Record<string, unknown>>;
      }>(
        this.fetchImpl,
        `${this.baseUrl}/api/cf/bundle?${params.toString()}`,
        { method: "GET", headers: this.headers(), signal },
        this.timeoutMs
      );
      const mod = payload.mod ? parseCurseForgeModObject(payload.mod) : null;
      const files = (Array.isArray(payload.files) ? payload.files : [])
        .map(parseCurseForgeFileObject)
        .filter((f): f is CurseForgeFileInfo => Boolean(f));
      return { mod, files };
    }

    const fileParams = new URLSearchParams({
      pageSize: String(pageSize),
      index: String(index)
    });
    if (options.gameVersion && options.gameVersion !== "all") {
      fileParams.set("gameVersion", options.gameVersion);
    }
    if (modLoaderType !== undefined) {
      fileParams.set("modLoaderType", String(modLoaderType));
    }

    const modPromise = options.includeMod === false
      ? Promise.resolve<CurseForgeModSummary | null>(null)
      : fetchJsonWithTimeout<{ data?: Record<string, unknown> }>(
          this.fetchImpl,
          `${this.baseUrl}/mods/${cleanId}`,
          { method: "GET", headers: this.headers(), signal },
          this.timeoutMs
        )
          .then((res) => (res.data ? parseCurseForgeModObject(res.data) : null))
          .catch((error) => {
            if (error instanceof UpstreamHttpError && error.status === 404) {
              return null;
            }
            throw error;
          });

    const filesPromise = fetchJsonWithTimeout<{ data?: Array<Record<string, unknown>> }>(
      this.fetchImpl,
      `${this.baseUrl}/mods/${cleanId}/files?${fileParams.toString()}`,
      { method: "GET", headers: this.headers(), signal },
      this.timeoutMs
    )
      .then((res) =>
        (Array.isArray(res.data) ? res.data : [])
          .map(parseCurseForgeFileObject)
          .filter((f): f is CurseForgeFileInfo => Boolean(f))
      )
      .catch((error) => {
        if (error instanceof UpstreamHttpError && error.status === 404) {
          return [];
        }
        throw error;
      });

    const [mod, files] = await Promise.all([modPromise, filesPromise]);
    return { mod, files };
  }
}

export class McimTranslateClient {
  private readonly baseUrl: string;
  private readonly timeoutMs: number;
  private readonly cooldownMs: number;
  private readonly fetchImpl: FetchLike;
  private cooldownUntil = 0;

  constructor(options: { baseUrl?: string; timeoutMs?: number; cooldownMs?: number; fetchImpl?: FetchLike } = {}) {
    this.baseUrl = (options.baseUrl || "https://mod.mcimirror.top").replace(/\/+$/, "");
    this.timeoutMs = options.timeoutMs ?? 1000;
    this.cooldownMs = options.cooldownMs ?? 120_000;
    this.fetchImpl = options.fetchImpl ?? fetch;
  }

  isCoolingDown(): boolean {
    return Date.now() < this.cooldownUntil;
  }

  async fetchModrinthTranslations(
    projectIds: string[],
    signal?: AbortSignal
  ): Promise<Map<string, string>> {
    const clean = Array.from(new Set(projectIds.map((v) => v.trim()).filter(Boolean)));
    const map = new Map<string, string>();
    if (clean.length === 0 || this.isCoolingDown()) {
      return map;
    }
    try {
      const list = await fetchJsonWithTimeout<Array<Record<string, unknown>>>(
        this.fetchImpl,
        `${this.baseUrl}/translate/modrinth`,
        {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ project_ids: clean.slice(0, 30) }),
          signal
        },
        this.timeoutMs
      );
      this.cooldownUntil = 0;
      if (Array.isArray(list)) {
        for (const item of list) {
          const id = typeof item.project_id === "string" ? item.project_id : "";
          const translated = typeof item.translated === "string" ? item.translated.trim() : "";
          if (id && translated) {
            map.set(id, translated);
          }
        }
      }
    } catch {
      if (!signal?.aborted) {
        this.cooldownUntil = Date.now() + this.cooldownMs;
      }
    }
    return map;
  }

  async fetchCurseForgeTranslations(
    modIds: string[],
    signal?: AbortSignal
  ): Promise<Map<string, string>> {
    const clean = Array.from(
      new Set(
        modIds
          .map((v) => Number.parseInt(v.trim(), 10))
          .filter((n) => Number.isInteger(n) && n > 0)
      )
    );
    const map = new Map<string, string>();
    if (clean.length === 0 || this.isCoolingDown()) {
      return map;
    }
    try {
      const list = await fetchJsonWithTimeout<Array<Record<string, unknown>>>(
        this.fetchImpl,
        `${this.baseUrl}/translate/curseforge`,
        {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ modids: clean.slice(0, 30) }),
          signal
        },
        this.timeoutMs
      );
      this.cooldownUntil = 0;
      if (Array.isArray(list)) {
        for (const item of list) {
          const id = item.modid !== undefined ? String(item.modid) : "";
          const translated = typeof item.translated === "string" ? item.translated.trim() : "";
          if (id && translated) {
            map.set(id, translated);
          }
        }
      }
    } catch {
      if (!signal?.aborted) {
        this.cooldownUntil = Date.now() + this.cooldownMs;
      }
    }
    return map;
  }
}

export function extractLoaderFromCfIndex(modLoader?: number): string | null {
  if (modLoader === undefined) {
    return null;
  }
  return CF_MOD_LOADER_BY_TYPE[modLoader] || null;
}
