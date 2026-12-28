package com.cozooo.dlc_manager.i18n;

import com.intellij.lang.properties.IProperty;
import com.intellij.lang.properties.psi.PropertiesFile;
import com.intellij.lang.properties.psi.Property;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.psi.util.PsiTreeUtil;

public final class EditTranslationAction extends AnAction {
    @Override
    public ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }

    @Override
    public void update(AnActionEvent event) {
        event.getPresentation().setEnabledAndVisible(propertyAtCaret(event) != null);
    }

    @Override
    public void actionPerformed(AnActionEvent event) {
        var property = propertyAtCaret(event);
        if (property != null) new TranslationDialog(property).show();
    }

    private static IProperty propertyAtCaret(AnActionEvent event) {
        var file = event.getData(CommonDataKeys.PSI_FILE);
        var editor = event.getData(CommonDataKeys.EDITOR);
        if (file == null || editor == null) return null;
        var caret = event.getData(CommonDataKeys.CARET);
        int offset = caret != null ? caret.getOffset() : editor.getCaretModel().getOffset();
        if (!(file instanceof PropertiesFile)) return PropertiesNavigation.find(file, offset);
        var base = file.getProject().getBasePath();
        var source = file.getVirtualFile();
        if (base == null || source == null) return null;
        String path = source.getPath();
        if (!path.startsWith(base + "/src/main/i18n/messages_")
                && !path.startsWith(base + "/tools/dlc-desktop-manager/src/main/i18n/desktop_")) return null;
        return PsiTreeUtil.getParentOfType(file.findElementAt(offset), Property.class, false);
    }
}
