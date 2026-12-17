package com.cozooo.dlc_manager.client.screen;

import com.cozooo.dlc_manager.client.screen.DlcScreenCompat;

import com.cozooo.dlc_manager.platform.DlcTextCompat;

import com.cozooo.dlc_manager.platform.DlcPlatformServices;
import com.cozooo.dlc_manager.client.core.DlcFilePicker;
import com.cozooo.dlc_manager.client.update.DlcUpdateMeta;
import com.cozooo.dlc_manager.client.update.DlcUpdatePackage;
import com.cozooo.dlc_manager.client.update.DlcUpdateRowPlanner;
import com.cozooo.dlc_manager.client.update.DlcUpdateRuntime;
import com.cozooo.dlc_manager.client.update.DlcUpdateService;
import com.cozooo.dlc_manager.client.pack.DlcPackUpdateCoordinator;
import com.cozooo.dlc_manager.client.pack.DlcPackUpdateGuard;
import com.cozooo.dlc_manager.client.update.DlcUpdateService.UpdateApplyResult;
import com.cozooo.dlc_manager.client.update.DlcUpdateService.UpdateCheckResult;
import com.cozooo.dlc_manager.client.selfupdate.DlcSelfUpdateService;
import com.cozooo.dlc_manager.client.remote.DlcRemoteEntry;
import com.cozooo.dlc_manager.client.remote.DlcRemoteManager;
import com.cozooo.dlc_manager.client.required.DlcRequiredEntry;
import com.cozooo.dlc_manager.client.required.DlcRequiredManager;
import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService;
import com.cozooo.dlc_manager.client.core.DlcMessageAdapter;
import com.cozooo.dlc_manager.core.DlcConfig;
import com.cozooo.dlc_manager.core.DlcPaths;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;

public class DlcUpdateManagerScreen extends DlcUpdatePageScreen {
    private final Screen parent;
    private Button importButton;
    private Button urlButton;
    private Button selfUpdateButton;
    private Button backButton;
    private List<DlcUpdateMeta> history = List.of();
    private List<Button> rollbackButtons = new ArrayList<>();
    private List<String> rollbackTargets = List.of();
    private List<DlcUpdateRowPlanner.Action> rowActions = List.of();
    private List<DlcUpdateRowPlanner.Type> rowTypes = List.of();
    private List<String> rowDisplayOld = List.of();
    private List<String> rowDisplayNew = List.of();
    private String currentVersion;
    private String baseVersion;
    private String rollbackFrom;
    private boolean rolledBackMode;
    private boolean hasVisibleUpdates;
    private String updateStatus = "";
    private boolean applyingUpdates;

    public DlcUpdateManagerScreen(Screen parent) {
        super(DlcUiPage.LOCAL_UPDATES, parent, DlcTextCompat.translatable("dlc_manager.update.manager_title"));
        this.parent = parent;
    }

    private record Overview(DlcUpdateRuntime.ClientUpdateSnapshot snapshot, DlcUpdateRowPlanner.PlanResult plan) {}
    private record Imported(DlcUpdateService.LocalImport result, UpdateCheckResult check) {}

    private boolean preparing;
    private boolean loading;
    private boolean loadFailed;
    private boolean dirty;
    private int checkId;

    @Override public void removed() {
        checkId++;
        if (selfUpdateButton != null) selfUpdateButton.active = hasPackUpdateRepoConfigured();
        super.removed();
    }

    private <T> void prepare(Supplier<T> task, Consumer<T> complete) {
        if (preparing || applyingUpdates) return;
        checkId++;
        preparing = true;
        dirty = true;
        CompletableFuture.supplyAsync(task).whenCompleteAsync((result, error) -> {
            preparing = false;
            dirty = true;
            if (Minecraft.getInstance().screen != this) return;
            if (error != null) {
                if (loading) {
                    loading = false;
                    loadFailed = true;
                } else {
                    Minecraft.getInstance().setScreen(new DlcUpdateResultScreen(this, false, DlcTextCompat.translatable("dlc_manager.update.failed")));
                }
                return;
            }
            complete.accept(result);
        }, Minecraft.getInstance());
    }

