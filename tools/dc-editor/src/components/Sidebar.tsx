import {
  ArrowUpRight, Bell, Boxes, Check, CircleAlert, CloudDownload,
  FilePlus2, FolderOpen, FolderTree, Layers, Package, RefreshCw,
  ShieldCheck, SlidersHorizontal, Tag, type LucideIcon
} from "lucide-react";
import { DocumentSchema, DocumentType, EditorTargetVersion } from "../models/editor";
import { EditorLocale, t, translateStaticText } from "../i18n/editorI18n";
import { Dropdown } from "./Dropdown";

interface SidebarProps {
  currentType: DocumentType;
  targetVersion: EditorTargetVersion;
  schemas: Record<DocumentType, DocumentSchema>;
  orderedTypes: DocumentType[];
  showDocumentActions: boolean;
  locale: EditorLocale;
  onTypeSelect(type: DocumentType): void;
  onChangeTargetVersion(version: EditorTargetVersion): void;
  onNew(): void;
  onImport(): void;
}

const typeIcons: Record<DocumentType, LucideIcon> = {
  info: Package, remote: CloudDownload, required: ShieldCheck, required_notice: CircleAlert,
  preset: Layers, notice: Bell, redirect: ArrowUpRight, update: RefreshCw,
  version: Tag, config: SlidersHorizontal, pack: Boxes, folder_metadata: FolderTree
};

export function Sidebar(props: SidebarProps) {
  return (
    <aside className="sidebar">
      {props.showDocumentActions && (
        <div className="sidebar-block">
          <div className="sidebar-actions">
            <button onClick={props.onNew}><FilePlus2 size={16} aria-hidden />{t(props.locale, "newConfig")}</button>
            <button onClick={props.onImport}><FolderOpen size={16} aria-hidden />{t(props.locale, "importDc")}</button>
          </div>
        </div>
      )}

      <div className="sidebar-block">
        <div className="sidebar-title">{t(props.locale, "targetVersion")}</div>
        <div className="version-switch">
          <button
            type="button"
            className={props.targetVersion === "4.0" ? "active" : ""}
            aria-pressed={props.targetVersion === "4.0"}
            onClick={() => props.onChangeTargetVersion("4.0")}
          >
            {t(props.locale, "version40")}
          </button>
          <button
            type="button"
            className={props.targetVersion === "5.0" ? "active" : ""}
            aria-pressed={props.targetVersion === "5.0"}
            onClick={() => props.onChangeTargetVersion("5.0")}
          >
            {t(props.locale, "version50")}
          </button>
        </div>
      </div>

      <div className="sidebar-block sidebar-types">
        <div className="sidebar-title">{t(props.locale, "types")}</div>
        <Dropdown
          className="type-picker"
          label={t(props.locale, "types")}
          value={props.currentType}
          options={props.orderedTypes.map((type) => ({ value: type, label: props.schemas[type].label }))}
          onChange={props.onTypeSelect}
        />
        <div className="type-list">
          {props.orderedTypes.map((type) => {
            const schema = props.schemas[type];
            const selected = props.currentType === type;
            const Icon = typeIcons[type];
            const summary = translateStaticText(props.locale, schema.summary);
            return (
              <button
                key={type}
                className={`type-item${selected ? " selected" : ""}`}
                data-type={type}
                aria-pressed={selected}
                title={summary}
                onClick={() => props.onTypeSelect(type)}
              >
                <Icon className="type-icon" size={19} aria-hidden />
                <span>
                  <span className="type-label">{schema.label}</span>
                  <span className="type-summary">{selected ? summary : summary?.split("\n")[0]}</span>
                </span>
                {selected && <Check size={16} aria-hidden />}
              </button>
            );
          })}
        </div>
      </div>
    </aside>
  );
}
