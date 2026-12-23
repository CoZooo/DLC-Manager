package com.cozooo.dlc_bootstrap.launch;

import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsDevice;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.RoundRectangle2D;
import java.io.IOException;
import javax.imageio.ImageIO;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.Timer;
import javax.swing.plaf.basic.BasicButtonUI;

final class DlcDialogWindow extends JPanel {
    private static final Color INK = new Color(0x162332);
    private static final Color MUTED = new Color(0x526271);
    private static final Color LINE = new Color(0xdce3e7);
    private static final Color TEAL = new Color(0x007869);
    private static final Color RED = new Color(0xba3745);
    private static final Color SURFACE = new Color(0xf5f8f9);
    private static final Font BODY = new Font(Font.DIALOG, Font.PLAIN, 15);
    private final JDialog dialog;
    private Timer timer;
    private long deadline;
    JButton primary;
    JButton decline;
    JScrollPane scroll;
    Boolean result;

    static boolean open(DlcEarlyDialog prompt, java.util.function.Consumer<JDialog> onCreated) {
        JDialog dialog = new JDialog();
        try {
            var panel = new DlcDialogWindow(prompt, dialog, Toolkit.getDefaultToolkit().getScreenSize().width);
            dialog.setTitle(prompt.title());
            dialog.setModal(true);
            dialog.setUndecorated(true);
            dialog.setResizable(false);
            dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
            dialog.setContentPane(panel);
            dialog.getRootPane().setDefaultButton(panel.primary);
            dialog.getRootPane().registerKeyboardAction(e -> dialog.dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
            dialog.addWindowListener(new WindowAdapter() {
                @Override public void windowOpened(WindowEvent e) {
                    panel.start();
                    dialog.toFront();
                    panel.primary.requestFocusInWindow();
                    if (!dialog.isActive() && Desktop.isDesktopSupported()
                        && Desktop.getDesktop().isSupported(Desktop.Action.APP_REQUEST_FOREGROUND)) {
                        Desktop.getDesktop().requestForeground(true);
                    }
                }
                @Override public void windowClosed(WindowEvent e) { panel.stop(); }
            });
            dialog.pack();
            if (dialog.getGraphicsConfiguration().getDevice().isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSPARENT)) {
                dialog.setShape(new RoundRectangle2D.Double(0, 0, dialog.getWidth(), dialog.getHeight(), 22, 22));
            }
            dialog.setLocationRelativeTo(null);
            onCreated.accept(dialog);
            dialog.setVisible(true);
            return Boolean.TRUE.equals(panel.result);
        } finally {
            dialog.dispose();
        }
    }

    DlcDialogWindow(DlcEarlyDialog prompt, JDialog dialog, int screenWidth) {
        super(new BorderLayout());
        this.dialog = dialog;
        boolean failure = prompt.decline().isEmpty();
        int width = Math.min(failure ? 600 : 484, screenWidth - 24);
        setBackground(Color.WHITE);
        setBorder(BorderFactory.createLineBorder(LINE));
        add(header(prompt.title()), BorderLayout.NORTH);
        add(body(prompt, width - 58, failure), BorderLayout.CENTER);
        add(actions(prompt, failure, width + 56), BorderLayout.SOUTH);
    }

    void start() {
        if (timer == null) return;
        deadline = System.nanoTime() + DlcEarlyDialog.TIMEOUT_SECONDS * 1_000_000_000L;
        timer.start();
    }
    void stop() { if (timer != null) timer.stop(); }

    private void finish(boolean accepted) {
        if (result != null) return;
        result = accepted;
        stop();
        if (dialog != null) dialog.dispose();
    }