    public void refreshData() {
        if (preparing || applyingUpdates) return;
        controlsReady = true;
        loading = true;
        loadFailed = false;
        prepare(() -> {
            var snapshot = DlcUpdateRuntime.loadClientSnapshot(DlcPaths.dlcRoot());
            var plan = DlcUpdateRowPlanner.planClientRows(snapshot.history, DlcSelfUpdateService.loadHistory(),
                snapshot.updateCheck, snapshot.rolledBackMode, snapshot.baseVersion, snapshot.currentVersion);
            return new Overview(snapshot, plan);
        }, this::showOverview);
    }

    private void showOverview(Overview overview) {
        loading = false;
        var snapshot = overview.snapshot();
        var plan = overview.plan();
        currentVersion = snapshot.currentVersion;
        baseVersion = snapshot.baseVersion;
        rollbackFrom = snapshot.rollbackFrom;
        rolledBackMode = snapshot.rolledBackMode;
        List<DlcUpdateMeta> rows = new ArrayList<>(plan.rows.size());
        List<String> targets = new ArrayList<>(plan.rows.size());
        List<DlcUpdateRowPlanner.Action> actions = new ArrayList<>(plan.rows.size());
        List<DlcUpdateRowPlanner.Type> types = new ArrayList<>(plan.rows.size());
        List<String> displayOld = new ArrayList<>(plan.rows.size());
        List<String> displayNew = new ArrayList<>(plan.rows.size());
        for (DlcUpdateRowPlanner.UpdateRow row : plan.rows) {
            rows.add(row.meta);
            targets.add(row.rollbackTarget);
            actions.add(row.action);
            types.add(row.type);
            displayOld.add(row.displayOldVersion);
            displayNew.add(row.displayNewVersion);
        }
        hasVisibleUpdates = plan.hasVisibleUpdates;
        history = rows;
        rollbackTargets = targets;
        rowActions = actions;
        rowTypes = types;
        rowDisplayOld = displayOld;
        rowDisplayNew = displayNew;
        buildWidgets();
    }

    private void buildWidgets() {
        clearWidgets();
        int buttonWidth = 120;
        int buttonHeight = 20;
        int y = this.height - 40;
        int spacing = 10;
        int maxWidth = this.width - 40;
        int idealWidth = (maxWidth - spacing * 3) / 4;
        if (idealWidth > 80 && idealWidth < buttonWidth) {
            buttonWidth = idealWidth;
        }
        int totalWidth = buttonWidth * 4 + spacing * 3;
        int startX = Math.max(20, (this.width - totalWidth) / 2);
        importButton = DlcScreenCompat.buttonBuilder(DlcTextCompat.translatable("dlc_manager.update.import"), button -> importUpdate())
            .bounds(startX, y, buttonWidth, buttonHeight)
            .build();
        int urlX = startX + buttonWidth + spacing;
        urlButton = DlcScreenCompat.buttonBuilder(DlcTextCompat.translatable("dlc_manager.update.import_url"), button -> {
            Minecraft.getInstance().setScreen(new DlcUpdateUrlScreen(this));
        }).bounds(urlX, y, buttonWidth, buttonHeight).build();
        int selfX = urlX + buttonWidth + spacing;
        selfUpdateButton = DlcScreenCompat.buttonBuilder(DlcTextCompat.translatable("dlc_manager.pack_update.check_button"), button -> checkPackUpdate())
            .bounds(selfX, y, buttonWidth, buttonHeight).build();
        selfUpdateButton.active = hasPackUpdateRepoConfigured();
        int backX = selfX + buttonWidth + spacing;
        backButton = DlcScreenCompat.buttonBuilder(DlcTextCompat.translatable("gui.back"), button -> Minecraft.getInstance().setScreen(parent))
            .bounds(backX, y, buttonWidth, buttonHeight)
            .build();
        addRenderableWidget(importButton);
        addRenderableWidget(urlButton);
        addRenderableWidget(selfUpdateButton);
        addRenderableWidget(backButton);
        rollbackButtons.clear();
        for (int i = 0; i < history.size(); i++) {
            DlcUpdateRowPlanner.Action action = i < rowActions.size() ? rowActions.get(i) : DlcUpdateRowPlanner.Action.NONE;
            Component label = switch (action) {
                case MANAGER_ROLLBACK -> DlcTextCompat.translatable("dlc_manager.update.rollback");
                case REUPDATE -> DlcTextCompat.translatable("dlc_manager.update.reapply");
                case UPDATE -> DlcTextCompat.translatable("dlc_manager.update.apply");
                default -> DlcTextCompat.translatable("dlc_manager.update.rollback");
            };
            int buttonW = (action == DlcUpdateRowPlanner.Action.REUPDATE
                || action == DlcUpdateRowPlanner.Action.UPDATE) ? 80 : 50;
            Button rollback = DlcScreenCompat.buttonBuilder(label, btn -> {
                int idx = rollbackButtons.indexOf(btn);
                if (idx >= 0 && idx < rowActions.size()) {
                    DlcUpdateRowPlanner.Action chosen = rowActions.get(idx);
                    if (chosen == DlcUpdateRowPlanner.Action.MANAGER_ROLLBACK) {
                        String target = rollbackTargets.get(idx);
                        if (target != null && !target.isBlank()) {
                            confirmManagerRollback(target);
                        }
                    } else if (chosen == DlcUpdateRowPlanner.Action.ROLLBACK) {
                        String target = rollbackTargets.get(idx);
                        if (target != null && !target.isBlank()) {
                            confirmRollback(target);
                        }
                    } else if (chosen == DlcUpdateRowPlanner.Action.REUPDATE) {
                        DlcUpdateMeta meta = idx < history.size() ? history.get(idx) : null;
                        if (meta != null) {
                            confirmReupdate(meta.getBaseOld(), meta.getDlcOld(), meta.getBaseNew(), meta.getDlcNew());
                        }
                    } else if (chosen == DlcUpdateRowPlanner.Action.UPDATE) {
                        DlcUpdateMeta meta = idx < history.size() ? history.get(idx) : null;
                        if (meta != null) {
                            confirmApply(meta.getBaseOld(), meta.getDlcOld(), meta.getBaseNew(), meta.getDlcNew());
                        }
                    }
                }
            }).bounds(-10000, -10000, buttonW, 16).build();
            rollback.visible = false;
            addRenderableWidget(rollback);
            rollbackButtons.add(rollback);
        }
    }

