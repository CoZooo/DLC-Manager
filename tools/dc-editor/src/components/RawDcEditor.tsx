import { useEffect, useMemo, useRef } from "react";
import { HighlightStyle, StreamLanguage, StringStream, syntaxHighlighting } from "@codemirror/language";
import { EditorState } from "@codemirror/state";
import { EditorView, keymap, lineNumbers } from "@codemirror/view";
import { history, historyKeymap } from "@codemirror/commands";
import { tags } from "@lezer/highlight";

interface RawDcEditorProps {
  value: string;
  onChange(value: string): void;
}

interface DcStreamState {
  inTripleString: boolean;
}

const dcLanguage = StreamLanguage.define<DcStreamState>({
  startState() {
    return { inTripleString: false };
  },
  token(stream: StringStream, state: DcStreamState) {
    if (state.inTripleString) {
      while (!stream.eol()) {
        if (stream.match(`"""`)) {
          state.inTripleString = false;
          break;
        }
        stream.next();
      }
      return "string";
    }

    if (stream.sol()) {
      stream.eatSpace();
      if (stream.match("#") || stream.match("//")) {
        stream.skipToEnd();
        return "comment";
      }
      if (stream.peek() === "[") {
        stream.next();
        while (!stream.eol()) {
          const ch = stream.next();
          if (ch === "]") {
            break;
          }
        }
        return "keyword";
      }
      stream.backUp(stream.pos);
    }

    if (stream.eatSpace()) {
      return null;
    }

    if (stream.match("#") || stream.match("//")) {
      stream.skipToEnd();
      return "comment";
    }

    if (stream.match(`"""`)) {
      while (!stream.eol()) {
        if (stream.match(`"""`)) {
          return "string";
        }
        stream.next();
      }
      state.inTripleString = true;
      return "string";
    }

    if (stream.peek() === "\"") {
      stream.next();
      let escaped = false;
      while (!stream.eol()) {
        const ch = stream.next();
        if (escaped) {
          escaped = false;
          continue;
        }
        if (ch === "\\") {
          escaped = true;
          continue;
        }
        if (ch === "\"") {
          break;
        }
      }
      return "string";
    }

    if (stream.match(/^(true|false)\b/)) {
      return "bool";
    }

    if (stream.match(/^-?\d+(?:\.\d+)?\b/)) {
      return "number";
    }

    if (stream.match(/^[A-Za-z_][A-Za-z0-9_.-]*(?=\s*=)/)) {
      return "propertyName";
    }

    const punct = stream.peek();
    if (punct && "[]{}(),".includes(punct)) {
      stream.next();
      return "punctuation";
    }

    if (punct === "=") {
      stream.next();
      return "operator";
    }

    stream.next();
    return null;
  }
});

const dcHighlightStyle = HighlightStyle.define([
  { tag: tags.keyword, color: "var(--dc-section)" },
  { tag: tags.propertyName, color: "var(--dc-key)" },
  { tag: tags.string, color: "var(--dc-string)" },
  { tag: tags.number, color: "var(--dc-number)" },
  { tag: tags.bool, color: "var(--dc-boolean)" },
  { tag: tags.comment, color: "var(--dc-comment)" },
  { tag: tags.operator, color: "var(--dc-operator)" },
  { tag: [tags.bracket, tags.squareBracket, tags.punctuation], color: "var(--dc-punct)" }
]);

const dcTheme = EditorView.theme({
  "&": {
    minHeight: "62vh",
    fontFamily: "var(--code-font-family)",
    fontSize: "var(--text-base)",
    backgroundColor: "var(--cm-bg)",
    color: "var(--ink)"
  },
  ".cm-scroller": {
    overflow: "auto",
    fontFamily: "inherit",
    lineHeight: "1.55"
  },
  ".cm-content, .cm-gutterElement": {
    fontFamily: "inherit",
    fontSize: "inherit",
    lineHeight: "1.55",
    tabSize: "4",
    fontVariantLigatures: "none",
    fontKerning: "none",
    whiteSpace: "pre"
  },
  ".cm-content": {
    caretColor: "var(--cm-caret)"
  },
  ".cm-cursor, .cm-dropCursor": {
    borderLeftColor: "var(--cm-caret)"
  },
  ".cm-selectionBackground, &.cm-focused .cm-selectionBackground, .cm-content ::selection": {
    backgroundColor: "var(--cm-selection)"
  },
  ".cm-gutters": {
    backgroundColor: "var(--cm-gutter-bg)",
    color: "var(--cm-gutter-ink)",
    borderRight: "1px solid var(--cm-gutter-border)"
  },
  ".cm-activeLineGutter": {
    backgroundColor: "var(--cm-active-gutter-bg)",
    color: "var(--cm-active-gutter-ink)"
  },
  ".cm-activeLine": {
    backgroundColor: "var(--cm-active-line)"
  },
  ".cm-focused": {
    outline: "none"
  }
});

const dcExtensions = [
  lineNumbers(),
  history(),
  keymap.of(historyKeymap),
  dcLanguage,
  syntaxHighlighting(dcHighlightStyle),
  dcTheme
];

export function RawDcEditor(props: RawDcEditorProps) {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const viewRef = useRef<EditorView | null>(null);
  const onChangeRef = useRef(props.onChange);

  onChangeRef.current = props.onChange;

  const initialState = useMemo(() => EditorState.create({
    doc: props.value,
    extensions: [
      ...dcExtensions,
      EditorView.updateListener.of((update) => {
        if (update.docChanged) {
          onChangeRef.current(update.state.doc.toString());
        }
      })
    ]
  }), []);

  useEffect(() => {
    if (!containerRef.current || viewRef.current) {
      return;
    }
    viewRef.current = new EditorView({
      state: initialState,
      parent: containerRef.current
    });
    return () => {
      viewRef.current?.destroy();
      viewRef.current = null;
    };
  }, [initialState]);

  useEffect(() => {
    const view = viewRef.current;
    if (!view) {
      return;
    }
    const current = view.state.doc.toString();
    if (current === props.value) {
      return;
    }
    view.dispatch({
      changes: { from: 0, to: current.length, insert: props.value }
    });
  }, [props.value]);

  return <div className="raw-editor-shell" ref={containerRef} />;
}