    private JPanel header(String title) {
        JPanel bar = new JPanel(new BorderLayout(8, 0));
        bar.setOpaque(false);
        bar.setBorder(BorderFactory.createEmptyBorder(10, 18, 6, 12));
        JLabel name = new JLabel(title);
        name.setFont(BODY.deriveFont(Font.BOLD, 13f));
        name.setForeground(MUTED);
        var icon = getClass().getResource("/assets/dlc_manager/textures/gui/icon.png");
        if (icon != null) {
            try {
                var image = ImageIO.read(icon);
                if (image != null) {
                    if (dialog != null) dialog.setIconImage(image);
                    name.setIcon(new javax.swing.ImageIcon(image.getScaledInstance(26, 26, java.awt.Image.SCALE_SMOOTH)));
                    name.setIconTextGap(7);
                }
            } catch (IOException ignored) {}
        }
        bar.add(name);
        Button close = new Button("", MUTED, false);
        close.getAccessibleContext().setAccessibleName(new DlcEarlyI18n().text("failure.close"));
        close.setPreferredSize(new Dimension(32, 32));
        close.setFocusable(false);
        close.addActionListener(e -> finish(false));
        bar.add(close, BorderLayout.EAST);
        if (dialog == null) return bar;
        var drag = new MouseAdapter() {
            private Point offset;
            @Override public void mousePressed(MouseEvent e) { offset = e.getPoint(); }
            @Override public void mouseDragged(MouseEvent e) {
                dialog.setLocation(e.getXOnScreen() - offset.x, e.getYOnScreen() - offset.y);
            }
        };
        bar.addMouseListener(drag);
        bar.addMouseMotionListener(drag);
        return bar;
    }

    private JPanel body(DlcEarlyDialog prompt, int width, boolean failure) {
        JPanel content = new JPanel(new BorderLayout(0, 14));
        content.setOpaque(false);
        content.setBorder(BorderFactory.createEmptyBorder(16, 28, 26, 28));
        JPanel lead = new JPanel(new BorderLayout(16, 0));
        lead.setOpaque(false);
        lead.add(new StatusIcon(failure), BorderLayout.WEST);
        JPanel text = new JPanel(new BorderLayout(0, 6));
        text.setOpaque(false);
        text.add(wrapped(prompt.heading(), BODY.deriveFont(Font.BOLD, 20f), INK, width - 68), BorderLayout.NORTH);
        if (failure) {
            int offset = Math.max(0, (52 - text.getPreferredSize().height) / 2);
            text.setBorder(BorderFactory.createEmptyBorder(offset, 0, 0, 0));
            var details = wrapped(prompt.details(), BODY, MUTED, width - 48);
            details.setFocusable(true);
            details.setOpaque(true);
            details.setBackground(SURFACE);
            details.setBorder(BorderFactory.createEmptyBorder(14, 14, 14, 14));
            details.setPreferredSize(null);
            details.setCaretPosition(0);
            scroll = new JScrollPane(details);
            scroll.setBorder(BorderFactory.createLineBorder(LINE));
            scroll.setPreferredSize(new Dimension(width, Math.min(246, details.getPreferredSize().height + 8)));
            content.add(scroll);
        } else {
            text.add(wrapped(prompt.details(), BODY, MUTED, width - 68));
            String versions = prompt.current() + "   \u2192   " + prompt.target();
            var row = wrapped(versions, BODY.deriveFont(Font.BOLD, 16f), TEAL, width - 68);
            text.add(row, BorderLayout.SOUTH);
        }
        lead.add(text);
        content.add(lead, BorderLayout.NORTH);
        return content;
    }

