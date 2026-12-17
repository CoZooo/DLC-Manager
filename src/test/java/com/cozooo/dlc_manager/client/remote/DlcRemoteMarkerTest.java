package com.cozooo.dlc_manager.client.remote;

import com.cozooo.dclanguage.DcObject;
import com.cozooo.dlc_manager.core.DlcConfig;
import com.cozooo.dlc_manager.core.DlcDcConfigIO;
import com.cozooo.dlc_manager.platform.PlatformServices;
import com.cozooo.dlc_manager.test.TestPlatformProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DlcRemoteMarkerTest {
    @TempDir
    Path tempDir;

    private String previousUserDir;

    @BeforeEach
    void setUp() {
        previousUserDir = System.getProperty("dlc_manager.user.dir");
        System.setProperty("dlc_manager.user.dir", tempDir.resolve("user").toString());
        PlatformServices.setProvider(new TestPlatformProvider(tempDir.resolve("game"), tempDir.resolve("config")));
        DlcConfig.loadClient();
    }

    @AfterEach
    void tearDown() {
        PlatformServices.setProvider(null);
        if (previousUserDir == null) {
            System.clearProperty("dlc_manager.user.dir");
        } else {
            System.setProperty("dlc_manager.user.dir", previousUserDir);
        }
    }

    @Test
    void storesSkipMarkersOutsideGameDirectoryAndPreservesDistinctParts() {
        Path dlcRoot = tempDir.resolve("game").resolve("DLC");
        assertFalse(DlcRemoteMarker.hasPartMarker(dlcRoot));

        DlcRemoteMarker.writePartMarker(dlcRoot, DlcRemoteMarker.PART_DLC);
        DlcRemoteMarker.writePartMarker(dlcRoot, DlcRemoteMarker.PART_DLC_PACK);

        assertFalse(Files.exists(dlcRoot.resolve("remote").resolve(DlcRemoteMarker.SKIP_MARKER)));
        assertTrue(Files.exists(DlcRemoteMarker.defaultStorePath()));
        assertTrue(DlcRemoteMarker.hasPartMarker(dlcRoot, DlcRemoteMarker.PART_DLC));
        assertTrue(DlcRemoteMarker.hasPartMarker(dlcRoot, DlcRemoteMarker.PART_DLC_PACK));

        DlcRemoteMarker.clearPartMarker(dlcRoot, DlcRemoteMarker.PART_DLC);
        assertFalse(DlcRemoteMarker.hasPartMarker(dlcRoot, DlcRemoteMarker.PART_DLC));
        assertTrue(DlcRemoteMarker.hasPartMarker(dlcRoot, DlcRemoteMarker.PART_DLC_PACK));

        DlcRemoteMarker.clearPartMarker(dlcRoot);
        assertFalse(DlcRemoteMarker.hasPartMarker(dlcRoot, DlcRemoteMarker.PART_DLC_PACK));
    }

    @Test
    void keysByConfiguredModpackAndVersionAndClearsAcrossVersionsOnReset() {
        Path dlcRoot = tempDir.resolve("game").resolve("DLC");
        DlcConfig.setModpack("example-pack");
        DcObject version = new DcObject();
        version.put("version", "1.0.0");
        Path versionPath = tempDir.resolve("config").resolve("dlc_manager").resolve("version.dc");
        assertTrue(DlcDcConfigIO.write(versionPath, version, DlcDcConfigIO.Layout.GENERIC));

        assertEquals("pack:example-pack@1.0.0", DlcRemoteMarker.scopeKeyFor(dlcRoot));
        DlcRemoteMarker.writePartMarker(dlcRoot, DlcRemoteMarker.PART_DLC);
        assertTrue(DlcRemoteMarker.hasPartMarker(dlcRoot, DlcRemoteMarker.PART_DLC));

        version.put("version", "1.0.1");
        assertTrue(DlcDcConfigIO.write(versionPath, version, DlcDcConfigIO.Layout.GENERIC));
        assertFalse(DlcRemoteMarker.hasPartMarker(dlcRoot, DlcRemoteMarker.PART_DLC));

        DlcRemoteMarker.writePartMarker(dlcRoot, DlcRemoteMarker.PART_DLC);
        DlcRemoteMarker.clearPartMarker(dlcRoot);
        assertFalse(DlcRemoteMarker.hasPartMarker(dlcRoot, DlcRemoteMarker.PART_DLC));
    }

    @Test
    void migratesLegacyGameDirSkipFileIntoUserStateAndRecoversCorruptStore() throws Exception {
        Path dlcRoot = tempDir.resolve("game").resolve("DLC");
        Path legacy = dlcRoot.resolve("remote").resolve(DlcRemoteMarker.SKIP_MARKER);
        Files.createDirectories(legacy.getParent());
        Files.writeString(legacy, "dlc\ndlcpack\n");

        assertTrue(DlcRemoteMarker.hasPartMarker(dlcRoot, DlcRemoteMarker.PART_DLC));
        assertFalse(Files.exists(legacy));
        assertTrue(DlcRemoteMarker.hasPartMarker(dlcRoot, DlcRemoteMarker.PART_DLC_PACK));

        Path customStore = tempDir.resolve("custom-state").resolve("remote-skip.dc");
        Files.createDirectories(customStore.getParent());
        Files.writeString(customStore, "skipped = \"unterminated\n");
        assertFalse(DlcRemoteMarker.hasPartMarker(dlcRoot, DlcRemoteMarker.PART_DLC, customStore));
        DlcRemoteMarker.writePartMarker(dlcRoot, DlcRemoteMarker.PART_DLC, customStore);
        assertTrue(DlcRemoteMarker.hasPartMarker(dlcRoot, DlcRemoteMarker.PART_DLC, customStore));
    }

    @Test
    void nullRootIsNoop() {
        DlcRemoteMarker.writePartMarker(null);
        DlcRemoteMarker.clearPartMarker(null);

        assertFalse(DlcRemoteMarker.hasPartMarker(null));
    }

    @Test
    void remoteRootIsUnderDlcRoot() {
        Path dlcRoot = tempDir.resolve("game").resolve("DLC");
        assertEquals(dlcRoot.resolve("remote"), DlcRemoteMarker.resolveRemoteRoot(dlcRoot));
    }
}
