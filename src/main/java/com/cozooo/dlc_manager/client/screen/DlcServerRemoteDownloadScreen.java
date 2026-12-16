package com.cozooo.dlc_manager.client.screen;

import com.cozooo.dlc_manager.client.screen.DlcScreenCompat;

import com.cozooo.dlc_manager.platform.DlcTextCompat;

import com.cozooo.dlc_manager.client.server.DlcServerEntry;
import com.cozooo.dlc_manager.client.server.DlcServerRemoteItem;
import com.cozooo.dlc_manager.client.server.DlcServerRemoteStatus;
import com.cozooo.dlc_manager.client.server.DlcServerConnection;
import com.cozooo.dlc_manager.core.DlcDcConfigIO;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

public class DlcServerRemoteDownloadScreen extends DlcRemotePageScreen {

    private final Screen parent;
    private final DlcServerEntry serverEntry;
    private DlcServerRemoteSelection selection = new DlcServerRemoteSelection(List.of());
    private volatile int generation;
    private final Map<String, Float> progressByKey = new ConcurrentHashMap<>();
    private volatile List<DlcServerRemoteItem> items = List.of();

    private Button downloadButton;
    private Button backButton;

    private volatile boolean loading = true;
    private volatile boolean downloading;
    private volatile DlcServerRemoteStatus status;
    private volatile String errorText;
    private float lastTotalProgress;

    public DlcServerRemoteDownloadScreen(Screen parent, DlcServerEntry serverEntry) {
        super(DlcUiPage.SERVER_REMOTE_DOWNLOAD, parent, DlcTextCompat.translatable("dlc_manager.remote.title"));
        this.parent = parent;
        this.serverEntry = serverEntry;
    }

    private void initControls() {
        int buttonWidth = 120;
        int buttonHeight = 20;
        int y = this.height - 40;
        downloadButton = DlcScreenCompat.buttonBuilder(DlcTextCompat.translatable("dlc_manager.remote.download"), button -> handleDownload())
            .bounds(this.width / 2 - buttonWidth - 6, y, buttonWidth, buttonHeight)
            .build();
        downloadButton.active = false;
        backButton = DlcScreenCompat.buttonBuilder(DlcTextCompat.translatable("dlc_manager.remote.skip"), button -> Minecraft.getInstance().setScreen(parent))
            .bounds(this.width / 2 + 6, y, buttonWidth, buttonHeight)
            .build();
        addRenderableWidget(downloadButton);
        addRenderableWidget(backButton);
        loadMissingList();
    }

    private void loadMissingList() {
        int request = ++generation;
        loading = true;
        errorText = null;
        downloadButton.active = false;
        CompletableFuture
            .supplyAsync(this::fetchMissing)
            .whenComplete((list, throwable) -> Minecraft.getInstance().execute(() -> {
                if (request != generation) return;
                loading = false;
                if (list == null) {
                    errorText = DlcTextCompat.translatable("dlc_manager.server.remote_missing_failed").getString();
                    return;
                }
                items = list;
                selection = new DlcServerRemoteSelection(list);
                if (items.isEmpty()) {
                    Minecraft.getInstance().setScreen(parent);
                    return;
                }
                downloadButton.active = true;
            }));
    }

    private List<DlcServerRemoteItem> fetchMissing() {
        try {
            return DlcServerConnection.fetchRemoteMissingList(serverEntry, 8000);
        } catch (Exception ignored) {
            return null;
        }
    }

    private void handleDownload() {
        if (downloading || loading) {
            return;
        }
        List<String> keys = selection.requestKeys();
        if (keys == null) return;
        int request = ++generation;
        pollingGeneration = request;
        downloading = true;
        errorText = null;
        status = null;
        lastTotalProgress = 0;
        progressByKey.clear();
        downloadButton.active = false;
        CompletableFuture.supplyAsync(() -> {
            try {
                return DlcServerConnection.startRemoteDownload(serverEntry, 8000, keys);
            } catch (Exception ignored) {
                return null;
            }
        }).whenComplete((started, throwable) -> {
            if (request != generation) return;
            if (started == null) {
                Minecraft.getInstance().execute(() -> recoverDownload(request));
            } else {
                startPolling(started, request);
            }
        });
    }

    private void startPolling(DlcServerRemoteStatus initial, int request) {
        new Thread(() -> {
            int failedPolls = 0;
            DlcServerRemoteStatus next = initial != null ? initial : fetchStatus();
            while (downloading && request == generation) {
                if (next != null) {
                    failedPolls = 0;
                    updateStatus(next);
                    if (next.finished) {
                        boolean ok = isStatusOk(next);
                        Minecraft.getInstance().execute(() -> {
                            if (request != generation) return;
                            downloading = false;
                            if (ok) {
                                DlcScreenCompat.addOrUpdatePeriodicNotification(DlcScreenCompat.toastManager(Minecraft.getInstance()),
                                    DlcTextCompat.translatable("dlc_manager.server.remote_missing_success"), DlcTextCompat.empty());
                            } else {
                                DlcScreenCompat.addOrUpdatePeriodicNotification(DlcScreenCompat.toastManager(Minecraft.getInstance()),
                                    DlcTextCompat.translatable("dlc_manager.server.remote_missing_failed"), DlcTextCompat.empty());
                            }
                            if (parent instanceof DlcServerManagerScreen manager) {
                                manager.refreshServerInfo();
                            } else if (parent instanceof DlcServerScreen mali) {
                                mali.refreshServerInfo();
                            }
                            Minecraft.getInstance().setScreen(parent);
                        });
                        break;
                    }
                }
                if (next == null && ++failedPolls >= 3) {
                    Minecraft.getInstance().execute(() -> recoverDownload(request));
                    break;
                }
                if (next != initial || initial == null) {
                    try {
                        Thread.sleep(200L);
                    } catch (InterruptedException ignored) {
                        return;
                    }
                }
                if (request != generation) return;
                next = fetchStatus();
            }
        }, "dlc-server-remote-poll").start();
    }

