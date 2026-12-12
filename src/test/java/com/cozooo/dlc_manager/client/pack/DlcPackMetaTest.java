package com.cozooo.dlc_manager.client.pack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.DosFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DlcPackMetaTest {
    @TempDir
    Path tempDir;

    @Test
    void saveAndLoadRoundTripsInstalledPathsAsDc() throws Exception {
        Path metaPath = tempDir.resolve("DLC").resolve("tmp").resolve("pack").resolve("Example").resolve("meta.dc");
        DlcPackMeta meta = new DlcPackMeta("Example", "1.0.0", "STANDARD", "2026-06-15T00:00:00Z", List.of("mods/a.jar", "\\config\\b.toml", "../bad"));
        meta.addInstalledPath("mods/a.jar");

        assertTrue(meta.save(metaPath));
        try (var stream = Files.list(metaPath.getParent())) {
            assertEquals(List.of("meta.dc"), stream.map(path -> path.getFileName().toString()).sorted().toList());
        }
        DlcPackMeta loaded = DlcPackMeta.load(metaPath);

        assertEquals("Example", loaded.identifier);
        assertEquals("1.0.0", loaded.version);
        assertEquals("STANDARD", loaded.format);
        assertEquals("2026-06-15T00:00:00Z", loaded.timestamp);
        assertEquals(List.of("mods/a.jar", "config/b.toml"), loaded.installedPaths);
    }

    @Test
    void loadRejectsInvalidIdentifierOrMissingPath() {
        assertNull(DlcPackMeta.load(tempDir.resolve("missing.dc")));
        assertNull(DlcPackMeta.normalizeRelativePath("../bad"));
        assertNull(DlcPackMeta.normalizeRelativePath("mods//a.jar"));
        assertEquals("mods/a.jar", DlcPackMeta.normalizeRelativePath("/mods/a.jar/"));
    }

    @Test
    void saveReturnsFalseForNullPath() {
        DlcPackMeta meta = new DlcPackMeta("Example", "1.0.0", "STANDARD", "", List.of());

        assertFalse(meta.save(null));
        assertThrows(IOException.class, () -> meta.saveOrThrow(null));
    }

    @Test
    void saveAndSaveOrThrowCreateMissingDirsOverwriteReadOnlyAndRejectDirectories() throws Exception {
        Path metaPath = tempDir.resolve("nested/DLC/tmp/pack/Example/meta.dc");
        DlcPackMeta initial = new DlcPackMeta("Example", "1.0.0", "STANDARD", "2026-06-15T00:00:00Z", List.of("mods/a.jar"));

        initial.saveOrThrow(metaPath);
        assertEquals("1.0.0", DlcPackMeta.load(metaPath).version);

        DosFileAttributeView dosView = Files.getFileAttributeView(metaPath, DosFileAttributeView.class);
        if (dosView != null) {
            dosView.setReadOnly(true);
        }
        PosixFileAttributeView posixView = Files.getFileAttributeView(metaPath, PosixFileAttributeView.class);
        if (posixView != null) {
            posixView.setPermissions(Set.of(PosixFilePermission.OWNER_READ));
        }
        try {
            DlcPackMeta updated = new DlcPackMeta("Example", "2.0.0", "CURSEFORGE", "2026-06-16T00:00:00Z", List.of("mods/b.jar"));
            assertTrue(updated.save(metaPath));
            assertEquals("2.0.0", DlcPackMeta.load(metaPath).version);
            try (var stream = Files.list(metaPath.getParent())) {
                assertEquals(List.of("meta.dc"), stream.map(path -> path.getFileName().toString()).sorted().toList());
            }
        } finally {
            if (dosView != null) {
                dosView.setReadOnly(false);
            }
            if (posixView != null) {
                posixView.setPermissions(Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
            }
        }

        Path dirTarget = tempDir.resolve("dir/meta.dc");
        Files.createDirectories(dirTarget);
        assertFalse(initial.save(dirTarget));
        assertThrows(IOException.class, () -> initial.saveOrThrow(dirTarget));
    }
}