    private String formatUpdateRowLabel(String sourceBase, String sourceDlc, String targetBase, String targetDlc,
                                        String oldDisplay, String newDisplay) {
        if (targetBase == null || targetBase.isBlank()) targetBase = sourceBase;
        if (targetDlc == null || targetDlc.isBlank()) targetDlc = sourceDlc;
        boolean baseChanged = !normalizeVersion(sourceBase).equals(normalizeVersion(targetBase));
        boolean dlcChanged = !normalizeVersion(sourceDlc).equals(normalizeVersion(targetDlc));
        if (baseChanged && !dlcChanged) {
            String prefixKey = (sourceDlc == null || sourceDlc.isBlank())
                && (targetDlc == null || targetDlc.isBlank())
                ? "dlc_manager.pack_update.version"
                : "dlc_manager.update.base_prefix";
            return DlcTextCompat.translatable(prefixKey).getString()
                + normalizeVersion(sourceBase) + " -> " + normalizeVersion(targetBase);
        }
        if (!baseChanged && dlcChanged) {
            return DlcTextCompat.translatable("dlc_manager.update.dlc_prefix").getString()
                + normalizeVersion(sourceDlc) + " -> " + normalizeVersion(targetDlc);
        }
        return oldDisplay + " -> " + newDisplay;
    }

    private void startRollback(String targetVersion) {
        if (targetVersion == null || targetVersion.isBlank()) {
            return;
        }
        if (applyingUpdates) return;
        setApplyingUpdates(true);
        updateStatus = DlcTextCompat.translatable("dlc_manager.update.rolling_back").getString();
        Minecraft.getInstance().setScreen(this);
        CompletableFuture.supplyAsync(() -> DlcUpdateService.rollbackTo(targetVersion)).whenCompleteAsync((result, error) -> {
            setApplyingUpdates(false);
            if (Minecraft.getInstance().screen != this) return;
            boolean success = result != null && result.isSuccess();
            var message = result == null ? DlcTextCompat.translatable("dlc_manager.update.rollback_failed")
                : success ? DlcTextCompat.translatable("dlc_manager.update.rollback_success")
                : DlcTextCompat.translatable("dlc_manager.update.rollback_failed_detail", result.getMessage());
            Minecraft.getInstance().setScreen(new DlcUpdateResultScreen(this, success, message));
        }, Minecraft.getInstance());
    }

