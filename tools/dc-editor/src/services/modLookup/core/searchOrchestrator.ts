import {
  buildUnifiedFromCurseForge,
  buildUnifiedFromModrinth,
  compareMcVersionsDesc,
  mergeSearchProjects,
  normalizeLoader,
  normalizeRepoUrl,
  pairPlatformVersions,
  scoreCrossPlatformCandidate
} from "./crossPlatformMatcher";
import {
  CurseForgeFileInfo,
  CurseForgeModSummary,
  LookupSourceMode,
  ModResourceKind,
  ModrinthProjectSummary,
  ModrinthVersionInfo,
  SearchResponse,
  UnifiedModProject,
  VersionsQueryResult
} from "./types";
import {
  CurseForgeClient,
  McimTranslateClient,
  ModrinthClient,
  extractLoaderFromCfIndex
} from "./upstreamClients";
import { parseDirectLookupInput } from "./urlParser";
import { ZhModIndex } from "./zhIndex";

interface CacheEntry<T> {
  expiresAt: number;
  value: T;
}

class TtlCache<T> {
  private readonly store = new Map<string, CacheEntry<T>>();

  constructor(private readonly maxEntries = 200) {}

  get(key: string): T | undefined {
    const entry = this.store.get(key);
    if (!entry) {
      return undefined;
    }
    if (Date.now() > entry.expiresAt) {
      this.store.delete(key);
      return undefined;
    }
    this.store.delete(key);
    this.store.set(key, entry);
    return entry.value;
  }

  set(key: string, value: T, ttlMs: number): void {
    if (this.store.has(key)) {
      this.store.delete(key);
    } else if (this.store.size >= this.maxEntries) {
      const oldestKey = this.store.keys().next().value;
      if (oldestKey !== undefined) {
        this.store.delete(oldestKey);
      }
    }
    this.store.set(key, {
      expiresAt: Date.now() + ttlMs,
      value
    });
  }
}

export interface SearchOrchestratorOptions {
  modrinth: ModrinthClient;
  curseforgeClients: CurseForgeClient[];
  translate?: McimTranslateClient;
  getZhIndex: () => ZhModIndex;
  sourceModeForClient?: (client: CurseForgeClient) => LookupSourceMode;
  defaultSourceMode?: LookupSourceMode;
  searchCacheTtlMs?: number;
  versionsCacheTtlMs?: number;
}

const SEARCH_TTL_DEFAULT = 5 * 60 * 1000;
const VERSIONS_TTL_DEFAULT = 10 * 60 * 1000;
const SHA1_TTL_DEFAULT = 60 * 60 * 1000;

function extractSlugFromQuery(query: string): string | undefined {
  const trimmed = query.trim().toLowerCase();
  if (/^[a-z0-9][a-z0-9._-]{1,64}$/.test(trimmed) && !/\s/.test(trimmed)) {
    return trimmed;
  }
  return undefined;
}

function dedupeCfMods(list: CurseForgeModSummary[]): CurseForgeModSummary[] {
  const map = new Map<string, CurseForgeModSummary>();
  for (const item of list) {
    if (!map.has(item.id)) {
      map.set(item.id, item);
    }
  }
  return Array.from(map.values());
}

function dedupeMrProjects(list: ModrinthProjectSummary[]): ModrinthProjectSummary[] {
  const map = new Map<string, ModrinthProjectSummary>();
  for (const item of list) {
    if (!map.has(item.id)) {
      map.set(item.id, item);
    }
  }
  return Array.from(map.values());
}

function recover<T>(fallback: T, onFailure?: () => void): () => T {
  return () => {
    onFailure?.();
    return fallback;
  };
}

export class ModSearchOrchestrator {
  private readonly searchCache = new TtlCache<SearchResponse>(120);
  private readonly mrProjectCache = new TtlCache<ModrinthProjectSummary | null>(200);
  private readonly mrVersionsCache = new TtlCache<ModrinthVersionInfo[]>(200);
  private readonly cfBundleCache = new TtlCache<{ mod: CurseForgeModSummary | null; files: CurseForgeFileInfo[] }>(200);
  private readonly cfLatestFilesCache = new TtlCache<CurseForgeFileInfo[]>(400);
  private readonly mrTranslateCache = new TtlCache<string | null>(500);
  private readonly cfTranslateCache = new TtlCache<string | null>(500);
  private readonly sha1Cache = new TtlCache<ModrinthVersionInfo | null>(500);

  constructor(private readonly options: SearchOrchestratorOptions) {}

  private rememberCfLatestFiles(mods: CurseForgeModSummary[]): void {
    const ttl = this.options.versionsCacheTtlMs ?? VERSIONS_TTL_DEFAULT;
    for (const mod of mods) {
      if (mod.id && mod.latestFiles.length > 0) {
        this.cfLatestFilesCache.set(mod.id, mod.latestFiles, ttl);
      }
    }
  }

