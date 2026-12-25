import {
  ConcreteResourceKind,
  CurseForgeFileInfo,
  CurseForgeModSummary,
  DictSearchHit,
  MatchConfidence,
  ModrinthProjectSummary,
  ModrinthVersionInfo,
  ReleaseChannel,
  UnifiedModProject,
  UnifiedModVersion
} from "./types";
import { ZhModIndex, englishAbbreviation, extractPinyinForms, matchesAbbreviation } from "./zhIndex";

export const CF_CLASS_ID_BY_KIND: Record<ConcreteResourceKind, number> = {
  mod: 6,
  resourcepack: 12,
  datapack: 6945,
  shader: 6552
};

export function mapCfClassIdToKind(classId: number): ConcreteResourceKind {
  if (classId === 12) {
    return "resourcepack";
  }
  if (classId === 6945) {
    return "datapack";
  }
  if (classId === 6552) {
    return "shader";
  }
  return "mod";
}

export const CF_MOD_LOADER_BY_TYPE: Record<number, string> = {
  1: "forge",
  2: "cauldron",
  3: "liteloader",
  4: "fabric",
  5: "quilt",
  6: "neoforge"
};

export function normalizeLoader(raw?: string | null): string | null {
  if (!raw) {
    return null;
  }
  const lower = raw.trim().toLowerCase();
  if (!lower) {
    return null;
  }
  if (lower === "forge" || lower === "minecraftforge") {
    return "forge";
  }
  if (lower === "neoforge" || lower === "neo_forge" || lower === "neo-forge" || lower === "neoforged") {
    return "neoforge";
  }
  if (lower === "fabric" || lower === "fabricmc") {
    return "fabric";
  }
  if (lower === "quilt") {
    return "quilt";
  }
  if (lower === "liteloader") {
    return "liteloader";
  }
  return null;
}

export function loaderToCfType(loader?: string | null): number | undefined {
  const norm = normalizeLoader(loader);
  if (norm === "forge") {
    return 1;
  }
  if (norm === "liteloader") {
    return 3;
  }
  if (norm === "fabric") {
    return 4;
  }
  if (norm === "quilt") {
    return 5;
  }
  if (norm === "neoforge") {
    return 6;
  }
  return undefined;
}

export function extractCfGameVersionsAndLoaders(rawVersions: string[]): {
  gameVersions: string[];
  loaders: string[];
} {
  const gameVersions: string[] = [];
  const loaderSet = new Set<string>();
  const gameSet = new Set<string>();

  for (const raw of rawVersions) {
    const trimmed = raw.trim();
    if (!trimmed) {
      continue;
    }
    const lower = trimmed.toLowerCase();
    if (lower === "client" || lower === "server") {
      continue;
    }
    const loader = normalizeLoader(lower);
    if (loader) {
      loaderSet.add(loader);
      continue;
    }
    if (/^\d+(?:\.\d+)+(?:[-+._][a-z0-9]+)?$/i.test(trimmed) || /^\d{2}w\d{2}[a-z]$/i.test(trimmed)) {
      if (!gameSet.has(trimmed)) {
        gameSet.add(trimmed);
        gameVersions.push(trimmed);
      }
    }
  }

  return {
    gameVersions,
    loaders: Array.from(loaderSet)
  };
}

export function normalizeRepoUrl(url?: string | null): string | null {
  if (!url) {
    return null;
  }
  const trimmed = url.trim();
  if (!trimmed) {
    return null;
  }
  try {
    const parsed = new URL(trimmed);
    const host = parsed.hostname.toLowerCase().replace(/^www\./, "");
    const parts = parsed.pathname.split("/").filter(Boolean);
    if (
      (host === "github.com" || host === "gitlab.com" || host === "codeberg.org" || host === "bitbucket.org")
      && parts.length >= 2
    ) {
      const owner = parts[0].toLowerCase();
      const repo = parts[1].replace(/\.git$/i, "").toLowerCase();
      return `${host}/${owner}/${repo}`;
    }
    const path = parsed.pathname.replace(/\/+$/, "").toLowerCase();
    return `${host}${path}`;
  } catch {
    return null;
  }
}

