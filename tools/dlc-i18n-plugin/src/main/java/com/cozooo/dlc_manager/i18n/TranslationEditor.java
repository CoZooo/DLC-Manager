package com.cozooo.dlc_manager.i18n;

import com.intellij.ide.DataManager;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.application.ModalityStateListener;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectUtil;
import com.intellij.openapi.ui.DialogWrapperDialog;
import com.intellij.openapi.util.Disposer;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import de.marhali.easyi18n.core.domain.config.FileCodec;
import de.marhali.easyi18n.idea.config.ProjectConfigService;
import de.marhali.easyi18n.idea.dialog.TranslationDialog;
import de.marhali.easyi18n.idea.messages.PluginBundle;
import de.marhali.easyi18n.idea.ui.components.FixedExpandableTextField;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import java.awt.*;
import java.awt.event.ContainerAdapter;
import java.awt.event.ContainerEvent;

public final class TranslationEditor implements ModalityStateListener {
    @Override
    public void beforeModalityStateChanged(boolean entering, Object entity) {
        if (!entering || !(entity instanceof DialogWrapperDialog window)
                || !(window.getDialogWrapper() instanceof TranslationDialog dialog)) return;
        var context = DataManager.getInstance().getDataContext(dialog.getRootPane());
        var project = CommonDataKeys.PROJECT.getData(context);
        if (project == null || project.isDisposed() || !isTranslationEdit(project, dialog.getTitle())) return;
        var pane = UIUtil.findComponentOfType(dialog.getContentPanel(), JBScrollPane.class);
        if (pane == null) return;

        // 语言列表异步填充；等 Easy I18n 把原值写完再创建可见输入框。
        var viewport = pane.getViewport();
        if (viewport.getView() != null) {
            bind(viewport.getView());
            return;
        }
        var listener = new ContainerAdapter() {
            @Override
            public void componentAdded(ContainerEvent event) {
                SwingUtilities.invokeLater(() -> {
                    if (!dialog.isDisposed()) bind(viewport.getView());
                });
            }
        };
        viewport.addContainerListener(listener);
        Disposer.register(dialog.getDisposable(), () -> viewport.removeContainerListener(listener));
    }

    private static boolean isTranslationEdit(Project project, String title) {
        var root = ProjectUtil.guessProjectDir(project);
        if (root == null || root.findFileByRelativePath("tools/dlc-i18n-plugin") == null) return false;
        var config = project.getService(ProjectConfigService.class).getDomainState();
        return config.modules().values().stream().anyMatch(module ->
                module.fileCodec() == FileCodec.JSON && module.pathTemplate().endsWith("/assets/dlc_manager/lang/{locale}.json")
                        && PluginBundle.message("dialog.translation.title.edit", module.id().name()).equals(title));
    }

    static void bind(Component view) {
        if (!(view instanceof JPanel panel) || !(panel.getLayout() instanceof GridBagLayout layout)) return;
        for (var child : panel.getComponents()) {
            if (!(child instanceof FixedExpandableTextField field)) continue;
            String raw = field.getText();
            var decoded = TranslationText.decode(raw);
            if (decoded.isEmpty() && !raw.isEmpty()) continue;
            String text = decoded.orElse("");
            var input = new JBTextArea(text, Math.clamp(text.lines().count(), 1, 4), 0);
            input.setFont(field.getFont());
            input.setLocale(field.getLocale());
            input.setLineWrap(true);
            input.setWrapStyleWord(true);
            input.setMargin(JBUI.insets(4, 6));
            input.setCaretPosition(0);
            input.setFocusTraversalKeys(KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS, null);
            input.setFocusTraversalKeys(KeyboardFocusManager.BACKWARD_TRAVERSAL_KEYS, null);
            // 原控件仍由插件负责校验和保存。缺失的译文和已有的空字符串需要区分。
            input.getDocument().addDocumentListener(new DocumentAdapter() {
                @Override
                protected void textChanged(DocumentEvent event) {
                    String edited = input.getText();
                    field.setText(edited.equals(text) ? raw : TranslationText.encode(edited));
                }
            });

            var constraints = layout.getConstraints(field);
            int index = panel.getComponentZOrder(field);
            for (var component : panel.getComponents()) {
                if (component instanceof JLabel label && label.getLabelFor() == field) label.setLabelFor(input);
            }
            panel.remove(field);
            panel.add(new JBScrollPane(input), constraints, index);
        }
        panel.revalidate();
        panel.repaint();
    }
}
