package com.cozooo.dlc_manager.core.control;

import com.cozooo.dlc_manager.client.preset.DlcPresetRuntimeState;
import com.cozooo.dlc_manager.core.DlcConfig;
import com.cozooo.dlc_manager.core.DlcRuntimeState;
import com.cozooo.dlc_manager.core.DlcStateConfig;
import com.cozooo.dlc_manager.core.control.DlcControlEvents.AppliedEvent;
import com.cozooo.dlc_manager.core.control.DlcControlEvents.BeforeApplyEvent;
import com.cozooo.dlc_manager.core.control.DlcControlEvents.BeforeStateChangeEvent;
import com.cozooo.dlc_manager.core.control.DlcControlEvents.PresetChangedEvent;
import com.cozooo.dlc_manager.core.control.DlcControlEvents.ReloadTriggeredEvent;
import com.cozooo.dlc_manager.core.control.DlcControlEvents.RestartPromptedEvent;
import com.cozooo.dlc_manager.core.control.DlcControlEvents.StateChangedEvent;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcActionResult;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcApplyOptions;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcApplyReport;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcConfigView;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcItemView;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcPresetView;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcSummaryView;
import com.cozooo.dlc_manager.platform.DlcPlatformServices;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DlcControlServiceTest {
    @TempDir
    Path tempDir;

    private Path gameDir;
    private Path dlcRoot;
    private String testPrefix;

    @BeforeEach
    void setUp(TestInfo info) throws IOException {
        testPrefix = info.getTestMethod().map(m -> m.getName() + "-").orElse("t-");
        gameDir = tempDir.resolve("game");
        dlcRoot = gameDir.resolve("DLC");
        Files.createDirectories(dlcRoot.resolve("info"));
        Files.createDirectories(dlcRoot.resolve("preset"));
        Files.createDirectories(tempDir.resolve("config/dlc_manager"));
        DlcPlatformServices.setProvider(new LocalProvider(gameDir, tempDir.resolve("config"), false, false));
        DlcConfig.loadClient();
        DlcConfig.setDlcRoot("DLC");
        DlcConfig.setResourcepackRoot("resourcepacks");
        DlcConfig.setDatapackRoot("datapacks");
        DlcConfig.setTaczRoot("tacz");
        DlcConfig.setPresetFuncOn(true);
        DlcStateConfig.load();
        DlcControlService.resetForTest();
    }

    @AfterEach
    void tearDown() {
        DlcControlEvents.clear();
        DlcClientBridge.clear();
        for (String id : List.copyOf(DlcRuntimeState.getPendingRestartIds())) {
            DlcRuntimeState.clearPendingRestart(id);
        }
        DlcRuntimeState.clearAllPendingReload();
        DlcRuntimeState.clearOverrides();
        DlcRuntimeState.updateItemIndex(null);
        DlcPresetRuntimeState.clearAll();
        DlcControlService.resetForTest();
        DlcPlatformServices.setProvider(null);
    }

    @Test
    void queriesListByTypeAndSummaryReflectRelations() throws Exception {
        String coreId = testPrefix + "core";
        String packId = testPrefix + "ui";
        createModDlc(coreId, "core.jar", List.of(), List.of());
        createResourcePackDlc(packId, "ui.zip", List.of(coreId), List.of());

        List<DlcItemView> all = DlcControlService.list();
        assertEquals(2, all.size());
        assertEquals(1, DlcControlService.listByType("mod").size());
        assertEquals(1, DlcControlService.listByType("resource_pack").size());
        assertTrue(DlcControlService.has(packId));
        assertFalse(DlcControlService.isEnabled(packId));

        DlcItemView coreView = DlcControlService.get(coreId);
        assertNotNull(coreView);
        assertEquals(List.of(packId), coreView.getDependents());
        assertEquals(List.of(packId), DlcControlService.getDependents(coreId));

        DlcSummaryView summary = DlcControlService.getSummary();
        assertEquals(2, summary.getTotal());
        assertEquals(0, summary.getEnabled());
        assertEquals(2, summary.getDisabled());
        assertTrue(summary.isClient());
        assertFalse(summary.isDedicatedServer());

        DlcConfigView config = DlcControlService.getConfig();
        assertTrue(config.isPresetEnabled());
    }

    @Test
    void stageAndDiscardAndApplyWithDependenciesAndBridgeNotifications() throws Exception {
        String coreId = testPrefix + "core";
        String addonId = testPrefix + "addon";
        createModDlc(coreId, "core.jar", List.of(), List.of());
        createResourcePackDlc(addonId, "addon.zip", List.of(coreId), List.of());

        RecordingBridge bridge = new RecordingBridge();
        DlcClientBridge.register(bridge);

        DlcActionResult staged = DlcControlService.setEnabled(List.of(addonId), true, DlcApplyOptions.defaults("test"));
        assertTrue(staged.isOk());
        assertEquals(1, staged.getChanges().size());
        assertEquals(1, staged.getLinkedChanges().size());
        assertTrue(DlcControlService.isEnabled(coreId));
        assertTrue(DlcControlService.isEnabled(addonId));
        assertTrue(DlcControlService.isPending(coreId));
        assertEquals(2, DlcControlService.listPending().size());

        int discarded = DlcControlService.discard("test");
        assertEquals(2, discarded);
        assertFalse(DlcControlService.isEnabled(coreId));
        assertFalse(DlcControlService.isEnabled(addonId));

        DlcActionResult appliedNow = DlcControlService.setEnabledNow(List.of(addonId), true, DlcApplyOptions.defaults("test").withPrompt("toast"));
        assertTrue(appliedNow.isOk());
        DlcApplyReport report = appliedNow.getApplyReport();
        assertNotNull(report);
        assertTrue(report.isOk());
        assertEquals(2, report.getChangedCount());
        assertTrue(report.isRequiresRestart());
        assertTrue(Files.exists(gameDir.resolve("mods/" + testPrefix + "core.jar")));
        assertTrue(Files.exists(gameDir.resolve("resourcepacks/" + testPrefix + "addon.zip")));
        assertFalse(bridge.toasts.isEmpty());
        assertTrue(bridge.syncedResourcePacks > 0);
        assertTrue(DlcControlService.isEnabled(coreId));
        assertFalse(DlcControlService.isActive(coreId));
        assertTrue(DlcControlService.get(coreId).isPendingRestart());
    }

    @Test
    void conflictsAndMissingDependenciesRejectChanges() throws Exception {
        String leftId = testPrefix + "left";
        String rightId = testPrefix + "right";
        String orphanId = testPrefix + "orphan";
        createResourcePackDlc(leftId, "left.zip", List.of(), List.of(rightId));
        createResourcePackDlc(rightId, "right.zip", List.of(), List.of());
        createResourcePackDlc(orphanId, "orphan.zip", List.of("missing-external-dep"), List.of());

        DlcActionResult missing = DlcControlService.setEnabled(List.of(orphanId), true, DlcApplyOptions.defaults("test"));
        assertFalse(missing.isOk());
        assertEquals("missing_dependencies", missing.getCode());
        assertEquals(List.of("missing-external-dep"), missing.getMissingDependencies());

        assertTrue(DlcControlService.setEnabledNow(List.of(leftId), true, DlcApplyOptions.defaults("test").withPrompt("none")).isOk());
        DlcActionResult conflict = DlcControlService.setEnabled(List.of(rightId), true, DlcApplyOptions.defaults("test"));
        assertFalse(conflict.isOk());
        assertEquals("conflicts_detected", conflict.getCode());
        assertFalse(conflict.getConflicts().isEmpty());
    }

    @Test
    void eventsFireAndSupportCancellation() throws Exception {
        String packId = testPrefix + "evpack";
        createResourcePackDlc(packId, "evpack.zip", List.of(), List.of());

        RecordingBridge bridge = new RecordingBridge();
        DlcClientBridge.register(bridge);

        List<String> log = new ArrayList<>();
        boolean[] cancelStateChange = new boolean[] { true };
        boolean[] cancelApply = new boolean[] { false };
        boolean[] cancelPrompt = new boolean[] { true };

        DlcControlEvents.register(new DlcControlEvents.Listener() {
            @Override
            public void onBeforeStateChange(BeforeStateChangeEvent event) {
                log.add("beforeState:" + event.getSource());
                if (cancelStateChange[0]) {
                    event.cancel("blocked by test");
                }
            }

            @Override
            public void onStateChanged(StateChangedEvent event) {
                log.add("stateChanged:" + event.getChanges().size());
            }

            @Override
            public void onBeforeApply(BeforeApplyEvent event) {
                log.add("beforeApply:" + event.getMode());
                if (cancelApply[0]) {
                    event.cancel("apply blocked");
                }
            }

            @Override
            public void onApplied(AppliedEvent event) {
                log.add("applied:" + event.getChangedCount());
            }

            @Override
            public void onPresetChanged(PresetChangedEvent event) {
                log.add("preset:" + event.getPresetId());
            }

            @Override
            public void onReloadTriggered(ReloadTriggeredEvent event) {
                log.add("reload:" + event.getKind() + ":" + event.getPhase());
            }

            @Override
            public void onRestartPrompted(RestartPromptedEvent event) {
                log.add("restartPrompt:" + event.getStyle());
                if (cancelPrompt[0]) {
                    event.cancel("suppressed");
                }
            }
        });

        DlcActionResult cancelled = DlcControlService.setEnabled(List.of(packId), true, DlcApplyOptions.defaults("script"));
        assertFalse(cancelled.isOk());
        assertEquals("cancelled", cancelled.getCode());
        assertEquals("blocked by test", cancelled.getMessage());

        cancelStateChange[0] = false;
        cancelApply[0] = true;
        DlcActionResult applyCancelled = DlcControlService.setEnabledNow(List.of(packId), true, DlcApplyOptions.defaults("script"));
        assertFalse(applyCancelled.isOk());
        assertEquals("cancelled", applyCancelled.getCode());

        cancelApply[0] = false;
        DlcApplyReport report = DlcControlService.apply(DlcApplyOptions.defaults("script").withPrompt("none"));
        assertTrue(report.isOk());
        assertTrue(log.contains("stateChanged:1"));
        assertTrue(log.contains("applied:1"));

        assertFalse(DlcControlService.promptRestart("toast", "Need restart", "script"));
        assertTrue(bridge.toasts.isEmpty());

        cancelPrompt[0] = false;
        assertTrue(DlcControlService.promptRestart("dialog", "Restart now?", "script"));
        assertEquals(List.of("Restart now?"), bridge.restartDialogs);
    }

    @Test
    void presetControlTogglesDlcAndAppliesWithoutUi() throws Exception {
        String packA = testPrefix + "pa";
        String packB = testPrefix + "pb";
        createResourcePackDlc(packA, "pa.zip", List.of(), List.of());
        createResourcePackDlc(packB, "pb.zip", List.of(), List.of());

        String presetId = testPrefix + "bundle";
        Files.writeString(
            dlcRoot.resolve("preset/" + presetId + ".dc"),
            """
                [basic]
                identifier = "%s"

                [dependencies]
                "%s"

                [conflicts]
                "%s"
                """.formatted(presetId, packA, packB)
        );
        DlcControlService.refresh();

        List<DlcPresetView> presets = DlcControlService.listPresets();
        assertEquals(1, presets.size());
        DlcActionResult applied = DlcControlService.applyPreset(presetId, true, DlcApplyOptions.defaults("test").withPrompt("none"));
        assertTrue(applied.isOk());
        assertTrue(DlcControlService.isPresetEnabled(presetId));
        assertTrue(DlcControlService.isEnabled(packA));
        assertFalse(DlcControlService.isEnabled(packB));
    }

    private void createModDlc(String identifier, String jarSuffix, List<String> deps, List<String> conflicts) throws IOException {
        String fileName = testPrefix + jarSuffix;
        Files.writeString(dlcRoot.resolve(fileName), "jar-bytes");
        writeInfoDc(identifier, fileName, "mod", deps, conflicts);
    }

    private void createResourcePackDlc(String identifier, String zipSuffix, List<String> deps, List<String> conflicts) throws IOException {
        String fileName = testPrefix + zipSuffix;
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(dlcRoot.resolve(fileName)))) {
            zos.putNextEntry(new ZipEntry("pack.mcmeta"));
            zos.write("{\"pack\":{\"pack_format\":15,\"description\":\"test\"}}".getBytes());
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("assets/test/lang/en_us.json"));
            zos.write("{}".getBytes());
            zos.closeEntry();
        }
        writeInfoDc(identifier, fileName, "resourcepack", deps, conflicts);
    }

    private void writeInfoDc(String identifier, String source, String type, List<String> deps, List<String> conflicts) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("[basic]\n");
        sb.append("identifier = \"").append(identifier).append("\"\n");
        sb.append("source = \"").append(source).append("\"\n");
        sb.append("type = \"").append(type).append("\"\n");
        if (!deps.isEmpty()) {
            sb.append("\n[dependencies]\n");
            for (String dep : deps) {
                sb.append("\"").append(dep).append("\"\n");
            }
        }
        if (!conflicts.isEmpty()) {
            sb.append("\n[conflicts]\n");
            for (String conflict : conflicts) {
                sb.append("\"").append(conflict).append("\"\n");
            }
        }
        Files.writeString(dlcRoot.resolve("info/" + identifier + ".dc"), sb.toString());
    }

    private record LocalProvider(Path gameDir, Path configDir, boolean kubeJsLoaded, boolean dedicatedServer)
        implements DlcPlatformServices.Provider {
        @Override
        public Path configDir() {
            return configDir;
        }

        @Override
        public boolean isModLoaded(String modId) {
            return kubeJsLoaded && "kubejs".equals(modId);
        }

        @Override
        public boolean isDedicatedServer() {
            return dedicatedServer;
        }

        @Override
        public String languageCode() {
            return "en_us";
        }

        @Override
        public String loaderName() {
            return "fabric";
        }

        @Override
        public String mcVersion() {
            return "1.20.1";
        }

        @Override
        public String modVersion(String modId) {
            return "5.0.0-test";
        }

        @Override
        public Path modFilePath(String modId) {
            return null;
        }

        @Override
        public String playerName() {
            return "Tester";
        }

        @Override
        public String playerUuid() {
            return "00000000-0000-0000-0000-000000000000";
        }
    }

    private static final class RecordingBridge implements DlcClientBridge.Handler {
        final List<String> toasts = new ArrayList<>();
        final List<String> chats = new ArrayList<>();
        final List<String> restartDialogs = new ArrayList<>();
        final List<String> reloadDialogs = new ArrayList<>();
        final List<String> openedPages = new ArrayList<>();
        int syncedResourcePacks;

        @Override
        public void refreshOpenScreen() {
        }

        @Override
        public boolean syncResourcePacks(boolean triggerReload, String source) {
            syncedResourcePacks++;
            DlcControlEvents.fireReloadTriggered("resource_pack", "done", source);
            return true;
        }

        @Override
        public boolean showToast(String title, String message) {
            toasts.add(title + ":" + message);
            return true;
        }

        @Override
        public boolean sendLocalChat(String message) {
            chats.add(message);
            return true;
        }

        @Override
        public boolean showRestartDialog(String message) {
            restartDialogs.add(message);
            return true;
        }

        @Override
        public boolean showReloadDialog(String message, Runnable onAfterReload) {
            reloadDialogs.add(message);
            if (onAfterReload != null) {
                onAfterReload.run();
            }
            return true;
        }

        @Override
        public boolean openScreen(String page) {
            openedPages.add(page);
            return true;
        }
    }
}
