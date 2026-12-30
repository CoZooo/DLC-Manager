import { useEffect, useLayoutEffect, useMemo, useRef, useState } from "react";
import JSZip from "jszip";
import { ChevronRight, FileCode2, FilePlus2, FolderOpen, PackageOpen } from "lucide-react";
import { Sidebar } from "../components/Sidebar";
import { editorParams, embeddedHost } from "../runtime/tauri";
import { NoticePreview } from "../components/NoticePreview";
import { RawDcEditor } from "../components/RawDcEditor";
import { StructuredEditor } from "../components/StructuredEditor";
import { Toolbar } from "../components/Toolbar";
import {
  DocumentSchema,
  DocumentType,
  EditorDocument,
  EditorTargetVersion,
  StructuredModel,
  ValidationIssue
} from "../models/editor";
import {
  ALL_DOCUMENT_TYPES,
  getConfigurableDocumentTypes,
  getDocumentSchemas,
  isEditorTargetVersion
} from "../schemas/versionedSchemas";
import { EditorBackend } from "../services/backend/EditorBackend";
import type { DesktopDraft } from "../services/document/desktopDraft";
import { LocalBackend } from "../services/backend/LocalBackend";
import {
  deriveDocumentNaming,
  documentSavePath,
  effectiveDocumentName,
  isFixedFileNameDocument
} from "../services/document/documentNaming";
import { formatPresetListFieldsInRaw, serializeStructuredDocumentWithPreservedRaw } from "../services/document/simpleDc";
import { EDITOR_LOCALE_STORAGE_KEY, EditorLocale, t, translateStaticText } from "../i18n/editorI18n";
import { detectWorkspaceVersionHints } from "../services/modLookup/applyLookupResult";
import {
  EditorTheme,
  applyEditorTheme,
  isEditorTheme,
  persistEditorTheme,
  resolveInitialTheme
} from "../services/theme";

declare global {
  interface Window {
    __dlcEditorSetLocale?: (locale: EditorLocale) => void;
    __dlcEditorSetTheme?: (theme: EditorTheme) => void;
  }
}

const APP_STATE_STORAGE_KEY = "dlc-manager-dc-editor-state-v1";