    private JPanel actions(DlcEarlyDialog prompt, boolean failure, int width) {
        JPanel footer = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        footer.setBackground(SURFACE);
        footer.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, LINE),
            BorderFactory.createEmptyBorder(14, 10, 14, 14)));
        if (!failure) {
            decline = new Button(prompt.decline(), prompt.forced() ? RED : INK, false);
            decline.addActionListener(e -> finish(false));
            footer.add(decline);
        }
        primary = new Button(prompt.proceed(), failure ? INK : TEAL, true);
        primary.addActionListener(e -> finish(!failure));
        footer.add(primary);
        if (!prompt.timed()) return footer;
        var messages = new DlcEarlyI18n();
        JLabel countdown = new JLabel(messages.text("update.timeout", DlcEarlyDialog.TIMEOUT_SECONDS));
        countdown.setFont(BODY.deriveFont(13f));
        countdown.setForeground(MUTED);
        countdown.setBorder(BorderFactory.createEmptyBorder(0, 26, 0, 0));
        var group = new JPanel(new BorderLayout());
        group.setBackground(SURFACE);
        group.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, LINE));
        footer.setBorder(BorderFactory.createEmptyBorder(14, 0, 14, 14));
        boolean fits = countdown.getPreferredSize().width + footer.getPreferredSize().width <= width;
        if (!fits) countdown.setBorder(BorderFactory.createEmptyBorder(10, 26, 0, 0));
        group.add(countdown, fits ? BorderLayout.CENTER : BorderLayout.NORTH);
        group.add(footer, fits ? BorderLayout.EAST : BorderLayout.SOUTH);
        timer = new Timer(250, e -> {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) finish(false);
            else countdown.setText(messages.text("update.timeout", (remaining + 999_999_999L) / 1_000_000_000L));
        });
        return group;
    }

    private static JTextArea wrapped(String value, Font font, Color ink, int width) {
        JTextArea area = new JTextArea(value);
        area.setFont(font);
        area.setForeground(ink);
        area.setEditable(false);
        area.enableInputMethods(false);
        area.setFocusable(false);
        area.setOpaque(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setBorder(null);
        area.setSize(width, Short.MAX_VALUE);
        area.setPreferredSize(new Dimension(width, area.getPreferredSize().height));
        return area;
    }

    private static Graphics2D smooth(Graphics graphics) {
        var g = (Graphics2D) graphics.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        return g;
    }

    private static final class StatusIcon extends JComponent {
        private final boolean failure;
        StatusIcon(boolean failure) {
            this.failure = failure;
            setPreferredSize(new Dimension(52, 52));
        }

        @Override protected void paintComponent(Graphics graphics) {
            var g = smooth(graphics);
            g.setColor(new Color(failure ? 0xffebed : 0xdff6ef));
            g.fillOval(0, 0, 52, 52);
            g.setColor(failure ? RED : TEAL);
            g.setStroke(new BasicStroke(2.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            if (failure) {
                g.drawOval(14, 14, 24, 24);
                g.drawLine(26, 20, 26, 27);
                g.drawLine(26, 32, 26, 32);
            } else {
                g.drawLine(26, 14, 26, 29);
                g.drawPolyline(new int[]{19, 26, 33}, new int[]{23, 30, 23}, 3);
                g.drawPolyline(new int[]{15, 15, 37, 37}, new int[]{31, 36, 36, 31}, 4);
            }
            g.dispose();
        }
    }

    private static final class Button extends JButton {
        private final Color accent;
        private final boolean filled;

        Button(String label, Color accent, boolean filled) {
            super(label);
            this.accent = accent;
            this.filled = filled;
            setUI(new BasicButtonUI());
            enableInputMethods(false);
            setFont(BODY.deriveFont(Font.BOLD, 14f));
            setForeground(filled ? Color.WHITE : accent);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setRolloverEnabled(true);
            setOpaque(false);
            setPreferredSize(new Dimension(Math.max(filled ? 112 : 92, getFontMetrics(getFont()).stringWidth(label) + 42), 42));
            registerKeyboardAction(e -> doClick(), KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), WHEN_FOCUSED);
        }

        @Override protected void paintComponent(Graphics graphics) {
            var g = smooth(graphics);
            boolean hover = getModel().isRollover();
            boolean pressed = getModel().isPressed() && getModel().isArmed();
            boolean close = getText().isEmpty();
            Color background = filled ? accent : Color.WHITE;
            int w = getWidth(), h = getHeight();
            g.setColor(background);
            g.fillRoundRect(2, 2, w - 4, h - 4, 14, 14);
            if (hover || pressed) {
                Color shade = filled ? Color.BLACK : accent;
                g.setColor(new Color(shade.getRed(), shade.getGreen(), shade.getBlue(), pressed ? 48 : 22));
                g.fillRoundRect(2, 2, w - 4, h - 4, 14, 14);
            }
            if (close) {
                g.setStroke(new BasicStroke(1.7f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.setColor(accent);
                g.drawLine(11, 11, 21, 21);
                g.drawLine(21, 11, 11, 21);
            } else if (!filled) {
                g.setColor(hover || accent.equals(RED) ? accent : new Color(0xb9c6ce));
                g.drawRoundRect(2, 2, w - 5, h - 5, 14, 14);
            }
            if (hasFocus()) {
                g.setColor(TEAL);
                g.drawRoundRect(0, 0, w - 1, h - 1, 16, 16);
            }
            g.dispose();
            super.paintComponent(graphics);
        }
    }
}
