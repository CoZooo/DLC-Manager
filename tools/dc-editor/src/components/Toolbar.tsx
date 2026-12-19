import { FloatingFocusManager, FloatingPortal, useInteractions, useRole } from "@floating-ui/react";
import { Dropdown, useDropdown } from "./Dropdown";
import {
  Braces, Check, ChevronDown, ChevronLeft, ChevronRight, ClipboardCheck, Download, Eye, House,
  Languages, ListFilter, Moon, PanelLeftClose, PanelLeftOpen, Pencil, Sun, Trash2
} from "lucide-react";
import { EditorDocument } from "../models/editor";
import { EditorLocale, t } from "../i18n/editorI18n";
import { EditorTheme } from "../services/theme";

interface ToolbarProps {
  documents: EditorDocument[];
  document: EditorDocument | null;
  activeDocumentIndex: number;
  activeView: "form" | "raw" | "preview" | "validation";
  allowPreview: boolean;
  sidebarVisible: boolean;
  locale: EditorLocale;
  theme: EditorTheme;
  onChangeLocale(locale: EditorLocale): void;
  onGoHome(): void;
  onToggleSidebar(): void;
  onToggleTheme(): void;
  onChangeView(view: "form" | "raw" | "preview" | "validation"): void;
  onSelectDocument(id: string): void;
  onSelectPreviousDocument(): void;
  onSelectNextDocument(): void;
  onRemoveDocument(id: string): void;
  onClearDocuments(): void;
  onSaveCurrent(): void;
  onSave(): void;
}

function DocumentMenu(props: ToolbarProps) {
  const { open, setOpen, context, refs, floatingStyles, click, dismiss } = useDropdown("bottom-start");
  const role = useRole(context, { role: "dialog" });
  const { getReferenceProps, getFloatingProps } = useInteractions([click, dismiss, role]);
  const label = t(props.locale, "switchDocuments");

  return (
    <>
      <button
        type="button"
        className="dropdown-trigger doc-name-button"
        ref={refs.setReference}
        title={label + " · " + props.document?.name}
        {...getReferenceProps()}
      >
        <span>{props.document?.name}</span>
        <ChevronDown size={15} aria-hidden />
      </button>
      {open && (
        <FloatingPortal>
          <FloatingFocusManager context={context} modal={false} restoreFocus>
            <div
              ref={refs.setFloating}
              style={floatingStyles}
              className="dropdown-menu doc-switch-dropdown"
              aria-label={label}
              {...getFloatingProps()}
            >
              {props.documents.map((item) => (
                <div key={item.id} className="doc-switch-row">
                  <button
                    className="dropdown-option doc-switch-name"
                    aria-current={item.id === props.document?.id}
                    onClick={() => {
                      props.onSelectDocument(item.id);
                      setOpen(false);
                    }}
                  >
                    <span>{item.name}</span>
                    {item.id === props.document?.id && <Check size={15} aria-hidden />}
                  </button>
                  <button
                    className="doc-switch-remove"
                    aria-label={t(props.locale, "removeDocument") + " " + item.name}
                    onClick={() => props.onRemoveDocument(item.id)}
                  >
                    <Trash2 size={14} aria-hidden />
                    {t(props.locale, "removeDocument")}
                  </button>
                </div>
              ))}
            </div>
          </FloatingFocusManager>
        </FloatingPortal>
      )}
    </>
  );
}

const viewIcons = { form: ListFilter, raw: Braces, preview: Eye, validation: ClipboardCheck };

