package com.cozooo.dlc_manager.client.screen;

import com.cozooo.dlc_manager.client.screen.DlcScreenCompat;

import com.cozooo.dlc_manager.platform.DlcTextCompat;

import com.cozooo.dlc_manager.client.core.DlcTextFormatter;
import com.cozooo.dlc_manager.client.server.DlcServerConnection;
import com.cozooo.dlc_manager.client.server.DlcServerEntry;
import com.cozooo.dlc_manager.client.server.DlcServerPackApplyStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

import java.util.List;

public class DlcServerPackApplyScreen extends DlcPageScreen {
    private static final int TIMEOUT_MS = 8000;
    private static final int STATUS_TIMEOUT_MS = 3000;

    private final DlcServerPackManagerScreen manager;
    private final DlcServerEntry entry;
    private final List<String> order;
    private final List<String> uninstallIdentifiers;
    private final List<String> installArchives;
    private enum Command { PAUSE, RESUME, CANCEL }
    private final Object signal = new Object();
    private volatile Command pending;
    private volatile int generation;
    private boolean started;
    private boolean running;
    private boolean finished;
    private boolean canceling;
    private DlcServerPackApplyStatus status;
    private Component statusText = DlcTextCompat.translatable("dlc_manager.pack.applying");
    private Component statusDetail;
    private Button cancelButton;
    private Button backButton;

    public DlcServerPackApplyScreen(DlcServerPackManagerScreen manager, DlcServerEntry entry, List<String> order,
                                    List<String> uninstallIdentifiers, List<String> installArchives) {
        super(DlcUiPage.SERVER_PACK_APPLY, manager, DlcTextCompat.translatable("dlc_manager.server.pack.manager_title"));
        this.manager = manager;
        this.entry = entry;
        this.order = order;
        this.uninstallIdentifiers = uninstallIdentifiers;
        this.installArchives = installArchives;
    }

    private void initControls() {
        int buttonWidth = 104;
        int gap = 8;
        int y = this.height - 28;
        int startX = this.width / 2 - buttonWidth - gap / 2;
        cancelButton = DlcScreenCompat.buttonBuilder(DlcTextCompat.translatable("dlc_manager.pack.pause_install"), button -> togglePauseApply())
            .bounds(startX, y, buttonWidth, 20)
            .build();
        backButton = DlcScreenCompat.buttonBuilder(DlcTextCompat.translatable("dlc_manager.pack.cancel_install"), button -> cancelApply())
            .bounds(startX + buttonWidth + gap, y, buttonWidth, 20)
            .build();
        addRenderableWidget(cancelButton);
        addRenderableWidget(backButton);
        updateButtonState();
        if (!running && !finished) startApply();
    }

    @Override public void removed() {
        synchronized (signal) {
            generation++;
            running = false;
            signal.notifyAll();
        }
        super.removed();
    }

    private void startApply() {
        running = true;
        boolean start = !started;
        started = true;
        int request = generation;
        Thread thread = new Thread(() -> {
            if (start && request == generation) {
                DlcServerPackApplyStatus first;
                try {
                    first = DlcServerConnection.startPackApply(entry, TIMEOUT_MS, order, uninstallIdentifiers, installArchives);
                } catch (Exception ignored) {
                    first = null;
                }
                if (first == null) {
                    Minecraft.getInstance().execute(() -> {
                        if (request == generation) finish(false, "start failed");
                    });
                    return;
                }
                accept(request, first, null);
                if (first.finished) return;
            }
            while (generation == request) {
                Command action;
                synchronized (signal) {
                    if (pending == null) {
                        try {
                            signal.wait(250L);
                        } catch (InterruptedException ignored) {
                            return;
                        }
                    }
                    if (generation != request) return;
                    action = pending;
                }
                DlcServerPackApplyStatus next;
                try {
                    next = action == null ? DlcServerConnection.fetchPackApplyStatus(entry, STATUS_TIMEOUT_MS) : switch (action) {
                        case PAUSE -> DlcServerConnection.pausePackApply(entry, TIMEOUT_MS);
                        case RESUME -> DlcServerConnection.resumePackApply(entry, TIMEOUT_MS);
                        case CANCEL -> DlcServerConnection.cancelPackApply(entry, TIMEOUT_MS);
                    };
                } catch (Exception ignored) {
                    next = null;
                }
                accept(request, next, action);
                if (next != null && next.finished) return;
            }
        }, "dlc-server-pack-apply-poll");
        thread.setDaemon(true);
        thread.start();
    }

    private void accept(int request, DlcServerPackApplyStatus next, Command action) {
        synchronized (signal) {
            if (generation != request) return;
            if (pending == action) pending = null;
        }
        Minecraft.getInstance().execute(() -> {
            if (generation != request || finished) return;
            if (action == Command.CANCEL) canceling = next != null;
            if (next != null) {
                status = next;
                statusDetail = operationDetailFor(next.detail);
                if (next.finished) {
                    finish(next.success, next.error == null ? next.message : next.error);
                    return;
                }
            }
            updateButtonState();
        });
    }

