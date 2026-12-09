package com.cozooo.dlc_manager.client.notice;

import com.cozooo.dlc_manager.core.DlcConfig;
import com.cozooo.dlc_manager.core.DlcDcConfigIO;
import com.cozooo.dlc_manager.platform.PlatformServices;
import com.cozooo.dlc_manager.test.TestPlatformProvider;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DlcNoticeRuntimeTest {
    @TempDir
    Path tempDir;

    private Path dlcRoot;
    private Path noticePath;
    private String previousUserDir;

    @BeforeEach
    void setUp() throws Exception {
        previousUserDir = System.getProperty("dlc_manager.user.dir");
        System.setProperty("dlc_manager.user.dir", tempDir.resolve("user").toString());
        DlcNoticeRuntime.resetSessionState();
        Path gameDir = tempDir.resolve("game");
        dlcRoot = gameDir.resolve("DLC");
        Files.createDirectories(dlcRoot);
        PlatformServices.setProvider(new TestPlatformProvider(gameDir, tempDir.resolve("config")));
        DlcConfig.loadClient();
        DlcConfig.setDlcRoot("DLC");
        DlcConfig.setModpack("alpha-pack");
        writeVersion("1.0.0");
        noticePath = tempDir.resolve("config").resolve("dlc_manager").resolve("notice.dc");
        Files.createDirectories(noticePath.getParent());
    }

    @AfterEach
    void tearDown() {
        DlcNoticeRuntime.resetSessionState();
        if (previousUserDir == null) {
            System.clearProperty("dlc_manager.user.dir");
        } else {
            System.setProperty("dlc_manager.user.dir", previousUserDir);
        }
        PlatformServices.setProvider(null);
    }

    @Test
    void perLaunchGameRespectsImmediateNeverShowAcrossRestartsAndModpacks() throws Exception {
        String source = """
            isNoticeEnabled = true
            neverShow = true
            ShowFrequency = "perlaunchgame"

            [Title]
            en_us = "Notice"

            [Contents]
            en_us = "Hello"
            """;
        Files.writeString(noticePath, source);

        DlcNoticeConfig firstLaunch = DlcNoticeRuntime.consumeTitleNoticeConfig();
        assertNotNull(firstLaunch);
        assertNull(DlcNoticeRuntime.consumeTitleNoticeConfig());

        assertTrue(firstLaunch.persistNeverShow(true));
        String afterToggle = Files.readString(noticePath);
        assertTrue(afterToggle.contains("isNoticeEnabled = true"));
        assertTrue(DlcNoticeStateStore.isNeverShow(dlcRoot));

        DlcNoticeRuntime.resetSessionState();
        assertNull(DlcNoticeRuntime.consumeTitleNoticeConfig());

        DlcConfig.setModpack("beta-pack");
        assertNotNull(DlcNoticeRuntime.consumeTitleNoticeConfig());

        DlcConfig.setModpack("alpha-pack");
        DlcNoticeRuntime.resetSessionState();
        assertTrue(DlcNoticeStateStore.clearNeverShow(dlcRoot));
        assertNotNull(DlcNoticeRuntime.consumeTitleNoticeConfig());
    }

    @Test
    void onceNoticePersistsInUserStateWithoutModifyingNoticeFile() throws Exception {
        String source = """
            isNoticeEnabled = true
            ShowFrequency = "once"

            [Title]
            en_us = "Welcome"

            [Contents]
            en_us = "First open"
            """;
        Files.writeString(noticePath, source);

        DlcNoticeConfig shown = DlcNoticeRuntime.consumeManagerNoticeConfig();
        assertNotNull(shown);
        assertTrue(DlcNoticeStateStore.isNeverShow(dlcRoot));
        assertEquals(source, Files.readString(noticePath));

        assertNull(DlcNoticeRuntime.consumeManagerNoticeConfig());
        DlcNoticeRuntime.resetSessionState();
        assertNull(DlcNoticeRuntime.consumeManagerNoticeConfig());

        DlcConfig.setModpack("other-pack");
        assertNotNull(DlcNoticeRuntime.consumeManagerNoticeConfig());
    }

    private void writeVersion(String version) {
        JsonObject obj = new JsonObject();
        obj.addProperty("version", version);
        Path versionPath = tempDir.resolve("config").resolve("dlc_manager").resolve("version.dc");
        assertTrue(DlcDcConfigIO.write(versionPath, obj, DlcDcConfigIO.Layout.GENERIC));
    }
}
