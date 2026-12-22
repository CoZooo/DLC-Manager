import { DocumentSchema, EditorDocument, SectionSchema, StructuredModel } from "../../models/editor";
import { normalizeLoader } from "./core/crossPlatformMatcher";
import {
  CurseForgeFileInfo,
  ModResourceKind,
  ModrinthVersionInfo,
  UnifiedModProject,
  VersionsQueryResult
} from "./core/types";

export interface HelperFillOptions {
  fillSource?: boolean;
  fillIdentifier?: boolean;
  fillDisplayName?: boolean;
  fillPriority?: boolean;
}

export interface AvailableHelperFillOptions {
  supportsSource: boolean;
  supportsIdentifier: boolean;
  supportsDisplayName: boolean;
  supportsPriority: boolean;
}

export interface SelectedPlatformArtifacts {
  project: UnifiedModProject;
  curseforgeFile?: CurseForgeFileInfo;
  modrinthVersion?: ModrinthVersionInfo;
}

export function sectionSupportsModLookup(section: SectionSchema): boolean {
  const keys = new Set(section.fields.map((field) => field.key));
  return (
    keys.has("modrinth_projectid")
    && keys.has("modrinth_versionid")
    && keys.has("curseforge_projectid")
    && keys.has("curseforge_fileid")
  );
}

export function extractSectionLookupIds(
  model: StructuredModel | null | undefined,
  sectionKey: string
): { cfId: string; cfFileId: string; mrId: string; mrVersionId: string; source: string } {
  const section = model?.[sectionKey] || {};
  const cfId = typeof section.curseforge_projectid === "string" ? section.curseforge_projectid.trim() : "";
  const cfFileId = typeof section.curseforge_fileid === "string" ? section.curseforge_fileid.trim() : "";
  const mrId = typeof section.modrinth_projectid === "string" ? section.modrinth_projectid.trim() : "";
  const mrVersionId = typeof section.modrinth_versionid === "string" ? section.modrinth_versionid.trim() : "";
  const rawSource = sectionKey.startsWith("remote.") ? section.source : model?.basic?.source;
  const source = typeof rawSource === "string" ? rawSource.trim() : "";
  return { cfId, cfFileId, mrId, mrVersionId, source };
}

function escapeRegExp(raw: string): string {
  return raw.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
}

function findVersionInSource(source: string, availableGameVersions: string[]): string | undefined {
  if (!source) {
    return undefined;
  }
  const ordered = [...availableGameVersions].sort((a, b) => b.length - a.length);
  for (const gv of ordered) {
    const pattern = new RegExp(`(?:^|[^0-9])${escapeRegExp(gv)}(?:[^0-9]|$)`);
    if (pattern.test(source)) {
      return gv;
    }
  }
  return undefined;
}

function findLoaderInSource(source: string, availableLoaders: string[]): string | undefined {
  if (!source) {
    return undefined;
  }
  const lower = source.toLowerCase();
  const candidates = ["neoforge", "forge", "fabric", "quilt"];
  for (const name of candidates) {
    if (lower.includes(name) && availableLoaders.includes(name)) {
      return name;
    }
  }
  return undefined;
}

export function initialLookupEnvironment(
  result: VersionsQueryResult,
  preferredVersion?: string,
  preferredLoader?: string
): { gameVersion: string; loader: string } {
  const { availableGameVersions, availableLoaders, versions } = result;
  const loader = result.project.kind === "mod" && preferredLoader && availableLoaders.includes(preferredLoader)
    ? preferredLoader : undefined;
  const releases = versions.filter(v => v.releaseChannel === "release" && (!loader || v.loaders.includes(loader)));
  const stable = availableGameVersions.find(gv =>
    /^\d+(?:\.\d+)+$/.test(gv) && releases.some(v => v.gameVersions.includes(gv))
  );
  const gameVersion = preferredVersion && availableGameVersions.includes(preferredVersion)
    ? preferredVersion : stable ?? "all";
  const compatibleLoader = availableLoaders.find(name => releases.some(v =>
    (gameVersion === "all" || v.gameVersions.includes(gameVersion)) && v.loaders.includes(name)
  ));
  return { gameVersion, loader: result.project.kind === "mod" ? loader ?? compatibleLoader ?? "all" : "all" };
}