    private void startManagerRollback(String targetVersion) {
        if (targetVersion == null || targetVersion.isBlank()) {
            return;
        }
        setApplyingUpdates(true);
        updateStatus = DlcTextCompat.translatable("dlc_manager.update.rolling_back").getString();
        Minecraft.getInstance().setScreen(this);
        CompletableFuture.supplyAsync(DlcSelfUpdateService::rollbackToPrevious).whenCompleteAsync((ok, error) -> {
            setApplyingUpdates(false);
            if (Minecraft.getInstance().screen != this) return;
            boolean success = Boolean.TRUE.equals(ok);
            var message = DlcTextCompat.translatable(success ? "dlc_manager.update.rollback_success" : "dlc_manager.update.rollback_failed");
            Minecraft.getInstance().setScreen(new DlcUpdateResultScreen(this, success, message));
        }, Minecraft.getInstance());
    }

    private void confirmRollback(String targetVersion) {
        Component title = DlcConfirmUtil.buildUpdateManagerTitle();
        Component message = DlcConfirmUtil.buildUpdateConfirmRollbackMessage(targetVersion);
        Minecraft.getInstance().setScreen(new DlcConfirmScreen(accepted -> {
            if (accepted) {
                startRollback(targetVersion);
            } else {
                Minecraft.getInstance().setScreen(this);
            }
        }, title, message, DlcConfirmUtil.confirmYes(), DlcConfirmUtil.confirmNo()));
    }

    private void confirmManagerRollback(String targetVersion) {
        Component title = DlcConfirmUtil.buildUpdateManagerTitle();
        Component message = DlcConfirmUtil.buildUpdateConfirmRollbackMessage(targetVersion);
        Minecraft.getInstance().setScreen(new DlcConfirmScreen(accepted -> {
            if (accepted) {
                startManagerRollback(targetVersion);
            } else {
                Minecraft.getInstance().setScreen(this);
            }
        }, title, message, DlcConfirmUtil.confirmYes(), DlcConfirmUtil.confirmNo()));
    }

    private void startApply(List<DlcUpdatePackage> chain,
                            DlcPackUpdateGuard.CheckResult packCheck, boolean uninstallIncompatible) {
        if (chain == null || chain.isEmpty()) {
            Minecraft.getInstance().setScreen(new DlcUpdateResultScreen(this, false, DlcTextCompat.translatable("dlc_manager.update.failed")));
            return;
        }
        setApplyingUpdates(true);
        new Thread(() -> {
            DlcPackUpdateCoordinator.UpdateSession packSession = null;
            try {
                DlcPackUpdateCoordinator coordinator = new DlcPackUpdateCoordinator(DlcPaths.gameDir(), DlcPaths.dlcRoot());
                if (!DlcUpdateService.willDefer(chain)) packSession = coordinator.prepareForUpdate(packCheck, uninstallIncompatible);
                UpdateApplyResult result = DlcUpdateService.applyUpdates(chain, false, (status, value) ->
                    Minecraft.getInstance().execute(() -> updateStatus = DlcMessageAdapter.toProgressText(status)));
                if (result != null && result.isSuccess()) {
                    if (packSession != null) packSession.finishAfterSuccessfulUpdate();
                } else {
                    if (packSession != null) packSession.restoreAfterFailedUpdate();
                }
                UpdateApplyResult finalResult = result;
                Minecraft.getInstance().execute(() -> handleReupdateResult(finalResult, null));
            } catch (Exception ex) {
                DlcPackUpdateCoordinator.UpdateSession session = packSession;
                if (session != null) {
                    try {
                        session.restoreAfterFailedUpdate();
                    } catch (Exception restoreError) {
                        ex.addSuppressed(restoreError);
                    }
                }
                String message = ex.getMessage() == null ? "Failed to apply update" : ex.getMessage();
                Minecraft.getInstance().execute(() -> {
                    setApplyingUpdates(false);
                    if (Minecraft.getInstance().screen != this) return;
                    Minecraft.getInstance().setScreen(new DlcUpdateResultScreen(this, false, DlcTextCompat.literal(message)));
                });
            }
        }, "dlc-update-apply").start();
    }

