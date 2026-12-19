export type ModResourceKind = "mod" | "resourcepack" | "datapack" | "shader" | "all";
export type ConcreteResourceKind = Exclude<ModResourceKind, "all">;

export type MatchConfidence =
  | "exact-hash"
  | "dictionary"
  | "repo-url"
  | "filename"
  | "version-heuristic"
  | "slug-author"
  | "single-platform";

export type ReleaseChannel = "release" | "beta" | "alpha";

export type LookupSourceMode = "backend" | "local-edge" | "local-mcim" | "local-custom-key";

export interface ZhModDictEntry {
  zh: string;
  aliases?: string[];
  en: string;
  slug?: string;
  cfSlug?: string;
  mrSlug?: string;
  cfId?: number;
  mrId?: string;
  kind?: ConcreteResourceKind;
}

export interface DictSearchHit {
  entry: ZhModDictEntry;
  score: number;
  matchedBy: "zh" | "alias" | "pinyin" | "initials" | "en" | "slug" | "fuzzy";
}

export interface CurseForgeFileInfo {
  id: string;
  displayName: string;
  fileName: string;
  fileDate: string;
  releaseType: number;
  downloadUrl?: string | null;
  fileLength?: number;
  gameVersions: string[];
  loaders: string[];
  sha1?: string;
}

export interface CurseForgeLatestFileIndex {
  gameVersion: string;
  fileId: number;
  filename: string;
  releaseType: number;
  modLoader?: number;
}

export interface CurseForgeModSummary {
  id: string;
  slug: string;
  name: string;
  summary: string;
  classId: number;
  kind: ConcreteResourceKind;
  downloadCount: number;
  iconUrl?: string;
  authors: string[];
  websiteUrl?: string;
  sourceUrl?: string;
  issuesUrl?: string;
  wikiUrl?: string;
  latestFiles: CurseForgeFileInfo[];
  latestFilesIndexes: CurseForgeLatestFileIndex[];
}

export interface ModrinthVersionFile {
  url: string;
  filename: string;
  primary: boolean;
  size: number;
  sha1?: string;
  sha512?: string;
}

export interface ModrinthVersionInfo {
  id: string;
  projectId: string;
  name: string;
  versionNumber: string;
  versionType: ReleaseChannel;
  datePublished: string;
  gameVersions: string[];
  loaders: string[];
  files: ModrinthVersionFile[];
  primaryFile?: ModrinthVersionFile;
  sha1?: string;
}

export interface ModrinthProjectSummary {
  id: string;
  slug: string;
  title: string;
  description: string;
  projectType: ConcreteResourceKind;
  downloads: number;
  iconUrl?: string;
  authors: string[];
  websiteUrl?: string;
  sourceUrl?: string;
  issuesUrl?: string;
  wikiUrl?: string;
  gameVersions: string[];
  loaders: string[];
}

export interface UnifiedCurseForgeSide {
  id: string;
  slug: string;
  name: string;
  url?: string;
  sourceUrl?: string;
  issuesUrl?: string;
  latestFiles?: CurseForgeFileInfo[];
  latestFilesIndexes?: CurseForgeLatestFileIndex[];
}

export interface UnifiedModrinthSide {
  id: string;
  slug: string;
  title: string;
  url?: string;
  sourceUrl?: string;
  issuesUrl?: string;
  gameVersions?: string[];
  loaders?: string[];
}

export interface UnifiedModProject {
  key: string;
  kind: ConcreteResourceKind;
  title: string;
  zhName?: string;
  aliases?: string[];
  slug: string;
  summary?: string;
  zhSummary?: string;
  iconUrl?: string;
  authors: string[];
  downloads: number;
  curseforge?: UnifiedCurseForgeSide;
  modrinth?: UnifiedModrinthSide;
  pairConfidence: MatchConfidence;
  pairReason?: string;
  relevanceScore?: number;
}

export interface UnifiedModVersion {
  key: string;
  displayVersion: string;
  releaseChannel: ReleaseChannel;
  datePublished: string;
  gameVersions: string[];
  loaders: string[];
  curseforgeFile?: CurseForgeFileInfo;
  modrinthVersion?: ModrinthVersionInfo;
  confidence: MatchConfidence;
  matchNote?: string;
}

export interface SearchResponse {
  query: string;
  items: UnifiedModProject[];
  source: LookupSourceMode;
  warnings: string[];
  dictionaryMatches: number;
}

export interface VersionsQueryResult {
  project: UnifiedModProject;
  versions: UnifiedModVersion[];
  allCurseForgeFiles: CurseForgeFileInfo[];
  allModrinthVersions: ModrinthVersionInfo[];
  availableGameVersions: string[];
  availableLoaders: string[];
  source: LookupSourceMode;
  warnings: string[];
}

export interface DirectLookupInput {
  kind: "modrinth" | "curseforge" | "numericId";
  projectIdOrSlug: string;
  versionOrFileId?: string;
  resourceKindHint?: ConcreteResourceKind;
}
