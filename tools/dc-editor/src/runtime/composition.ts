export function preserveShiftComposition() {
  let draft = "";
  let snapshot: { field: HTMLInputElement | HTMLTextAreaElement; value: string } | undefined;

  document.addEventListener("compositionupdate", (event) => {
    draft = event.data;
    snapshot = undefined;
  });
  document.addEventListener("keydown", (event) => {
    snapshot = undefined;
    if (!draft || (event.key !== "Shift" && event.keyCode !== 16) ||
        event.altKey || event.ctrlKey || event.metaKey) return;
    const field = event.target;
    if (field instanceof HTMLInputElement || field instanceof HTMLTextAreaElement) {
      snapshot = { field, value: field.value };
    }
  }, true);
  document.addEventListener("focusout", () => {
    draft = "";
    snapshot = undefined;
  });
  document.addEventListener("compositionend", (event) => {
    const pending = snapshot;
    const text = draft;
    draft = "";
    snapshot = undefined;
    if (!pending || event.target !== pending.field || event.data || !text) return;
    const { field, value } = pending;
    const start = field.selectionStart;
    if (start === null || field.selectionEnd !== start ||
        value !== field.value.slice(0, start) + text + field.value.slice(start)) return;
    field.setRangeText(text, start, start, "end");
    field.dispatchEvent(new InputEvent("input", { bubbles: true, data: text, inputType: "insertText" }));
  });
}
