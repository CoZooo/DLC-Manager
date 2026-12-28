package com.cozooo.dlc_manager.i18n;

import com.intellij.lang.documentation.DocumentationMarkup;
import com.intellij.lang.documentation.ide.impl.IdeDocumentationTargetProviderImpl;
import com.intellij.model.Pointer;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.platform.backend.documentation.DocumentationResult;
import com.intellij.platform.backend.documentation.DocumentationTarget;
import com.intellij.platform.backend.presentation.TargetPresentation;
import com.intellij.psi.PsiFile;
import de.marhali.easyi18n.core.application.query.I18nEntryPreviewQuery;
import de.marhali.easyi18n.core.application.query.ModuleIdByEditorFilePathQuery;
import de.marhali.easyi18n.core.domain.config.FileCodec;
import de.marhali.easyi18n.core.domain.config.ProjectConfigModule;
import de.marhali.easyi18n.core.domain.model.I18nEntryPreview;
import de.marhali.easyi18n.core.domain.model.I18nKeyCandidate;
import de.marhali.easyi18n.idea.assistance.EditorFilePathExtractor;
import de.marhali.easyi18n.idea.assistance.java.JavaI18nDocumentationTargetProvider;
import de.marhali.easyi18n.idea.assistance.kotlin.KotlinI18nDocumentationTargetProvider;
import de.marhali.easyi18n.idea.config.ProjectConfigService;
import de.marhali.easyi18n.idea.service.I18nProjectService;

import java.util.List;

public final class TranslationDocumentation extends IdeDocumentationTargetProviderImpl {
    public TranslationDocumentation(Project project) {
        super(project);
    }

    record Match(ProjectConfigModule module, I18nEntryPreview entry, TargetPresentation presentation) {}

    static Match lookup(PsiFile file, int offset) {
        if (file == null || !ShowKeys.isSource(file.getProject(), file.getVirtualFile())) return null;
        // IDEA 会把同名属性合并成多目标引用。只按 Easy I18n 的调用规则和当前模块解析。
        var provider = file.getName().endsWith(".kt")
                ? new KotlinI18nDocumentationTargetProvider() : new JavaI18nDocumentationTargetProvider();
        var targets = provider.documentationTargets(file, offset);
        if (targets.isEmpty()) return null;
        var project = file.getProject();
        var service = project.getService(I18nProjectService.class);
        var module = service.query(new ModuleIdByEditorFilePathQuery(EditorFilePathExtractor.extract(file)));
        if (module.isEmpty()) return null;
        var config = project.getService(ProjectConfigService.class).getDomainState().modules().get(module.get());
        if (config == null) return null;
        var presentation = targets.getFirst().computePresentation();
        var key = I18nKeyCandidate.of(presentation.getPresentableText());
        var result = service.query(new I18nEntryPreviewQuery(module.get(), key));
        if (!result.available() || result.result() == null) return null;
        return result.result().map(entry -> new Match(config, entry, presentation)).orElse(null);
    }

    @Override
    public List<DocumentationTarget> documentationTargets(Editor editor, PsiFile file, int offset) {
        var match = lookup(file, offset);
        if (match == null || match.entry().previewValue() == null) return super.documentationTargets(editor, file, offset);
        var value = match.entry().previewValue();
        String text = match.module().fileCodec() == FileCodec.PROPERTIES
                ? value.toUnescaped() : TranslationText.decode(value.raw()).orElse(value.raw());
        return List.of(new Translation(match.presentation(), text));
    }

    private record Translation(TargetPresentation presentation, String text) implements DocumentationTarget {
        @Override
        public Pointer<Translation> createPointer() {
            return Pointer.hardPointer(this);
        }

        @Override
        public TargetPresentation computePresentation() {
            return presentation;
        }

        @Override
        public String computeDocumentationHint() {
            return StringUtil.escapeXmlEntities(text);
        }

        @Override
        public DocumentationResult computeDocumentation() {
            String value = StringUtil.escapeXmlEntities(StringUtil.convertLineSeparators(text)).replace("\n", "<br>");
            String key = StringUtil.escapeXmlEntities(presentation.getPresentableText());
            return DocumentationResult.documentation(DocumentationMarkup.CONTENT_START
                    + "<b>" + value + "</b><br>"
                    + DocumentationMarkup.GRAYED_START + "<code>" + key + "</code>"
                    + DocumentationMarkup.GRAYED_END + DocumentationMarkup.CONTENT_END);
        }
    }
}