  private async runCfWithFallback<T>(
    operation: (client: CurseForgeClient) => Promise<T>
  ): Promise<{ value: T; sourceMode: LookupSourceMode }> {
    let lastError: unknown;
    for (const client of this.options.curseforgeClients) {
      try {
        const value = await operation(client);
        const sourceMode = this.options.sourceModeForClient?.(client)
          ?? this.options.defaultSourceMode
          ?? "local-mcim";
        return { value, sourceMode };
      } catch (error) {
        lastError = error;
      }
    }
    throw lastError instanceof Error ? lastError : new Error("All CurseForge transports failed");
  }

  private async getMrProjectCached(idOrSlug: string, signal?: AbortSignal): Promise<ModrinthProjectSummary | null> {
    const key = idOrSlug.trim().toLowerCase();
    const cached = this.mrProjectCache.get(key);
    if (cached !== undefined) {
      return cached;
    }
    const project = await this.options.modrinth.getProject(idOrSlug, signal);
    this.mrProjectCache.set(key, project, this.options.versionsCacheTtlMs ?? VERSIONS_TTL_DEFAULT);
    if (project) {
      this.mrProjectCache.set(project.id.toLowerCase(), project, this.options.versionsCacheTtlMs ?? VERSIONS_TTL_DEFAULT);
      this.mrProjectCache.set(project.slug.toLowerCase(), project, this.options.versionsCacheTtlMs ?? VERSIONS_TTL_DEFAULT);
    }
    return project;
  }

  private async getMrVersionsCached(idOrSlug: string, signal?: AbortSignal): Promise<ModrinthVersionInfo[]> {
    const key = idOrSlug.trim().toLowerCase();
    const cached = this.mrVersionsCache.get(key);
    if (cached !== undefined) {
      return cached;
    }
    const versions = await this.options.modrinth.getProjectVersions(idOrSlug, signal);
    this.mrVersionsCache.set(key, versions, this.options.versionsCacheTtlMs ?? VERSIONS_TTL_DEFAULT);
    return versions;
  }

  private async getCfBundleCached(
    modId: string,
    opts: { gameVersion?: string; loader?: string; pageSize?: number; index?: number; includeMod?: boolean },
    signal?: AbortSignal
  ): Promise<{ value: { mod: CurseForgeModSummary | null; files: CurseForgeFileInfo[] }; sourceMode: LookupSourceMode }> {
    const key = `${modId}|${opts.gameVersion || "all"}|${opts.loader || "all"}|${opts.pageSize ?? 50}|${opts.index ?? 0}|${opts.includeMod !== false ? 1 : 0}`;
    const cached = this.cfBundleCache.get(key);
    if (cached !== undefined) {
      return {
        value: cached,
        sourceMode: this.options.defaultSourceMode ?? "local-mcim"
      };
    }
    const res = await this.runCfWithFallback((client) => client.getModBundle(modId, opts, signal));
    this.cfBundleCache.set(key, res.value, this.options.versionsCacheTtlMs ?? VERSIONS_TTL_DEFAULT);
    return res;
  }

  private async lookupMrBySha1Cached(
    hashes: string[],
    signal?: AbortSignal
  ): Promise<Record<string, ModrinthVersionInfo>> {
    const out: Record<string, ModrinthVersionInfo> = {};
    const missing: string[] = [];
    for (const raw of hashes) {
      const h = raw.trim().toLowerCase();
      if (!/^[a-f0-9]{40}$/.test(h)) {
        continue;
      }
      const cached = this.sha1Cache.get(h);
      if (cached !== undefined) {
        if (cached) {
          out[h] = cached;
        }
      } else {
        missing.push(h);
      }
    }
    if (missing.length > 0) {
      const fetched = await this.options.modrinth.lookupVersionsBySha1(missing, signal);
      for (const h of missing) {
        const hit = fetched[h] ?? null;
        this.sha1Cache.set(h, hit, SHA1_TTL_DEFAULT);
        if (hit) {
          out[h] = hit;
        }
      }
    }
    return out;
  }

