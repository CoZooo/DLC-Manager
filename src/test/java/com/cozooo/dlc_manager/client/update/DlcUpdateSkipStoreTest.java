package com.cozooo.dlc_manager.client.update;

import com.cozooo.dclanguage.DcObject;
import com.cozooo.dlc_manager.client.selfupdate.DlcSelfUpdateService;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DlcUpdateSkipStoreTest {
    @TempDir
    Path tempDir;

    @BeforeEach
    void setPlatform() {
        PlatformServices.setProvider(new TestPlatformProvider(tempDir.resolve("game"), tempDir.resolve("config")));
    }

    @AfterEach
    void clearPlatform() {
        PlatformServices.setProvider(null);
    }

    @Test
    void writeReadAndRemoveSection() {
        DcObject section = new DcObject();
        section.put("version", "1.2.0+1.0.6");

        DlcUpdateSkipStore.writeSection(DlcUpdateSkipStore.SECTION_PACK_UPDATE, section);
        DcObject loaded = DlcUpdateSkipStore.readSection(DlcUpdateSkipStore.SECTION_PACK_UPDATE);

        assertEquals("1.2.0+1.0.6", loaded.get("version").asString());
        assertTrue(Files.exists(tempDir.resolve("config").resolve("dlc_manager").resolve("update_skip.dc")));

        DlcUpdateSkipStore.removeSection(DlcUpdateSkipStore.SECTION_PACK_UPDATE);
        assertNull(DlcUpdateSkipStore.readSection(DlcUpdateSkipStore.SECTION_PACK_UPDATE));
    }

    @Test
    void emptySectionRemovesExistingSection() {
        DcObject section = new DcObject();
        section.put("version", "3.9.4");
        DlcUpdateSkipStore.writeSection(DlcUpdateSkipStore.SECTION_SELF_UPDATE, section);

        DlcUpdateSkipStore.writeSection(DlcUpdateSkipStore.SECTION_SELF_UPDATE, new DcObject());

        assertNull(DlcUpdateSkipStore.readSection(DlcUpdateSkipStore.SECTION_SELF_UPDATE));
    }

    @Test
    void selfUpdateMatchesNameOnlyMarkersAndPreservesExternalData() throws Exception {
        Path path = tempDir.resolve("config/dlc_manager/update_skip.dc");
        Files.createDirectories(path.getParent());
        var candidate = new DlcSelfUpdateService.SelfUpdateResult();
        candidate.hasUpdate = true;
        for (String key : new String[] {"source", "fileName", "file_name"}) {
            Files.writeString(path, """
                [self_update]
                %s = "old.jar"
                vendor = "keep"
                # retained
                [pack_update.server]
                repoUrl = "other"
                """.formatted(key));
            candidate.fileName = "old.jar";
            assertTrue(DlcSelfUpdateService.isPromptSkippedForUpdate(candidate));
            candidate.fileName = "new.jar";
            assertFalse(DlcSelfUpdateService.isPromptSkippedForUpdate(candidate));
            DlcSelfUpdateService.skipPromptForUpdate(candidate);
            assertTrue(DlcSelfUpdateService.isPromptSkippedForUpdate(candidate));
            String text = Files.readString(path);
            assertTrue(text.contains("vendor = \"keep\""));
            assertTrue(text.contains("# retained"));
            assertTrue(text.contains("repoUrl = \"other\""));
        }
    }

    @Test
    void blankPendingPathLeavesTargetAndMarkerIntact() throws Exception {
        Path marker = tempDir.resolve("config/dlc_manager/self_update.dc");
        Path target = tempDir.resolve("game/mods/current.jar");
        Files.createDirectories(marker.getParent());
        Files.createDirectories(target.getParent());
        Files.writeString(target, "original");
        Files.writeString(marker, "pendingFile = \"\"\ntargetFile = \"mods/current.jar\"\n");
        assertFalse(DlcSelfUpdateService.applyPendingUpdate());
        assertEquals("original", Files.readString(target));
        assertTrue(Files.exists(marker));
    }
}
