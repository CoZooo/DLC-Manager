package com.cozooo.dlc_manager.client.update;

import com.cozooo.dclanguage.DcArray;
import com.cozooo.dclanguage.DcBoolean;
import com.cozooo.dclanguage.DcDocuments;
import com.cozooo.dclanguage.DcNumber;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dclanguage.DcString;
import com.cozooo.dclanguage.DcValue;
import com.cozooo.dlc_manager.client.pack.DlcPackUpdateCoordinator;
import com.cozooo.dlc_manager.client.pack.DlcPackRecovery;
import com.cozooo.dlc_manager.core.DlcConfig;
import com.cozooo.dlc_manager.core.DlcDcFormatUtil;
import com.cozooo.dlc_manager.core.DlcFileMatch;
import com.cozooo.dlc_manager.core.DlcPaths;
import com.cozooo.dlc_manager.core.DlcStateConfig;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

public final class DlcPendingUpdate {
    private DlcPendingUpdate() { }

    public static synchronized void schedule(List<DlcUpdatePackage> packages, boolean forceMissing) throws IOException {
        Path root = DlcPaths.dlcRoot();
        if (root == null) throw new IOException("Missing DLC root");
        Path update = root.resolve("tmp/update");
        Path previous = locateUpdate(root);
        if (Files.exists(previous.resolve("pending_update.dc")) || Files.exists(previous.resolve("pending_recovery.dc"))) {
            throw new IOException("A pending update already exists");
        }
        if (Files.exists(update.resolve("pending_update.dc")) || Files.exists(update.resolve("pending_recovery.dc"))) {
            throw new IOException("A pending update already exists");
        }
        String id = UUID.randomUUID().toString();
        Path directory = update.resolve("jobs").resolve(id);
        Files.createDirectories(directory);
        DcArray archives = new DcArray();
        boolean uninstall = false;
        for (int index = 0; index < packages.size(); index++) {
            DlcUpdatePackage pkg = packages.get(index);
            String name = "archive-" + index + ".zip";
            Path copy = directory.resolve(name);
            Files.copy(pkg.getArchivePath(), copy, StandardCopyOption.COPY_ATTRIBUTES);
            DcObject archive = new DcObject();
            archive.put("file", name);
            archive.put("hash", DlcFileMatch.hash(copy));
            archive.put("ignore_unknown", pkg.getCompatibilityAction() == DlcUpdatePackage.CompatibilityAction.IGNORE);
            DcArray worlds = new DcArray();
            for (String world : pkg.getBackupWorlds()) worlds.add(world);
            archive.put("backup_worlds", worlds);
            archive.put("restore_worlds", pkg.isRestoreWorldsAfterReapply());
            archives.add(archive);
            uninstall |= pkg.isAllowUninstallPacks();
        }
        DcObject request = new DcObject();
        request.put("format", 1);
        request.put("job", id);
        request.put("force_missing", forceMissing);
        request.put("uninstall_incompatible_packs", uninstall);
        request.put("archives", archives);
        write(update.resolve("pending_update.dc"), request);
        try { locate(update); }
        catch (IOException exception) {
            Files.deleteIfExists(update.resolve("pending_update.dc"));
            throw exception;
        }
    }

