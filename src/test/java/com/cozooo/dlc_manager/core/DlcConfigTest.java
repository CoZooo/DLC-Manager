package com.cozooo.dlc_manager.core;

import com.cozooo.dclanguage.DcObject;
import com.cozooo.dlc_manager.platform.PlatformServices;
import com.cozooo.dlc_manager.test.TestPlatformProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.nio.file.Files;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DlcConfigTest {
    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
        PlatformServices.setProvider(new TestPlatformProvider(tempDir.resolve("game"), tempDir.resolve("config")));
        DlcConfig.loadClient();
    }

    @AfterEach
    void tearDown() {
        PlatformServices.setProvider(null);
    }

    @Test
    void taczTargetsResolveAgainstGameDirIndependentlyOfDlcSources() throws Exception {
        Path gameDir = tempDir.resolve("game");
        DlcConfig.setDlcRoot("optional,other-dlc");
        Files.createDirectories(gameDir.resolve("other-dlc/tacz"));
        assertEquals(gameDir.resolve("tacz"), DlcConfig.getTaczRoot());
        assertEquals(DlcConfig.getTaczRoot(), DlcPaths.taczDir());

        Path external = tempDir.resolve("external-gunpacks");
        DlcConfig.setTaczRoot("custom\\guns," + external);
        assertEquals(java.util.List.of(gameDir.resolve("custom/guns"), external), DlcConfig.getTaczRoots());
        assertEquals(gameDir.resolve("custom/guns"), DlcPaths.taczDir());

        DlcConfig.saveShared();
        DlcConfig.loadClient();
        assertEquals("custom\\guns," + external, DlcConfig.getTaczRootRaw());
        assertEquals(java.util.List.of(gameDir.resolve("custom/guns"), external), DlcConfig.getTaczRoots());

        DlcConfig.setTaczRoot(" , ");
        assertEquals(java.util.List.of(gameDir.resolve("tacz")), DlcConfig.getTaczRoots());
    }

    @Test
    void anchoredPositionsUseConfiguredAnchorAndOffsets() {
        DlcConfig.setTitleAnchor("bottom_right");
        DlcConfig.setTitleOffsetX(-5);
        DlcConfig.setTitleOffsetY(-7);

        assertArrayEquals(new int[] { 175, 83 }, DlcConfig.computeTitleButtonPosition(200, 100, 20, 10, 50, 40));

        DlcConfig.setTitleAnchor("auto");
        assertArrayEquals(new int[] { 45, 33 }, DlcConfig.computeTitleButtonPosition(200, 100, 20, 10, 50, 40));

        DlcConfig.setTitleAnchor("hidden");
        assertTrue(DlcConfig.isTitleAnchorHidden());
    }

    @Test
    void dependencyReminderDefaultsOffAndPersistsInUiSection() throws IOException {
        assertFalse(DlcConfig.isShowDependencyReminder());
        assertFalse(DlcConfig.buildSharedConfig().getObject("ui")
            .get("showDependencyReminder").asBoolean());

        DlcConfig.setShowDependencyReminder(true);
        DlcConfig.saveClient();
        DlcConfig.setShowDependencyReminder(false);
        DlcConfig.loadClient();
        assertTrue(DlcConfig.isShowDependencyReminder());

        Path config = tempDir.resolve("config/dlc_manager/config.dc");
        Files.writeString(config, "[ui]\nShowOnFirstRun = true\n");
        DlcConfig.loadClient();
        assertFalse(DlcConfig.isShowDependencyReminder());
        assertTrue(DlcConfig.isShowOnFirstRun());
    }

    @Test
    void sharedSaveKeepsDesktopFieldsWithoutTreatingUiAsAModpackLink() throws IOException {
        Path config = tempDir.resolve("config/dlc_manager/config.dc");
        Files.writeString(config, """
            [ui]
            # Artwork for the desktop home
            backgroundImage = "art/sky.png"
            modpackUrl = "https://example.org/ignored"
            [custom]
            enabled = true
            source = "A"
            filename = "B"
            """);
        DlcConfig.loadClient();
        assertEquals("", DlcConfig.getModpackUrl());
        DlcConfig.setModpackUrl("https://example.org/pack");
        DlcConfig.saveClient();
        DlcConfig.loadClient();
        assertEquals("https://example.org/pack", DlcConfig.getModpackUrl());
        var saved = DlcDcFormatUtil.readGeneric(config);
        assertEquals("art/sky.png", saved.getObject("ui").get("backgroundImage").asString());
        assertTrue(saved.getObject("custom").get("enabled").asBoolean());
        assertEquals("A", saved.getObject("custom").getString("source"));
        assertEquals("B", saved.getObject("custom").getString("filename"));
        assertTrue(Files.readString(config).contains("# Artwork for the desktop home"));
    }

    @Test
    void legacyUiKeysMigrateToNewKeys() throws IOException {
        Path config = tempDir.resolve("config/dlc_manager/config.dc");
        Files.writeString(config, "[ui]\nShowOnFirstRun = true\nWaitingTime = 7\n");
        DlcConfig.loadClient();
        assertTrue(DlcConfig.isShowOnFirstRun());
        assertEquals(7, DlcConfig.getAlarmWaitingTime());

        DlcConfig.saveClient();
        String saved = Files.readString(config);
        assertTrue(saved.contains("showOnFirstRun"));
        assertTrue(saved.contains("waitingTime"));
        assertFalse(saved.contains("ShowOnFirstRun"));
        assertFalse(saved.contains("WaitingTime"));
    }

    @Test
    void packUpdateChannelDefaultsToAllAndNormalizes() {
        assertEquals("all", DlcConfig.getPackUpdateChannel());
        DlcConfig.setPackUpdateChannel("BETA");
        assertEquals("beta", DlcConfig.getPackUpdateChannel());
        DlcConfig.setPackUpdateChannel("nightly");
        assertEquals("nightly", DlcConfig.getPackUpdateChannel());
        DlcConfig.setPackUpdateChannel("unknown");
        assertEquals("all", DlcConfig.getPackUpdateChannel());
    }

    @Test
    void noticeDisplayModeAliasesAndPanelBoundsAreNormalized() {
        DlcConfig.setNoticeDisplayMode("title-panel");
        DlcConfig.setNoticeButtonOffsetX(9999);
        DlcConfig.setNoticeButtonOffsetY(-9999);
        DlcConfig.setNoticePanelWidth(9999);
        DlcConfig.setNoticePanelHeight(-1);

        assertTrue(DlcConfig.isNoticeDisplayModeMainMenuPanel());
        assertFalse(DlcConfig.isNoticeDisplayModeManagerButton());
        assertEquals(1000, DlcConfig.getNoticeButtonOffsetX());
        assertEquals(-1000, DlcConfig.getNoticeButtonOffsetY());
        assertEquals(1000, DlcConfig.getNoticePanelWidth());
        assertEquals(0, DlcConfig.getNoticePanelHeight());
    }

    @Test
    void downloadSettingsClampAndConvertUnits() {
        DlcConfig.setMaxConcurrentDownloads(0);
        DlcConfig.setMaxSegmentsPerFile(0);
        DlcConfig.setMaxRetryCount(0);
        DlcConfig.setMinSegmentBytes(1024L * 1024L + 1L);
        DlcConfig.setConnectTimeoutMs(1500);
        DlcConfig.setTaskTimeoutMs(1);

        assertEquals(1, DlcConfig.getMaxConcurrentDownloads());
        assertEquals(1, DlcConfig.getMaxSegmentsPerFile());
        assertEquals(1, DlcConfig.getMaxRetryCount());
        assertEquals(2L * 1024L * 1024L, DlcConfig.getMinSegmentBytes());
        assertEquals(2000, DlcConfig.getConnectTimeoutMs());
        assertEquals(1000, DlcConfig.getTaskTimeoutMs());
    }

    @Test
    void downloadSourceModeKeepsMirrorsAndProbeOptionsAreNotPersisted() {
        DlcConfig.setDownloadMirrorMode(null);
        assertEquals(DlcConfig.DOWNLOAD_MIRROR_OFFICIAL_ONLY, DlcConfig.getDownloadMirrorMode());
        DlcConfig.setDownloadMirrorMode("smart_precheck");
        assertEquals(DlcConfig.DOWNLOAD_MIRROR_OFFICIAL_ONLY, DlcConfig.getDownloadMirrorMode());

        DlcConfig.setDownloadMirrorMode("mirror_only");

        assertEquals(DlcConfig.DOWNLOAD_MIRROR_MIRROR_ONLY, DlcConfig.getDownloadMirrorMode());
        DcObject downloads = DlcConfig.buildSharedConfig().getObject("downloads");
        assertEquals(DlcConfig.DOWNLOAD_MIRROR_MIRROR_ONLY, downloads.getString("downloadMirrorMode"));
        assertFalse(downloads.has("downloadMirrorProbeCount"));
        assertFalse(downloads.has("downloadMirrorProbeStrategy"));
    }

    @Test
    void serverConfigRoundTripsServerAndDownloadSettings() {
        DlcConfig.setServerSupportOnServer(false);
        DlcConfig.setApiEnabled(true);
        DlcConfig.setApiPort(10087);
        DlcConfig.setServerRconHost("127.0.0.1");
        DlcConfig.setServerRconPort(25576);
        DlcConfig.setMaxRetryCount(3);

        var config = DlcConfig.buildServerConfig();
        assertFalse(config.getObject("server").has("serverSupport"));
        assertFalse(config.getObject("ui").has("serverSupport"));
        DlcConfig.loadClient();
        DlcConfig.applySharedConfig(config);
        DlcConfig.applyServerConfig(config);

        assertTrue(DlcConfig.isServerSupportOn());
        assertTrue(DlcConfig.isServerSupportOnServer());
        assertTrue(DlcConfig.isApiEnabled());
        assertEquals(10087, DlcConfig.getApiPort());
        assertEquals("127.0.0.1", DlcConfig.getServerRconHost());
        assertEquals(25576, DlcConfig.getServerRconPort());
        assertEquals(3, DlcConfig.getMaxRetryCount());
    }

    @Test
    void serverLoadsModpackAutoUpdateFlagsFromSharedConfig() {
        DlcConfig.setModpackAutoUpdateOn(true);
        DlcConfig.setModpackForceUpdateOn(true);

        var config = DlcConfig.buildServerConfig();
        var modpack = config.getObject("modpack");
        assertTrue(modpack.get("autoUpdate").asBoolean());
        assertTrue(modpack.get("forceUpdate").asBoolean());

        DlcConfig.saveShared();
        DlcConfig.setModpackAutoUpdateOn(false);
        DlcConfig.setModpackForceUpdateOn(false);
        DlcConfig.loadServer();
        assertTrue(DlcConfig.isModpackAutoUpdateOn());
        assertTrue(DlcConfig.isModpackForceUpdateOn());
    }

    @Test
    void complementModeDefaultsNormalizesPersistsAndDrivesSemanticFlags() {
        assertEquals(DlcConfig.COMPLEMENT_MODE_SEPARATE, DlcConfig.getComplementMode());
        assertTrue(DlcConfig.isComplementModeSeparate());
        assertFalse(DlcConfig.isComplementModeInline());
        assertFalse(DlcConfig.isComplementModeUnified());
        assertTrue(DlcConfig.isComplementPageEnabled());
        assertTrue(DlcConfig.isComplementAutoPromptEnabled());
        assertTrue(DlcConfig.isComplementSkipPersisted());
        assertFalse(DlcConfig.isComplementInlineListEnabled());

        DlcConfig.setComplementMode("INLINE");
        assertEquals(DlcConfig.COMPLEMENT_MODE_INLINE, DlcConfig.getComplementMode());
        assertTrue(DlcConfig.isComplementModeInline());
        assertFalse(DlcConfig.isComplementModeUnified());
        assertFalse(DlcConfig.isComplementPageEnabled());
        assertFalse(DlcConfig.isComplementAutoPromptEnabled());
        assertFalse(DlcConfig.isComplementSkipPersisted());
        assertTrue(DlcConfig.isComplementInlineListEnabled());

        DlcConfig.save();
        DlcConfig.setComplementMode("separate");
        DlcConfig.loadClient();
        assertEquals(DlcConfig.COMPLEMENT_MODE_INLINE, DlcConfig.getComplementMode());

        DlcConfig.setComplementMode(" Unified ");
        assertEquals(DlcConfig.COMPLEMENT_MODE_UNIFIED, DlcConfig.getComplementMode());
        assertTrue(DlcConfig.isComplementModeUnified());
        assertFalse(DlcConfig.isComplementModeInline());
        assertTrue(DlcConfig.isComplementPageEnabled());
        assertFalse(DlcConfig.isComplementAutoPromptEnabled());
        assertFalse(DlcConfig.isComplementSkipPersisted());
        assertTrue(DlcConfig.isComplementInlineListEnabled());

        com.cozooo.dlc_manager.client.config.DlcConfigClient.syncFromConfig();
        com.cozooo.dlc_manager.client.config.DlcConfigValue option = com.cozooo.dlc_manager.client.config.DlcConfigClient.getUiConfigs().stream()
            .filter(value -> "complementMode".equals(value.getName()))
            .findFirst()
            .orElseThrow();
        assertEquals(DlcConfig.COMPLEMENT_MODE_UNIFIED, option.getStringValue());
        option.setValueFromString("inline");
        com.cozooo.dlc_manager.client.config.DlcConfigClient.applyToConfig();
        assertEquals(DlcConfig.COMPLEMENT_MODE_INLINE, DlcConfig.getComplementMode());

        DlcConfig.setComplementMode("both");
        assertEquals(DlcConfig.COMPLEMENT_MODE_SEPARATE, DlcConfig.getComplementMode());

        DlcConfig.setComplementMode("unknown");
        assertEquals(DlcConfig.COMPLEMENT_MODE_SEPARATE, DlcConfig.getComplementMode());
    }
}