export function compareMcVersionsDesc(a: string, b: string): number {
  const parseParts = (v: string) =>
    v
      .replace(/^[^0-9]+/, "")
      .split(/[.\-+_]/)
      .map((part) => (/^\d+$/.test(part) ? Number.parseInt(part, 10) : part.toLowerCase()));

  const pa = parseParts(a);
  const pb = parseParts(b);
  const maxLen = Math.max(pa.length, pb.length);
  for (let i = 0; i < maxLen; i += 1) {
    const xa = pa[i];
    const xb = pb[i];
    if (xa === undefined) {
      return 1;
    }
    if (xb === undefined) {
      return -1;
    }
    if (typeof xa === "number" && typeof xb === "number") {
      if (xa !== xb) {
        return xb - xa;
      }
      continue;
    }
    const sa = String(xa);
    const sb = String(xb);
    if (sa !== sb) {
      return sb.localeCompare(sa);
    }
  }
  return b.localeCompare(a);
}

function normalizeSlugToken(value: string): string {
  return value.trim().toLowerCase().replace(/[^a-z0-9]+/g, "");
}

function escapeRegExp(value: string): string {
  return value.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
}

export function normalizeSemanticVersion(
  raw: string,
  gameVersions: string[] = [],
  loaders: string[] = []
): string {
  let cleaned = raw.trim().toLowerCase();
  cleaned = cleaned.replace(/\.(jar|zip|mrpack)$/i, "");

  for (const gv of gameVersions) {
    const escaped = escapeRegExp(gv.toLowerCase());
    cleaned = cleaned.replace(new RegExp(`(?:^|[-_+\\s])(?:mc)?${escaped}(?=$|[-_+\\s])`, "gi"), " ");
  }
  for (const loader of [...loaders, "neoforge", "forge", "fabric", "quilt", "universal"]) {
    const escaped = escapeRegExp(loader.toLowerCase());
    cleaned = cleaned.replace(new RegExp(`(?:^|[-_+\\s])${escaped}(?=$|[-_+\\s])`, "gi"), " ");
  }
  cleaned = cleaned.replace(/\bfor\b/gi, " ");

  const dottedMatches = cleaned.match(/\d+(?:\.\d+)+(?:[+-][a-z0-9.]+)?/gi);
  if (dottedMatches && dottedMatches.length > 0) {
    return dottedMatches[dottedMatches.length - 1].replace(/^v/, "").toLowerCase();
  }

  return cleaned
    .replace(/^v(?=\d)/i, "")
    .replace(/[^a-z0-9.+]+/g, ".")
    .replace(/^\.+|\.+$/g, "");
}

export function cfReleaseTypeToChannel(releaseType: number): ReleaseChannel {
  if (releaseType === 2) {
    return "beta";
  }
  if (releaseType === 3) {
    return "alpha";
  }
  return "release";
}

function computeRelevanceScore(
  project: {
    title: string;
    slug: string;
    zhName?: string;
    aliases?: string[];
    downloads: number;
    hasBoth: boolean;
  },
  query: string,
  dictHits: DictSearchHit[]
): number {
  const qLower = query.trim().toLowerCase();
  const qCompact = normalizeSlugToken(query);
  const parts = /^[a-z0-9\s._-]+$/.test(qLower) ? qLower.match(/[a-z0-9]+/g) : null;
  const titleLower = project.title.toLowerCase();
  const titleCompact = normalizeSlugToken(project.title);
  const slugLower = project.slug.toLowerCase();
  const slugCompact = normalizeSlugToken(project.slug);

  let score = 0;

  if (qLower) {
    if (slugLower === qLower || titleLower === qLower || (qCompact && (slugCompact === qCompact || titleCompact === qCompact))) {
      score = 1250;
    } else if (parts && matchesAbbreviation(qCompact, parts, englishAbbreviation(project.title))) {
      score = 980;
    } else if (slugLower.startsWith(qLower) || titleLower.startsWith(qLower)) {
      score = 650;
    } else if (titleLower.includes(qLower) || slugLower.includes(qLower)) {
      score = 360;
    }
  }

  if (project.zhName) {
    const zhLower = project.zhName.toLowerCase();
    const py = extractPinyinForms(project.zhName);
    if (zhLower === qLower || (qCompact && (py.full === qCompact || py.initials === qCompact))) {
      score = Math.max(score, 980);
    } else if (zhLower.startsWith(qLower) || (qCompact && (py.full.startsWith(qCompact) || py.initials.startsWith(qCompact)))) {
      score = Math.max(score, 640);
    } else if (zhLower.includes(qLower)) {
      score = Math.max(score, 420);
    }
  }

  for (const alias of project.aliases || []) {
    const al = alias.toLowerCase();
    const py = extractPinyinForms(alias);
    if (al === qLower || (qCompact && (py.full === qCompact || py.initials === qCompact))) {
      score = Math.max(score, 950);
      break;
    }
    if (al.startsWith(qLower) || al.includes(qLower)) {
      score = Math.max(score, 450);
    }
  }

  for (const hit of dictHits) {
    const dictSlug = hit.entry.slug?.toLowerCase();
    const dictEnCompact = normalizeSlugToken(hit.entry.en);
    if (
      (dictSlug && dictSlug === slugLower)
      || (dictEnCompact && dictEnCompact === titleCompact)
    ) {
      score = Math.max(score, hit.score * 6);
      break;
    }
  }

  if (project.hasBoth) {
    score += 40;
  }

  score += Math.min(180, Math.log10(Math.max(10, project.downloads)) * 18);
  return Math.round(score);
}

