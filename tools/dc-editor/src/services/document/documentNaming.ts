import { DocumentType, EditorDocument, EditorTargetVersion, StructuredModel } from "../../models/editor";
import { getDocumentSchemas } from "../../schemas/versionedSchemas";

const FIXED_DOCUMENT_FILE_NAMES: Partial<Record<DocumentType, string>> = {
  notice: "notice.dc",
  required_notice: "notice.dc",
  version: "version.dc",
  config: "config.dc",
  update: "update.dc",
  pack: "pack.dc",
  folder_metadata: "_metadata.dc"
};

function readIdentifier(model: StructuredModel | null): string {
  const identifier = model?.basic?.identifier;
  return typeof identifier === "string" ? identifier.trim() : "";
}

export function fixedDocumentFileName(type: DocumentType): string | undefined {
  return FIXED_DOCUMENT_FILE_NAMES[type];
}

export function isFixedFileNameDocument(type: DocumentType): boolean {
  return FIXED_DOCUMENT_FILE_NAMES[type] !== undefined;
}

export function effectiveDocumentName(document: Pick<EditorDocument, "type" | "name">): string {
  return fixedDocumentFileName(document.type) ?? document.name;
}

export function documentSavePath(path: string | undefined, name: string): string | undefined {
  if (!path) return undefined;
  const separator = Math.max(path.lastIndexOf("/"), path.lastIndexOf("\\"));
  return path.slice(0, separator + 1) + name;
}

export function deriveDocumentNaming(
  document: Pick<EditorDocument, "type" | "name" | "structuredModel" | "lastIdentifier">,
  model: StructuredModel | null,
  version: EditorTargetVersion = "5.0"
): Pick<EditorDocument, "name" | "lastIdentifier"> {
  const fixedName = fixedDocumentFileName(document.type);
  if (fixedName) return { name: fixedName };
  const name = effectiveDocumentName(document);
  const schema = getDocumentSchemas(version)[document.type];
  const hasIdentifier = schema.sections.some((section) =>
    section.key === "basic" && section.fields.some((field) => field.key === "identifier")
  );
  if (!hasIdentifier) return { name };
  const previousIdentifier = document.lastIdentifier ?? readIdentifier(document.structuredModel);
  const identifier = readIdentifier(model);
  const followsIdentifier = name === schema.defaultFileName
    || (Boolean(previousIdentifier) && name === `${previousIdentifier}.dc`);
  return {
    name: identifier && identifier !== previousIdentifier && followsIdentifier ? `${identifier}.dc` : name,
    lastIdentifier: identifier || previousIdentifier
  };
}
