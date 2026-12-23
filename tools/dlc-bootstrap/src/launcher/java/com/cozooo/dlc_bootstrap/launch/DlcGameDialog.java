package com.cozooo.dlc_bootstrap.launch;

import java.awt.Container;
import java.awt.EventQueue;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import javax.swing.JButton;
import javax.swing.SwingUtilities;
import org.lwjgl.opengl.GL;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.glfw.Callbacks.glfwFreeCallbacks;
import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.GL_BGRA;

final class DlcGameDialog {
    private final DlcDialogWindow panel;
    private final BufferedImage image;
    private final IntBuffer pixels;
    private final double scale;
    private JButton hover;
    private JButton pressed;
    private JButton focus;
    private volatile boolean dirty = true;

    private static <T> T onEdt(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        EventQueue.invokeLater(task);
        long start = System.nanoTime();
        while (!task.isDone()) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            if (System.nanoTime() - start > 10_000_000_000L) {
                task.cancel(false);
                throw new IllegalStateException("Swing event queue did not respond");
            }
            glfwWaitEventsTimeout(0.01);
        }
        return task.get();
    }

    static boolean open(DlcEarlyDialog prompt) throws Exception {
        if (!glfwInit()) throw new IllegalStateException("GLFW initialization failed");
        long monitor = glfwGetPrimaryMonitor();
        var mode = monitor == 0 ? null : glfwGetVideoMode(monitor);
        int width = mode == null ? 1024 : mode.width();
        var panel = onEdt(() -> {
            var content = new DlcDialogWindow(prompt, null, width);
            content.setSize(content.getPreferredSize());
            layout(content);
            return content;
        });
        var size = panel.getSize();
        long previous = glfwGetCurrentContext();
        var capabilities = previous == 0 ? null : GL.getCapabilities();
        long window;
        glfwDefaultWindowHints();
        try {
            glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
            glfwWindowHint(GLFW_RESIZABLE, GLFW_FALSE);
            glfwWindowHint(GLFW_DECORATED, GLFW_FALSE);
            window = glfwCreateWindow(size.width, size.height, prompt.title(), 0, 0);
        } finally {
            glfwDefaultWindowHints();
        }
        if (window == 0) throw new IllegalStateException("GLFW window unavailable");
        try {
            glfwMakeContextCurrent(window);
            GL.createCapabilities();
            if (mode != null) glfwSetWindowPos(window, (width - size.width) / 2, (mode.height() - size.height) / 2);
            int[] w = new int[1], h = new int[1];
            glfwGetFramebufferSize(window, w, h);
            var dialog = new DlcGameDialog(panel, w[0], h[0]);
            dialog.bind(window);
            onEdt(() -> {
                panel.start();
                return dialog.paint();
            });
            dialog.present(window);
            glfwShowWindow(window);
            glfwFocusWindow(window);
            long nextTick = System.nanoTime();
            while (!glfwWindowShouldClose(window)) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                glfwWaitEventsTimeout(0.05);
                if (!dialog.dirty && (!prompt.timed() || System.nanoTime() < nextTick)) continue;
                dialog.dirty = false;
                nextTick = System.nanoTime() + 250_000_000L;
                Boolean result = onEdt(dialog::paint);
                if (result != null) return result;
                dialog.present(window);
            }
            return false;
        } finally {
            EventQueue.invokeLater(panel::stop);
            glfwFreeCallbacks(window);
            glfwMakeContextCurrent(previous);
            GL.setCapabilities(capabilities);
            glfwDestroyWindow(window);
        }
    }

    private DlcGameDialog(DlcDialogWindow panel, int width, int height) {
        this.panel = panel;
        focus = panel.primary;
        image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        pixels = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder()).asIntBuffer();
        scale = (double) width / panel.getWidth();
    }

    private static void layout(Container container) {
        container.doLayout();
        for (var child : container.getComponents()) if (child instanceof Container nested) layout(nested);
    }

    private void bind(long window) {
        glfwSetWindowRefreshCallback(window, handle -> dirty = true);
        glfwSetCursorPosCallback(window, (handle, x, y) -> EventQueue.invokeLater(() -> {
            var target = SwingUtilities.getDeepestComponentAt(panel, (int) x, (int) y);
            JButton next = target instanceof JButton button ? button : null;
            if (hover == next) return;
            if (hover != null) hover.getModel().setRollover(false);
            hover = next;
            if (hover != null) hover.getModel().setRollover(true);
            if (pressed != null) pressed.getModel().setArmed(pressed == hover);
            dirty = true;
        }));
        glfwSetMouseButtonCallback(window, (handle, button, action, mods) -> {
            if (button != GLFW_MOUSE_BUTTON_LEFT) return;
            EventQueue.invokeLater(() -> {
                if (action == GLFW_PRESS && hover != null) {
                    pressed = hover;
                    pressed.getModel().setArmed(true);
                    pressed.getModel().setPressed(true);
                } else if (pressed != null) {
                    pressed.getModel().setPressed(false);
                    pressed.getModel().setArmed(false);
                    pressed = null;
                }
                dirty = true;
            });
        });
        glfwSetKeyCallback(window, (handle, key, scanCode, action, mods) -> {
            if (action != GLFW_PRESS) return;
            if (key == GLFW_KEY_ESCAPE) glfwSetWindowShouldClose(handle, true);
            if (key == GLFW_KEY_ENTER || key == GLFW_KEY_KP_ENTER || key == GLFW_KEY_SPACE) {
                EventQueue.invokeLater(() -> {
                    focus.doClick(0);
                    dirty = true;
                });
            }
            if (key == GLFW_KEY_TAB && panel.decline != null) {
                EventQueue.invokeLater(() -> {
                    focus = focus == panel.primary ? panel.decline : panel.primary;
                    dirty = true;
                });
            }
        });
        if (panel.scroll != null) glfwSetScrollCallback(window, (handle, x, y) -> EventQueue.invokeLater(() -> {
            var bar = panel.scroll.getVerticalScrollBar();
            bar.setValue(bar.getValue() - (int) (y * 24));
            dirty = true;
        }));
    }

    private Boolean paint() {
        var graphics = image.createGraphics();
        graphics.scale(scale, scale);
        graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        panel.printAll(graphics);
        var bounds = SwingUtilities.convertRectangle(focus.getParent(), focus.getBounds(), panel);
        graphics.setColor(new java.awt.Color(0x007869));
        graphics.drawRoundRect(bounds.x, bounds.y, bounds.width - 1, bounds.height - 1, 16, 16);
        graphics.dispose();
        pixels.clear().put(((DataBufferInt) image.getRaster().getDataBuffer()).getData()).flip();
        return panel.result;
    }

    private void present(long window) {
        glViewport(0, 0, image.getWidth(), image.getHeight());
        glRasterPos2f(-1, 1);
        glPixelZoom(1, -1);
        glDrawPixels(image.getWidth(), image.getHeight(), GL_BGRA, GL_UNSIGNED_BYTE, pixels);
        glfwSwapBuffers(window);
    }
}