  async search(
    query: string,
    kind: ModResourceKind = "all",
    limit = 12,
    signal?: AbortSignal
  ): Promise<SearchResponse> {
    const trimmed = query.trim();
    if (!trimmed) {
      return {
        query: "",
        items: [],
        source: this.options.defaultSourceMode ?? "local-mcim",
        warnings: [],
        dictionaryMatches: 0
      };
    }

    const cacheKey = `${kind}|${limit}|${trimmed.toLowerCase()}`;
    const cached = this.searchCache.get(cacheKey);
    if (cached) {
      return cached;
    }

    const direct = parseDirectLookupInput(trimmed);
    const zhIndex = this.options.getZhIndex();
    const warnings: string[] = [];
    let activeSourceMode: LookupSourceMode = this.options.defaultSourceMode ?? "local-mcim";

    if (direct && (direct.kind === "modrinth" || direct.kind === "curseforge" || direct.kind === "numericId")) {
      const directItems: UnifiedModProject[] = [];
      if (direct.kind === "modrinth") {
        try {
          const mr = await this.getMrProjectCached(direct.projectIdOrSlug, signal);
          if (mr) {
            directItems.push(buildUnifiedFromModrinth(mr, zhIndex));
          }
        } catch (err) {
          warnings.push(`Modrinth lookup failed: ${err instanceof Error ? err.message : String(err)}`);
        }
      } else {
        try {
          if (/^\d+$/.test(direct.projectIdOrSlug)) {
            const bundle = await this.getCfBundleCached(
              direct.projectIdOrSlug,
              { pageSize: 15, includeMod: true },
              signal
            );
            activeSourceMode = bundle.sourceMode;
            if (bundle.value.mod) {
              this.rememberCfLatestFiles([bundle.value.mod]);
              directItems.push(buildUnifiedFromCurseForge(bundle.value.mod, zhIndex));
            }
          } else {
            const cfRes = await this.runCfWithFallback((client) =>
              client.search("", {
                kind: direct.resourceKindHint ?? kind,
                slug: direct.projectIdOrSlug,
                limit: 5
              }, signal)
            );
            activeSourceMode = cfRes.sourceMode;
            this.rememberCfLatestFiles(cfRes.value);
            for (const item of cfRes.value) {
              directItems.push(buildUnifiedFromCurseForge(item, zhIndex));
            }
          }
        } catch (err) {
          warnings.push(`CurseForge lookup failed: ${err instanceof Error ? err.message : String(err)}`);
        }
      }

      if (directItems.length > 0) {
        const pairFailed = () => {
          if (!warnings.length) warnings.push("Cross-platform lookup temporarily unavailable.");
        };
        const resolvedFirst = await this.resolveProjectPair(directItems[0], signal, pairFailed)
          .catch(recover({ project: directItems[0], sourceMode: activeSourceMode }, pairFailed));
        const enriched = await this.enrichWithChineseSummaries(
          [resolvedFirst.project, ...directItems.slice(1)],
          signal
        );
        const response: SearchResponse = {
          query: trimmed,
          items: enriched,
          source: resolvedFirst.sourceMode,
          warnings,
          dictionaryMatches: 0
        };
        if (!warnings.length) this.searchCache.set(cacheKey, response, this.options.searchCacheTtlMs ?? SEARCH_TTL_DEFAULT);
        return response;
      }
    }

    const dictHits = zhIndex.search(trimmed, kind, 10);
    const hasCjk = /[\u4e00-\u9fff]/.test(trimmed);
    const isAscii = /^[a-z0-9\s._-]+$/i.test(trimmed);
    const topPinyinOnly =
      isAscii
      && dictHits.length > 0
      && (dictHits[0].matchedBy === "pinyin" || dictHits[0].matchedBy === "initials")
      && dictHits[0].score >= 88;

    const searchQueries: Array<{ q: string; cfSlug?: string; mrSlug?: string }> = [];
    const seenQueryTerms = new Set<string>();
    const addQueryTerm = (q: string, cfSlug?: string, mrSlug?: string) => {
      const key = `${q.toLowerCase()}|${(cfSlug || "").toLowerCase()}|${(mrSlug || "").toLowerCase()}`;
      if (!seenQueryTerms.has(key) && (q.trim() || cfSlug?.trim() || mrSlug?.trim())) {
        seenQueryTerms.add(key);
        searchQueries.push({ q: q.trim(), cfSlug, mrSlug });
      }
    };

    // Include expanded terms from top high-confidence dictionary hits
    for (const hit of dictHits.slice(0, 3)) {
      if (hit.score >= 70) {
        addQueryTerm(hit.entry.en, hit.entry.cfSlug || hit.entry.slug, hit.entry.mrSlug);
      }
    }

    if (!topPinyinOnly) {
      const fallbackSlug = extractSlugFromQuery(trimmed);
      addQueryTerm(trimmed, fallbackSlug, fallbackSlug);
    }

    if (searchQueries.length === 0) {
      const fallbackSlug = extractSlugFromQuery(trimmed);
      addQueryTerm(trimmed, fallbackSlug, fallbackSlug);
    }

    // Keep upstream query fan-out tight (<= 2 queries for CF, <= 2 for MR)
    const cfQueries = searchQueries
      .filter((item) => !hasCjk || !/[\u4e00-\u9fff]/.test(item.q) || searchQueries.length === 1)
      .slice(0, 2);
    const mrQueries = searchQueries.slice(0, 2);

    const upstreamLimit = Math.min(Math.max(limit, 10), 20);
    const [mrSettled, cfSettled] = await Promise.all([
      Promise.allSettled(
        mrQueries.map((item) =>
          this.options.modrinth.search(item.mrSlug || item.q, { kind, limit: upstreamLimit }, signal)
        )
      ),
      Promise.allSettled(
        cfQueries.map((item) =>
          this.runCfWithFallback((client) =>
            client.search(item.q, { kind, slug: item.cfSlug, limit: upstreamLimit }, signal)
          )
        )
      )
    ]);

    const mrCollected: ModrinthProjectSummary[] = [];
    let mrFailures = 0;
    for (const res of mrSettled) {
      if (res.status === "fulfilled") {
        mrCollected.push(...res.value);
      } else {
        mrFailures += 1;
      }
    }
    if (mrFailures === mrQueries.length && mrQueries.length > 0) {
      warnings.push("Modrinth search temporarily unavailable.");
    }

    const cfCollected: CurseForgeModSummary[] = [];
    let cfFailures = 0;
    for (const res of cfSettled) {
      if (res.status === "fulfilled") {
        cfCollected.push(...res.value.value);
        activeSourceMode = res.value.sourceMode;
      } else {
        cfFailures += 1;
      }
    }
    if (cfFailures === cfQueries.length && cfQueries.length > 0) {
      warnings.push("CurseForge search temporarily unavailable.");
    }

    this.rememberCfLatestFiles(cfCollected);

    const merged = mergeSearchProjects(
      dedupeCfMods(cfCollected),
      dedupeMrProjects(mrCollected),
      zhIndex,
      trimmed,
      dictHits
    ).slice(0, limit);

    const enriched = await this.enrichWithChineseSummaries(merged, signal);
    const response: SearchResponse = {
      query: trimmed,
      items: enriched,
      source: activeSourceMode,
      warnings,
      dictionaryMatches: dictHits.length
    };
    if (!warnings.length) this.searchCache.set(cacheKey, response, this.options.searchCacheTtlMs ?? SEARCH_TTL_DEFAULT);
    return response;
  }

