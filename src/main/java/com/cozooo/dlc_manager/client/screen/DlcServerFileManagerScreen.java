package com.cozooo.dlc_manager.client.screen;

import com.cozooo.dlc_manager.client.core.DlcFilePicker;
import com.cozooo.dlc_manager.client.server.DlcServerConnection;
import com.cozooo.dlc_manager.client.server.DlcServerEntry;
import com.cozooo.dlc_manager.core.DlcFileSize;
import com.cozooo.dlc_manager.platform.DlcTextCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import static com.cozooo.dlc_manager.client.screen.DlcServerFileList.child;

public class DlcServerFileManagerScreen extends DlcFilePageScreen {
    private final DlcServerEntry entry;
    private DlcServerFileList listing = new DlcServerFileList("", List.of());
    private String path = "";
    private boolean started, loading, dirty;
    private DlcUiButton saveButton, deleteButton;

    public DlcServerFileManagerScreen(Screen parent, DlcServerEntry entry) {
        super(DlcUiPage.SERVER_FILES, parent, DlcTextCompat.translatable("dlc_manager.server.files_title"));
        this.entry = entry;
    }

    private void refresh() {
        if (loading) return;
        String directory = path.strip();
        loading = true;
        dirty = true;
        CompletableFuture.supplyAsync(() -> {
            try { return DlcServerConnection.listFiles(entry, 10000, directory); }
            catch (Exception ignored) { return null; }
        }).whenComplete((entries, error) -> Minecraft.getInstance().execute(() -> {
            if (entries != null) listing = new DlcServerFileList(directory, entries);
            else notify("files_load_failed");
            loading = false;
            dirty = true;
        }));
    }

    private void transfer(String failure, String success, java.util.concurrent.Callable<Boolean> request) {
        if (loading) return;
        loading = true;
        dirty = true;
        CompletableFuture.supplyAsync(() -> {
            try { return request.call(); }
            catch (Exception ignored) { return false; }
        }).whenComplete((ok, error) -> Minecraft.getInstance().execute(() -> {
            loading = false;
            dirty = true;
            if (!Boolean.TRUE.equals(ok)) notify(failure);
            else if (success != null) notify(success);
            else refresh();
        }));
    }

    private void notify(String key) {
        DlcScreenCompat.addOrUpdatePeriodicNotification(DlcScreenCompat.toastManager(Minecraft.getInstance()),
            DlcTextCompat.translatable("dlc_manager.server." + key), DlcTextCompat.empty());
    }

    private void goUp() {
        if (loading || path.isBlank()) return;
        String normalized = path.strip().replace('\\', '/');
        if (normalized.endsWith("/")) normalized = normalized.substring(0, normalized.length() - 1);
        path = normalized.substring(0, Math.max(0, normalized.lastIndexOf('/')));
        refresh();
    }

    private void openDirectory(String name) {
        if (loading || !listing.matches(path) || name == null || name.isBlank()) return;
        String next = child(path.strip(), name);
        if (next.length() > 512) return;
        path = next;
        refresh();
    }

    private void uploadFile() {
        if (loading) return;
        Path file = DlcFilePicker.pickAnyFile(tr("dlc_manager.server.files_upload"));
        if (file == null) return;
        String target = child(path.strip(), file.getFileName().toString());
        transfer("files_upload_failed", null, () -> {
            if (!Files.exists(file)) return false;
            if (!Files.isDirectory(file)) return DlcServerConnection.uploadFile(entry, 20000, target, file);
            try (var paths = Files.walk(file)) {
                for (var files = paths.filter(Files::isRegularFile).iterator(); files.hasNext();) {
                    Path source = files.next();
                    String relative = file.relativize(source).toString().replace('\\', '/');
                    if (!DlcServerConnection.uploadFile(entry, 20000, child(target, relative), source)) return false;
                }
            }
            return true;
        });
    }

    private void saveSelected() {
        if (loading) return;
        var file = listing.selection(path);
        if (file == null) return;
        String remote = listing.target(path);
        String name = file.dir ? file.name + ".zip" : file.name;
        Path chosen = DlcFilePicker.pickSaveFile(tr("dlc_manager.server.files_save"), name);
        if (chosen == null) return;
        Path target;
        if (Files.isDirectory(chosen)) target = chosen.resolve(name);
        else if (file.dir && !chosen.getFileName().toString().endsWith(".zip")) target = chosen.resolveSibling(chosen.getFileName() + ".zip");
        else target = chosen;
        transfer("files_save_failed", "files_save_success", () -> DlcServerConnection.downloadFile(entry, 20000, remote, target));
    }

    private void confirmDelete() {
        String target = listing.target(path);
        if (!loading && target != null) confirmDelete(target, false);
    }

    private void confirmDelete(String target, boolean again) {
        var client = Minecraft.getInstance();
        String key = again ? "files_delete_confirm_again" : "files_delete_confirm";
        client.setScreen(new DlcConfirmScreen(accepted -> {
            if (!accepted) client.setScreen(this);
            else if (!again) confirmDelete(target, true);
            else {
                client.setScreen(this);
                transfer("files_delete_failed", null, () -> DlcServerConnection.deleteFile(entry, 15000, target));
            }
        }, DlcTextCompat.translatable("dlc_manager.server.files_delete"),
            DlcTextCompat.translatable("dlc_manager.server." + key, target), DlcConfirmUtil.confirmYes(), DlcConfirmUtil.confirmNo()));
    }

    private void updateSelectionState() {
        boolean enabled = !loading && listing.selection(path) != null;
        saveButton.setEnabled(enabled);
        deleteButton.setEnabled(enabled);
    }

    @Override protected void buildPage() {
        if (!started) {
            started = true;
            refresh();
        }
        dirty = false;
        action(toolbar, tr("dlc_manager.server.files_up"), this::goUp).setEnabled(!loading);
        action(toolbar, tr("dlc_manager.server.files_refresh"), this::refresh).setEnabled(!loading);
        action(toolbar, tr("dlc_manager.server.files_upload"), this::uploadFile).setEnabled(!loading);
        var field = input(content, tr("dlc_manager.server.files_path"), path, "text", value -> {
            path = value.substring(0, Math.min(512, value.length()));
            updateSelectionState();
            syncSelections();
        });
        field.setAttribute("maxlength", "512");
        if (loading) field.setAttribute("disabled", "");
        if (listing.entries.isEmpty() && !loading) text(content, tr("dlc_manager.ui.empty_files"), "page-description");
        var list = fileList(null);
        for (int i = 0; i < listing.entries.size(); i++) {
            var file = listing.entries.get(i);
            final int index = i;
            fileRow(list, (file.name == null ? "" : file.name) + (file.dir ? "/" : ""), file.dir ? null : DlcFileSize.format(file.size),
                () -> Boolean.toString(listing.selected(index)), () -> !loading && listing.matches(path),
                () -> { listing.toggle(index); updateSelectionState(); },
                file.dir ? () -> openDirectory(file.name) : null);
        }
        deleteButton = action(footer, tr("dlc_manager.server.files_delete"), this::confirmDelete);
        deleteButton.getElement().setAttribute("class", "button danger");
        saveButton = action(footer, tr("dlc_manager.server.files_save"), this::saveSelected);
        updateSelectionState();
        status(loading ? tr("dlc_manager.server.files_loading") : "");
    }

    @Override protected void updatePage() {
        if (dirty) refreshPage();
    }

    @Override public boolean shouldCloseOnEsc() { return !loading; }
}