function makeDocumentId(): string {
  return `${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
}

function stripExtension(name: string): string {
  const dot = name.lastIndexOf(".");
  return dot > 0 ? name.slice(0, dot) : name;
}

function toIdentifier(name: string): string {
  return stripExtension(name)
    .replace(/[^A-Za-z0-9._-]+/g, "_")
    .replace(/^_+|_+$/g, "");
}

function guessDlcTypeFromFileName(name: string): string | null {
  const lower = name.toLowerCase();
  if (lower.endsWith(".jar")) {
    return "mod";
  }
  if (lower.endsWith(".properties") || lower.endsWith(".toml") || lower.endsWith(".cfg") || lower.endsWith(".ini") || lower.endsWith(".yaml") || lower.endsWith(".yml")) {
    return "config";
  }
  return null;
}

type EditorView = "form" | "raw" | "preview" | "validation";

interface PersistedAppState {
  targetVersion: EditorTargetVersion;
  currentType: DocumentType;
  documents: EditorDocument[];
  activeDocumentId: string | null;
  activeView: EditorView;
  sidebarVisible: boolean;
  homeVisible: boolean;
  status: string;
}

interface DocumentHistoryEntry {
  name: string;
  lastIdentifier?: string;
  rawText: string;
  structuredModel: StructuredModel | null;
  structuredEnabled: boolean;
}

interface DocumentHistoryState {
  docId: string | null;
  past: DocumentHistoryEntry[];
  future: DocumentHistoryEntry[];
}

function isDocumentTypeValue(value: unknown): value is DocumentType {
  return typeof value === "string" && (ALL_DOCUMENT_TYPES as string[]).includes(value);
}

function isEditorViewValue(value: unknown): value is EditorView {
  return value === "form" || value === "raw" || value === "preview" || value === "validation";
}

function loadPersistedState(draft?: DesktopDraft): PersistedAppState | null {
  if (typeof window === "undefined") {
    return null;
  }
  try {
    const raw = draft ? draft.initial : window.sessionStorage.getItem(APP_STATE_STORAGE_KEY);
    if (!raw) {
      return null;
    }
    const parsed = JSON.parse(raw) as Partial<PersistedAppState>;
    const targetVersion = isEditorTargetVersion(parsed.targetVersion) ? parsed.targetVersion : "5.0";
    const availableTypes = getConfigurableDocumentTypes(targetVersion);
    const currentType = isDocumentTypeValue(parsed.currentType) && availableTypes.includes(parsed.currentType)
      ? parsed.currentType
      : availableTypes[0];
    const activeView = isEditorViewValue(parsed.activeView) ? parsed.activeView : "form";
    const sidebarVisible = typeof parsed.sidebarVisible === "boolean" ? parsed.sidebarVisible : true;
    const legacyDocument = (parsed as { document?: EditorDocument | null }).document;
    const rawDocuments = Array.isArray(parsed.documents)
      ? parsed.documents.filter((item) => item && isDocumentTypeValue(item.type))
      : legacyDocument && isDocumentTypeValue(legacyDocument.type)
        ? [legacyDocument]
        : [];
    const documents = rawDocuments.map((item) => {
      const normalizedName = effectiveDocumentName(item);
      const normalizedOriginalName = effectiveDocumentName({
        type: item.type,
        name: item.originalName ?? item.name
      });
      return {
        ...item,
        name: normalizedName,
        originalName: normalizedOriginalName
      };
    });
    const activeDocumentId = typeof parsed.activeDocumentId === "string"
      ? parsed.activeDocumentId
      : documents[0]?.id ?? null;
    const homeVisible = typeof parsed.homeVisible === "boolean" ? parsed.homeVisible : documents.length === 0;
    const status = typeof parsed.status === "string" ? parsed.status : "就绪。";
    return {
      targetVersion,
      currentType,
      documents,
      activeDocumentId,
      activeView,
      sidebarVisible,
      homeVisible,
      status
    };
  } catch {
    return null;
  }
}

function loadPersistedLocale(): EditorLocale {
  if (typeof window === "undefined") {
    return "zh_cn";
  }
  const value = window.localStorage.getItem(EDITOR_LOCALE_STORAGE_KEY);
  return value === "en_us" ? "en_us" : "zh_cn";
}

function loadInitialLocale(): EditorLocale {
  if (typeof window !== "undefined") {
    const params = editorParams();
    const embeddedLocale = params.get("locale");
    if (params.get("embedded") === "1" && (embeddedLocale === "zh_cn" || embeddedLocale === "en_us")) {
      return embeddedLocale;
    }
  }
  return loadPersistedLocale();
}

function getIssueSeverityLabel(locale: EditorLocale, severity: "error" | "warning" | "info") {
  if (severity === "error") {
    return t(locale, "validationSeverityError");
  }
  if (severity === "warning") {
    return t(locale, "validationSeverityWarning");
  }
  return t(locale, "validationSeverityInfo");
}

function getIssueSourceLabel(locale: EditorLocale, source: ValidationIssue["source"]) {
  if (source === "syntax") {
    return t(locale, "validationSourceSyntax");
  }
  if (source === "backend") {
    return t(locale, "validationSourceBackend");
  }
  if (source === "api-placeholder") {
    return t(locale, "validationSourceApiPlaceholder");
  }
  if (source === "filename") {
    return t(locale, "validationSourceFileName");
  }
  return t(locale, "validationSourceSchema");
}

function validateDocumentFileName(name: string): ValidationIssue[] {
  const trimmed = name.trim();
  if (!trimmed) {
    return [{
      severity: "error",
      message: "配置文件名为空。",
      source: "filename"
    }];
  }
  if (trimmed !== name) {
    return [{
      severity: "error",
      message: "配置文件名不能包含首尾空格。",
      source: "filename"
    }];
  }
  if (trimmed === "." || trimmed === "..") {
    return [{
      severity: "error",
      message: "配置文件名不能是 . 或 ..。",
      source: "filename"
    }];
  }
  if (/[\\/:*?"<>|]/.test(trimmed)) {
    return [{
      severity: "error",
      message: "配置文件名包含非法字符：\\ / : * ? \" < > |",
      source: "filename"
    }];
  }
  if (/[\x00-\x1F]/.test(trimmed)) {
    return [{
      severity: "error",
      message: "配置文件名包含控制字符。",
      source: "filename"
    }];
  }
  const dot = trimmed.lastIndexOf(".");
  const baseName = dot > 0 ? trimmed.slice(0, dot) : trimmed;
  const extension = dot > 0 ? trimmed.slice(dot + 1) : "";
  if (/[ .]$/.test(trimmed) || /[ .]$/.test(baseName) || extension.endsWith(" ")) {
    return [{
      severity: "error",
      message: "配置文件名或扩展名前不能以空格或点结尾。",
      source: "filename"
    }];
  }
  return [];
}

function isConfigurableType(type: DocumentType, types: DocumentType[]): boolean {
  return types.includes(type);
}

function schemaHasField(schema: DocumentSchema, sectionKey: string, fieldKey: string): boolean {
  return schema.sections.some((section) =>
    section.key === sectionKey && section.fields.some((field) => field.key === fieldKey)
  );
}

function buildDocument(
  type: DocumentType,
  name: string,
  text: string,
  schema: DocumentSchema,
  source: "new" | "imported",
  path?: string
): EditorDocument {
  const documentName = effectiveDocumentName({ type, name });
  return {
    id: makeDocumentId(),
    name: documentName,
    originalName: documentName,
    path: type === "pack" ? "pack.dc" : path,
    type,
    rawText: text,
    originalText: text,
    structuredModel: schema.supportsStructured ? {} : null,
    structuredEnabled: schema.supportsStructured,
    isDirty: false,
    issues: [],
    source
  };
}

function snapshotDocument(document: EditorDocument): DocumentHistoryEntry {
  return {
    name: document.name,
    lastIdentifier: document.lastIdentifier,
    rawText: document.rawText,
    structuredModel: document.structuredModel ? structuredClone(document.structuredModel) : null,
    structuredEnabled: document.structuredEnabled
  };
}

function restoreDocumentSnapshot(document: EditorDocument, snapshot: DocumentHistoryEntry): EditorDocument {
  const originalName = effectiveDocumentName({
    type: document.type,
    name: document.originalName ?? document.name
  });
  const restoredName = effectiveDocumentName({
    type: document.type,
    name: snapshot.name
  });
  return {
    ...document,
    name: restoredName,
    lastIdentifier: snapshot.lastIdentifier,
    rawText: snapshot.rawText,
    structuredModel: snapshot.structuredModel ? structuredClone(snapshot.structuredModel) : null,
    structuredEnabled: snapshot.structuredEnabled,
    isDirty: snapshot.rawText !== document.originalText || restoredName !== originalName
  };
}

function isEditableFocusTarget(target: EventTarget | null): boolean {
  if (!(target instanceof Element)) {
    return false;
  }
  if (target instanceof HTMLInputElement || target instanceof HTMLTextAreaElement || target instanceof HTMLSelectElement) {
    return true;
  }
  if (target.closest(".cm-editor")) {
    return true;
  }
  if (target instanceof HTMLElement && target.isContentEditable) {
    return true;
  }
  return Boolean(target.closest("[contenteditable='true']"));
}

export function App({ draft }: { draft?: DesktopDraft }) {
  const initialLocale = loadInitialLocale();
  const initialThemeRef = useRef<{ theme: EditorTheme; explicit: boolean } | null>(null);
  if (initialThemeRef.current === null) {
    initialThemeRef.current = resolveInitialTheme();
  }
  const themeExplicitRef = useRef<boolean>(initialThemeRef.current.explicit);
  const mainPanelRef = useRef<HTMLElement | null>(null);
  const scrollPositionsRef = useRef<Record<EditorView, number>>({
    form: 0,
    raw: 0,
    preview: 0,
    validation: 0
  });
  const preserveStructuredDraftRef = useRef<string | null>(null);
  const currentDocumentIdRef = useRef<string | null>(null);
  const [persisted] = useState(() => loadPersistedState(draft));
  const [draftNotice, setDraftNotice] = useState(draft?.notice);
  const [locale, setLocale] = useState<EditorLocale>(initialLocale);
  const [theme, setTheme] = useState<EditorTheme>(initialThemeRef.current.theme);
  const [targetVersion, setTargetVersion] = useState<EditorTargetVersion>(persisted?.targetVersion ?? "5.0");
  const schemas = useMemo(() => getDocumentSchemas(targetVersion), [targetVersion]);
  const hostDc = targetVersion === "5.0" && !!embeddedHost()?.diagnostics;
  const configurableTypes = useMemo(() => getConfigurableDocumentTypes(targetVersion), [targetVersion]);
  const backend: EditorBackend = useMemo(() => {
    return new LocalBackend(targetVersion);
  }, [targetVersion]);

  const [currentType, setCurrentType] = useState<DocumentType>(persisted?.currentType ?? "info");
  const [documents, setDocuments] = useState<EditorDocument[]>(persisted?.documents ?? []);
  const [activeDocumentId, setActiveDocumentId] = useState<string | null>(persisted?.activeDocumentId ?? persisted?.documents?.[0]?.id ?? null);
  const [activeView, setActiveView] = useState<EditorView>(persisted?.activeView ?? "form");
  const [sidebarVisible, setSidebarVisible] = useState(persisted?.sidebarVisible ?? true);
  const [homeVisible, setHomeVisible] = useState(persisted?.homeVisible ?? !(persisted?.documents?.length));
  const [status, setStatus] = useState(persisted?.status ?? t(initialLocale, "ready"));
  const [history, setHistory] = useState<DocumentHistoryState>({
    docId: persisted?.activeDocumentId ?? persisted?.documents?.[0]?.id ?? null,
    past: [],
    future: []
  });

  useEffect(() => {
    applyEditorTheme(theme);
  }, [theme]);

  useEffect(() => {
    const media = window.matchMedia?.("(prefers-color-scheme: dark)");
    const onSchemeChange = (event: MediaQueryListEvent) => {
      if (!themeExplicitRef.current) {
        setTheme(event.matches ? "dark" : "light");
      }
    };
    media?.addEventListener?.("change", onSchemeChange);

    const onHostTheme = (event: Event) => {
      const nextTheme = (event as CustomEvent<unknown>).detail;
      if (isEditorTheme(nextTheme)) {
        themeExplicitRef.current = true;
        setTheme(nextTheme);
        persistEditorTheme(nextTheme);
      }
    };
    window.addEventListener("dlc-editor-theme", onHostTheme);
    window.__dlcEditorSetTheme = (nextTheme) => {
      if (isEditorTheme(nextTheme)) {
        themeExplicitRef.current = true;
        setTheme(nextTheme);
        persistEditorTheme(nextTheme);
      }
    };

    return () => {
      media?.removeEventListener?.("change", onSchemeChange);
      window.removeEventListener("dlc-editor-theme", onHostTheme);
      delete window.__dlcEditorSetTheme;
    };
  }, []);

  const toggleTheme = () => {
    themeExplicitRef.current = true;
    setTheme((previous) => {
      const next = previous === "dark" ? "light" : "dark";
      persistEditorTheme(next);
      return next;
    });
  };

  useEffect(() => {
    const onHostLocale = (event: Event) => {
      const nextLocale = (event as CustomEvent<unknown>).detail;
      if (nextLocale === "zh_cn" || nextLocale === "en_us") {
        setLocale(nextLocale);
      }
    };
    window.addEventListener("dlc-editor-locale", onHostLocale);
    window.__dlcEditorSetLocale = (nextLocale) => setLocale(nextLocale);
    return () => {
      window.removeEventListener("dlc-editor-locale", onHostLocale);
      delete window.__dlcEditorSetLocale;
    };
  }, []);

  const editingDocument = useMemo(() => {
    if (homeVisible) {
      return null;
    }
    return documents.find((item) => item.id === activeDocumentId) || null;
  }, [documents, activeDocumentId, homeVisible]);
  const activeDocumentIndex = useMemo(() => {
    if (!editingDocument) {
      return -1;
    }
    return documents.findIndex((item) => item.id === editingDocument.id);
  }, [documents, editingDocument]);
  const schema = editingDocument ? schemas[editingDocument.type] : schemas[currentType];
  const allowPreview = editingDocument?.type === "notice";

  const changeTargetVersion = (next: EditorTargetVersion) => {
    if (next === targetVersion) {
      return;
    }
    if (documents.some((document) => document.isDirty) && !window.confirm(t(locale, "versionSwitchConfirm"))) {
      return;
    }
    const nextConfigurable = getConfigurableDocumentTypes(next);
    setDocuments([]);
    setActiveDocumentId(null);
    setHomeVisible(true);
    setHistory({ docId: null, past: [], future: [] });
    setTargetVersion(next);
    setCurrentType((previous) => nextConfigurable.includes(previous) ? previous : nextConfigurable[0]);
    setStatus(t(locale, "versionChanged", { version: next }));
  };

  useEffect(() => {
    currentDocumentIdRef.current = editingDocument?.id ?? null;
  }, [editingDocument?.id]);

  useEffect(() => {
    if (!documents.length) {
      if (activeDocumentId !== null) {
        setActiveDocumentId(null);
      }
      return;
    }
    if (!activeDocumentId || !documents.some((item) => item.id === activeDocumentId)) {
      setActiveDocumentId(documents[0].id);
    }
  }, [documents, activeDocumentId]);

  useEffect(() => {
    if (!allowPreview && activeView === "preview") {
      setActiveView("raw");
    }
  }, [activeView, allowPreview]);

  useLayoutEffect(() => {
    if (!draft) return;
    draft.onNotice = setDraftNotice;
    window.__dlcEditorFlushDraft = draft.flush;
    const flush = () => { void draft.flush(); };
    window.addEventListener("pagehide", flush);
    document.addEventListener("visibilitychange", flush);
    return () => {
      draft.onNotice = undefined;
      delete window.__dlcEditorFlushDraft;
      window.removeEventListener("pagehide", flush);
      document.removeEventListener("visibilitychange", flush);
    };
  }, [draft]);

  const snapshot = useMemo<PersistedAppState>(() => ({
    targetVersion, currentType, documents, activeDocumentId, activeView, sidebarVisible, homeVisible, status
  }), [targetVersion, currentType, documents, activeDocumentId, activeView, sidebarVisible, homeVisible, status]);

  useLayoutEffect(() => {
    draft?.stage(JSON.stringify(snapshot));
  }, [draft, snapshot]);

  useEffect(() => {
    if (draft || typeof window === "undefined") return;
    try {
      window.sessionStorage.setItem(APP_STATE_STORAGE_KEY, JSON.stringify(snapshot));
    } catch {
      return;
    }
  }, [draft, snapshot]);

  useEffect(() => {
    if (typeof window === "undefined") {
      return;
    }
    const embedded = editorParams().get("embedded") === "1";
    if (!embedded) {
      window.localStorage.setItem(EDITOR_LOCALE_STORAGE_KEY, locale);
    }
  }, [locale]);

  useEffect(() => {
    if (typeof window === "undefined") {
      return;
    }
    window.document.title = t(locale, "appTitle");
  }, [locale]);

  useEffect(() => {
    if (!editingDocument) {
      return;
    }
    let cancelled = false;
    backend.parse(editingDocument.type, editingDocument.rawText).then((parsed) => {
      if (cancelled) {
        return;
      }
      const formattedRawText = editingDocument.type === "preset" && !hostDc
        ? formatPresetListFieldsInRaw(editingDocument.rawText)
        : editingDocument.rawText;
      const previousIssues = formattedRawText === editingDocument.rawText ? parsed.issues : undefined;
      return backend.validate(editingDocument.type, formattedRawText, parsed.model, previousIssues).then((issues) => {
        if (cancelled) {
          return;
        }
        setDocuments((previous) => {
          const index = previous.findIndex((item) => item.id === editingDocument.id);
          if (index < 0) {
            return previous;
          }
          const current = previous[index];
          if (draft && current.rawText !== editingDocument.rawText) return previous;
          const keepStructuredDraft = preserveStructuredDraftRef.current === current.id;
          const model = keepStructuredDraft ? current.structuredModel : parsed.model;
          const naming = deriveDocumentNaming(current, parsed.issues.some((issue) => issue.severity === "error") ? null : model, targetVersion);
          const currentName = naming.name;
          const next = {
            ...current,
            rawText: formattedRawText,
            structuredModel: model,
            ...naming,
            isDirty: formattedRawText !== current.originalText || currentName !== (current.originalName ?? current.name),
            issues: isFixedFileNameDocument(current.type) ? issues : [...issues, ...validateDocumentFileName(currentName)]
          };
          const copy = [...previous];
          copy[index] = next;
          return copy;
        });
      });
    }).catch((error: Error) => {
      if (cancelled) {
        return;
      }
      setDocuments((previous) => {
        const index = previous.findIndex((item) => item.id === editingDocument.id);
        if (index < 0) {
          return previous;
        }
        const copy = [...previous];
        copy[index] = {
          ...copy[index],
          issues: [
            {
              severity: "error",
              message: error.message,
              source: "backend"
            }
          ]
        };
        return copy;
      });
    });

    return () => {
      cancelled = true;
    };
  }, [backend, draft, editingDocument?.id, editingDocument?.rawText, editingDocument?.type, hostDc]);

  useEffect(() => {
    if (history.docId === (editingDocument?.id ?? null)) {
      return;
    }
    setHistory({
      docId: editingDocument?.id ?? null,
      past: [],
      future: []
    });
  }, [editingDocument?.id, history.docId]);

  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if (!editingDocument || homeVisible) {
        return;
      }
      if (isEditableFocusTarget(event.target) || isEditableFocusTarget(window.document.activeElement)) {
        return;
      }
      const isMod = event.metaKey || event.ctrlKey;
      if (!isMod || event.altKey) {
        return;
      }
      const key = event.key.toLowerCase();
      if (key === "z" && !event.shiftKey) {
        if (history.docId !== editingDocument.id || history.past.length === 0) {
          return;
        }
        event.preventDefault();
        preserveStructuredDraftRef.current = editingDocument.id;
        const previous = history.past[history.past.length - 1];
        setHistory({
          docId: editingDocument.id,
          past: history.past.slice(0, -1),
          future: [snapshotDocument(editingDocument), ...history.future]
        });
        setDocuments((current) => current.map((item) => item.id === editingDocument.id ? restoreDocumentSnapshot(editingDocument, previous) : item));
        return;
      }
      if ((key === "z" && event.shiftKey) || key === "y") {
        if (history.docId !== editingDocument.id || history.future.length === 0) {
          return;
        }
        event.preventDefault();
        preserveStructuredDraftRef.current = editingDocument.id;
        const next = history.future[0];
        setHistory({
          docId: editingDocument.id,
          past: [...history.past, snapshotDocument(editingDocument)],
          future: history.future.slice(1)
        });
        setDocuments((current) => current.map((item) => item.id === editingDocument.id ? restoreDocumentSnapshot(editingDocument, next) : item));
      }
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [editingDocument, history, homeVisible]);

  const mergeDocuments = (incoming: EditorDocument[]) => {
    if (incoming.length === 0) {
      return;
    }
    setDocuments((previous) => {
      const next = [...previous];
      for (const doc of incoming) {
        const index = next.findIndex((item) => item.path && doc.path && item.path === doc.path);
        if (index >= 0) {
          next[index] = doc;
        } else {
          next.push(doc);
        }
      }
      return next;
    });
    const active = incoming[incoming.length - 1];
    setActiveDocumentId(active.id);
    setCurrentType(active.type);
    setHomeVisible(false);
    setSidebarVisible(false);
    setActiveView(schemas[active.type].supportsStructured ? "form" : "raw");
  };

  const commitDocumentEdit = (nextDocument: EditorDocument) => {
    if (!editingDocument || editingDocument.id !== nextDocument.id) {
      setDocuments((previous) => previous.map((item) => item.id === nextDocument.id ? nextDocument : item));
      return;
    }
    setHistory((previous) => ({
      docId: editingDocument.id,
      past: [
        ...(previous.docId === editingDocument.id ? previous.past : []),
        snapshotDocument(editingDocument)
      ].slice(-100),
      future: []
    }));
    setDocuments((previous) => previous.map((item) => item.id === nextDocument.id ? nextDocument : item));
  };

  const importDocument = async () => {
    try {
      const opened = await backend.openManyWithPicker();
      if (!opened.length) {
        return;
      }
      const importedDocs: EditorDocument[] = [];
      for (const item of opened) {
        const type = await backend.detectType(item.path, item.text);
        if (!isConfigurableType(type, configurableTypes)) {
          setStatus(t(locale, "typeNotEditable", { type: schemas[type].label }));
          continue;
        }
        importedDocs.push(buildDocument(type, item.name, item.text, schemas[type], "imported", item.path));
      }
      if (!importedDocs.length) {
        return;
      }
      mergeDocuments(importedDocs);
      setStatus(t(locale, "importedFile", { name: importedDocs[importedDocs.length - 1].name }));
    } catch (error) {
      setStatus(error instanceof Error ? error.message : t(locale, "importFailed"));
    }
  };

  const createNew = async () => {
    try {
      const created = await backend.createNew(currentType);
      const type = await backend.detectType(created.path, created.text);
      const next = buildDocument(type, created.name, created.text, schemas[type], "new", created.path);
      mergeDocuments([next]);
      setStatus(t(locale, "createdType", { type: schemas[type].label }));
    } catch (error) {
      setStatus(error instanceof Error ? error.message : t(locale, "createFailed"));
    }
  };

  const createFromDlcFile = async () => {
    try {
      if (currentType !== "info") {
        setStatus(t(locale, "infoOnlyFromDlc"));
        return;
      }
      const picked = await backend.pickFile();
      if (!picked) {
        return;
      }
      const created = await backend.createNew("info");
      const type = await backend.detectType(created.path, created.text);
      const targetSchema = schemas[type];
      const parsed = await backend.parse(type, created.text);
      const model = parsed.model ? structuredClone(parsed.model) : {};

      if (!model.basic) {
        setStatus(t(locale, "noPrefillFallback", { type: targetSchema.label }));
        const next = buildDocument(type, created.name, created.text, targetSchema, "new", created.path);
        mergeDocuments([next]);
        return;
      }

      const canFillFileName = schemaHasField(targetSchema, "basic", "source");
      const canFillIdentifier = schemaHasField(targetSchema, "basic", "identifier");
      const canFillType = schemaHasField(targetSchema, "basic", "type");

      if (!canFillFileName && !canFillIdentifier && !canFillType) {
        setStatus(t(locale, "noPrefillFallback", { type: targetSchema.label }));
        const next = buildDocument(type, created.name, created.text, targetSchema, "new", created.path);
        mergeDocuments([next]);
        return;
      }

      if (canFillFileName) {
        model.basic.source = picked.name;
      }
      if (canFillIdentifier && typeof model.basic.identifier === "string") {
        model.basic.identifier = toIdentifier(picked.name);
      }
      if (canFillType && typeof model.basic.type === "string") {
        const guessedType = guessDlcTypeFromFileName(picked.name);
        if (guessedType) {
          model.basic.type = guessedType;
        }
      }

      const nextRaw = await backend.serialize(type, model);
      const next = buildDocument(
        type,
        created.name,
        nextRaw,
        targetSchema,
        "new",
        created.path
      );
      Object.assign(next, deriveDocumentNaming(next, model, targetVersion));
      next.structuredModel = model;
      next.isDirty = next.rawText !== next.originalText || next.name !== next.originalName;
      mergeDocuments([next]);
      setStatus(t(locale, "createdFromDlc", { name: picked.name, type: targetSchema.label }));
    } catch (error) {
      setStatus(error instanceof Error ? error.message : t(locale, "createFromDlcFailed"));
    }
  };

  const updateRawText = (rawText: string) => {
    preserveStructuredDraftRef.current = null;
    if (!editingDocument) {
      return;
    }
    commitDocumentEdit({
      ...editingDocument,
      rawText,
      isDirty: rawText !== editingDocument.originalText || effectiveDocumentName(editingDocument) !== (editingDocument.originalName ?? editingDocument.name)
    });
  };

  const updateDocumentName = (name: string) => {
    if (!editingDocument || isFixedFileNameDocument(editingDocument.type)) {
      return;
    }
    preserveStructuredDraftRef.current = editingDocument.id;
    commitDocumentEdit({
      ...editingDocument,
      name,
      isDirty: editingDocument.rawText !== editingDocument.originalText || name !== (editingDocument.originalName ?? editingDocument.name),
      issues: [
        ...editingDocument.issues.filter((issue) => issue.source !== "filename"),
        ...validateDocumentFileName(name)
      ]
    });
  };

  const applyForm = (doc: EditorDocument, model: StructuredModel) => {
    if (doc.type === "update" || doc.type === "required" || doc.type === "folder_metadata"
      || (targetVersion === "5.0" && doc.type === "config")) {
      return serializeStructuredDocumentWithPreservedRaw(doc.rawText, model, schemas[doc.type], { applyImplicitDefaultLocale: true });
    }
    return backend.serializeForSave(doc.type, model);
  };

  const exportText = (doc: EditorDocument) => {
    if (hostDc || !doc.structuredEnabled || !doc.structuredModel) return doc.rawText;
    return applyForm(doc, doc.structuredModel);
  };

  const updateStructured = async (model: StructuredModel) => {
    if (!editingDocument) {
      return;
    }
    const nextRaw = await applyForm(editingDocument, model);
    preserveStructuredDraftRef.current = editingDocument.id;
    const naming = deriveDocumentNaming(editingDocument, model, targetVersion);
    commitDocumentEdit({
      ...editingDocument,
      structuredModel: model,
      rawText: nextRaw,
      ...naming,
      isDirty: nextRaw !== editingDocument.originalText || naming.name !== (editingDocument.originalName ?? editingDocument.name),
      issues: isFixedFileNameDocument(editingDocument.type)
        ? editingDocument.issues.filter((issue) => issue.source !== "filename")
        : [
            ...editingDocument.issues.filter((issue) => issue.source !== "filename"),
            ...validateDocumentFileName(naming.name)
          ]
    });
  };

  const saveCurrentDocument = async () => {
    if (!editingDocument) {
      return;
    }
    const savingDocumentId = editingDocument.id;
    const errorCount = editingDocument.issues.filter((item) => item.severity === "error").length;
    if (errorCount > 0) {
      setActiveView("validation");
      const message = t(locale, "validationBlocked", { count: errorCount });
      setStatus(message);
      window.alert(message);
      return;
    }
    try {
      const textToSave = await exportText(editingDocument);
      if (editingDocument.structuredEnabled && editingDocument.structuredModel) {
        preserveStructuredDraftRef.current = editingDocument.id;
      }
      const saveName = effectiveDocumentName(editingDocument);
      const result = await backend.save({
        suggestedName: saveName,
        path: editingDocument.type === "pack" ? saveName : documentSavePath(editingDocument.path, saveName),
        text: textToSave
      });
      if (currentDocumentIdRef.current === savingDocumentId) {
        setDocuments((previous) => {
          const index = previous.findIndex((item) => item.id === savingDocumentId);
          if (index < 0) {
            return previous;
          }
          const copy = [...previous];
          if (draft && (copy[index].rawText !== editingDocument.rawText || copy[index].name !== editingDocument.name)) {
            copy[index] = { ...copy[index], originalName: saveName, originalText: textToSave, isDirty: true };
            return copy;
          }
          copy[index] = {
            ...copy[index],
            name: saveName,
            originalName: saveName,
            path: editingDocument.type === "pack" ? saveName : result.path,
            rawText: textToSave,
            originalText: textToSave,
            isDirty: false
          };
          return copy;
        });
        setStatus(t(locale, "savedFile", { name: saveName }));
      }
    } catch (error) {
      setStatus(error instanceof Error ? error.message : t(locale, "saveFailed"));
    }
  };

  const saveDocument = async () => {
    if (!editingDocument) {
      return;
    }
    if (documents.length <= 1) {
      await saveCurrentDocument();
      return;
    }
    const invalidDocument = documents.find((doc) => !isFixedFileNameDocument(doc.type) && validateDocumentFileName(effectiveDocumentName(doc)).some((issue) => issue.severity === "error"));
    if (invalidDocument) {
      setActiveDocumentId(invalidDocument.id);
      setActiveView("validation");
      const message = t(locale, "validationBlocked", { count: validateDocumentFileName(effectiveDocumentName(invalidDocument)).length });
      setStatus(message);
      window.alert(message);
      return;
    }
    try {
      const zip = new JSZip();
      for (const doc of documents) {
        const textToSave = await exportText(doc);
        zip.file(effectiveDocumentName(doc), textToSave);
      }
      const data = await zip.generateAsync({ type: "uint8array" });
      const result = await backend.saveArchive({
        suggestedName: "dc-files.zip",
        data
      });
      setStatus(t(locale, "savedFile", { name: result.name }));
    } catch (error) {
      setStatus(error instanceof Error ? error.message : t(locale, "saveFailed"));
    }
  };

  const validationSummary = useMemo(() => {
    const issues = editingDocument?.issues || [];
    const counts = {
      error: issues.filter((item) => item.severity === "error").length,
      warning: issues.filter((item) => item.severity === "warning").length,
      info: issues.filter((item) => item.severity === "info").length
    };
    return counts;
  }, [editingDocument?.issues]);

  const workspaceVersionHints = useMemo(
    () => detectWorkspaceVersionHints(documents),
    [documents]
  );

  useLayoutEffect(() => {
    const panel = mainPanelRef.current;
    if (!panel || homeVisible) {
      return;
    }
    const nextTop = scrollPositionsRef.current[activeView] ?? 0;
    panel.scrollTop = nextTop;
  }, [activeView, homeVisible]);

  const changeActiveView = (nextView: EditorView) => {
    const panel = mainPanelRef.current;
    if (panel) {
      scrollPositionsRef.current[activeView] = panel.scrollTop;
    }
    setActiveView(nextView);
  };

  const selectDocument = (id: string) => {
    setActiveDocumentId(id);
    if (homeVisible) {
      setSidebarVisible(false);
    }
    setHomeVisible(false);
  };

  const selectPreviousDocument = () => {
    if (documents.length <= 1 || activeDocumentIndex < 0) {
      return;
    }
    const nextIndex = (activeDocumentIndex - 1 + documents.length) % documents.length;
    selectDocument(documents[nextIndex].id);
  };

  const selectNextDocument = () => {
    if (documents.length <= 1 || activeDocumentIndex < 0) {
      return;
    }
    const nextIndex = (activeDocumentIndex + 1) % documents.length;
    selectDocument(documents[nextIndex].id);
  };

  const removeDocument = (id: string) => {
    const index = documents.findIndex((item) => item.id === id);
    if (index < 0) {
      return;
    }
    const remaining = documents.filter((item) => item.id !== id);
    setDocuments(remaining);
    if (remaining.length === 0) {
      setActiveDocumentId(null);
      setHomeVisible(true);
      setSidebarVisible(true);
      setHistory({
        docId: null,
        past: [],
        future: []
      });
      return;
    }
    if (activeDocumentId === id) {
      const nextIndex = Math.min(index, remaining.length - 1);
      setActiveDocumentId(remaining[nextIndex].id);
    }
  };

  const clearDocuments = () => {
    setDocuments([]);
    setActiveDocumentId(null);
    setHomeVisible(true);
    setSidebarVisible(true);
    setHistory({
      docId: null,
      past: [],
      future: []
    });
  };

  return (
    <div className="app-shell">
      <Toolbar
        documents={documents}
        document={editingDocument}
        activeDocumentIndex={activeDocumentIndex}
        activeView={activeView}
        allowPreview={allowPreview}
        sidebarVisible={sidebarVisible}
        locale={locale}
        theme={theme}
        onChangeLocale={setLocale}
        onGoHome={() => {
          setHomeVisible(true);
          setSidebarVisible(true);
          setStatus(t(locale, "goHomeStatus"));
        }}
        onToggleSidebar={() => setSidebarVisible((previous) => !previous)}
        onToggleTheme={toggleTheme}
        onChangeView={changeActiveView}
        onSelectDocument={selectDocument}
        onSelectPreviousDocument={selectPreviousDocument}
        onSelectNextDocument={selectNextDocument}
        onRemoveDocument={removeDocument}
        onClearDocuments={clearDocuments}
        onSaveCurrent={saveCurrentDocument}
        onSave={saveDocument}
      />

      {draftNotice && (
        <div className="issue warning" role="status">
          {t(locale, draftNotice.key, { path: draftNotice.path ?? "" })}
        </div>
      )}
      <div className={`workspace${sidebarVisible ? "" : " workspace-collapsed"}`}>
        <div className={`sidebar-shell${sidebarVisible ? "" : " sidebar-shell-collapsed"}`}>
          <Sidebar
            locale={locale}
            currentType={currentType}
            targetVersion={targetVersion}
            schemas={schemas}
            orderedTypes={configurableTypes}
            showDocumentActions={!homeVisible}
            onTypeSelect={setCurrentType}
            onChangeTargetVersion={changeTargetVersion}
            onNew={createNew}
            onImport={importDocument}
          />
        </div>

        <main className="main-panel" ref={mainPanelRef}>
          {homeVisible && (
            <section className="welcome">
              <img className="welcome-logo" width="104" height="104" src={`${import.meta.env.BASE_URL}favicon.png`} alt="" />
              <h1>{t(locale, "homeTitle")}</h1>
              <p className="welcome-selection">
                <strong>{schemas[currentType].label}</strong>
                <span>{translateStaticText(locale, schemas[currentType].summary)?.split("\n")[0]}</span>
                <span>DLC Manager {targetVersion}</span>
              </p>
              <div className="welcome-actions">
                <button className="primary-action" onClick={createNew}><FilePlus2 size={18} aria-hidden />{t(locale, "newConfig")}</button>
                <button onClick={importDocument}><FolderOpen size={18} aria-hidden />{t(locale, "importDc")}</button>
                {currentType === "info" ? (
                  <button onClick={createFromDlcFile}><PackageOpen size={18} aria-hidden />{t(locale, "importFromDlc")}</button>
                ) : null}
              </div>
              {documents.length > 0 && (
                <div className="open-documents">
                  <h2>{t(locale, "openDocuments")}</h2>
                  {documents.map((item) => (
                    <button key={item.id} onClick={() => selectDocument(item.id)}>
                      <FileCode2 size={17} aria-hidden />
                      <span>{item.name}</span>
                      {item.isDirty && <span className="dirty-dot">{t(locale, "dirty")}</span>}
                      <ChevronRight size={16} aria-hidden />
                    </button>
                  ))}
                </div>
              )}
            </section>
          )}

          {!homeVisible && editingDocument && (
            <div className="editor-grid">
              {activeView === "form" && (
                <StructuredEditor
                  key={`form-${targetVersion}-${editingDocument.id}`}
                  locale={locale}
                  schema={schema}
                  model={editingDocument.structuredModel}
                  enabled={editingDocument.structuredEnabled}
                  fileName={isFixedFileNameDocument(editingDocument.type) ? undefined : editingDocument.name}
                  workspaceVersionHints={workspaceVersionHints}
                  onFileNameChange={isFixedFileNameDocument(editingDocument.type) ? undefined : updateDocumentName}
                  onChange={updateStructured}
                />
              )}

              {activeView === "raw" && (
                <section className="panel">
                  <div className="panel-title">{t(locale, "rawTitle")}</div>
                  <RawDcEditor
                    key={`raw-${editingDocument.id}`}
                    value={editingDocument.rawText}
                    onChange={updateRawText}
                  />
                </section>
              )}

              {activeView === "preview" && (
                <NoticePreview
                  key={`preview-${editingDocument.id}`}
                  locale={locale}
                  model={editingDocument.structuredModel}
                  backend={backend}
                />
              )}

              {activeView === "validation" && (
                <section className="panel">
                  <div className="panel-title">{t(locale, "validationTitle")}</div>
                  <div className="validation-summary">
                    <span className="error">{t(locale, "validationError")}: {validationSummary.error}</span>
                    <span className="warning">{t(locale, "validationWarning")}: {validationSummary.warning}</span>
                    <span className="info">{t(locale, "validationInfo")}: {validationSummary.info}</span>
                  </div>
                  <div className="issue-list">
                    {editingDocument.issues.length === 0 && <div className="issue ok">{t(locale, "validationNoIssues")}</div>}
                    {editingDocument.issues.map((issue, index) => (
                      <div key={`${issue.message}-${index}`} className={`issue ${issue.severity}`}>
                        <div className="issue-title">
                          <span>{getIssueSeverityLabel(locale, issue.severity)}</span>
                          <span>{getIssueSourceLabel(locale, issue.source)}</span>
                          {issue.line ? <span>{locale === "zh_cn" ? `第 ${issue.line} 行` : `Line ${issue.line}`}</span> : null}
                        </div>
                        <div>{translateStaticText(locale, issue.message) || issue.message}</div>
                      </div>
                    ))}
                  </div>
                </section>
              )}
            </div>
          )}
        </main>
      </div>
    </div>
  );
}