    private void confirmReupdate(String baseOld, String dlcOld, String baseNew, String dlcNew) {
        String language = DlcPlatformServices.languageCode();
        prepare(() -> DlcUpdateService.buildChangelogText(
            DlcUpdateService.resolveUpdateChainTo(baseOld, dlcOld, baseNew, dlcNew, true), language),
            changelog -> confirmReupdateNow(baseOld, dlcOld, baseNew, dlcNew, changelog));
    }

    private void prepareChain(String baseOld, String dlcOld, String baseNew, String dlcNew) {
        Minecraft.getInstance().setScreen(this);
        prepare(() -> DlcUpdateService.resolveUpdateChainTo(baseOld, dlcOld, baseNew, dlcNew, true), chain ->
            DlcUpdatePackGuard.confirmBeforeUpdate(this, chain, (check, uninstall) -> startApply(chain, check, uninstall)));
    }

    private void confirmApply(String baseOld, String dlcOld, String baseNew, String dlcNew) {
        Component title = DlcConfirmUtil.buildUpdateManagerTitle();
        Component message = DlcConfirmUtil.buildUpdateConfirmApplyMessage();
        Minecraft.getInstance().setScreen(new DlcConfirmScreen(accepted -> {
            if (accepted) {
                prepareChain(baseOld, dlcOld, baseNew, dlcNew);
            } else {
                Minecraft.getInstance().setScreen(this);
            }
        }, title, message, DlcConfirmUtil.confirmYes(), DlcConfirmUtil.confirmNo()));
    }

    private void confirmReupdateNow(String baseOld, String dlcOld, String baseNew, String dlcNew, String changelog) {
        Component title = DlcConfirmUtil.buildUpdateManagerTitle();
        Component message = DlcConfirmUtil.buildUpdateConfirmReapplyMessage(baseOld, dlcOld, baseNew, dlcNew, changelog);
        Minecraft.getInstance().setScreen(new DlcConfirmScreen(accepted -> {
            if (accepted) {
                prepareChain(baseOld, dlcOld, baseNew, dlcNew);
            } else {
                Minecraft.getInstance().setScreen(this);
            }
        }, title, message, DlcConfirmUtil.confirmYes(), DlcConfirmUtil.confirmNo()));
    }

    private void handleReupdateResult(UpdateApplyResult result, UpdateCheckResult check) {
        setApplyingUpdates(false);
        if (Minecraft.getInstance().screen != this) return;
        if (result != null && result.isMissing()) {
            UpdateCheckResult missingCheck = check == null ? DlcUpdateService.checkForUpdates(true) : check;
            Minecraft.getInstance().setScreen(new DlcUpdateMissingScreen(this, missingCheck, result.getMissingPaths()));
            return;
        }
        if (result == null || !result.isSuccess()) {
            Component component = DlcMessageAdapter.toFailureComponent(result);
            Minecraft.getInstance().setScreen(new DlcUpdateResultScreen(this, false, component));
            return;
        }
        if (tryShowPostUpdateDownloads(result)) {
            return;
        }
        Component message = result != null && result.isPendingUpdate()
            ? DlcTextCompat.translatable("dlc_manager.update.pending_restart")
            : result != null && result.isHelperScheduled()
            ? DlcTextCompat.translatable("dlc_manager.update.deferred_restart")
            : DlcTextCompat.translatable("dlc_manager.update.success");
        Minecraft.getInstance().setScreen(new DlcUpdateResultScreen(this, true, message));
    }

    private boolean tryShowPostUpdateDownloads(UpdateApplyResult result) {
        if (result == null || !result.isSuccess()) {
            return false;
        }
        if (result.hasRequiredAdd()) {
            List<DlcRequiredEntry> missing = DlcRequiredManager.collectMissingDownloadsForPrompt();
            if (!missing.isEmpty()) {
                Minecraft.getInstance().setScreen(new DlcRequiredDownloadScreen(this, missing, result));
                return true;
            }
        }
        if (result.hasRemoteAdd() && DlcConfig.isComplementAutoPromptEnabled()) {
            List<DlcRemoteEntry> missing = DlcRemoteManager.collectMissing();
            if (!missing.isEmpty()) {
                Minecraft.getInstance().setScreen(new DlcRemoteDownloadScreen(createSuccessResultScreen(result), missing));
                return true;
            }
            return false;
        }
        return false;
    }