export function Toolbar(props: ToolbarProps) {
  const multiDocument = props.documents.length > 1;
  const views = props.allowPreview
    ? (["form", "raw", "preview", "validation"] as const)
    : (["form", "raw", "validation"] as const);

  return (
    <header className={`toolbar${props.document ? " editing" : ""}${multiDocument ? " multiple" : ""}`}>
      <div className="toolbar-left">
        <button
          type="button"
          className="icon-button"
          aria-expanded={props.sidebarVisible}
          aria-label={props.sidebarVisible ? t(props.locale, "toggleSidebarHide") : t(props.locale, "toggleSidebarShow")}
          title={props.sidebarVisible ? t(props.locale, "toggleSidebarHide") : t(props.locale, "toggleSidebarShow")}
          onClick={props.onToggleSidebar}
        >
          {props.sidebarVisible ? <PanelLeftClose size={19} aria-hidden /> : <PanelLeftOpen size={19} aria-hidden />}
        </button>
        <button type="button" className="brand-button" onClick={props.onGoHome} title={t(props.locale, "backHome")} aria-label={t(props.locale, "backHome")}>
          <House size={19} aria-hidden />
          <span className="brand">{t(props.locale, "appTitle")}</span>
        </button>
        {props.document && (
          <div className="doc-meta">
            {multiDocument ? (
              <DocumentMenu {...props} />
            ) : (
              <span className="doc-name-static" title={props.document.name}>{props.document.name}</span>
            )}
            <span className="doc-meta-type">{props.document.type}</span>
            {multiDocument && (
              <button type="button" className="doc-clear-button" onClick={props.onClearDocuments}>
                {t(props.locale, "clearDocuments")}
              </button>
            )}
            {props.document.isDirty && (
              <span className="dirty-dot" title={t(props.locale, "dirty")}>
                <Pencil size={14} aria-hidden />
                <span>{t(props.locale, "dirty")}</span>
              </span>
            )}
          </div>
        )}
      </div>

      {props.document && (
        <div className="toolbar-center">
          {views.map((view) => {
            const Icon = viewIcons[view];
            const label = { form: "viewForm", raw: "viewRaw", preview: "viewPreview", validation: "viewValidation" }[view];
            return (
              <button
                key={view}
                className={props.activeView === view ? "active" : ""}
                aria-pressed={props.activeView === view}
                onClick={() => props.onChangeView(view)}
              >
                <Icon size={16} aria-hidden />
                {t(props.locale, label)}
              </button>
            );
          })}
        </div>
      )}

      <div className="toolbar-right">
        <Dropdown
          className="toolbar-locale-menu"
          icon={<Languages size={17} aria-hidden />}
          label={props.locale === "zh_cn" ? "切换界面语言" : "Switch UI language"}
          value={props.locale}
          options={[
            { value: "zh_cn", label: t(props.locale, "languageZhCn"), triggerLabel: "中" },
            { value: "en_us", label: t(props.locale, "languageEnUs"), triggerLabel: "EN" }
          ]}
          onChange={props.onChangeLocale}
        />
        <button
          type="button"
          className="icon-button theme-toggle-button"
          aria-label={props.theme === "dark" ? t(props.locale, "switchToLight") : t(props.locale, "switchToDark")}
          title={props.theme === "dark" ? t(props.locale, "switchToLight") : t(props.locale, "switchToDark")}
          onClick={props.onToggleTheme}
        >
          {props.theme === "dark" ? <Sun size={18} aria-hidden /> : <Moon size={18} aria-hidden />}
        </button>
        {props.document && multiDocument && (
          <div className="document-switch-inline">
            <button
              type="button"
              className="toolbar-locale-trigger"
              aria-label={t(props.locale, "previousDocument")}
              title={t(props.locale, "previousDocument")}
              onClick={props.onSelectPreviousDocument}
            >
              <ChevronLeft size={16} aria-hidden />
            </button>
            <span className="document-switch-index">{props.activeDocumentIndex + 1}/{props.documents.length}</span>
            <button
              type="button"
              className="toolbar-locale-trigger"
              aria-label={t(props.locale, "nextDocument")}
              title={t(props.locale, "nextDocument")}
              onClick={props.onSelectNextDocument}
            >
              <ChevronRight size={16} aria-hidden />
            </button>
          </div>
        )}
        {props.document && multiDocument && <button onClick={props.onSaveCurrent}>{t(props.locale, "exportCurrent")}</button>}
        {props.document && <button className="primary-action" onClick={props.onSave}>
          <Download size={16} aria-hidden />
          {multiDocument ? t(props.locale, "exportAll") : t(props.locale, "export")}
        </button>}
      </div>
    </header>
  );
}