    public static synchronized boolean process(Consumer<String> log, boolean restartRequired) throws IOException {
        Path root = DlcPaths.dlcRoot();
        if (root == null) return false;
        Path update = locateUpdate(root);
        root = update.getParent().getParent();
        Path pending = update.resolve("pending_update.dc");
        Path recovery = update.resolve("pending_recovery.dc");
        if (!Files.exists(pending) && !Files.exists(recovery)) {
            Files.deleteIfExists(locatorPath());
            return false;
        }
        Path directory = null;
        DlcUpdateJournal journal = null;
        DlcPackUpdateCoordinator.UpdateSession packSession = null;
        boolean recovered = true;
        try {
            locate(update);
            if (Files.exists(recovery)) {
                DcObject previous = DcDocuments.read(recovery).toObject();
                directory = job(update, previous.getString("job"));
                if (!readBoolean(previous, "committed")) {
                    journal = DlcUpdateJournal.open(DlcPaths.gameDir(), directory);
                    DlcPackRecovery.recover(DlcPaths.gameDir(), root);
                    journal.rollback();
                    throw new IOException("The previous update was interrupted and has been rolled back");
                }
                saveResult(true, "OK", restartRequired);
                return true;
            }
            DcObject request = DcDocuments.read(pending).toObject();
            if (readInt(request, "format") != 1) throw new IOException("Unsupported pending update format");
            directory = job(update, request.getString("job"));
            List<DlcUpdatePackage> packages = new ArrayList<>();
            DcArray requestArchives = request.getArray("archives");
            for (var value : requestArchives == null ? new DcArray() : requestArchives) {
                DcObject archive = value.asObject();
                Path path = directory.resolve(archive.getString("file")).normalize();
                if (!path.startsWith(directory) || !Files.isRegularFile(path) || Files.isSymbolicLink(path)) throw new IOException("Invalid pending update archive");
                if (!DlcFileMatch.hash(path).equals(archive.getString("hash"))) throw new IOException("Pending update archive changed: " + path.getFileName());
                DlcUpdatePackage pkg = DlcUpdatePackage.fromZip(path);
                if (pkg == null) throw new IOException("Invalid pending update package");
                boolean ignore = readBoolean(archive, "ignore_unknown");
                if (!ignore && !pkg.getManifest().getUnknownParameters().isEmpty()) {
                    throw new IOException("Unknown update parameters: " + String.join(", ", pkg.getManifest().getUnknownParameters()));
                }
                pkg.setCompatibilityAction(ignore ? DlcUpdatePackage.CompatibilityAction.IGNORE : DlcUpdatePackage.CompatibilityAction.RESUME);
                DcArray backupWorlds = archive.getArray("backup_worlds");
                if (backupWorlds != null) {
                    List<String> worlds = new ArrayList<>();
                    for (var world : backupWorlds) worlds.add(world.asString());
                    pkg.setBackupWorlds(worlds);
                }
                pkg.setRestoreWorldsAfterReapply(readBoolean(archive, "restore_worlds"));
                packages.add(pkg);
            }
            if (packages.isEmpty()) throw new IOException("Pending update contains no packages");
            DcObject marker = new DcObject();
            marker.put("job", request.getString("job"));
            marker.put("committed", false);
            write(recovery, marker);
            journal = DlcUpdateJournal.open(DlcPaths.gameDir(), directory);
            journal.capture(DlcPaths.gameDir().resolve("config/dlc_manager"));
            for (Path dlcRoot : DlcConfig.getDlcRoots()) {
                for (String folder : List.of("info", "remote", "required", "preset", "tmp/pack", "tmp/history", "tmp/state.dc")) journal.capture(dlcRoot.resolve(folder));
            }
            DlcStateConfig.reloadFromDisk();
            for (var state : DlcStateConfig.getAllStates().values()) {
                if (state != null && state.appliedTargets != null) {
                    for (String target : state.appliedTargets) journal.capture(DlcPaths.gameDir().resolve(target));
                }
            }
            DlcPackUpdateCoordinator coordinator = new DlcPackUpdateCoordinator(DlcPaths.gameDir(), root);
            var version = packages.get(packages.size() - 1).getManifest().getVersion();
            packSession = coordinator.prepareForUpdate(
                version.getBaseNew() == null ? version.getBase() : version.getBaseNew(),
                version.getDlcNew() == null ? version.getDlcOld() : version.getDlcNew(),
                readBoolean(request, "uninstall_incompatible_packs"));
            DlcUpdateService.UpdateApplyResult result = DlcUpdateService.resumeUpdates(packages,
                readBoolean(request, "force_missing"), (status, progress) -> log.accept(status));
            if (!result.isSuccess() || result.isHelperScheduled()) throw new IOException(result.getMessage());
            packSession.finishAfterSuccessfulUpdate();
            DlcConfig.reloadFromDisk(com.cozooo.dlc_manager.platform.DlcPlatformServices.isDedicatedServer());
            marker.put("committed", true);
            write(recovery, marker);
            saveResult(true, "OK", restartRequired);
            log.accept(restartRequired ? "Pending hot update completed; restart required to reload mods" : "Pending hot update completed");
            return true;
        } catch (Exception failure) {
            recovered = false;
            try {
                if (packSession != null) packSession.restoreAfterFailedUpdate();
                if (journal != null) {
                    journal.rollback();
                    DlcUpdateHashIndex.invalidate(DlcPaths.gameDir(), root, List.of("mods"));
                    DlcConfig.reloadFromDisk(com.cozooo.dlc_manager.platform.DlcPlatformServices.isDedicatedServer());
                    DlcStateConfig.reloadFromDisk();
                    com.cozooo.dlc_manager.client.preset.DlcPresetRuntimeState.clearAll();
                    com.cozooo.dlc_manager.client.preset.DlcPresetRuntimeState.reload();
                }
                recovered = true;
            } catch (Exception restore) {
                failure.addSuppressed(restore);
            }
            String message = failure.getMessage() == null ? failure.toString() : failure.getMessage();
            saveResult(false, message, false, recovered);
            log.accept("Pending hot update failed: " + message);
            if (!recovered) throw new IOException("Pending update rollback could not complete", failure);
            return true;
        } finally {
            if (journal != null) journal.close();
            Files.deleteIfExists(pending);
            if (recovered) {
                Files.deleteIfExists(recovery);
                Files.deleteIfExists(locatorPath());
                if (directory != null) DlcUpdateService.deleteRecursive(directory);
            }
        }
    }