function titlesCompatible(aTitle: string, bTitle: string, aSlug: string, bSlug: string): boolean {
  const ac = normalizeSlugToken(aTitle);
  const bc = normalizeSlugToken(bTitle);
  const as = normalizeSlugToken(aSlug);
  const bs = normalizeSlugToken(bSlug);
  if (ac === bc || as === bs) {
    return true;
  }
  if ((ac && bc && (ac.includes(bc) || bc.includes(ac))) || (as && bs && (as.includes(bs) || bs.includes(as)))) {
    return true;
  }
  return false;
}

function authorsOverlap(aAuthors: string[], bAuthors: string[]): boolean {
  if (aAuthors.length === 0 || bAuthors.length === 0) {
    return false;
  }
  const setB = new Set(bAuthors.map((v) => v.trim().toLowerCase()));
  return aAuthors.some((v) => setB.has(v.trim().toLowerCase()));
}

export function scoreCrossPlatformCandidate(
  source: {
    slug: string;
    title: string;
    kind: ConcreteResourceKind;
    authors: string[];
    sourceUrl?: string;
    issuesUrl?: string;
    wikiUrl?: string;
  },
  candidate: {
    slug: string;
    title: string;
    kind: ConcreteResourceKind;
    authors: string[];
    sourceUrl?: string;
    issuesUrl?: string;
    wikiUrl?: string;
  }
): { score: number; confidence: MatchConfidence; reason: string } | null {
  if (source.kind !== candidate.kind) {
    return null;
  }

  const srcRepo = normalizeRepoUrl(source.sourceUrl) || normalizeRepoUrl(source.issuesUrl);
  const candRepo = normalizeRepoUrl(candidate.sourceUrl) || normalizeRepoUrl(candidate.issuesUrl);
  if (srcRepo && candRepo && srcRepo === candRepo) {
    return {
      score: 120,
      confidence: "repo-url",
      reason: `Matching repository: ${srcRepo}`
    };
  }

  const sameSlug = normalizeSlugToken(source.slug) === normalizeSlugToken(candidate.slug);
  const sameTitle = normalizeSlugToken(source.title) === normalizeSlugToken(candidate.title);
  const sameAuthor = authorsOverlap(source.authors, candidate.authors);

  if (sameSlug && sameAuthor) {
    return {
      score: 95,
      confidence: "slug-author",
      reason: "Matching slug & author"
    };
  }
  if (sameTitle && sameAuthor) {
    return {
      score: 92,
      confidence: "slug-author",
      reason: "Matching title & author"
    };
  }
  if (sameSlug && sameTitle) {
    return {
      score: 84,
      confidence: "slug-author",
      reason: "Matching slug & title"
    };
  }
  if (sameSlug) {
    return {
      score: 70,
      confidence: "slug-author",
      reason: "Matching slug"
    };
  }
  if (sameTitle) {
    return {
      score: 66,
      confidence: "slug-author",
      reason: "Matching title"
    };
  }
  return null;
}