    private Component formatRemoteStatus(String message) {
        if (message == null || message.isBlank()) {
            return DlcTextCompat.translatable("dlc_manager.pack.applying");
        }
        return message.startsWith("dlc_manager.") ? DlcTextCompat.translatable(message) : DlcTextFormatter.parse(message);
    }

    private void togglePauseApply() {
        if (status == null || canceling || finished || pending != null) return;
        submit(status.paused ? Command.RESUME : Command.PAUSE);
    }

    private void cancelApply() {
        if (canceling || finished) return;
        canceling = true;
        submit(Command.CANCEL);
    }

    private void submit(Command action) {
        synchronized (signal) {
            pending = action;
            signal.notifyAll();
        }
        updateButtonState();
    }

    private void finish(boolean success, String message) {
        running = false;
        finished = true;
        if (Minecraft.getInstance().screen != this) return;
        manager.finishServerPackApply(success, message);
        if (success) manager.showServerRestartPrompt();
        else Minecraft.getInstance().setScreen(manager);
    }

    private void updateButtonState() {
        boolean paused = status != null && status.paused;
        boolean pausing = pending == Command.PAUSE;
        statusText = canceling ? DlcTextCompat.translatable("dlc_manager.pack.canceling")
            : pausing ? DlcTextCompat.translatable("dlc_manager.pack.pausing")
            : formatRemoteStatus(status == null || pending == Command.RESUME ? null : status.message);
        cancelButton.setMessage(DlcTextCompat.translatable(pausing ? "dlc_manager.pack.pausing"
            : paused ? "dlc_manager.pack.continue_install" : "dlc_manager.pack.pause_install"));
        cancelButton.active = status != null && pending == null && !canceling && !finished;
        backButton.setMessage(DlcTextCompat.translatable(canceling ? "dlc_manager.pack.canceling" : "dlc_manager.pack.cancel_install"));
        backButton.active = !canceling && !finished;
    }

    private Component operationDetailFor(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty() || "dlc_manager.pack.selecting_source".equals(value)) {
            return null;
        }
        if (value.startsWith("Downloading ")) {
            return DlcTextCompat.translatable("dlc_manager.pack.downloading_file", value.substring("Downloading ".length()));
        }
        if (value.startsWith("Resolved ")) {
            return DlcTextCompat.translatable("dlc_manager.pack.resolved_file", value.substring("Resolved ".length()));
        }
        if (value.startsWith("Installing ")) {
            return DlcTextCompat.translatable("dlc_manager.pack.installing", value.substring("Installing ".length()));
        }
        if (value.startsWith("Uninstalling installed DLC items")) {
            return DlcTextCompat.translatable("dlc_manager.pack.operation_uninstalling");
        }
        if (value.startsWith("Uninstalling ")) {
            return DlcTextCompat.translatable("dlc_manager.pack.uninstalling", value.substring("Uninstalling ".length()));
        }
        if (value.startsWith("Restoring ")) {
            return DlcTextCompat.translatable("dlc_manager.pack.restoring_file", value.substring("Restoring ".length()));
        }
        if (value.startsWith("Preparing ")) {
            return DlcTextCompat.translatable("dlc_manager.pack.preparing_pack", value.substring("Preparing ".length()));
        }
        if (value.startsWith("Backing up ")) {
            return DlcTextCompat.translatable("dlc_manager.pack.backing_up_pack", value.substring("Backing up ".length()));
        }
        if ("Applying runtime changes".equals(value)) {
            return DlcTextCompat.translatable("dlc_manager.pack.applying_runtime");
        }
        if ("Writing metadata".equals(value)) {
            return DlcTextCompat.translatable("dlc_manager.pack.writing_metadata");
        }
        if (value.startsWith("Installed ")) {
            return DlcTextCompat.translatable("dlc_manager.pack.installed_pack", value.substring("Installed ".length()));
        }
        if (value.startsWith("Uninstalled ")) {
            return DlcTextCompat.translatable("dlc_manager.pack.uninstalled_pack", value.substring("Uninstalled ".length()));
        }
        if (value.startsWith("dlc_manager.")) {
            return DlcTextCompat.translatable(value);
        }
        return DlcTextFormatter.parse(value);
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return finished;
    }

    @Override protected void buildPage() {
        initControls();
        var body = node(content, "div", "page-dialog");
        live(body, () -> statusText.getString(), "section-title");
        progress(body, () -> status == null ? -1 : status.progress);
        live(body, () -> status == null || status.progress < 0 ? "" : Math.round(Math.min(1F, status.progress) * 100) + "%", "page-description");
        live(body, () -> statusDetail == null ? "" : statusDetail.getString(), "page-message");
        mount(footer, backButton).getElement().setAttribute("class", "button danger");
        mount(footer, cancelButton).getElement().setAttribute("class", "button primary");
    }

}
