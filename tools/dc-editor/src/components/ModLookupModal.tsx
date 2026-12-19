import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { EditorLocale, t } from "../i18n/editorI18n";
import { DocumentSchema, StructuredModel } from "../models/editor";
import {
  AvailableHelperFillOptions,
  HelperFillOptions,
  applyModLookupToModel,
  extractSectionLookupIds,
  getAvailableHelperFillOptions
} from "../services/modLookup/applyLookupResult";
import { ModLookupClientService } from "../services/modLookup/clientService";
import { getDefaultModLookupSettings } from "../services/modLookup/config";
import { getBuildEnvDefaults } from "../services/modLookup/envDefaults";
import { parseDirectLookupInput } from "../services/modLookup/core/urlParser";
import {
  ModResourceKind,
  SearchResponse,
  UnifiedModProject,
  UnifiedModVersion,
  VersionsQueryResult
} from "../services/modLookup/core/types";

export interface ModLookupModalProps {
  locale: EditorLocale;
  schema: DocumentSchema;
  targetSectionKey: string;
  model: StructuredModel | null;
  initialResourceKind: ModResourceKind;
  workspaceVersionHints: { gameVersion?: string; modLoader?: string };
  onApply(nextModel: StructuredModel): void;
  onClose(): void;
}

function SearchIcon() {
  return (
    <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <circle cx="9" cy="9" r="5.5" />
      <path d="m13.5 13.5 3.5 3.5" />
    </svg>
  );
}

function CloseIcon() {
  return (
    <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" aria-hidden="true">
      <path d="M5 5l10 10M15 5 5 15" />
    </svg>
  );
}

function BackIcon() {
  return (
    <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d="M12.5 5 7.5 10l5 5" />
    </svg>
  );
}

function ChevronRightIcon() {
  return (
    <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d="M7.5 5 12.5 10l-5 5" />
    </svg>
  );
}

function CheckIcon() {
  return (
    <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" strokeWidth="2.2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d="M4.5 10.5 8.5 14.5 15.5 6" />
    </svg>
  );
}

function formatDownloads(count: number, locale: EditorLocale): string {
  if (!Number.isFinite(count) || count <= 0) {
    return "0";
  }
  if (locale === "zh_cn") {
    if (count >= 100_000_000) {
      return `${(count / 100_000_000).toFixed(2)} 亿`;
    }
    if (count >= 10_000) {
      return `${(count / 10_000).toFixed(1)} 万`;
    }
    return String(count);
  }
  if (count >= 1_000_000) {
    return `${(count / 1_000_000).toFixed(1)}M`;
  }
  if (count >= 1_000) {
    return `${(count / 1_000).toFixed(1)}K`;
  }
  return String(count);
}

function formatDate(raw: string): string {
  if (!raw) {
    return "-";
  }
  const parsed = Date.parse(raw);
  if (!Number.isFinite(parsed)) {
    return raw.slice(0, 10);
  }
  return new Date(parsed).toISOString().slice(0, 10);
}

let sharedBrowserClient: ModLookupClientService | null = null;

function getSharedBrowserClient(): ModLookupClientService {
  if (!sharedBrowserClient) {
    sharedBrowserClient = new ModLookupClientService({
      initialSettings: getDefaultModLookupSettings(getBuildEnvDefaults()),
      persistSettings: false
    });
  }
  return sharedBrowserClient;
}