export function buildUnifiedFromCurseForge(
  cf: CurseForgeModSummary,
  zhIndex: ZhModIndex
): UnifiedModProject {
  const dict = zhIndex.findByProject({ cfId: cf.id, cfSlug: cf.slug, slug: cf.slug, title: cf.name });
  return {
    key: `cf:${cf.id}`,
    kind: cf.kind,
    title: cf.name,
    zhName: dict?.zh,
    aliases: dict?.aliases,
    slug: cf.slug,
    summary: cf.summary,
    iconUrl: cf.iconUrl,
    authors: cf.authors,
    downloads: cf.downloadCount,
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
    pairConfidence: "single-platform",
    pairReason: "CurseForge"
  };
}

export function buildUnifiedFromModrinth(
  mr: ModrinthProjectSummary,
  zhIndex: ZhModIndex
): UnifiedModProject {
  const dict = zhIndex.findByProject({ mrId: mr.id, mrSlug: mr.slug, slug: mr.slug, title: mr.title });
  return {
    key: `mr:${mr.id}`,
    kind: mr.projectType,
    title: mr.title,
    zhName: dict?.zh,
    aliases: dict?.aliases,
    slug: mr.slug,
    summary: mr.description,
    iconUrl: mr.iconUrl,
    authors: mr.authors,
    downloads: mr.downloads,
    modrinth: {
      id: mr.id,
      slug: mr.slug,
      title: mr.title,
      url: mr.websiteUrl || `https://modrinth.com/${mr.projectType}/${mr.slug}`,
      sourceUrl: mr.sourceUrl,
      issuesUrl: mr.issuesUrl,
      gameVersions: mr.gameVersions,
      loaders: mr.loaders
    },
    pairConfidence: "single-platform",
    pairReason: "Modrinth"
  };
}