  async resolveProjectPair(
    project: UnifiedModProject,
    signal?: AbortSignal,
    onFailure?: () => void
  ): Promise<{ project: UnifiedModProject; sourceMode: LookupSourceMode }> {
    let sourceMode: LookupSourceMode = this.options.defaultSourceMode ?? "local-mcim";
    if (project.curseforge && project.modrinth) {
      return { project, sourceMode };
    }

    const zhIndex = this.options.getZhIndex();

    // Known verified dictionary ID or dual-slug pair shortcut
    if (project.curseforge && !project.modrinth) {
      const cfSlugLower = project.curseforge.slug.toLowerCase();
      const dict = zhIndex.findByProject({
        cfId: project.curseforge.id,
        cfSlug: project.curseforge.slug,
        slug: project.curseforge.slug,
        title: project.curseforge.name
      });
      const mrLookupKey =
        dict?.mrId && (!dict.cfId || String(dict.cfId) === project.curseforge.id)
          ? dict.mrId
          : dict?.mrSlug && (!dict.cfSlug || dict.cfSlug.toLowerCase() === cfSlugLower)
            ? dict.mrSlug
            : undefined;
      if (mrLookupKey) {
        const mr = await this.getMrProjectCached(mrLookupKey, signal).catch(recover(null, onFailure));
        if (mr) {
          return {
            project: {
              ...project,
              modrinth: {
                id: mr.id,
                slug: mr.slug,
                title: mr.title,
                url: mr.websiteUrl,
                sourceUrl: mr.sourceUrl,
                issuesUrl: mr.issuesUrl,
                gameVersions: mr.gameVersions,
                loaders: mr.loaders
              },
              pairConfidence: "dictionary",
              pairReason: dict?.mrId ? "Dictionary verified pair" : "Dictionary slug pair"
            },
            sourceMode
          };
        }
      }
    }

    if (project.modrinth && !project.curseforge) {
      const mrSlugLower = project.modrinth.slug.toLowerCase();
      const dict = zhIndex.findByProject({
        mrId: project.modrinth.id,
        mrSlug: project.modrinth.slug,
        slug: project.modrinth.slug,
        title: project.modrinth.title
      });
      if (dict?.cfId && (!dict.mrId || dict.mrId === project.modrinth.id)) {
        const bundle = await this.getCfBundleCached(
          String(dict.cfId),
          { pageSize: 10, includeMod: true },
          signal
        ).catch(recover(null, onFailure));
        if (bundle?.value.mod) {
          const cf = bundle.value.mod;
          return {
            project: {
              ...project,
              curseforge: {
                id: cf.id,
                slug: cf.slug,
                name: cf.name,
                url: cf.websiteUrl,
                sourceUrl: cf.sourceUrl,
                issuesUrl: cf.issuesUrl,
                latestFiles: cf.latestFiles,
                latestFilesIndexes: cf.latestFilesIndexes
              },
              pairConfidence: "dictionary",
              pairReason: "Dictionary verified pair"
            },
            sourceMode: bundle.sourceMode
          };
        }
      } else if (dict?.cfSlug && (!dict.mrSlug || dict.mrSlug.toLowerCase() === mrSlugLower)) {
        const cfRes = await this.runCfWithFallback((client) =>
          client.search("", { kind: project.kind, slug: dict.cfSlug, limit: 3 }, signal)
        ).catch(recover(null, onFailure));
        const cf = cfRes?.value.find((item) => item.slug.toLowerCase() === dict.cfSlug!.toLowerCase());
        if (cf && cfRes) {
          return {
            project: {
              ...project,
              curseforge: {
                id: cf.id,
                slug: cf.slug,
                name: cf.name,
                url: cf.websiteUrl,
                sourceUrl: cf.sourceUrl,
                issuesUrl: cf.issuesUrl,
                latestFiles: cf.latestFiles,
                latestFilesIndexes: cf.latestFilesIndexes
              },
              pairConfidence: "dictionary",
              pairReason: "Dictionary slug pair"
            },
            sourceMode: cfRes.sourceMode
          };
        }
      }
    }

    // CF -> MR
    if (project.curseforge && !project.modrinth) {
      let latestFiles = project.curseforge.latestFiles || [];
      let cfMeta = project.curseforge;
      if (latestFiles.length === 0) {
        latestFiles = this.cfLatestFilesCache.get(project.curseforge.id) || [];
      }
      if (latestFiles.length === 0) {
        const bundle = await this.getCfBundleCached(
          project.curseforge.id,
          { pageSize: 15, includeMod: true },
          signal
        ).catch(recover(null, onFailure));
        if (bundle) {
          sourceMode = bundle.sourceMode;
          if (bundle.value.mod) {
            cfMeta = {
              id: bundle.value.mod.id,
              slug: bundle.value.mod.slug,
              name: bundle.value.mod.name,
              url: bundle.value.mod.websiteUrl,
              sourceUrl: bundle.value.mod.sourceUrl,
              issuesUrl: bundle.value.mod.issuesUrl,
              latestFiles: bundle.value.mod.latestFiles,
              latestFilesIndexes: bundle.value.mod.latestFilesIndexes
            };
          }
          latestFiles = bundle.value.files.length > 0
            ? bundle.value.files
            : bundle.value.mod?.latestFiles || [];
        }
      }

      const sha1s = latestFiles
        .map((f) => f.sha1)
        .filter((s): s is string => Boolean(s))
        .slice(0, 15);
      if (sha1s.length > 0) {
        const byHash = await this.lookupMrBySha1Cached(sha1s, signal).catch(recover({} as Record<string, ModrinthVersionInfo>, onFailure));
        const hitVersion = Object.values(byHash)[0];
        if (hitVersion) {
          const mr = await this.getMrProjectCached(hitVersion.projectId, signal).catch(recover(null, onFailure));
          if (mr) {
            return {
              project: {
                ...project,
                iconUrl: project.iconUrl || mr.iconUrl,
                curseforge: cfMeta,
                modrinth: {
                  id: mr.id,
                  slug: mr.slug,
                  title: mr.title,
                  url: mr.websiteUrl,
                  sourceUrl: mr.sourceUrl,
                  issuesUrl: mr.issuesUrl,
                  gameVersions: mr.gameVersions,
                  loaders: mr.loaders
                },
                pairConfidence: "exact-hash",
                pairReason: `SHA-1 matched (${hitVersion.sha1?.slice(0, 8) || "file"})`
              },
              sourceMode
            };
          }
        }
      }

      // Fallback CF -> MR search by slug / name
      const candidates = await this.options.modrinth
        .search(cfMeta.slug || cfMeta.name, { kind: project.kind, limit: 8 }, signal)
        .catch(recover([], onFailure));
      const cfRepo = normalizeRepoUrl(cfMeta.sourceUrl) || normalizeRepoUrl(cfMeta.issuesUrl);

      let bestCandidate: ModrinthProjectSummary | undefined;
      let bestConfidence = project.pairConfidence;
      let bestReason = "";
      let bestScore = 0;

      for (const hit of candidates.slice(0, 5)) {
        const full = await this.getMrProjectCached(hit.slug || hit.id, signal).catch(recover(hit, onFailure));
        if (!full) {
          continue;
        }
        const mrRepo = normalizeRepoUrl(full.sourceUrl) || normalizeRepoUrl(full.issuesUrl);
        if (cfRepo && mrRepo && cfRepo === mrRepo) {
          bestCandidate = full;
          bestConfidence = "repo-url";
          bestReason = `Matching repository: ${cfRepo}`;
          bestScore = 120;
          break;
        }
        const scored = scoreCrossPlatformCandidate(
          {
            slug: cfMeta.slug,
            title: cfMeta.name,
            kind: project.kind,
            authors: project.authors,
            sourceUrl: cfMeta.sourceUrl,
            issuesUrl: cfMeta.issuesUrl
          },
          {
            slug: full.slug,
            title: full.title,
            kind: full.projectType,
            authors: hit.authors,
            sourceUrl: full.sourceUrl,
            issuesUrl: full.issuesUrl,
            wikiUrl: full.wikiUrl
          }
        );
        if (scored && scored.score > bestScore && scored.score >= 70) {
          bestCandidate = full;
          bestConfidence = scored.confidence;
          bestReason = scored.reason;
          bestScore = scored.score;
        }
      }

      if (bestCandidate) {
        return {
          project: {
            ...project,
            iconUrl: project.iconUrl || bestCandidate.iconUrl,
            curseforge: cfMeta,
            modrinth: {
              id: bestCandidate.id,
              slug: bestCandidate.slug,
              title: bestCandidate.title,
              url: bestCandidate.websiteUrl,
              sourceUrl: bestCandidate.sourceUrl,
              issuesUrl: bestCandidate.issuesUrl,
              gameVersions: bestCandidate.gameVersions,
              loaders: bestCandidate.loaders
            },
            pairConfidence: bestConfidence,
            pairReason: bestReason
          },
          sourceMode
        };
      }
      return { project: { ...project, curseforge: cfMeta }, sourceMode };
    }

    // MR -> CF
    if (project.modrinth && !project.curseforge) {
      let mrMeta = project.modrinth;
      if (!mrMeta.sourceUrl && !mrMeta.issuesUrl) {
        const fullMr = await this.getMrProjectCached(mrMeta.id, signal).catch(recover(null, onFailure));
        if (fullMr) {
          mrMeta = {
            id: fullMr.id,
            slug: fullMr.slug,
            title: fullMr.title,
            url: fullMr.websiteUrl,
            sourceUrl: fullMr.sourceUrl,
            issuesUrl: fullMr.issuesUrl,
            gameVersions: fullMr.gameVersions,
            loaders: fullMr.loaders
          };
        }
      }
      const mrVersions = await this.getMrVersionsCached(mrMeta.id, signal).catch(recover([], onFailure));
      const mrSha1Set = new Set(
        mrVersions
          .flatMap((v) => v.files.map((f) => f.sha1?.toLowerCase()))
          .filter((s): s is string => Boolean(s))
      );

      const cfRes = await this.runCfWithFallback((client) =>
        client.search(
          mrMeta.title,
          { kind: project.kind, slug: mrMeta.slug, limit: 8 },
          signal
        )
      ).catch(recover(null, onFailure));
      if (!cfRes) {
        return { project: { ...project, modrinth: mrMeta }, sourceMode };
      }
      sourceMode = cfRes.sourceMode;
      const cfCandidates = cfRes.value;

      let matchedCf: CurseForgeModSummary | undefined;
      let matchConfidence = project.pairConfidence;
      let matchReason = "";
      let matchScore = 0;

      // Pass 1: SHA-1 overlap against CF candidates' latestFiles (0 extra CF calls!)
      if (mrSha1Set.size > 0) {
        for (const cf of cfCandidates) {
          const hitFile = cf.latestFiles.find((f) => f.sha1 && mrSha1Set.has(f.sha1.toLowerCase()));
          if (hitFile) {
            matchedCf = cf;
            matchConfidence = "exact-hash";
            matchReason = `SHA-1 matched (${hitFile.sha1?.slice(0, 8)})`;
            matchScore = 200;
            break;
          }
        }
      }

      // Pass 2: Repository URL or slug/author/title
      if (!matchedCf) {
        for (const cf of cfCandidates) {
          const scored = scoreCrossPlatformCandidate(
            {
              slug: mrMeta.slug,
              title: mrMeta.title,
              kind: project.kind,
              authors: project.authors,
              sourceUrl: mrMeta.sourceUrl,
              issuesUrl: mrMeta.issuesUrl
            },
            {
              slug: cf.slug,
              title: cf.name,
              kind: cf.kind,
              authors: cf.authors,
              sourceUrl: cf.sourceUrl,
              issuesUrl: cf.issuesUrl,
              wikiUrl: cf.wikiUrl
            }
          );
          if (scored && scored.score > matchScore && scored.score >= 70) {
            matchedCf = cf;
            matchConfidence = scored.confidence;
            matchReason = scored.reason;
            matchScore = scored.score;
          }
        }
      }

      if (matchedCf) {
        return {
          project: {
            ...project,
            iconUrl: project.iconUrl || matchedCf.iconUrl,
            modrinth: mrMeta,
            curseforge: {
              id: matchedCf.id,
              slug: matchedCf.slug,
              name: matchedCf.name,
              url: matchedCf.websiteUrl,
              sourceUrl: matchedCf.sourceUrl,
              issuesUrl: matchedCf.issuesUrl,
              latestFiles: matchedCf.latestFiles,
              latestFilesIndexes: matchedCf.latestFilesIndexes
            },
            pairConfidence: matchConfidence,
            pairReason: matchReason
          },
          sourceMode
        };
      }
      return { project: { ...project, modrinth: mrMeta }, sourceMode };
    }

    return { project, sourceMode };
  }

