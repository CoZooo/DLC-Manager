package com.cozooo.dlc_bootstrap.launch;

import java.util.concurrent.CancellationException;

public final class DlcEarlyUpdate {
    @FunctionalInterface
    interface Dialog {
        boolean show(String title, String question, String decline, String proceed) throws Exception;
    }

    public static final class ExitRequested extends CancellationException {
        private ExitRequested() {}
    }

    private DlcEarlyUpdate() {}

    public static boolean confirm(boolean forced, String current, String target) {
        DlcEarlyI18n messages = new DlcEarlyI18n();
        return confirm(forced, messages, (title, question, decline, proceed) ->
            new DlcEarlyDialog(title, messages.text(forced ? "update.required" : "update.available"),
                question, current, target, decline, proceed, forced).show());
    }

    static boolean confirm(boolean forced, DlcEarlyI18n messages, Dialog dialog) {
        boolean accepted;
        try {
            accepted = dialog.show(messages.text("title"), messages.text(forced ? "update.question.required" : "update.question.available"),
                messages.text(forced ? "update.exit" : "update.skip"), messages.text("update.continue"));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception | LinkageError | java.awt.AWTError ex) {
            String reason = messages.text("update.unavailable");
            if (forced) throw new IllegalStateException(reason, ex);
            System.err.println("[dlc-manager-bootstrap] " + reason + " " + ex);
            return false;
        }
        if (!accepted && forced) throw new ExitRequested();
        return accepted;
    }
}
