package com.cozooo.dlc_manager.client.screen;

import com.cozooo.dlc_manager.client.screen.DlcScreenCompat;

import com.cozooo.dlc_manager.platform.DlcTextCompat;

import com.cozooo.dlc_manager.client.pack.DlcPackUpdateCoordinator;
import com.cozooo.dlc_manager.client.pack.DlcPackUpdateGuard;
import com.cozooo.dlc_manager.client.update.DlcUpdateService;
import com.cozooo.dlc_manager.client.update.DlcUpdateService.UpdateApplyResult;
import com.cozooo.dlc_manager.client.update.DlcUpdateService.UpdateCheckResult;
import com.cozooo.dlc_manager.client.core.DlcMessageAdapter;
import com.cozooo.dlc_manager.client.remote.DlcRemoteEntry;
import com.cozooo.dlc_manager.client.remote.DlcRemoteManager;
import com.cozooo.dlc_manager.client.required.DlcRequiredEntry;
import com.cozooo.dlc_manager.client.required.DlcRequiredManager;
import com.cozooo.dlc_manager.core.DlcConfig;
import com.cozooo.dlc_manager.core.DlcPaths;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import java.util.List;

public class DlcUpdateMissingScreen extends DlcUpdatePageScreen {
    private final Screen parent;
    private final UpdateCheckResult updateResult;
    private final List<String> missingPaths;
    private Button forceButton;
    private Button cancelButton;
    private int scrollIndex;
    private String updateStatus = "";
    private boolean applying;

    public DlcUpdateMissingScreen(Screen parent, UpdateCheckResult updateResult, List<String> missingPaths) {
        super(DlcUiPage.UPDATE_MISSING, parent, DlcTextCompat.translatable("dlc_manager.update.missing_title"));
        this.parent = parent;
        this.updateResult = updateResult;
        this.missingPaths = missingPaths == null ? List.of() : missingPaths;
    }

    private void initControls() {
        int buttonWidth = 120;
        int buttonHeight = 20;
        int y = this.height - 40;
        forceButton = DlcScreenCompat.buttonBuilder(DlcTextCompat.translatable("dlc_manager.update.force"), button -> confirmApply())
            .bounds(this.width / 2 - buttonWidth - 6, y, buttonWidth, buttonHeight)
            .build();
        cancelButton = DlcScreenCompat.buttonBuilder(DlcTextCompat.translatable("dlc_manager.update.cancel"), button -> Minecraft.getInstance().setScreen(parent))
            .bounds(this.width / 2 + 6, y, buttonWidth, buttonHeight)
            .build();
        addRenderableWidget(forceButton);
        addRenderableWidget(cancelButton);
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return !applying;
    }

    @Override
    public void onClose() {
        if (!applying) {
            super.onClose();
        }
    }

    private void confirmApply() {
        DlcUpdatePackGuard.confirmBeforeUpdate(this, updateResult.getUpdates(),
            (packCheck, uninstallIncompatible) -> startApply(packCheck, uninstallIncompatible));
    }

    private void startApply(DlcPackUpdateGuard.CheckResult packCheck, boolean uninstallIncompatible) {
        if (applying) {
            return;
        }
        applying = true;
        updateStatus = tr("dlc_manager.update.applying");
        if (forceButton != null) {
            forceButton.active = false;
        }
        if (cancelButton != null) {
            cancelButton.active = false;
        }
        refreshPage();
        new Thread(() -> {
            DlcPackUpdateCoordinator.UpdateSession packSession = null;
            try {
                DlcPackUpdateCoordinator coordinator = new DlcPackUpdateCoordinator(DlcPaths.gameDir(), DlcPaths.dlcRoot());
                if (!DlcUpdateService.willDefer(updateResult.getUpdates())) packSession = coordinator.prepareForUpdate(packCheck, uninstallIncompatible);
                UpdateApplyResult result = DlcUpdateService.applyUpdates(updateResult.getUpdates(), true, (status, value) ->
                    Minecraft.getInstance().execute(() -> updateStatus = DlcMessageAdapter.toProgressText(status)));
                if (result != null && result.isSuccess()) {
                    if (packSession != null) packSession.finishAfterSuccessfulUpdate();
                } else {
                    if (packSession != null) packSession.restoreAfterFailedUpdate();
                }
                UpdateApplyResult finalResult = result;
                Minecraft.getInstance().execute(() -> handleResult(finalResult));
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
                    applying = false;
                    Minecraft.getInstance().setScreen(new DlcUpdateResultScreen(parent, false, DlcTextCompat.literal(message)));
                });
            }
        }, "dlc-update-force").start();
    }

    private void handleResult(UpdateApplyResult result) {
        if (result == null || !result.isSuccess()) {
            Component component = DlcMessageAdapter.toFailureComponent(result);
            Minecraft.getInstance().setScreen(new DlcUpdateResultScreen(parent, false, component));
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
        Minecraft.getInstance().setScreen(new DlcUpdateResultScreen(parent, true, message));
    }

    private boolean tryShowPostUpdateDownloads(UpdateApplyResult result) {
        if (result == null || !result.isSuccess()) {
            return false;
        }
        if (result.hasRequiredAdd()) {
            List<DlcRequiredEntry> missing = DlcRequiredManager.collectMissingDownloadsForPrompt();
            if (!missing.isEmpty()) {
                Minecraft.getInstance().setScreen(new DlcRequiredDownloadScreen(parent, missing, result));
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
        return new DlcUpdateResultScreen(parent, true, message);
    }

    @Override protected void buildPage() {
        if (applying) {
            var current = updateResult == null ? null : updateResult.getCurrent();
            String base = current == null || current.getBase() == null || current.getBase().isBlank()
                ? "1.0.0" : current.getBase();
            String dlc = current == null || current.getDlc() == null || current.getDlc().isBlank()
                ? null : current.getDlc();
            renderExecution(() -> updateStatus,
                dlc == null ? "dlc_manager.update.current_version_single" : "dlc_manager.update.base", base,
                dlc == null ? null : "dlc_manager.update.current", dlc, () -> -1);
            return;
        }
        initControls();
        live(content, () -> applying ? updateStatus : "", "page-description");
        var list = section("", tr("dlc_manager.update.missing_desc"));
        for (String path : missingPaths) row(list, path, "");
        mount(footer, cancelButton);
        mount(footer, forceButton).getElement().setAttribute("class", "button primary");
    }

}