  async fetchPairedVersions(
    project: UnifiedModProject,
    options: {
      gameVersion?: string;
      loader?: string;
      includePreRelease?: boolean;
      skipResolve?: boolean;
    } = {},
    signal?: AbortSignal,
    onFailure?: () => void
  ): Promise<VersionsQueryResult> {
    const warnings: string[] = [];
    let resolvedProject = project;
    let activeSourceMode: LookupSourceMode = this.options.defaultSourceMode ?? "local-mcim";

    if (!options.skipResolve && (!project.curseforge || !project.modrinth)) {
      try {
        const resolved = await this.resolveProjectPair(project, signal, onFailure);
        resolvedProject = resolved.project;
        activeSourceMode = resolved.sourceMode;
      } catch (err) {
        warnings.push(`Cross-platform resolve partial: ${err instanceof Error ? err.message : String(err)}`);
      }
    }

    const mrPromise = resolvedProject.modrinth?.id
      ? this.getMrVersionsCached(resolvedProject.modrinth.id, signal).catch((err) => {
          warnings.push(`Modrinth versions failed: ${err instanceof Error ? err.message : String(err)}`);
          return [] as ModrinthVersionInfo[];
        })
      : Promise.resolve([] as ModrinthVersionInfo[]);

    const cfLoaderFilter = resolvedProject.kind === "mod" ? options.loader : undefined;
    const cfPromise = resolvedProject.curseforge?.id
      ? this.getCfBundleCached(
          resolvedProject.curseforge.id,
          {
            gameVersion: options.gameVersion,
            loader: cfLoaderFilter,
            pageSize: 50,
            index: 0,
            includeMod: true
          },
          signal
        ).catch((err) => {
          warnings.push(`CurseForge files failed: ${err instanceof Error ? err.message : String(err)}`);
          return null;
        })
      : Promise.resolve(null);

    const [mrVersions, cfRes] = await Promise.all([mrPromise, cfPromise]);
    let cfFiles: CurseForgeFileInfo[] = [];
    let cfIndexes = resolvedProject.curseforge?.latestFilesIndexes || [];

    if (cfRes) {
      activeSourceMode = cfRes.sourceMode;
      cfFiles = cfRes.value.files;
      if (cfRes.value.mod) {
        cfIndexes = cfRes.value.mod.latestFilesIndexes;
        resolvedProject = {
          ...resolvedProject,
          curseforge: {
            ...resolvedProject.curseforge!,
            slug: cfRes.value.mod.slug || resolvedProject.curseforge!.slug,
            name: cfRes.value.mod.name || resolvedProject.curseforge!.name,
            url: cfRes.value.mod.websiteUrl || resolvedProject.curseforge!.url,
            sourceUrl: cfRes.value.mod.sourceUrl || resolvedProject.curseforge!.sourceUrl,
            issuesUrl: cfRes.value.mod.issuesUrl || resolvedProject.curseforge!.issuesUrl,
            latestFiles: cfRes.value.mod.latestFiles,
            latestFilesIndexes: cfRes.value.mod.latestFilesIndexes
          }
        };
      }
    }

    // Collect available MC versions & loaders across MR versions + CF latestFilesIndexes + fetched CF files
    const gvSet = new Set<string>();
    const loaderSet = new Set<string>();

    for (const v of mrVersions) {
      for (const gv of v.gameVersions) {
        gvSet.add(gv);
      }
      for (const l of v.loaders) {
        loaderSet.add(l);
      }
    }
    for (const idx of cfIndexes) {
      if (idx.gameVersion) {
        gvSet.add(idx.gameVersion);
      }
      const l = extractLoaderFromCfIndex(idx.modLoader);
      if (l) {
        loaderSet.add(l);
      }
    }
    for (const f of cfFiles) {
      for (const gv of f.gameVersions) {
        gvSet.add(gv);
      }
      for (const l of f.loaders) {
        loaderSet.add(l);
      }
    }

    const availableGameVersions = Array.from(gvSet).sort(compareMcVersionsDesc);
    const availableLoaders = Array.from(loaderSet).sort();

    const versions = pairPlatformVersions(cfFiles, mrVersions, {
      gameVersion: options.gameVersion,
      loader: options.loader,
      includePreRelease: options.includePreRelease
    });

    return {
      project: resolvedProject,
      versions,
      allCurseForgeFiles: cfFiles,
      allModrinthVersions: mrVersions,
      availableGameVersions,
      availableLoaders,
      source: activeSourceMode,
      warnings
    };
  }