export function detectExistingVersionFilters(
  versionsResult: Pick<
    VersionsQueryResult,
    "project" | "allCurseForgeFiles" | "allModrinthVersions" | "availableGameVersions" | "availableLoaders"
  >,
  existingIds: { cfFileId?: string; mrVersionId?: string; source?: string },
  hints: { gameVersion?: string; modLoader?: string } = {}
): { gameVersion: string; loader: string; matchedCurrent: boolean } {
  const {
    project,
    allCurseForgeFiles,
    allModrinthVersions,
    availableGameVersions,
    availableLoaders
  } = versionsResult;

  const matchedMr = existingIds.mrVersionId
    ? allModrinthVersions.find((v) => v.id === existingIds.mrVersionId)
    : undefined;
  const matchedCf = existingIds.cfFileId
    ? allCurseForgeFiles.find((f) => f.id === existingIds.cfFileId)
    : undefined;

  const availableGvSet = new Set(availableGameVersions);
  const mrGvs = (matchedMr?.gameVersions || []).filter((gv) => availableGvSet.has(gv));
  const cfGvs = (matchedCf?.gameVersions || []).filter((gv) => availableGvSet.has(gv));
  const sharedGvs = mrGvs.length > 0 && cfGvs.length > 0
    ? mrGvs.filter((gv) => cfGvs.includes(gv))
    : [];
  const candidateGvSet = new Set(sharedGvs.length > 0 ? sharedGvs : [...mrGvs, ...cfGvs]);
  const candidateGvs = availableGameVersions.filter((gv) => candidateGvSet.has(gv));

  let gameVersion = "all";
  if (hints.gameVersion && candidateGvSet.has(hints.gameVersion)) {
    gameVersion = hints.gameVersion;
  } else if (candidateGvs.length > 0) {
    gameVersion = candidateGvs[0];
  } else {
    const fromSource = findVersionInSource(existingIds.source || "", availableGameVersions);
    if (fromSource) {
      gameVersion = fromSource;
    } else if (hints.gameVersion && availableGvSet.has(hints.gameVersion)) {
      gameVersion = hints.gameVersion;
    }
  }

  let loader = "all";
  if (project.kind === "mod" && availableLoaders.length > 0) {
    const availableLoaderSet = new Set(availableLoaders);
    const normalizedHintLoader = normalizeLoader(hints.modLoader) || undefined;
    const mrLoaders = (matchedMr?.loaders || []).filter((l) => availableLoaderSet.has(l));
    const cfLoaders = (matchedCf?.loaders || []).filter((l) => availableLoaderSet.has(l));
    const sharedLoaders = mrLoaders.length > 0 && cfLoaders.length > 0
      ? mrLoaders.filter((l) => cfLoaders.includes(l))
      : [];
    const candidateLoaderSet = new Set(sharedLoaders.length > 0 ? sharedLoaders : [...mrLoaders, ...cfLoaders]);
    const candidateLoaders = availableLoaders.filter((l) => candidateLoaderSet.has(l));

    if (normalizedHintLoader && candidateLoaderSet.has(normalizedHintLoader)) {
      loader = normalizedHintLoader;
    } else if (candidateLoaders.length > 0) {
      loader = candidateLoaders[0];
    } else {
      const fromSource = findLoaderInSource(existingIds.source || "", availableLoaders);
      if (fromSource) {
        loader = fromSource;
      } else if (normalizedHintLoader && availableLoaderSet.has(normalizedHintLoader)) {
        loader = normalizedHintLoader;
      }
    }
  }

  return {
    gameVersion,
    loader,
    matchedCurrent: Boolean(matchedMr || matchedCf)
  };
}

export function inferDefaultResourceKind(
  model: StructuredModel | null | undefined,
  sectionKey: string
): ModResourceKind {
  if (sectionKey.startsWith("remote.")) {
    return "all";
  }
  const rawType = typeof model?.basic?.type === "string" ? model.basic.type.trim().toLowerCase() : "";
  if (rawType === "mod") {
    return "mod";
  }
  if (rawType === "resourcepack") {
    return "resourcepack";
  }
  if (rawType === "datapack") {
    return "datapack";
  }
  if (rawType === "others" || rawType === "config" || rawType === "gunpack") {
    return "all";
  }
  return "mod";
}

export function detectWorkspaceVersionHints(
  documents: Pick<EditorDocument, "type" | "structuredModel">[]
): { gameVersion?: string; modLoader?: string } {
  for (const doc of documents) {
    if (doc.type !== "pack" || !doc.structuredModel?.basic) {
      continue;
    }
    const basic = doc.structuredModel.basic;
    const rawGv = typeof basic.gameVersion === "string" ? basic.gameVersion.trim() : "";
    const rawLoader = typeof basic.modLoader === "string" ? basic.modLoader.trim() : "";
    const gameVersion = rawGv || undefined;
    const modLoader = normalizeLoader(rawLoader) || undefined;
    if (gameVersion || modLoader) {
      return { gameVersion, modLoader };
    }
  }
  return {};
}