export function mergeSearchProjects(
  cfMods: CurseForgeModSummary[],
  mrProjects: ModrinthProjectSummary[],
  zhIndex: ZhModIndex,
  query: string,
  dictHits: DictSearchHit[] = []
): UnifiedModProject[] {
  const consumedMr = new Set<string>();
  const results: UnifiedModProject[] = [];

  for (const cf of cfMods) {
    const cfDict = zhIndex.findByProject({ cfId: cf.id, cfSlug: cf.slug, slug: cf.slug, title: cf.name });
    const cfSha1Set = new Set(
      cf.latestFiles
        .map((f) => f.sha1?.toLowerCase())
        .filter((s): s is string => Boolean(s))
    );
    const cfRepo = normalizeRepoUrl(cf.sourceUrl) || normalizeRepoUrl(cf.issuesUrl);

    let bestMr: ModrinthProjectSummary | undefined;
    let bestReason = "";
    let bestConfidence: MatchConfidence = "single-platform";
    let bestScore = 0;

    for (const mr of mrProjects) {
      if (consumedMr.has(mr.id) || mr.projectType !== cf.kind) {
        continue;
      }
      if (cfDict?.cfId && cfDict?.mrId && String(cfDict.cfId) === cf.id && cfDict.mrId === mr.id) {
        bestMr = mr;
        bestConfidence = "dictionary";
        bestReason = "Dictionary verified pair";
        bestScore = 200;
        break;
      }

      const mrDictCand = zhIndex.findByProject({ mrId: mr.id, mrSlug: mr.slug, slug: mr.slug, title: mr.title });
      const pairedDict = cfDict ?? mrDictCand;
      if (
        pairedDict?.cfSlug
        && pairedDict?.mrSlug
        && pairedDict.cfSlug.toLowerCase() === cf.slug.toLowerCase()
        && pairedDict.mrSlug.toLowerCase() === mr.slug.toLowerCase()
      ) {
        if (190 > bestScore) {
          bestMr = mr;
          bestConfidence = "dictionary";
          bestReason = "Dictionary slug pair";
          bestScore = 190;
        }
        continue;
      }

      const mrRepo = normalizeRepoUrl(mr.sourceUrl) || normalizeRepoUrl(mr.issuesUrl);
      if (cfRepo && mrRepo && cfRepo === mrRepo) {
        if (120 > bestScore) {
          bestMr = mr;
          bestConfidence = "repo-url";
          bestReason = `Repo ${cfRepo}`;
          bestScore = 120;
        }
        continue;
      }

      const scored = scoreCrossPlatformCandidate(
        {
          slug: cf.slug,
          title: cf.name,
          kind: cf.kind,
          authors: cf.authors,
          sourceUrl: cf.sourceUrl,
          issuesUrl: cf.issuesUrl,
          wikiUrl: cf.wikiUrl
        },
        {
          slug: mr.slug,
          title: mr.title,
          kind: mr.projectType,
          authors: mr.authors,
          sourceUrl: mr.sourceUrl,
          issuesUrl: mr.issuesUrl,
          wikiUrl: mr.wikiUrl
        }
      );

      if (scored && scored.score > bestScore && titlesCompatible(cf.name, mr.title, cf.slug, mr.slug)) {
        bestMr = mr;
        bestConfidence = scored.confidence;
        bestReason = scored.reason;
        bestScore = scored.score;
      } else if (cfSha1Set.size > 0 && mr.slug.toLowerCase() === cf.slug.toLowerCase() && 75 > bestScore) {
        bestMr = mr;
        bestConfidence = "slug-author";
        bestReason = "Matching slug";
        bestScore = 75;
      }
    }

    if (bestMr) {
      consumedMr.add(bestMr.id);
    }

    const mrDict = bestMr
      ? zhIndex.findByProject({ mrId: bestMr.id, mrSlug: bestMr.slug, slug: bestMr.slug, title: bestMr.title })
      : undefined;
    const dict = cfDict ?? mrDict;
    const title = bestMr ? bestMr.title : cf.name;
    const slug = bestMr ? bestMr.slug : cf.slug;
    const combinedDownloads = cf.downloadCount + (bestMr?.downloads || 0);

    const unified: UnifiedModProject = {
      key: bestMr ? `pair:${cf.id}:${bestMr.id}` : `cf:${cf.id}`,
      kind: cf.kind,
      title,
      zhName: dict?.zh,
      aliases: dict?.aliases,
      slug,
      summary: cf.summary || bestMr?.description,
      iconUrl: bestMr?.iconUrl || cf.iconUrl,
      authors: Array.from(new Set([...(bestMr?.authors || []), ...cf.authors])),
      downloads: combinedDownloads,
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
      ...(bestMr
        ? {
            modrinth: {
              id: bestMr.id,
              slug: bestMr.slug,
              title: bestMr.title,
              url: bestMr.websiteUrl || `https://modrinth.com/${bestMr.projectType}/${bestMr.slug}`,
              sourceUrl: bestMr.sourceUrl,
              issuesUrl: bestMr.issuesUrl,
              gameVersions: bestMr.gameVersions,
              loaders: bestMr.loaders
            }
          }
        : {}),
      pairConfidence: bestMr ? bestConfidence : "single-platform",
      pairReason: bestMr ? bestReason : "CurseForge"
    };
    unified.relevanceScore = computeRelevanceScore(
      {
        title: unified.title,
        slug: unified.slug,
        zhName: unified.zhName,
        aliases: unified.aliases,
        downloads: unified.downloads,
        hasBoth: Boolean(unified.modrinth && unified.curseforge)
      },
      query,
      dictHits
    );
    results.push(unified);
  }

  for (const mr of mrProjects) {
    if (consumedMr.has(mr.id)) {
      continue;
    }
    const unified = buildUnifiedFromModrinth(mr, zhIndex);
    unified.relevanceScore = computeRelevanceScore(
      {
        title: unified.title,
        slug: unified.slug,
        zhName: unified.zhName,
        aliases: unified.aliases,
        downloads: unified.downloads,
        hasBoth: false
      },
      query,
      dictHits
    );
    results.push(unified);
  }

  results.sort((a, b) => {
    const scoreDiff = (b.relevanceScore || 0) - (a.relevanceScore || 0);
    if (scoreDiff !== 0) {
      return scoreDiff;
    }
    return b.downloads - a.downloads;
  });

  return results;
}

export function loadersCompatible(a: string[], b: string[]): boolean {
  if (a.length === 0 || b.length === 0) {
    return true;
  }
  const setB = new Set(b.map((item) => item.toLowerCase()));
  return a.some((item) => setB.has(item.toLowerCase()));
}

function gameVersionsOverlap(a: string[], b: string[]): boolean {
  if (a.length === 0 || b.length === 0) {
    return true;
  }
  const setB = new Set(b.map((item) => item.toLowerCase()));
  return a.some((item) => setB.has(item.toLowerCase()));
}

