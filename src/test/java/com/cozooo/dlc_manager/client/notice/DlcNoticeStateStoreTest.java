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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DlcNoticeStateStoreTest {
    @TempDir
    Path tempDir;

    private Path dlcRoot;
    private String previousUserDir;

    @BeforeEach
    void setUp() throws Exception {
        previousUserDir = System.getProperty("dlc_manager.user.dir");
        System.setProperty("dlc_manager.user.dir", tempDir.resolve("user").toString());
        Path gameDir = tempDir.resolve("game");
        dlcRoot = gameDir.resolve("DLC");
        Files.createDirectories(dlcRoot);
        PlatformServices.setProvider(new TestPlatformProvider(gameDir, tempDir.resolve("config")));
        DlcConfig.loadClient();
        DlcConfig.setDlcRoot("DLC");
    }

    @AfterEach
    void tearDown() {
        if (previousUserDir == null) {
            System.clearProperty("dlc_manager.user.dir");
        } else {
            System.setProperty("dlc_manager.user.dir", previousUserDir);
        }
        PlatformServices.setProvider(null);
    }

    @Test
    void storesDismissalOutsideInstanceAndIsolatesByModpackAndVersion() throws Exception {
        Path store = DlcNoticeStateStore.defaultStorePath();
        DlcConfig.setModpack("pack-a");
        writeVersion("1.0.0");

        assertEquals("pack:pack-a@1.0.0", DlcNoticeStateStore.keyFor(dlcRoot));
        assertFalse(DlcNoticeStateStore.isNeverShow(dlcRoot, store));
        assertTrue(DlcNoticeStateStore.setNeverShow(dlcRoot, true, store));
        assertTrue(DlcNoticeStateStore.isNeverShow(dlcRoot, store));
        assertTrue(Files.exists(store));

        DlcConfig.setModpack("pack-b");
        assertFalse(DlcNoticeStateStore.isNeverShow(dlcRoot, store));

        DlcConfig.setModpack("pack-a");
        writeVersion("1.1.0");
        assertFalse(DlcNoticeStateStore.isNeverShow(dlcRoot, store));

        writeVersion("1.0.0");
        assertTrue(DlcNoticeStateStore.isNeverShow(dlcRoot, store));
        assertTrue(DlcNoticeStateStore.setNeverShow(dlcRoot, false, store));
        assertFalse(DlcNoticeStateStore.isNeverShow(dlcRoot, store));
    }

    @Test
    void clearNeverShowRemovesAllVersionEntriesForCurrentModpack() {
        Path store = DlcNoticeStateStore.defaultStorePath();
        DlcConfig.setModpack("pack-a");
        writeVersion("1.0.0");
        assertTrue(DlcNoticeStateStore.setNeverShow(dlcRoot, true, store));
        writeVersion("1.1.0");
        assertTrue(DlcNoticeStateStore.setNeverShow(dlcRoot, true, store));

        assertTrue(DlcNoticeStateStore.clearNeverShow(dlcRoot, store));
        assertFalse(DlcNoticeStateStore.isNeverShow(dlcRoot, store));
        writeVersion("1.0.0");
        assertFalse(DlcNoticeStateStore.isNeverShow(dlcRoot, store));
    }

    @Test
    void recoversWhenStateStoreFileIsCorrupted() throws Exception {
        Path store = DlcNoticeStateStore.defaultStorePath();
        Files.createDirectories(store.getParent());
        Files.writeString(store, "shown = \"unterminated\n");

        assertFalse(DlcNoticeStateStore.isNeverShow(dlcRoot, store));
        assertTrue(DlcNoticeStateStore.setNeverShow(dlcRoot, true, store));
        assertTrue(DlcNoticeStateStore.isNeverShow(dlcRoot, store));
    }

    private void writeVersion(String version) {
        JsonObject obj = new JsonObject();
        obj.addProperty("version", version);
        Path versionPath = tempDir.resolve("config").resolve("dlc_manager").resolve("version.dc");
        assertTrue(DlcDcConfigIO.write(versionPath, obj, DlcDcConfigIO.Layout.GENERIC));
    }
}