    private Screen createSuccessResultScreen(UpdateApplyResult result) {
        Component message = result != null && result.isPendingUpdate()
            ? DlcTextCompat.translatable("dlc_manager.update.pending_restart")
            : result != null && result.isHelperScheduled()
            ? DlcTextCompat.translatable("dlc_manager.update.deferred_restart")
            : DlcTextCompat.translatable("dlc_manager.update.success");
        return new DlcUpdateResultScreen(this, true, message);
    }

    private static String normalizeVersion(String value) {
        return value == null || value.isBlank() ? "1.0.0" : value.trim();
    }

    private void setApplyingUpdates(boolean applying) {
        dirty = true;
        applyingUpdates = applying;
        if (applying) updateStatus = DlcTextCompat.translatable("dlc_manager.update.applying").getString();
        if (importButton != null) {
            importButton.active = !applying;
        }
        if (urlButton != null) {
            urlButton.active = !applying;
        }
        if (backButton != null) {
            backButton.active = !applying;
        }
        for (Button button : rollbackButtons) {
            button.active = !applying;
        }
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return !applyingUpdates && !preparing;
    }

    @Override protected boolean showHeaderBackButton() { return !applyingUpdates; }

    @Override
    public void onClose() {
        if (shouldCloseOnEsc()) {
            super.onClose();
        }
    }

    private void importUpdate() {
        Path picked = DlcFilePicker.pickUpdateZip("Import Update");
        if (picked == null) {
            return;
        }
        prepare(() -> {
            var result = DlcUpdateService.importLocalPackage(picked);
            return new Imported(result, result.imported() ? DlcUpdateService.checkForUpdates(true) : null);
        }, this::promptImportedUpdate);
    }

    private void promptImportedUpdate(Imported imported) {
        var localImport = imported.result();
        var validation = localImport.validation();
        if (!validation.isValid()) {
            showToast(DlcTextCompat.translatable("dlc_manager.update.manager_title"),
                DlcMessageAdapter.toImportValidationComponent(validation));
            return;
        }
        if (!localImport.imported()) {
            showToast(DlcTextCompat.translatable("dlc_manager.update.manager_title"),
                DlcTextCompat.translatable("dlc_manager.update.dlc_root_missing"));
            return;
        }
        UpdateCheckResult check = imported.check();
        if (check != null && check.hasUpdates()) {
            Minecraft.getInstance().setScreen(new DlcUpdatePromptScreen(this, check));
            return;
        }
        showToast(DlcTextCompat.translatable("dlc_manager.update.manager_title"),
            DlcTextCompat.translatable("dlc_manager.update.no_updates"));
        refreshData();
    }

    private void checkPackUpdate() {
        int request = ++checkId;
        String repoUrl = DlcConfig.getUpdateGitRepoUrl();
        if (repoUrl == null || repoUrl.isBlank()) {
            return;
        }
        if (selfUpdateButton != null) {
            selfUpdateButton.active = false;
        }
        String base = (baseVersion == null || baseVersion.isBlank()) ? "1.0.0" : baseVersion;
        String dlc = currentVersion == null || currentVersion.isBlank() ? null : currentVersion;
        new Thread(() -> {
            DlcPackReleaseUpdateService.CheckResult result;
            try {
                result = DlcPackReleaseUpdateService.checkForUpdates(
                    DlcConfig.getModpackUrl(),
                    repoUrl,
                    base,
                    dlc,
                    DlcPackReleaseUpdateService.Side.CLIENT
                );
            } catch (Exception ex) {
                result = null;
            }
            DlcPackReleaseUpdateService.CheckResult finalResult = result;
            Minecraft.getInstance().execute(() -> {
                if (request != checkId || Minecraft.getInstance().screen != this) return;
                if (selfUpdateButton != null) {
                    selfUpdateButton.active = true;
                }
                if (finalResult != null && finalResult.hasUpdate()) {
                    Minecraft.getInstance().setScreen(new DlcModpackUpdateScreen(this, finalResult));
                    return;
                }
                if (finalResult != null && finalResult.error != null && !finalResult.error.isBlank()) {
                    showToast(DlcTextCompat.translatable("dlc_manager.update.manager_title"),
                        DlcMessageAdapter.toCheckFailureComponent(finalResult.error));
                    return;
                }
                showToast(DlcTextCompat.translatable("dlc_manager.update.manager_title"),
                    DlcTextCompat.translatable("dlc_manager.pack_update.no_updates"));
            });
        }, "dlc-pack-update-check-manual").start();
    }