  async resolveFromExistingIds(
    ids: { cfId?: string; mrId?: string },
    signal?: AbortSignal,
    onFailure?: () => void
  ): Promise<UnifiedModProject | null> {
    const cfId = ids.cfId?.trim() || "";
    const mrId = ids.mrId?.trim() || "";
    if (!cfId && !mrId) {
      return null;
    }

    const zhIndex = this.options.getZhIndex();
    const [mr, cfBundle] = await Promise.all([
      mrId ? this.getMrProjectCached(mrId, signal).catch(recover(null, onFailure)) : Promise.resolve(null),
      cfId && /^\d+$/.test(cfId)
        ? this.getCfBundleCached(cfId, { pageSize: 10, includeMod: true }, signal).catch(recover(null, onFailure))
        : cfId
          ? this.runCfWithFallback((c) => c.search("", { slug: cfId, limit: 3 }, signal))
              .then((res) => ({ value: { mod: res.value[0] ?? null, files: [] }, sourceMode: res.sourceMode }))
              .catch(recover(null, onFailure))
          : Promise.resolve(null)
    ]);

    const cf = cfBundle?.value.mod ?? null;
    if (cf && mr) {
      const dict = zhIndex.findByProject({ cfId: cf.id, mrId: mr.id, slug: mr.slug, title: mr.title });
      return {
        key: `pair:${cf.id}:${mr.id}`,
        kind: mr.projectType,
        title: mr.title || cf.name,
        zhName: dict?.zh,
        aliases: dict?.aliases,
        slug: mr.slug || cf.slug,
        summary: cf.summary || mr.description,
        iconUrl: mr.iconUrl || cf.iconUrl,
        authors: cf.authors,
        downloads: cf.downloadCount + mr.downloads,
        curseforge: {
          id: cf.id,
          slug: cf.slug,
          name: cf.name,
          url: cf.websiteUrl,
          sourceUrl: cf.sourceUrl,
          issuesUrl: cf.issuesUrl,
          latestFiles: cf.latestFiles,
          latestFilesIndexes: cf.latestFilesIndexes
        },
        modrinth: {
          id: mr.id,
          slug: mr.slug,
          title: mr.title,
          url: mr.websiteUrl,
          sourceUrl: mr.sourceUrl,
          issuesUrl: mr.issuesUrl,
          gameVersions: mr.gameVersions,
          loaders: mr.loaders
        },
        pairConfidence: "dictionary",
        pairReason: "Existing configuration"
      };
    }

    if (cf) {
      const resolved = await this.resolveProjectPair(buildUnifiedFromCurseForge(cf, zhIndex), signal, onFailure);
      return resolved.project;
    }
    if (mr) {
      const resolved = await this.resolveProjectPair(buildUnifiedFromModrinth(mr, zhIndex), signal, onFailure);
      return resolved.project;
    }
    return null;
  }

