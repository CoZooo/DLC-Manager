import { editorParams, embeddedHost, isTauriRuntime } from "../../runtime/tauri";
import { ALL_DOCUMENT_TYPES, isEditorTargetVersion } from "../../schemas/versionedSchemas";

export interface DraftHost {
  loadDraft(): Promise<string>;
  saveDraft(state: unknown, revision: string, session: string): Promise<string>;
}

export interface DraftNotice {
  key: "draftRecovered" | "draftLoadFailed" | "draftSaveFailed" | "draftConflict";
  path?: string;
}

declare global {
  interface Window {
    __dlcEditorFlushDraft?: () => Promise<boolean>;
  }
}

export function desktopDraftHost(): DraftHost | null {
  const host = embeddedHost();
  if (!host?.loadDraft || !host.saveDraft || isTauriRuntime() || editorParams().get("embedded") !== "1") {
    return null;
  }
  return { loadDraft: host.loadDraft, saveDraft: host.saveDraft };
}

function readable(state: unknown): boolean {
  if (!state || typeof state !== "object") return false;
  const { targetVersion, documents } = state as Record<string, unknown>;
  return isEditorTargetVersion(targetVersion) && Array.isArray(documents) && documents.every((item) =>
    item && ALL_DOCUMENT_TYPES.includes(item.type) && typeof item.id === "string" &&
    typeof item.name === "string" && typeof item.rawText === "string" && typeof item.originalText === "string" &&
    Array.isArray(item.issues));
}

async function hostReply(request: Promise<string>) {
  let timeout: ReturnType<typeof setTimeout> | undefined;
  const deadline = new Promise<never>((_, reject) => {
    timeout = setTimeout(() => reject(new Error("Draft request timed out")), 5000);
  });
  try {
    return JSON.parse(await Promise.race([request, deadline]));
  } finally {
    clearTimeout(timeout);
  }
}

export class DesktopDraft {
  private revision = "";
  private session = "";
  private last: string | undefined;
  private pending: string | undefined;
  private timer: ReturnType<typeof setTimeout> | undefined;
  private writing: Promise<boolean> | undefined;
  initial: string | null = null;
  notice: DraftNotice | null = null;
  onNotice?: (notice: DraftNotice | null) => void;

  private constructor(private readonly host: DraftHost) {}

  static async open(host: DraftHost): Promise<DesktopDraft> {
    const draft = new DesktopDraft(host);
    try {
      const reply = await hostReply(host.loadDraft());
      if (typeof reply.revision !== "string" || !reply.session ||
          (reply.state !== undefined && !readable(reply.state))) throw new Error("Invalid draft");
      if (reply.state) draft.initial = JSON.stringify(reply.state);
      draft.revision = reply.revision;
      draft.session = reply.session;
      if (reply.recovered) draft.notice = { key: "draftRecovered" };
    } catch {
      draft.notice = { key: "draftLoadFailed" };
    }
    return draft;
  }

  stage(text: string): void {
    if (text === this.last) return;
    const first = this.last === undefined;
    this.last = text;
    if (first) return;
    this.pending = text;
    clearTimeout(this.timer);
    this.timer = setTimeout(this.flush, 200);
  }

  flush = (): Promise<boolean> => {
    clearTimeout(this.timer);
    if (!this.writing) this.writing = this.drain().finally(() => { this.writing = undefined; });
    return this.writing;
  };

  private async drain(): Promise<boolean> {
    while (this.pending !== undefined) {
      if (!this.session) return false;
      const text = this.pending;
      try {
        const reply = await hostReply(this.host.saveDraft(JSON.parse(text), this.revision, this.session));
        if (reply.conflict) {
          this.notice = { key: "draftConflict", path: reply.conflict };
        } else if (typeof reply.revision === "string") {
          this.revision = reply.revision;
          this.notice = null;
        } else throw new Error("Invalid draft response");
        if (text === this.pending) this.pending = undefined;
        this.onNotice?.(this.notice);
      } catch {
        this.notice = { key: "draftSaveFailed" };
        this.onNotice?.(this.notice);
        return false;
      }
    }
    return true;
  }
}