    private boolean hasPackUpdateRepoConfigured() {
        String repoUrl = DlcConfig.getUpdateGitRepoUrl();
        return repoUrl != null && !repoUrl.isBlank();
    }

    private void showToast(Component title, Component desc) {
        Minecraft minecraft = Minecraft.getInstance();
        DlcScreenCompat.addOrUpdatePeriodicNotification(DlcScreenCompat.toastManager(minecraft), title, desc);
    }

    private boolean controlsReady;
    @Override protected void buildPage() {
        if (!controlsReady || (loading && !preparing)) refreshData();
        dirty = false;
        if (loading || loadFailed) {
            if (loadFailed) action(content, tr("dlc_manager.server.files_refresh"), this::refreshData);
            status(tr(loading ? "dlc_manager.server.update_checking" : "dlc_manager.server.update_failed"));
            return;
        }
        status("");
        importButton.active = urlButton.active = !preparing && !applyingUpdates;
        selfUpdateButton.active = importButton.active && hasPackUpdateRepoConfigured();
        if (applyingUpdates) {
            renderExecution(() -> updateStatus, normalizeVersion(baseVersion), normalizeVersion(currentVersion));
            return;
        }
        var list = updateSection(baseVersion, currentVersion);
        if (rolledBackMode) text(list, tr("dlc_manager.update.rollback_info", rollbackFrom, normalizeVersion(baseVersion) + "+" + normalizeVersion(currentVersion)), "page-warning");
        if (hasVisibleUpdates) text(list, tr("dlc_manager.update.desc"), "page-description");
        var updates = new java.util.ArrayList<UpdateRow>();
        for (int i = 0; i < history.size(); i++) {
            var meta = history.get(i); if (meta == null) continue;
            String label = formatUpdateRowLabel(meta.getBaseOld(), meta.getDlcOld(), meta.getBaseNew(), meta.getDlcNew(), rowDisplayOld.get(i), rowDisplayNew.get(i));
            if (rowTypes.get(i) == DlcUpdateRowPlanner.Type.MANAGER) {
                String prefix = tr("dlc_manager.update.dlc_prefix");
                label = tr("dlc_manager.update.manager_prefix") + (label.startsWith(prefix) ? label.substring(prefix.length()) : label);
            }
            var model = i < rollbackButtons.size() ? rollbackButtons.get(i) : null;
            if (model != null) { model.visible = rowActions.get(i) != DlcUpdateRowPlanner.Action.NONE; model.active = model.visible && !applyingUpdates && !preparing; }
            updates.add(new UpdateRow(label, rowActions.get(i) == DlcUpdateRowPlanner.Action.REUPDATE ? tr("dlc_manager.update.rolled_back") : null,
                    meta.resolveChangelog(DlcPlatformServices.languageCode()), model,
                    rowTypes.get(i) == DlcUpdateRowPlanner.Type.MANAGER || applyingUpdates ? null : () -> {
                        if (preparing) return;
                        String base = meta.getBaseNew() == null || meta.getBaseNew().isBlank() ? meta.getBaseOld() : meta.getBaseNew();
                        String dlc = meta.getDlcNew() == null || meta.getDlcNew().isBlank() ? meta.getDlcOld() : meta.getDlcNew();
                        Path root = DlcUpdateService.resolveMetaRootByPair(DlcPaths.dlcRoot(), base, dlc);
                        if (root == null) {
                            showToast(getTitle(), DlcTextCompat.translatable("dlc_manager.update.dlc_root_missing"));
                        } else {
                            Minecraft.getInstance().setScreen(new DlcWorldBackupScreen(this, root));
                        }
                    }));
        }
        renderUpdates(list, updates, true);
        renderUpdateActions(importButton, urlButton, selfUpdateButton);

    }
    @Override protected void updatePage() {
        if (dirty) refreshPage();
    }

}