export function ModLookupModal(props: ModLookupModalProps) {
  const modLookupClient = getSharedBrowserClient();

  const existingIds = useMemo(
    () => extractSectionLookupIds(props.model, props.targetSectionKey),
    [props.model, props.targetSectionKey]
  );
  const availableHelpers: AvailableHelperFillOptions = useMemo(
    () => getAvailableHelperFillOptions(props.schema, props.targetSectionKey),
    [props.schema, props.targetSectionKey]
  );

  const [step, setStep] = useState<"search" | "versions">("search");
  const [query, setQuery] = useState("");
  const [resourceKind, setResourceKind] = useState<ModResourceKind>(props.initialResourceKind);
  const [searching, setSearching] = useState(false);
  const [searchError, setSearchError] = useState<string | null>(null);
  const [searchResponse, setSearchResponse] = useState<SearchResponse | null>(null);

  const [selectedProject, setSelectedProject] = useState<UnifiedModProject | null>(null);
  const [versionsLoading, setVersionsLoading] = useState(false);
  const [versionsError, setVersionsError] = useState<string | null>(null);
  const [versionsResult, setVersionsResult] = useState<VersionsQueryResult | null>(null);
  const [filterMcVersion, setFilterMcVersion] = useState("all");
  const [filterLoader, setFilterLoader] = useState("all");
  const [includePreRelease, setIncludePreRelease] = useState(true);
  const [autoRelaxedNotice, setAutoRelaxedNotice] = useState(false);

  const [selectedVersionKey, setSelectedVersionKey] = useState("");
  const [overrideCfFileId, setOverrideCfFileId] = useState("");
  const [overrideMrVersionId, setOverrideMrVersionId] = useState("");

  const [helperOptions, setHelperOptions] = useState<HelperFillOptions>({
    fillSource: false,
    fillIdentifier: false,
    fillDisplayName: false,
    fillPriority: false
  });

  const [replaceTarget, setReplaceTarget] = useState<"curseforge" | "modrinth" | null>(null);
  const [replaceQuery, setReplaceQuery] = useState("");
  const [replaceSearching, setReplaceSearching] = useState(false);
  const [replaceCandidates, setReplaceCandidates] = useState<UnifiedModProject[]>([]);

  const searchAbortRef = useRef<AbortController | null>(null);
  const versionsAbortRef = useRef<AbortController | null>(null);
  const replaceAbortRef = useRef<AbortController | null>(null);
  const skipDebounceRef = useRef(false);

  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === "Escape") {
        if (replaceTarget) {
          setReplaceTarget(null);
          return;
        }
        props.onClose();
      }
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [props, replaceTarget]);

  useEffect(() => {
    return () => {
      searchAbortRef.current?.abort();
      versionsAbortRef.current?.abort();
      replaceAbortRef.current?.abort();
    };
  }, []);

  const runSearch = useCallback(async (rawQuery: string, kind: ModResourceKind) => {
    const trimmed = rawQuery.trim();
    searchAbortRef.current?.abort();
    if (!trimmed) {
      setSearching(false);
      setSearchError(null);
      setSearchResponse(null);
      return;
    }
    const controller = new AbortController();
    searchAbortRef.current = controller;
    setSearching(true);
    setSearchError(null);
    try {
      const response = await modLookupClient.search(trimmed, kind, 12, controller.signal);
      if (controller.signal.aborted) {
        return;
      }
      setSearchResponse(response);
    } catch (error) {
      if (controller.signal.aborted) {
        return;
      }
      setSearchError(error instanceof Error ? error.message : t(props.locale, "modLookupSearchFailed"));
    } finally {
      if (!controller.signal.aborted) {
        setSearching(false);
      }
    }
  }, [modLookupClient, props.locale]);

  useEffect(() => {
    if (step !== "search") {
      return;
    }
    if (skipDebounceRef.current) {
      skipDebounceRef.current = false;
      return;
    }
    const trimmed = query.trim();
    if (!trimmed) {
      setSearchResponse(null);
      setSearchError(null);
      return;
    }
    const timer = window.setTimeout(() => {
      void runSearch(trimmed, resourceKind);
    }, 400);
    return () => window.clearTimeout(timer);
  }, [query, resourceKind, runSearch, step]);

  const applySelectedVersionRow = useCallback((version: UnifiedModVersion | undefined) => {
    if (!version) {
      setSelectedVersionKey("");
      setOverrideCfFileId("");
      setOverrideMrVersionId("");
      return;
    }
    setSelectedVersionKey(version.key);
    setOverrideCfFileId(version.curseforgeFile?.id || "");
    setOverrideMrVersionId(version.modrinthVersion?.id || "");
  }, []);

  const loadVersionsForProject = useCallback(
    async (
      project: UnifiedModProject,
      mcVersion: string,
      loader: string,
      preRelease: boolean,
      options: { skipResolve?: boolean; allowWorkspaceAutoRelax?: boolean; hintVersionOrFileId?: string } = {}
    ) => {
      versionsAbortRef.current?.abort();
      const controller = new AbortController();
      versionsAbortRef.current = controller;
      setVersionsLoading(true);
      setVersionsError(null);

      try {
        let resolvedProject = project;
        if (!options.skipResolve && (!project.curseforge || !project.modrinth)) {
          resolvedProject = await modLookupClient.resolveProjectPair(project, controller.signal);
          if (controller.signal.aborted) {
            return;
          }
          setSelectedProject(resolvedProject);
        }

        let res = await modLookupClient.fetchPairedVersions(
          resolvedProject,
          {
            gameVersion: mcVersion,
            loader,
            includePreRelease: preRelease,
            skipResolve: true
          },
          controller.signal
        );
        if (controller.signal.aborted) {
          return;
        }

        if (
          options.allowWorkspaceAutoRelax
          && res.versions.length === 0
          && (mcVersion !== "all" || loader !== "all")
        ) {
          setFilterMcVersion("all");
          setFilterLoader("all");
          setAutoRelaxedNotice(true);
          res = await modLookupClient.fetchPairedVersions(
            resolvedProject,
            {
              gameVersion: "all",
              loader: "all",
              includePreRelease: preRelease,
              skipResolve: true
            },
            controller.signal
          );
          if (controller.signal.aborted) {
            return;
          }
        }

        setSelectedProject(res.project);
        setVersionsResult(res);

        const hintId = options.hintVersionOrFileId;
        const hintedRow = hintId
          ? res.versions.find(
              (v) => v.curseforgeFile?.id === hintId || v.modrinthVersion?.id === hintId
            )
          : undefined;
        const defaultRow =
          hintedRow
          || res.versions.find((v) => v.releaseChannel === "release" && v.curseforgeFile && v.modrinthVersion)
          || res.versions.find((v) => v.releaseChannel === "release")
          || res.versions[0];
        applySelectedVersionRow(defaultRow);
      } catch (error) {
        if (controller.signal.aborted) {
          return;
        }
        setVersionsError(error instanceof Error ? error.message : t(props.locale, "modLookupVersionsFailed"));
      } finally {
        if (!controller.signal.aborted) {
          setVersionsLoading(false);
        }
      }
    },
    [applySelectedVersionRow, modLookupClient, props.locale]
  );

  const openVersionsStep = (project: UnifiedModProject) => {
    const initialMc = props.workspaceVersionHints.gameVersion || "all";
    const initialLoader = project.kind === "mod" && props.workspaceVersionHints.modLoader
      ? props.workspaceVersionHints.modLoader
      : "all";
    const parsedDirect = parseDirectLookupInput(query);

    setStep("versions");
    setSelectedProject(project);
    setVersionsResult(null);
    setReplaceTarget(null);
    setAutoRelaxedNotice(false);
    setFilterMcVersion(initialMc);
    setFilterLoader(initialLoader);
    setSelectedVersionKey("");
    setOverrideCfFileId("");
    setOverrideMrVersionId("");

    void loadVersionsForProject(project, initialMc, initialLoader, includePreRelease, {
      skipResolve: false,
      allowWorkspaceAutoRelax: initialMc !== "all" || initialLoader !== "all",
      hintVersionOrFileId: parsedDirect?.versionOrFileId
    });
  };

  const openExistingIdsStep = async () => {
    versionsAbortRef.current?.abort();
    const controller = new AbortController();
    versionsAbortRef.current = controller;
    setStep("versions");
    setVersionsLoading(true);
    setVersionsError(null);
    try {
      const resolved = await modLookupClient.resolveExistingIds(
        { cfId: existingIds.cfId, mrId: existingIds.mrId },
        controller.signal
      );
      if (controller.signal.aborted) {
        return;
      }
      if (!resolved) {
        setStep("search");
        setSearchError(t(props.locale, "modLookupExistingNotFound"));
        setVersionsLoading(false);
        return;
      }
      const initialMc = props.workspaceVersionHints.gameVersion || "all";
      const initialLoader = resolved.kind === "mod" && props.workspaceVersionHints.modLoader
        ? props.workspaceVersionHints.modLoader
        : "all";
      setSelectedProject(resolved);
      setFilterMcVersion(initialMc);
      setFilterLoader(initialLoader);
      await loadVersionsForProject(resolved, initialMc, initialLoader, includePreRelease, {
        skipResolve: true,
        allowWorkspaceAutoRelax: initialMc !== "all" || initialLoader !== "all"
      });
    } catch (error) {
      if (!controller.signal.aborted) {
        setStep("search");
        setSearchError(error instanceof Error ? error.message : t(props.locale, "modLookupExistingNotFound"));
        setVersionsLoading(false);
      }
    }
  };

  const runPlatformReplaceSearch = async (target: "curseforge" | "modrinth", text: string) => {
    const trimmed = text.trim();
    if (!trimmed || !selectedProject) {
      return;
    }
    replaceAbortRef.current?.abort();
    const controller = new AbortController();
    replaceAbortRef.current = controller;
    setReplaceSearching(true);
    try {
      const res = await modLookupClient.search(trimmed, selectedProject.kind, 12, controller.signal);
      if (controller.signal.aborted) {
        return;
      }
      const filtered = res.items.filter((item) =>
        target === "curseforge" ? Boolean(item.curseforge) : Boolean(item.modrinth)
      );
      setReplaceCandidates(filtered);
    } catch {
      if (!controller.signal.aborted) {
        setReplaceCandidates([]);
      }
    } finally {
      if (!controller.signal.aborted) {
        setReplaceSearching(false);
      }
    }
  };

  const applyPlatformReplacement = (target: "curseforge" | "modrinth", candidate: UnifiedModProject) => {
    if (!selectedProject) {
      return;
    }
    const nextProject: UnifiedModProject = {
      ...selectedProject,
      ...(target === "curseforge"
        ? { curseforge: candidate.curseforge }
        : { modrinth: candidate.modrinth }),
      pairConfidence:
        (target === "curseforge" ? Boolean(selectedProject.modrinth && candidate.curseforge) : Boolean(selectedProject.curseforge && candidate.modrinth))
          ? "slug-author"
          : "single-platform",
      pairReason: t(props.locale, "modLookupManualOverride")
    };
    setSelectedProject(nextProject);
    setReplaceTarget(null);
    setReplaceCandidates([]);
    void loadVersionsForProject(nextProject, filterMcVersion, filterLoader, includePreRelease, {
      skipResolve: true
    });
  };

  const clearPlatformBinding = (target: "curseforge" | "modrinth") => {
    if (!selectedProject) {
      return;
    }
    const nextProject: UnifiedModProject = {
      ...selectedProject,
      ...(target === "curseforge" ? { curseforge: undefined } : { modrinth: undefined }),
      pairConfidence: "single-platform",
      pairReason: t(props.locale, "modLookupManualOverride")
    };
    if (!nextProject.curseforge && !nextProject.modrinth) {
      return;
    }
    setSelectedProject(nextProject);
    if (target === "curseforge") {
      setOverrideCfFileId("");
    } else {
      setOverrideMrVersionId("");
    }
    void loadVersionsForProject(nextProject, filterMcVersion, filterLoader, includePreRelease, {
      skipResolve: true
    });
  };

  const chosenCfFile = useMemo(
    () => versionsResult?.allCurseForgeFiles.find((f) => f.id === overrideCfFileId),
    [overrideCfFileId, versionsResult?.allCurseForgeFiles]
  );

  const chosenMrVersion = useMemo(
    () => versionsResult?.allModrinthVersions.find((v) => v.id === overrideMrVersionId),
    [overrideMrVersionId, versionsResult?.allModrinthVersions]
  );

  const mrDropdownOptions = useMemo(() => {
    const all = versionsResult?.allModrinthVersions || [];
    const filtered = all.filter((v) => {
      if (v.id === overrideMrVersionId) {
        return true;
      }
      if (filterMcVersion !== "all" && !v.gameVersions.includes(filterMcVersion)) {
        return false;
      }
      if (filterLoader !== "all" && v.loaders.length > 0 && !v.loaders.includes(filterLoader)) {
        return false;
      }
      return true;
    });
    return (filtered.length > 0 ? filtered : all).slice(0, 60);
  }, [filterLoader, filterMcVersion, overrideMrVersionId, versionsResult?.allModrinthVersions]);

  const canConfirm = Boolean(selectedProject && (chosenCfFile || chosenMrVersion));

  const previewIds = {
    modrinthProject: chosenMrVersion && selectedProject?.modrinth?.id ? selectedProject.modrinth.id : "",
    modrinthVersion: chosenMrVersion?.id || "",
    curseforgeProject: chosenCfFile && selectedProject?.curseforge?.id ? selectedProject.curseforge.id : "",
    curseforgeFile: chosenCfFile?.id || ""
  };

  const handleConfirmApply = () => {
    if (!selectedProject || (!chosenCfFile && !chosenMrVersion)) {
      return;
    }
    const nextModel = applyModLookupToModel(
      props.model,
      props.schema,
      props.targetSectionKey,
      {
        project: selectedProject,
        curseforgeFile: chosenCfFile,
        modrinthVersion: chosenMrVersion
      },
      helperOptions
    );
    props.onApply(nextModel);
  };

  const kindOptions: Array<{ value: ModResourceKind; labelKey: string }> = [
    { value: "mod", labelKey: "modLookupKindMod" },
    { value: "resourcepack", labelKey: "modLookupKindResourcePack" },
    { value: "datapack", labelKey: "modLookupKindDataPack" },
    { value: "shader", labelKey: "modLookupKindShader" },
    { value: "all", labelKey: "modLookupKindAll" }
  ];

  return (
    <div
      className="mod-lookup-backdrop"
      role="dialog"
      aria-modal="true"
      aria-label={t(props.locale, "modLookupTitle")}
      onMouseDown={(event) => {
        if (event.target === event.currentTarget) {
          props.onClose();
        }
      }}
    >
      <div className={`mod-lookup-modal ${step === "versions" ? "is-versions" : "is-search"}`}>
        <div className="mod-lookup-header">
          {step === "search" ? (
            <h2 className="mod-lookup-title">{t(props.locale, "modLookupTitle")}</h2>
          ) : (
            <div className="mod-lookup-header-left">
              <button
                type="button"
                className="mod-lookup-back-btn"
                onClick={() => {
                  versionsAbortRef.current?.abort();
                  setStep("search");
                  setReplaceTarget(null);
                }}
              >
                <BackIcon />
                <span>{t(props.locale, "modLookupBackToSearch")}</span>
              </button>
              {selectedProject && (
                <div className="mod-lookup-header-project">
                  <div className="mod-lookup-mini-icon">
                    {selectedProject.iconUrl ? (
                      <img src={selectedProject.iconUrl} alt="" />
                    ) : (
                      <span>{selectedProject.title.slice(0, 2).toUpperCase()}</span>
                    )}
                  </div>
                  <strong className="mod-lookup-header-project-title">{selectedProject.title}</strong>
                  {selectedProject.zhName && selectedProject.zhName.toLowerCase() !== selectedProject.title.toLowerCase() && (
                    <span className="mod-lookup-zh-tag">{selectedProject.zhName}</span>
                  )}
                </div>
              )}
            </div>
          )}
          <button
            type="button"
            className="mod-lookup-icon-btn"
            aria-label={t(props.locale, "modLookupClose")}
            onClick={props.onClose}
          >
            <CloseIcon />
          </button>
        </div>

        {step === "search" && (
          <>
            <div className="mod-lookup-search-controls">
              {(existingIds.cfId || existingIds.mrId) && (
                <div className="mod-lookup-existing-banner">
                  <span className="mod-lookup-existing-text">
                    {t(props.locale, "modLookupExistingFound", {
                      cf: existingIds.cfId || "-",
                      mr: existingIds.mrId || "-"
                    })}
                  </span>
                  <button
                    type="button"
                    className="mod-lookup-ghost-btn is-accent"
                    onClick={() => void openExistingIdsStep()}
                  >
                    {t(props.locale, "modLookupLoadExisting")}
                  </button>
                </div>
              )}

              <div className="mod-lookup-search-box">
                <span className="mod-lookup-search-icon">
                  <SearchIcon />
                </span>
                <input
                  type="text"
                  autoFocus
                  value={query}
                  placeholder={t(props.locale, "modLookupSearchPlaceholder")}
                  onChange={(e) => setQuery(e.target.value)}
                  onKeyDown={(e) => {
                    if (e.key === "Enter") {
                      skipDebounceRef.current = true;
                      void runSearch(query, resourceKind);
                    }
                  }}
                />
                {query && (
                  <button
                    type="button"
                    className="mod-lookup-clear-btn"
                    aria-label={t(props.locale, "modLookupClearSearch")}
                    onClick={() => {
                      searchAbortRef.current?.abort();
                      setQuery("");
                      setSearchResponse(null);
                      setSearchError(null);
                      setSearching(false);
                    }}
                  >
                    <CloseIcon />
                  </button>
                )}
                <button
                  type="button"
                  className="mod-lookup-primary-btn"
                  disabled={!query.trim() || searching}
                  onClick={() => {
                    skipDebounceRef.current = true;
                    void runSearch(query, resourceKind);
                  }}
                >
                  {searching ? t(props.locale, "modLookupSearching") : t(props.locale, "modLookupSearchBtn")}
                </button>
              </div>

              <div className="mod-lookup-kind-segment" role="tablist">
                {kindOptions.map((item) => (
                  <button
                    key={item.value}
                    type="button"
                    role="tab"
                    aria-selected={resourceKind === item.value}
                    className={resourceKind === item.value ? "active" : ""}
                    onClick={() => setResourceKind(item.value)}
                  >
                    {t(props.locale, item.labelKey)}
                  </button>
                ))}
              </div>
            </div>

            <div className="mod-lookup-body mod-lookup-search-body">
              {searchResponse?.warnings && searchResponse.warnings.length > 0 && (
                <div className="mod-lookup-notice warn">{searchResponse.warnings.join(" | ")}</div>
              )}
              {searchError && <div className="mod-lookup-notice error">{searchError}</div>}

              {!query.trim() && !searching && !searchResponse && (
                <div className="mod-lookup-empty-state">
                  <div className="mod-lookup-empty-icon">
                    <SearchIcon />
                  </div>
                  <p>{t(props.locale, "modLookupEmptyHint")}</p>
                </div>
              )}

              {searching && (
                <div className="mod-lookup-loading">
                  <span className="mod-lookup-spinner" aria-hidden="true" />
                  <span>{t(props.locale, "modLookupSearchingHint")}</span>
                </div>
              )}

              {!searching && searchResponse && searchResponse.items.length === 0 && (
                <div className="mod-lookup-empty-state">
                  <p>{t(props.locale, "modLookupNoResults")}</p>
                </div>
              )}

              {!searching && searchResponse && searchResponse.items.length > 0 && (
                <div className="mod-lookup-results">
                  {searchResponse.items.map((item) => (
                    <button
                      key={item.key}
                      type="button"
                      className="mod-lookup-project-card"
                      onClick={() => openVersionsStep(item)}
                    >
                      <div className="mod-lookup-project-icon">
                        {item.iconUrl ? (
                          <img src={item.iconUrl} alt="" loading="lazy" />
                        ) : (
                          <span>{item.title.slice(0, 2).toUpperCase()}</span>
                        )}
                      </div>
                      <div className="mod-lookup-project-info">
                        <div className="mod-lookup-project-top">
                          <span className="mod-lookup-project-title">{item.title}</span>
                          {item.zhName && item.zhName.toLowerCase() !== item.title.toLowerCase() && (
                            <span className="mod-lookup-zh-tag">{item.zhName}</span>
                          )}
                        </div>
                        {((props.locale === "zh_cn" ? item.zhSummary : undefined) || item.summary) && (
                          <div className="mod-lookup-project-desc">
                            {(props.locale === "zh_cn" ? item.zhSummary : undefined) || item.summary}
                          </div>
                        )}
                        <div className="mod-lookup-project-meta">
                          {item.authors.length > 0 && (
                            <span>{item.authors.slice(0, 2).join(", ")}</span>
                          )}
                          <span>
                            {t(props.locale, "modLookupDownloads", {
                              count: formatDownloads(item.downloads, props.locale)
                            })}
                          </span>
                          {item.curseforge && (
                            <span className="mod-lookup-platform-chip cf">CF · {item.curseforge.id}</span>
                          )}
                          {item.modrinth && (
                            <span className="mod-lookup-platform-chip mr">MR · {item.modrinth.id}</span>
                          )}
                        </div>
                      </div>
                      <span className="mod-lookup-card-arrow">
                        <ChevronRightIcon />
                      </span>
                    </button>
                  ))}
                </div>
              )}
            </div>
          </>
        )}

        {step === "versions" && selectedProject && (
          <>
            <div className="mod-lookup-body mod-lookup-versions-body">
              <div className="mod-lookup-pair-grid">
                <div className={`mod-lookup-pair-card ${selectedProject.curseforge ? "is-bound" : "is-unbound"}`}>
                  <div className="mod-lookup-pair-card-head">
                    <span className="mod-lookup-platform-label">
                      <span className="mod-lookup-dot cf" aria-hidden="true" />
                      CurseForge
                    </span>
                    <div className="mod-lookup-pair-actions">
                      <button
                        type="button"
                        className="mod-lookup-ghost-btn"
                        onClick={() => {
                          setReplaceTarget(replaceTarget === "curseforge" ? null : "curseforge");
                          setReplaceQuery(selectedProject.title);
                          setReplaceCandidates([]);
                        }}
                      >
                        {t(props.locale, "modLookupReplacePlatform")}
                      </button>
                      {selectedProject.curseforge && selectedProject.modrinth && (
                        <button
                          type="button"
                          className="mod-lookup-ghost-btn is-muted"
                          onClick={() => clearPlatformBinding("curseforge")}
                        >
                          {t(props.locale, "modLookupClearPlatform")}
                        </button>
                      )}
                    </div>
                  </div>
                  {selectedProject.curseforge ? (
                    <div className="mod-lookup-pair-body">
                      <div className="mod-lookup-pair-name">{selectedProject.curseforge.name}</div>
                      <div className="mod-lookup-pair-sub">
                        <code>{selectedProject.curseforge.id}</code> · <code>{selectedProject.curseforge.slug}</code>
                      </div>
                    </div>
                  ) : (
                    <div className="mod-lookup-pair-missing">{t(props.locale, "modLookupPlatformUnbound")}</div>
                  )}
                </div>

                <div className={`mod-lookup-pair-card ${selectedProject.modrinth ? "is-bound" : "is-unbound"}`}>
                  <div className="mod-lookup-pair-card-head">
                    <span className="mod-lookup-platform-label">
                      <span className="mod-lookup-dot mr" aria-hidden="true" />
                      Modrinth
                    </span>
                    <div className="mod-lookup-pair-actions">
                      <button
                        type="button"
                        className="mod-lookup-ghost-btn"
                        onClick={() => {
                          setReplaceTarget(replaceTarget === "modrinth" ? null : "modrinth");
                          setReplaceQuery(selectedProject.title);
                          setReplaceCandidates([]);
                        }}
                      >
                        {t(props.locale, "modLookupReplacePlatform")}
                      </button>
                      {selectedProject.modrinth && selectedProject.curseforge && (
                        <button
                          type="button"
                          className="mod-lookup-ghost-btn is-muted"
                          onClick={() => clearPlatformBinding("modrinth")}
                        >
                          {t(props.locale, "modLookupClearPlatform")}
                        </button>
                      )}
                    </div>
                  </div>
                  {selectedProject.modrinth ? (
                    <div className="mod-lookup-pair-body">
                      <div className="mod-lookup-pair-name">{selectedProject.modrinth.title}</div>
                      <div className="mod-lookup-pair-sub">
                        <code>{selectedProject.modrinth.id}</code> · <code>{selectedProject.modrinth.slug}</code>
                      </div>
                    </div>
                  ) : (
                    <div className="mod-lookup-pair-missing">{t(props.locale, "modLookupPlatformUnbound")}</div>
                  )}
                </div>
              </div>

              {replaceTarget && (
                <div className="mod-lookup-replace-box">
                  <div className="mod-lookup-search-box is-compact">
                    <span className="mod-lookup-search-icon">
                      <SearchIcon />
                    </span>
                    <input
                      type="text"
                      value={replaceQuery}
                      placeholder={t(props.locale, "modLookupReplacePlaceholder", {
                        platform: replaceTarget === "curseforge" ? "CurseForge" : "Modrinth"
                      })}
                      onChange={(e) => setReplaceQuery(e.target.value)}
                      onKeyDown={(e) => {
                        if (e.key === "Enter") {
                          void runPlatformReplaceSearch(replaceTarget, replaceQuery);
                        }
                      }}
                    />
                    <button
                      type="button"
                      className="mod-lookup-primary-btn"
                      disabled={replaceSearching || !replaceQuery.trim()}
                      onClick={() => void runPlatformReplaceSearch(replaceTarget, replaceQuery)}
                    >
                      {replaceSearching ? t(props.locale, "modLookupSearching") : t(props.locale, "modLookupSearchBtn")}
                    </button>
                  </div>
                  {replaceCandidates.length > 0 && (
                    <div className="mod-lookup-replace-list">
                      {replaceCandidates.map((cand) => {
                        const side = replaceTarget === "curseforge" ? cand.curseforge : cand.modrinth;
                        if (!side) {
                          return null;
                        }
                        return (
                          <button
                            key={`${replaceTarget}-${side.id}`}
                            type="button"
                            className="mod-lookup-replace-item"
                            onClick={() => applyPlatformReplacement(replaceTarget, cand)}
                          >
                            <span className="mod-lookup-replace-item-title">
                              <strong>{cand.title}</strong>
                              <code>{side.id}</code>
                            </span>
                            <span className="mod-lookup-pair-sub">{side.slug}</span>
                          </button>
                        );
                      })}
                    </div>
                  )}
                </div>
              )}

              <div className="mod-lookup-version-filters">
                <select
                  value={filterMcVersion}
                  onChange={(e) => {
                    const nextMc = e.target.value;
                    setAutoRelaxedNotice(false);
                    setFilterMcVersion(nextMc);
                    void loadVersionsForProject(selectedProject, nextMc, filterLoader, includePreRelease, {
                      skipResolve: true
                    });
                  }}
                >
                  <option value="all">{t(props.locale, "modLookupAllMcVersions")}</option>
                  {(versionsResult?.availableGameVersions || []).map((gv) => (
                    <option key={gv} value={gv}>
                      MC {gv}
                    </option>
                  ))}
                </select>

                <select
                  value={filterLoader}
                  onChange={(e) => {
                    const nextLoader = e.target.value;
                    setAutoRelaxedNotice(false);
                    setFilterLoader(nextLoader);
                    void loadVersionsForProject(selectedProject, filterMcVersion, nextLoader, includePreRelease, {
                      skipResolve: true
                    });
                  }}
                >
                  <option value="all">{t(props.locale, "modLookupAllLoaders")}</option>
                  {(versionsResult?.availableLoaders || []).map((loader) => (
                    <option key={loader} value={loader}>
                      {loader}
                    </option>
                  ))}
                </select>

                <label className="mod-lookup-checkbox">
                  <input
                    type="checkbox"
                    checked={includePreRelease}
                    onChange={(e) => {
                      const nextPre = e.target.checked;
                      setIncludePreRelease(nextPre);
                      void loadVersionsForProject(selectedProject, filterMcVersion, filterLoader, nextPre, {
                        skipResolve: true
                      });
                    }}
                  />
                  <span>{t(props.locale, "modLookupIncludePreRelease")}</span>
                </label>
              </div>

              {autoRelaxedNotice && (
                <div className="mod-lookup-notice info">{t(props.locale, "modLookupAutoRelaxedFilter")}</div>
              )}
              {versionsResult?.warnings && versionsResult.warnings.length > 0 && (
                <div className="mod-lookup-notice warn">{versionsResult.warnings.join(" | ")}</div>
              )}
              {versionsError && <div className="mod-lookup-notice error">{versionsError}</div>}

              {versionsLoading ? (
                <div className="mod-lookup-loading">
                  <span className="mod-lookup-spinner" aria-hidden="true" />
                  <span>{t(props.locale, "modLookupLoadingVersions")}</span>
                </div>
              ) : (
                <div className="mod-lookup-versions-list">
                  {(!versionsResult || versionsResult.versions.length === 0) && (
                    <div className="mod-lookup-empty-state is-inline">
                      <p>{t(props.locale, "modLookupNoVersions")}</p>
                    </div>
                  )}
                  {(versionsResult?.versions || []).map((ver) => {
                    const isSelected = selectedVersionKey === ver.key;
                    return (
                      <button
                        key={ver.key}
                        type="button"
                        className={`mod-lookup-version-row ${isSelected ? "selected" : ""}`}
                        onClick={() => applySelectedVersionRow(ver)}
                      >
                        <div className="mod-lookup-version-main">
                          <span className="mod-lookup-version-left">
                            <span className="mod-lookup-version-num">{ver.displayVersion}</span>
                            <span className={`mod-lookup-channel ${ver.releaseChannel}`}>
                              {ver.releaseChannel}
                            </span>
                            {ver.loaders.length > 0 && (
                              <span className="mod-lookup-tags">{ver.loaders.join(" / ")}</span>
                            )}
                            {ver.gameVersions.length > 0 && (
                              <span className="mod-lookup-tags">
                                {ver.gameVersions.slice(0, 3).join(", ")}
                                {ver.gameVersions.length > 3 ? ` +${ver.gameVersions.length - 3}` : ""}
                              </span>
                            )}
                          </span>
                          <span className="mod-lookup-version-right">
                            <span className="mod-lookup-version-date">{formatDate(ver.datePublished)}</span>
                            {isSelected && (
                              <span className="mod-lookup-check-icon">
                                <CheckIcon />
                              </span>
                            )}
                          </span>
                        </div>
                        <div className="mod-lookup-version-sub">
                          <span>
                            {ver.curseforgeFile
                              ? `CF #${ver.curseforgeFile.id} · ${ver.curseforgeFile.fileName}`
                              : "CF: —"}
                          </span>
                          <span>
                            {ver.modrinthVersion
                              ? `MR ${ver.modrinthVersion.id} · ${ver.modrinthVersion.primaryFile?.filename || ver.modrinthVersion.versionNumber}`
                              : "MR: —"}
                          </span>
                        </div>
                      </button>
                    );
                  })}
                </div>
              )}

              {versionsResult && (
                <div className="mod-lookup-preview-panel">
                  <div className="mod-lookup-manual-pickers">
                    <div className="mod-lookup-select-field">
                      <label>{t(props.locale, "modLookupManualCfFile")}</label>
                      <select
                        value={overrideCfFileId}
                        onChange={(e) => setOverrideCfFileId(e.target.value)}
                      >
                        <option value="">{t(props.locale, "modLookupLeaveEmpty")}</option>
                        {versionsResult.allCurseForgeFiles.map((file) => (
                          <option key={file.id} value={file.id}>
                            #{file.id} - {file.fileName || file.displayName}
                          </option>
                        ))}
                      </select>
                    </div>
                    <div className="mod-lookup-select-field">
                      <label>{t(props.locale, "modLookupManualMrVersion")}</label>
                      <select
                        value={overrideMrVersionId}
                        onChange={(e) => setOverrideMrVersionId(e.target.value)}
                      >
                        <option value="">{t(props.locale, "modLookupLeaveEmpty")}</option>
                        {mrDropdownOptions.map((ver) => (
                          <option key={ver.id} value={ver.id}>
                            {ver.id} - {ver.versionNumber} ({ver.loaders.join("/")} {ver.gameVersions.slice(0, 2).join(",")})
                          </option>
                        ))}
                      </select>
                    </div>
                  </div>

                  <div className="mod-lookup-id-preview">
                    <div>
                      <span>curseforge_projectid</span>
                      <code>{previewIds.curseforgeProject || "—"}</code>
                    </div>
                    <div>
                      <span>curseforge_fileid</span>
                      <code>{previewIds.curseforgeFile || "—"}</code>
                    </div>
                    <div>
                      <span>modrinth_projectid</span>
                      <code>{previewIds.modrinthProject || "—"}</code>
                    </div>
                    <div>
                      <span>modrinth_versionid</span>
                      <code>{previewIds.modrinthVersion || "—"}</code>
                    </div>
                  </div>

                  {(availableHelpers.supportsSource
                    || availableHelpers.supportsIdentifier
                    || availableHelpers.supportsDisplayName
                    || availableHelpers.supportsPriority) && (
                    <div className="mod-lookup-helper-options">
                      {availableHelpers.supportsSource && (
                        <label className="mod-lookup-checkbox">
                          <input
                            type="checkbox"
                            checked={Boolean(helperOptions.fillSource)}
                            onChange={(e) => setHelperOptions({ ...helperOptions, fillSource: e.target.checked })}
                          />
                          <span>{t(props.locale, "modLookupFillSource")}</span>
                        </label>
                      )}
                      {availableHelpers.supportsIdentifier && (
                        <label className="mod-lookup-checkbox">
                          <input
                            type="checkbox"
                            checked={Boolean(helperOptions.fillIdentifier)}
                            onChange={(e) => setHelperOptions({ ...helperOptions, fillIdentifier: e.target.checked })}
                          />
                          <span>{t(props.locale, "modLookupFillIdentifier")}</span>
                        </label>
                      )}
                      {availableHelpers.supportsDisplayName && (
                        <label className="mod-lookup-checkbox">
                          <input
                            type="checkbox"
                            checked={Boolean(helperOptions.fillDisplayName)}
                            onChange={(e) => setHelperOptions({ ...helperOptions, fillDisplayName: e.target.checked })}
                          />
                          <span>{t(props.locale, "modLookupFillDisplayName")}</span>
                        </label>
                      )}
                      {availableHelpers.supportsPriority && (
                        <label className="mod-lookup-checkbox">
                          <input
                            type="checkbox"
                            checked={Boolean(helperOptions.fillPriority)}
                            onChange={(e) => setHelperOptions({ ...helperOptions, fillPriority: e.target.checked })}
                          />
                          <span>{t(props.locale, "modLookupFillPriority")}</span>
                        </label>
                      )}
                    </div>
                  )}
                </div>
              )}
            </div>

            <div className="mod-lookup-footer">
              <button type="button" className="mod-lookup-secondary-btn" onClick={props.onClose}>
                {t(props.locale, "modLookupCancel")}
              </button>
              <button
                type="button"
                className="mod-lookup-primary-btn"
                disabled={!canConfirm}
                onClick={handleConfirmApply}
              >
                {t(props.locale, "modLookupConfirmApply")}
              </button>
            </div>
          </>
        )}
      </div>
    </div>
  );
}
