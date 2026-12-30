import React from "react";
import ReactDOM from "react-dom/client";
import { App } from "./app/App";
import { preserveShiftComposition } from "./runtime/composition";
import { editorParams } from "./runtime/tauri";
import { DesktopDraft, desktopDraftHost } from "./services/document/desktopDraft";
import { applyEditorTheme, resolveInitialTheme } from "./services/theme";
import "./styles.css";

applyEditorTheme(resolveInitialTheme().theme);
preserveShiftComposition();

if (editorParams().get("embedded") === "1") {
  document.documentElement.classList.add("embedded-editor");
}

const root = ReactDOM.createRoot(document.getElementById("root") as HTMLElement);
function render(draft?: DesktopDraft) {
  root.render(
    <React.StrictMode>
      <App draft={draft} />
    </React.StrictMode>
  );
}

const host = desktopDraftHost();
if (host) {
  void DesktopDraft.open(host).then(render);
} else {
  render();
}