    public static boolean hasPending() throws IOException {
        Path root = DlcPaths.dlcRoot();
        if (root == null) return false;
        Path directory = locateUpdate(root);
        return Files.exists(directory.resolve("pending_update.dc")) || Files.exists(directory.resolve("pending_recovery.dc"));
    }

    public static DcObject readResult() throws IOException {
        Path path = resultPath();
        return Files.exists(path) ? DcDocuments.read(path).toObject() : null;
    }

    public static void acknowledgeResult() throws IOException { Files.deleteIfExists(resultPath()); }

    private static Path resultPath() { return DlcPaths.gameDir().resolve(".dlc-manager/pending_update_result.dc"); }

    private static Path locatorPath() { return DlcPaths.gameDir().resolve(".dlc-manager/pending_update_location.dc"); }

    private static void locate(Path update) throws IOException {
        DcObject locator = new DcObject();
        locator.put("directory", DlcUpdateJournal.relativePath(DlcPaths.gameDir(), update));
        write(locatorPath(), locator);
    }

    private static Path locateUpdate(Path root) throws IOException {
        if (!Files.exists(locatorPath())) return root.resolve("tmp/update").toAbsolutePath().normalize();
        Path path = DlcUpdateJournal.resolveRelativePath(DlcPaths.gameDir(), DcDocuments.read(locatorPath()).toObject().getString("directory"));
        if (!path.endsWith(Path.of("tmp/update"))) throw new IOException("Invalid pending update location");
        return path;
    }

    private static Path job(Path update, String id) throws IOException {
        if (id == null || !id.matches("[0-9a-fA-F-]{36}")) throw new IOException("Invalid pending update job");
        Path directory = update.resolve("jobs").resolve(id).toAbsolutePath().normalize();
        for (Path part = directory; part != null && part.startsWith(update.toAbsolutePath().normalize()); part = part.getParent()) {
            if (Files.isSymbolicLink(part)) throw new IOException("Invalid pending update job link");
        }
        return directory;
    }

    private static void saveResult(boolean success, String message, boolean restart) throws IOException {
        saveResult(success, message, restart, true);
    }

    private static void saveResult(boolean success, String message, boolean restart, boolean rollbackComplete) throws IOException {
        DcObject result = new DcObject();
        result.put("success", success);
        result.put("rollback_complete", rollbackComplete);
        result.put("message", message);
        result.put("restart_required", restart);
        write(resultPath(), result);
    }

    private static void write(Path path, DcObject value) throws IOException {
        DlcDcFormatUtil.writeDocument(path, DcDocuments.fromObject(value));
    }

    private static boolean readBoolean(DcObject obj, String key) {
        if (obj == null) return false;
        DcValue value = obj.get(key);
        if (value instanceof DcBoolean b) return b.value();
        if (value instanceof DcString s) return Boolean.parseBoolean(s.value());
        return false;
    }

    private static int readInt(DcObject obj, String key) {
        if (obj == null) return -1;
        DcValue value = obj.get(key);
        if (value instanceof DcNumber n) return n.asInt();
        if (value instanceof DcString s) {
            try { return Integer.parseInt(s.value().trim()); } catch (NumberFormatException ignored) { }
        }
        return -1;
    }
}
