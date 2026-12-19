export type EditorTheme = "light" | "dark";

export const EDITOR_THEME_STORAGE_KEY = "dlc-manager-dc-editor-theme-v1";

export function isEditorTheme(value: unknown): value is EditorTheme {
  return value === "light" || value === "dark";
}

export function resolveInitialTheme(): { theme: EditorTheme; explicit: boolean } {
  if (typeof window === "undefined") {
    return { theme: "light", explicit: false };
  }
  const param = new URLSearchParams(window.location.search).get("theme");
  if (isEditorTheme(param)) {
    return { theme: param, explicit: true };
  }
  try {
    const stored = window.localStorage.getItem(EDITOR_THEME_STORAGE_KEY);
    if (isEditorTheme(stored)) {
      return { theme: stored, explicit: true };
    }
  } catch {
    // Ignore storage access errors in restricted webviews.
  }
  const prefersDark = Boolean(window.matchMedia?.("(prefers-color-scheme: dark)").matches);
  return { theme: prefersDark ? "dark" : "light", explicit: false };
}

export function applyEditorTheme(theme: EditorTheme): void {
  if (typeof document !== "undefined") {
    document.documentElement.dataset.theme = theme;
  }
}

export function persistEditorTheme(theme: EditorTheme): void {
  if (typeof window === "undefined") {
    return;
  }
  try {
    window.localStorage.setItem(EDITOR_THEME_STORAGE_KEY, theme);
  } catch {
    // Ignore storage access errors in restricted webviews.
  }
}
