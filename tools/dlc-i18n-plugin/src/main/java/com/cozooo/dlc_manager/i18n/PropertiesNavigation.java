package com.cozooo.dlc_manager.i18n;

import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler;
import com.intellij.lang.properties.IProperty;
import com.intellij.lang.properties.psi.PropertiesFile;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import de.marhali.easyi18n.core.domain.config.FileCodec;

import java.util.List;

public final class PropertiesNavigation implements GotoDeclarationHandler {
    @Override
    public PsiElement[] getGotoDeclarationTargets(PsiElement source, int offset, Editor editor) {
        if (source == null) return null;
        var property = find(source.getContainingFile(), offset);
        return property == null ? null : new PsiElement[]{property.getPsiElement()};
    }

    static IProperty find(PsiFile file, int offset) {
        var match = TranslationDocumentation.lookup(file, offset);
        if (match == null || match.module().fileCodec() != FileCodec.PROPERTIES) return null;
        var manager = PsiManager.getInstance(file.getProject());
        for (var locale : List.of("zh_CN", "en_US")) {
            var path = match.module().pathTemplate().replace("{locale}", locale);
            var source = LocalFileSystem.getInstance().findFileByPath(path);
            if (source == null || !(manager.findFile(source) instanceof PropertiesFile bundle)) continue;
            var property = bundle.findPropertyByKey(match.entry().key().canonical());
            if (property != null) return property;
        }
        return null;
    }
}