    private boolean isStatusOk(DlcServerRemoteStatus next) {
        if (next == null) {
            return false;
        }
        if (next.items != null) {
            for (DlcServerRemoteItem item : next.items) {
                if (item != null && item.done && !item.success) {
                    return false;
                }
            }
        }
        return next.success;
    }

    private DlcServerRemoteStatus fetchStatus() {
        try {
            return DlcServerConnection.fetchRemoteDownloadStatus(serverEntry, 3000);
        } catch (Exception ignored) {
            return null;
        }
    }

    private void updateStatus(DlcServerRemoteStatus next) {
        status = next;
        if (next == null || next.items == null) {
            return;
        }
        for (DlcServerRemoteItem item : next.items) {
            if (item == null || item.key == null) {
                continue;
            }
            float progress = 0f;
            if (item.totalBytes > 0) {
                progress = item.downloadedBytes / (float) item.totalBytes;
            } else if (item.done) {
                progress = 1f;
            }
            progressByKey.put(item.key, progress);
        }
    }

    private String resolveDisplayName(DlcServerRemoteItem item) {
        if (item == null) {
            return "";
        }
        if (item.displayNames != null && !item.displayNames.isEmpty()) {
            String lang = DlcDcConfigIO.normalizeLangKey(Minecraft.getInstance().options.languageCode);
            String name = lang == null ? null : item.displayNames.get(lang);
            if (name == null || name.isBlank()) {
                name = item.displayNames.get("en_us");
            }
            if (name == null || name.isBlank()) {
                name = item.displayNames.values().stream().findFirst().orElse(null);
            }
            if (name != null && !name.isBlank()) {
                return name;
            }
        }
        if (item.name != null && !item.name.isBlank()) {
            return item.name;
        }
        return item.key == null ? "" : item.key;
    }

    private float resolveTotalProgress(DlcServerRemoteStatus status) {
        if (status == null) {
            return 0f;
        }
        if (status.items != null && !status.items.isEmpty()) {
            float sum = 0f;
            int count = 0;
            for (DlcServerRemoteItem item : status.items) {
                if (item == null) {
                    continue;
                }
                float progress;
                if (item.totalBytes > 0) {
                    progress = item.downloadedBytes / (float) item.totalBytes;
                } else if (item.done) {
                    progress = 1f;
                } else {
                    progress = 0f;
                }
                sum += Math.max(0f, Math.min(1f, progress));
                count++;
            }
            if (count > 0) {
                float computed = sum / (float) count;
                float clamped = Math.max(0f, Math.min(1f, computed));
                lastTotalProgress = Math.max(lastTotalProgress, clamped);
                return lastTotalProgress;
            }
        }
        if (status.totalBytes > 0) {
            float computed = Math.max(0f, Math.min(1f, status.downloadedBytes / (float) status.totalBytes));
            lastTotalProgress = Math.max(lastTotalProgress, computed);
            return lastTotalProgress;
        }
        if (status.totalCount > 0) {
            float computed = Math.max(0f, Math.min(1f, status.completedCount / (float) status.totalCount));
            lastTotalProgress = Math.max(lastTotalProgress, computed);
            return lastTotalProgress;
        }
        return 0f;
    }

    @Override public void removed() {
        generation++;
        if (loading) controlsReady = false;
        super.removed();
    }

    private boolean controlsReady;
    private int pageRevision;
    private int pollingGeneration;
    @Override protected void buildPage() {
        if (!controlsReady) { controlsReady = true; initControls(); }
        if (downloading && pollingGeneration != generation) {
            pollingGeneration = generation;
            startPolling(null, generation);
        }
        pageRevision = java.util.Objects.hash(items, downloading, loading);
        var list = remoteList(selection::isAllSelected, () -> !downloading && !loading && !items.isEmpty(), selection::toggleAll);
        for (var item : items) {
            var line = remoteRow(list, resolveDisplayName(item), () -> selection.contains(item.key),
                () -> !downloading && !loading, () -> selection.toggle(item.key));
            remoteTip(line, resolveDisplayName(item), item.tips);
            if (downloading && selection.contains(item.key)) remoteProgress(line, () -> progressByKey.getOrDefault(item.key, 0f));
        }
        var summary = remoteStatus();
        if (!loading && errorText != null && items.isEmpty()) action(summary, tr("dlc_manager.server.files_refresh"), this::loadMissingList);
        live(summary, () -> loading ? tr("dlc_manager.remote.detecting") : downloading ? tr("dlc_manager.remote.downloading_multi") : "", "remote-download-status");
        live(summary, () -> errorText, "page-error");
        if (loading) progress(summary, () -> -1);
        if (downloading) remoteProgress(node(summary, "div", "remote-total-progress"), () -> resolveTotalProgress(status));
        mount(footer, backButton);
        mount(footer, downloadButton).getElement().setAttribute("class", "button primary");
    }
    @Override protected void updatePage() {
        backButton.active = !downloading && !loading;
        downloadButton.active = backButton.active && selection.hasSelection();
        if (pageRevision != java.util.Objects.hash(items, downloading, loading)) refreshPage();
        updateRemoteSelections();
    }

    private void recoverDownload(int request) {
        if (generation != request) return;
        downloading = false;
        errorText = tr("dlc_manager.server.remote_missing_failed");
        downloadButton.active = !items.isEmpty();
    }

    @Override public boolean shouldCloseOnEsc() { return !downloading && !loading; }
}