export function getAvailableHelperFillOptions(
  schema: DocumentSchema,
  targetSectionKey: string
): AvailableHelperFillOptions {
  if (targetSectionKey.startsWith("remote.")) {
    return {
      supportsSource: true,
      supportsIdentifier: true,
      supportsDisplayName: false,
      supportsPriority: true
    };
  }
  const hasBasicSource = schema.sections.some(
    (s) => s.key === "basic" && s.fields.some((f) => f.key === "source")
  );
  const hasBasicIdentifier = schema.sections.some(
    (s) => s.key === "basic" && s.fields.some((f) => f.key === "identifier")
  );
  const hasDisplayName = schema.sections.some((s) => s.key === "DisplayName");
  const hasDownloadPriority = schema.sections.some(
    (s) => s.key === targetSectionKey && s.fields.some((f) => f.key === "priority")
  );
  return {
    supportsSource: hasBasicSource,
    supportsIdentifier: hasBasicIdentifier,
    supportsDisplayName: hasDisplayName,
    supportsPriority: hasDownloadPriority
  };
}

function sanitizeIdentifier(value: string): string {
  return value
    .trim()
    .toLowerCase()
    .replace(/[^a-z0-9._-]+/g, "-")
    .replace(/^[-._]+|[-._]+$/g, "");
}

function buildPriorityOrder(
  hasCurseForge: boolean,
  hasModrinth: boolean,
  currentPriority: unknown
): string[] {
  const existing = Array.isArray(currentPriority)
    ? currentPriority.filter((v): v is string => typeof v === "string")
    : [];
  const allOptions = ["curseforge", "modrinth", "directUrl"];
  if (hasCurseForge && hasModrinth) {
    const valid =
      existing.length === 3 && allOptions.every((opt) => existing.includes(opt));
    return valid ? existing : ["curseforge", "modrinth", "directUrl"];
  }
  if (hasCurseForge) {
    return ["curseforge", "modrinth", "directUrl"];
  }
  if (hasModrinth) {
    return ["modrinth", "curseforge", "directUrl"];
  }
  return existing.length === 3 ? existing : ["curseforge", "modrinth", "directUrl"];
}

export function applyModLookupToModel(
  model: StructuredModel | null,
  schema: DocumentSchema,
  targetSectionKey: string,
  selection: SelectedPlatformArtifacts,
  options: HelperFillOptions = {}
): StructuredModel {
  const baseModel: StructuredModel = model ? { ...model } : {};
  const available = getAvailableHelperFillOptions(schema, targetSectionKey);

  const mrProjectId = selection.modrinthVersion ? selection.project.modrinth?.id || "" : "";
  const mrVersionId = selection.modrinthVersion?.id || "";
  const cfProjectId = selection.curseforgeFile ? selection.project.curseforge?.id || "" : "";
  const cfFileId = selection.curseforgeFile?.id || "";

  const existingTarget = baseModel[targetSectionKey] || {};
  const nextTarget: Record<string, string | boolean | number | string[] | Record<string, string>> = {
    ...existingTarget,
    modrinth_projectid: mrProjectId,
    modrinth_versionid: mrVersionId,
    curseforge_projectid: cfProjectId,
    curseforge_fileid: cfFileId
  };

  const suggestedFileName =
    selection.curseforgeFile?.fileName
    || selection.modrinthVersion?.primaryFile?.filename
    || selection.modrinthVersion?.files[0]?.filename
    || "";
  const suggestedIdentifier = sanitizeIdentifier(selection.project.slug || selection.project.title);

  if (options.fillPriority && available.supportsPriority) {
    nextTarget.priority = buildPriorityOrder(
      Boolean(cfProjectId && cfFileId),
      Boolean(mrProjectId && mrVersionId),
      existingTarget.priority
    );
  }

  let nextModel: StructuredModel = {
    ...baseModel,
    [targetSectionKey]: nextTarget
  };

  if (targetSectionKey.startsWith("remote.")) {
    if (options.fillSource && available.supportsSource && suggestedFileName) {
      nextTarget.source = suggestedFileName;
    }
    if (options.fillIdentifier && available.supportsIdentifier && suggestedIdentifier) {
      nextTarget.identifier = suggestedIdentifier;
    }
    return nextModel;
  }

  if ((options.fillSource && available.supportsSource) || (options.fillIdentifier && available.supportsIdentifier)) {
    const nextBasic = { ...(nextModel.basic || {}) };
    if (options.fillSource && available.supportsSource && suggestedFileName) {
      nextBasic.source = suggestedFileName;
    }
    if (options.fillIdentifier && available.supportsIdentifier && suggestedIdentifier) {
      nextBasic.identifier = suggestedIdentifier;
    }
    nextModel = {
      ...nextModel,
      basic: nextBasic
    };
  }

  if (options.fillDisplayName && available.supportsDisplayName) {
    const nextDisplayName = { ...(nextModel.DisplayName || {}) };
    if (selection.project.title) {
      nextDisplayName.en_us = selection.project.title;
    }
    if (selection.project.zhName) {
      nextDisplayName.zh_cn = selection.project.zhName;
    }
    nextModel = {
      ...nextModel,
      DisplayName: nextDisplayName
    };
  }

  return nextModel;
}
