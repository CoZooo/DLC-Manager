package com.cozooo.dlc_bootstrap.launch;

import java.awt.EventQueue;
import java.awt.GraphicsEnvironment;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.JDialog;

record DlcEarlyDialog(String title, String heading, String details, String current, String target,
                      String decline, String proceed, boolean forced) {
    static final int TIMEOUT_SECONDS = 30;

    boolean timed() {
        return !forced && !decline.isEmpty();
    }

    boolean show() throws Exception {
        boolean firstThread = System.getenv("JAVA_STARTED_ON_FIRST_THREAD_" + ProcessHandle.current().pid()) != null;
        if (firstThread && System.getProperty("java.awt.headless") == null) {
            System.setProperty("java.awt.headless", "true");
            try {
                GraphicsEnvironment.isHeadless();
            } finally {
                System.clearProperty("java.awt.headless");
            }
        }
        if (firstThread || GraphicsEnvironment.isHeadless()) {
            return DlcEarlyProgress.onLaunchThread(() -> DlcGameDialog.open(this));
        }
        var window = new AtomicReference<JDialog>();
        if (EventQueue.isDispatchThread()) return DlcDialogWindow.open(this, window::set);
        var answer = new FutureTask<>(() -> DlcDialogWindow.open(this, window::set));
        EventQueue.invokeLater(answer);
        try {
            return answer.get();
        } catch (InterruptedException ex) {
            answer.cancel(false);
            EventQueue.invokeLater(() -> {
                if (window.get() != null) window.get().dispose();
            });
            throw ex;
        }
    }
}
