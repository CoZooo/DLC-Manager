import React from "react";
import ReactDOM from "react-dom/client";
import { App } from "./app/App";
import { preserveShiftComposition } from "./runtime/composition";
import { editorParams } from "./runtime/tauri";
import { applyEditorTheme, resolveInitialTheme } from "./services/theme";
import "./styles.css";

applyEditorTheme(resolveInitialTheme().theme);
preserveShiftComposition();

if (editorParams().get("embedded") === "1") {
  document.documentElement.classList.add("embedded-editor");
}

ReactDOM.createRoot(document.getElementById("root") as HTMLElement).render(
  <React.StrictMode>
    <App />
  </React.StrictMode>
);
