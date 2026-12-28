package com.cozooo.dlc_manager.i18n;

import com.intellij.lang.properties.IProperty;
import com.intellij.lang.properties.psi.PropertiesFile;
import com.intellij.lang.properties.psi.PropertyKeyValueFormat;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.ui.components.panels.VerticalLayout;
import com.intellij.util.ui.JBFont;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import java.awt.*;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

final class TranslationDialog extends DialogWrapper {
    private static final int MAX_VISIBLE_LINES = 8;
    private final String key;
    private final Map<PropertiesFile, JBTextArea> inputs = new LinkedHashMap<>();
    private final Map<PropertiesFile, String> original = new LinkedHashMap<>();

    TranslationDialog(IProperty property) {
        super(property.getPropertiesFile().getProject());
        key = property.getUnescapedKey();
        var bundle = property.getPropertiesFile().getResourceBundle();
        setTitle("编辑翻译 · " + ("desktop".equals(bundle.getBaseName()) ? "Desktop" : "DLC Manager"));
        setOKButtonText("保存");
        setResizable(false);
        var languages = bundle.getPropertiesFiles().stream()
                .sorted(Comparator.comparing(file -> !Locale.SIMPLIFIED_CHINESE.equals(file.getLocale())))
                .toList();
        for (var file : languages) {
            var entry = file.findPropertyByKey(key);
            String value = entry == null ? "" : Objects.toString(entry.getUnescapedValue(), "");
            var input = new JBTextArea(value);
            input.setFont(JBFont.label().asPlain().biggerOn(1));
            input.setRows(Math.min(input.getLineCount(), MAX_VISIBLE_LINES));
            input.setBorder(JBUI.Borders.empty());
            input.setCaretPosition(0);
            input.setFocusTraversalKeys(KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS, null);
            input.setFocusTraversalKeys(KeyboardFocusManager.BACKWARD_TRAVERSAL_KEYS, null);
            inputs.put(file, input);
            original.put(file, value);
            input.getDocument().addDocumentListener(new DocumentAdapter() {
                @Override
                protected void textChanged(DocumentEvent event) {
                    setOKActionEnabled(inputs.keySet().stream().anyMatch(TranslationDialog.this::changed));
                    int rows = Math.min(input.getLineCount(), MAX_VISIBLE_LINES);
                    if (rows != input.getRows()) {
                        input.setRows(rows);
                        SwingUtilities.invokeLater(() -> {
                            if (!isDisposed() && isShowing()) pack();
                        });
                    }
                }
            });
        }
        init();
        setOKActionEnabled(false);
    }

    @Override
    protected JComponent createCenterPanel() {
        var content = new JPanel(new VerticalLayout(12));
        content.setBorder(JBUI.Borders.empty(6, 6, 8, 6));
        var keyLabel = new JBLabel(key).setCopyable(true);
        keyLabel.setFont(new Font(Font.MONOSPACED, Font.PLAIN, JBFont.label().getSize()));
        keyLabel.setForeground(UIUtil.getContextHelpForeground());
        keyLabel.setToolTipText(key);
        content.add(keyLabel);
        int width = inputs.values().stream().mapToInt(input -> input.getPreferredSize().width).max().orElse(0);
        int fieldWidth = Math.clamp(width + JBUI.scale(4), JBUI.scale(336), JBUI.scale(640));
        var form = new JPanel(new GridBagLayout());
        var cell = new GridBagConstraints();
        cell.anchor = GridBagConstraints.FIRST_LINE_END;
        inputs.forEach((file, input) -> {
            var locale = file.getLocale();
            var label = new JBLabel(locale.getDisplayLanguage(locale));
            label.setLabelFor(input);
            label.setToolTipText(file.getName());
            int gap = form.getComponentCount() == 0 ? 0 : 12;
            cell.insets = JBUI.insets(gap + 10, 0, 0, 12);
            cell.gridwidth = 1;
            cell.fill = GridBagConstraints.NONE;
            cell.weightx = 0;
            form.add(label, cell);
            cell.insets = JBUI.insetsTop(gap);
            cell.gridwidth = GridBagConstraints.REMAINDER;
            cell.fill = GridBagConstraints.HORIZONTAL;
            cell.weightx = 1;
            form.add(new TranslationField(input, fieldWidth), cell);
        });
        content.add(form);
        return content;
    }

    private static final class TranslationField extends JPanel {
        private final JBTextArea input;

        TranslationField(JBTextArea input, int width) {
            super(new BorderLayout());
            this.input = input;
            setOpaque(false);
            // 把留白放在滚动区域外，长句滚到末尾时文字也不会紧贴边框。
            setBorder(JBUI.Borders.empty(10, 14));
            var scroll = new JBScrollPane(input) {
                @Override
                public Dimension getPreferredSize() {
                    return new Dimension(width, input.getPreferredScrollableViewportSize().height);
                }
            };
            scroll.setBorder(JBUI.Borders.empty());
            scroll.setViewportBorder(null);
            scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            scroll.setVerticalScrollBarPolicy(ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED);
            add(scroll, BorderLayout.CENTER);
            input.addFocusListener(new FocusAdapter() {
                @Override public void focusGained(FocusEvent e) { repaint(); }
                @Override public void focusLost(FocusEvent e) { repaint(); }
            });
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            var g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int arc = JBUI.scale(12);
                int stroke = JBUI.scale(input.isFocusOwner() ? 2 : 1);
                g.setColor(input.isFocusOwner() ? JBUI.CurrentTheme.Focus.focusColor() : JBColor.border());
                g.fillRoundRect(0, 0, getWidth(), getHeight(), arc, arc);
                g.setColor(input.getBackground());
                g.fillRoundRect(stroke, stroke, getWidth() - stroke * 2, getHeight() - stroke * 2, arc, arc);
            } finally {
                g.dispose();
            }
        }
    }

    @Override
    public JComponent getPreferredFocusedComponent() {
        return inputs.values().iterator().next();
    }

    private boolean changed(PropertiesFile file) {
        return !original.get(file).equals(inputs.get(file).getText());
    }

    @Override
    protected void doOKAction() {
        var changes = inputs.keySet().stream().filter(this::changed).toList();
        if (changes.isEmpty()) return;
        var files = changes.stream().map(PropertiesFile::getContainingFile).toList();
        var project = files.getFirst().getProject();
        // Easy I18n 重写整份文件时会丢失注释和前导空格，只写入修改过的属性。
        Boolean saved = WriteCommandAction.writeCommandAction(project, files).withName("编辑翻译").compute(() -> {
            for (var file : changes) {
                var value = TranslationText.propertyValue(inputs.get(file).getText());
                var property = file.findPropertyByKey(key);
                if (property == null) file.addProperty(key, value, PropertyKeyValueFormat.FILE);
                else property.setValue(value, PropertyKeyValueFormat.FILE);
            }
            return true;
        });
        if (Boolean.TRUE.equals(saved)) super.doOKAction();
    }
}