function matchesVersionFilter(
  gameVersions: string[],
  loaders: string[],
  channel: ReleaseChannel,
  options?: { gameVersion?: string; loader?: string; includePreRelease?: boolean }
): boolean {
  if (options?.includePreRelease === false && channel !== "release") {
    return false;
  }
  if (options?.gameVersion && options.gameVersion !== "all") {
    const targetGv = options.gameVersion.trim().toLowerCase();
    if (!gameVersions.some((gv) => gv.toLowerCase() === targetGv)) {
      return false;
    }
  }
  if (options?.loader && options.loader !== "all") {
    const targetLoader = normalizeLoader(options.loader);
    if (targetLoader && loaders.length > 0 && !loaders.some((l) => l.toLowerCase() === targetLoader)) {
      return false;
    }
  }
  return true;
}

export function pairPlatformVersions(
  cfFiles: CurseForgeFileInfo[],
  mrVersions: ModrinthVersionInfo[],
  options?: { gameVersion?: string; loader?: string; includePreRelease?: boolean }
): UnifiedModVersion[] {
  const filteredCf = cfFiles.filter((file) =>
    matchesVersionFilter(file.gameVersions, file.loaders, cfReleaseTypeToChannel(file.releaseType), options)
  );
  const filteredMr = mrVersions.filter((ver) =>
    matchesVersionFilter(ver.gameVersions, ver.loaders, ver.versionType, options)
  );

  const usedCf = new Set<string>();
  const usedMr = new Set<string>();
  const paired: UnifiedModVersion[] = [];

  // Index MR versions by lowercase SHA-1 (covering all files attached to a version, primary preferred)
  const mrBySha1 = new Map<string, ModrinthVersionInfo>();
  for (const mr of filteredMr) {
    if (mr.sha1) {
      const key = mr.sha1.toLowerCase();
      if (!mrBySha1.has(key)) {
        mrBySha1.set(key, mr);
      }
    }
    for (const file of mr.files) {
      if (file.sha1) {
        const key = file.sha1.toLowerCase();
        if (!mrBySha1.has(key)) {
          mrBySha1.set(key, mr);
        }
      }
    }
  }

  // Tier 1: Exact SHA-1 match
  for (const cf of filteredCf) {
    const sha1 = cf.sha1?.toLowerCase();
    if (!sha1) {
      continue;
    }
    const mr = mrBySha1.get(sha1);
    if (!mr || usedMr.has(mr.id)) {
      continue;
    }
    usedCf.add(cf.id);
    usedMr.add(mr.id);
    paired.push({
      key: `pair:${cf.id}:${mr.id}`,
      displayVersion: mr.versionNumber || cf.displayName || cf.fileName,
      releaseChannel: mr.versionType || cfReleaseTypeToChannel(cf.releaseType),
      datePublished: mr.datePublished || cf.fileDate,
      gameVersions: Array.from(new Set([...mr.gameVersions, ...cf.gameVersions])),
      loaders: Array.from(new Set([...mr.loaders, ...cf.loaders])),
      curseforgeFile: cf,
      modrinthVersion: mr,
      confidence: "exact-hash",
      matchNote: `SHA-1 ${sha1.slice(0, 8)}`
    });
  }

  // Tier 2a: Exact filename match + compatible loader/gameVersion
  for (const cf of filteredCf) {
    if (usedCf.has(cf.id)) {
      continue;
    }
    const cfFileLower = cf.fileName.trim().toLowerCase();
    if (!cfFileLower) {
      continue;
    }
    const mrMatch = filteredMr.find((mr) => {
      if (usedMr.has(mr.id)) {
        return false;
      }
      const mrFileLower = (mr.primaryFile?.filename || mr.files[0]?.filename || "").trim().toLowerCase();
      if (!mrFileLower || mrFileLower !== cfFileLower) {
        return false;
      }
      return loadersCompatible(cf.loaders, mr.loaders) && gameVersionsOverlap(cf.gameVersions, mr.gameVersions);
    });
    if (!mrMatch) {
      continue;
    }
    usedCf.add(cf.id);
    usedMr.add(mrMatch.id);
    paired.push({
      key: `pair:${cf.id}:${mrMatch.id}`,
      displayVersion: mrMatch.versionNumber || cf.displayName || cf.fileName,
      releaseChannel: mrMatch.versionType || cfReleaseTypeToChannel(cf.releaseType),
      datePublished: mrMatch.datePublished || cf.fileDate,
      gameVersions: Array.from(new Set([...mrMatch.gameVersions, ...cf.gameVersions])),
      loaders: Array.from(new Set([...mrMatch.loaders, ...cf.loaders])),
      curseforgeFile: cf,
      modrinthVersion: mrMatch,
      confidence: "filename",
      matchNote: cf.fileName
    });
  }

  // Tier 2b: Normalized semantic version + compatible MC version + loader + date proximity (<= 14 days)
  const FOURTEEN_DAYS_MS = 14 * 24 * 60 * 60 * 1000;
  for (const cf of filteredCf) {
    if (usedCf.has(cf.id)) {
      continue;
    }
    const cfVer =
      normalizeSemanticVersion(cf.fileName, cf.gameVersions, cf.loaders)
      || normalizeSemanticVersion(cf.displayName, cf.gameVersions, cf.loaders);
    if (!cfVer) {
      continue;
    }
    const cfTime = Date.parse(cf.fileDate);
    let bestMr: ModrinthVersionInfo | undefined;
    let bestTimeDiff = Number.POSITIVE_INFINITY;

    for (const mr of filteredMr) {
      if (usedMr.has(mr.id)) {
        continue;
      }
      if (!loadersCompatible(cf.loaders, mr.loaders) || !gameVersionsOverlap(cf.gameVersions, mr.gameVersions)) {
        continue;
      }
      const mrVer = normalizeSemanticVersion(mr.versionNumber, mr.gameVersions, mr.loaders);
      if (!mrVer || mrVer !== cfVer) {
        continue;
      }
      const mrTime = Date.parse(mr.datePublished);
      const timeDiff = Number.isFinite(cfTime) && Number.isFinite(mrTime) ? Math.abs(cfTime - mrTime) : 0;
      if (timeDiff > FOURTEEN_DAYS_MS) {
        continue;
      }
      if (timeDiff < bestTimeDiff) {
        bestTimeDiff = timeDiff;
        bestMr = mr;
      }
    }

    if (bestMr) {
      usedCf.add(cf.id);
      usedMr.add(bestMr.id);
      paired.push({
        key: `pair:${cf.id}:${bestMr.id}`,
        displayVersion: bestMr.versionNumber || cf.displayName || cf.fileName,
        releaseChannel: bestMr.versionType || cfReleaseTypeToChannel(cf.releaseType),
        datePublished: bestMr.datePublished || cf.fileDate,
        gameVersions: Array.from(new Set([...bestMr.gameVersions, ...cf.gameVersions])),
        loaders: Array.from(new Set([...bestMr.loaders, ...cf.loaders])),
        curseforgeFile: cf,
        modrinthVersion: bestMr,
        confidence: "version-heuristic",
        matchNote: cfVer
      });
    }
  }

  // Tier 3: Unpaired single-platform versions
  for (const mr of filteredMr) {
    if (usedMr.has(mr.id)) {
      continue;
    }
    paired.push({
      key: `mr:${mr.id}`,
      displayVersion: mr.versionNumber || mr.name || mr.id,
      releaseChannel: mr.versionType,
      datePublished: mr.datePublished,
      gameVersions: mr.gameVersions,
      loaders: mr.loaders,
      modrinthVersion: mr,
      confidence: "single-platform",
      matchNote: "Modrinth only"
    });
  }

  for (const cf of filteredCf) {
    if (usedCf.has(cf.id)) {
      continue;
    }
    const displayVersion =
      normalizeSemanticVersion(cf.fileName, cf.gameVersions, cf.loaders)
      || cf.displayName
      || cf.fileName;
    paired.push({
      key: `cf:${cf.id}`,
      displayVersion,
      releaseChannel: cfReleaseTypeToChannel(cf.releaseType),
      datePublished: cf.fileDate,
      gameVersions: cf.gameVersions,
      loaders: cf.loaders,
      curseforgeFile: cf,
      confidence: "single-platform",
      matchNote: "CurseForge only"
    });
  }

  paired.sort((a, b) => {
    const ta = Date.parse(a.datePublished);
    const tb = Date.parse(b.datePublished);
    if (Number.isFinite(ta) && Number.isFinite(tb) && ta !== tb) {
      return tb - ta;
    }
    return b.displayVersion.localeCompare(a.displayVersion);
  });

  return paired;
}
