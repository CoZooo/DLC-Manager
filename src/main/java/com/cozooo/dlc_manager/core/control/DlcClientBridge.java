package com.cozooo.dlc_manager.core.control;

public final class DlcClientBridge {
    private static volatile Handler handler;

    private DlcClientBridge() {
    }

    public static void register(Handler clientHandler) {
        handler = clientHandler;
    }

    public static void clear() {
        handler = null;
    }

    public static boolean isAvailable() {
        return handler != null;
    }

    public static void refreshOpenScreen() {
        Handler current = handler;
        if (current != null) {
            current.refreshOpenScreen();
        }
    }

    public static boolean syncResourcePacks(boolean triggerReload, String source) {
        Handler current = handler;
        return current != null && current.syncResourcePacks(triggerReload, source);
    }

    public static boolean showToast(String title, String message) {
        Handler current = handler;
        return current != null && current.showToast(title, message);
    }

    public static boolean sendLocalChat(String message) {
        Handler current = handler;
        return current != null && current.sendLocalChat(message);
    }

    public static boolean showRestartDialog(String message) {
        Handler current = handler;
        return current != null && current.showRestartDialog(message);
    }

    public static boolean showReloadDialog(String message, Runnable onAfterReload) {
        Handler current = handler;
        return current != null && current.showReloadDialog(message, onAfterReload);
    }

    public static boolean openScreen(String page) {
        Handler current = handler;
        return current != null && current.openScreen(page);
    }

    public interface Handler {
        void refreshOpenScreen();
        boolean syncResourcePacks(boolean triggerReload, String source);
        boolean showToast(String title, String message);
        boolean sendLocalChat(String message);
        boolean showRestartDialog(String message);
        boolean showReloadDialog(String message, Runnable onAfterReload);
        boolean openScreen(String page);
    }
}
