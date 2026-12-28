package com.cozooo.dlc_manager.i18n;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorKind;
import com.intellij.openapi.editor.FoldRegion;
import com.intellij.openapi.editor.event.EditorFactoryEvent;
import com.intellij.openapi.editor.event.EditorFactoryListener;
import com.intellij.openapi.editor.ex.FoldingListener;
import com.intellij.openapi.editor.ex.FoldingModelEx;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import de.marhali.easyi18n.core.application.query.I18nEntryPreviewQuery;
import de.marhali.easyi18n.core.application.query.ModuleIdByEditorFilePathQuery;
import de.marhali.easyi18n.core.domain.model.I18nKeyCandidate;
import de.marhali.easyi18n.core.domain.model.ModuleId;
import de.marhali.easyi18n.core.domain.rules.EditorFilePath;
import de.marhali.easyi18n.idea.service.I18nProjectService;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.regex.Pattern;

public final class ShowKeys implements EditorFactoryListener, Disposable {
    private static final Pattern KEY = Pattern.compile("\"[a-zA-Z0-9_.-]+\"");
    private final Map<Editor, Disposable> subscriptions = new IdentityHashMap<>();

    @Override
    public void editorCreated(EditorFactoryEvent event) {
        Editor editor = event.getEditor();
        var project = editor.getProject();
        if (project == null || project.isDisposed()
                || editor.getEditorKind() != EditorKind.MAIN_EDITOR
                || !(editor.getFoldingModel() instanceof FoldingModelEx model)) return;
        var file = FileDocumentManager.getInstance().getFile(editor.getDocument());
        if (!isSource(project, file)) return;
        var path = new EditorFilePath(file.getPath());

        Disposable subscription = Disposer.newDisposable();
        subscriptions.put(editor, subscription);
        model.addListener(new FoldingListener() {
            private boolean queued;

            @Override
            public void onFoldRegionStateChange(FoldRegion region) {
                if (queued || region.isExpanded() || !isLiteral(region)) return;
                queued = true;
                // 等 IDEA 完成这一批折叠后再展开，避免在回调中修改折叠模型。
                ApplicationManager.getApplication().invokeLater(() -> {
                    queued = false;
                    if (!editor.isDisposed() && !project.isDisposed() && subscriptions.containsKey(editor)) {
                        var service = project.getService(I18nProjectService.class);
                        var module = service.query(new ModuleIdByEditorFilePathQuery(path)).orElse(null);
                        if (module == null) return;
                        model.runBatchFoldingOperation(() -> {
                            for (FoldRegion fold : model.getAllFoldRegions()) {
                                if (!fold.isExpanded() && isTranslation(fold, service, module)) fold.setExpanded(true);
                            }
                        });
                    }
                });
            }
        }, subscription);
    }

    static boolean isSource(Project project, VirtualFile file) {
        String base = project.getBasePath();
        if (base == null || file == null || !file.isInLocalFileSystem()
                || !file.getPath().startsWith(base + "/")) return false;
        String path = file.getPath().substring(base.length() + 1);
        if (!path.endsWith(".kt") && !path.endsWith(".java")) return false;
        if (!path.startsWith("src/") && !path.startsWith("tools/dlc-bootstrap/src/")
                && !path.startsWith("tools/dlc-desktop-manager/src/")) return false;
        var root = LocalFileSystem.getInstance().findFileByPath(base);
        return root != null && root.findFileByRelativePath("tools/dlc-i18n-plugin") != null;
    }

    private static boolean isLiteral(FoldRegion fold) {
        if (!fold.isValid() || fold.shouldNeverExpand() || fold.getGroup() != null) return false;
        int start = fold.getStartOffset(), end = fold.getEndOffset();
        CharSequence chars = fold.getEditor().getDocument().getImmutableCharSequence();
        if (start < 0 || end > chars.length() || end - start < 3 || end - start > 256
                || chars.charAt(start) != '"' || chars.charAt(end - 1) != '"') return false;
        return KEY.matcher(chars).region(start, end).matches();
    }

    private static boolean isTranslation(FoldRegion fold, I18nProjectService service, ModuleId module) {
        if (!isLiteral(fold)) return false;
        var editor = fold.getEditor();
        String key = editor.getDocument().getImmutableCharSequence()
                .subSequence(fold.getStartOffset() + 1, fold.getEndOffset() - 1).toString();
        var preview = service.query(new I18nEntryPreviewQuery(module, I18nKeyCandidate.of(key)));
        if (!preview.available() || preview.result() == null) return false;
        return preview.result().map(entry -> entry.previewValue()).map(value -> {
            String text = value.toInputString();
            String placeholder = text.isBlank() ? "..." : text.replace("\n", "\\n").replace("\r", "");
            return placeholder.equals(fold.getPlaceholderText());
        }).orElse(false);
    }

    @Override
    public void editorReleased(EditorFactoryEvent event) {
        Disposable listener = subscriptions.remove(event.getEditor());
        if (listener != null) Disposer.dispose(listener);
    }

    @Override
    public void dispose() {
        subscriptions.values().forEach(Disposer::dispose);
        subscriptions.clear();
    }
}
