declare global {
  interface Window {
    __TAURI__?: unknown;
    __TAURI_INTERNALS__?: unknown;
    dlcEditorHost?: {
      openFiles(): string | Promise<string>;
      diagnostics?(profile: string, text: string): string | Promise<string>;
      loadDraft?(): Promise<string>;
      saveDraft?(state: unknown, revision: string, session: string): Promise<string>;
      pickFile(): string | Promise<string>;
      saveFile(suggestedName: string, text: string, path?: string): string | Promise<string>;
      saveArchive(suggestedName: string, base64: string): string | Promise<string>;
      modLookupConfig(): string;
      requestModLookup(id: string, url: string, body: string, callback: {
        complete(status: number, text: string): void;
      }): void;
      cancelModLookup(id: string): void;
    };
  }
}

export function editorParams(): URLSearchParams {
  return new URLSearchParams(window.location.search || window.location.hash.slice(1));
}

export function embeddedHost(): NonNullable<Window["dlcEditorHost"]> | null {
  if (typeof window === "undefined" || !window.dlcEditorHost) {
    return null;
  }
  return window.dlcEditorHost;
}

export function isTauriRuntime(): boolean {
  if (typeof window === "undefined") {
    return false;
  }
  return typeof window.__TAURI_INTERNALS__ !== "undefined" || typeof window.__TAURI__ !== "undefined";
}