  private async enrichWithChineseSummaries(
    projects: UnifiedModProject[],
    signal?: AbortSignal
  ): Promise<UnifiedModProject[]> {
    if (!this.options.translate || projects.length === 0) {
      return projects;
    }
    const mrIds = projects.map((p) => p.modrinth?.id).filter((id): id is string => Boolean(id));
    const cfIds = projects
      .filter((p) => !p.modrinth?.id && p.curseforge?.id)
      .map((p) => p.curseforge!.id);

    const mrMap = new Map<string, string>();
    const cfMap = new Map<string, string>();
    const missingMrIds: string[] = [];
    const missingCfIds: string[] = [];

    for (const id of mrIds) {
      const cached = this.mrTranslateCache.get(id);
      if (cached !== undefined) {
        if (cached) {
          mrMap.set(id, cached);
        }
      } else {
        missingMrIds.push(id);
      }
    }
    for (const id of cfIds) {
      const cached = this.cfTranslateCache.get(id);
      if (cached !== undefined) {
        if (cached) {
          cfMap.set(id, cached);
        }
      } else {
        missingCfIds.push(id);
      }
    }

    if (missingMrIds.length > 0 || missingCfIds.length > 0) {
      const [fetchedMr, fetchedCf] = await Promise.all([
        missingMrIds.length > 0
          ? this.options.translate.fetchModrinthTranslations(missingMrIds, signal)
          : Promise.resolve(new Map<string, string>()),
        missingCfIds.length > 0
          ? this.options.translate.fetchCurseForgeTranslations(missingCfIds, signal)
          : Promise.resolve(new Map<string, string>())
      ]);

      const canCache = !this.options.translate.isCoolingDown() && !signal?.aborted;
      for (const id of missingMrIds) {
        const value = fetchedMr.get(id);
        if (value) {
          mrMap.set(id, value);
        }
        if (canCache) {
          this.mrTranslateCache.set(id, value ?? null, SHA1_TTL_DEFAULT);
        }
      }
      for (const id of missingCfIds) {
        const value = fetchedCf.get(id);
        if (value) {
          cfMap.set(id, value);
        }
        if (canCache) {
          this.cfTranslateCache.set(id, value ?? null, SHA1_TTL_DEFAULT);
        }
      }
    }

    return projects.map((p) => {
      const zhSummary =
        (p.modrinth?.id ? mrMap.get(p.modrinth.id) : undefined)
        || (p.curseforge?.id ? cfMap.get(p.curseforge.id) : undefined);
      return zhSummary ? { ...p, zhSummary } : p;
    });
  }
}
