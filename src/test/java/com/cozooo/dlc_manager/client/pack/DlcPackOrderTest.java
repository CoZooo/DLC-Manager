package com.cozooo.dlc_manager.client.pack;

import com.cozooo.dclanguage.DcArray;
import com.cozooo.dclanguage.DcDocuments;
import com.cozooo.dclanguage.DcObject;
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

import static org.junit.jupiter.api.Assertions.*;

class DlcPackOrderTest {
    @TempDir
    Path tempDir;

    @Test
    void saveWritesValidDcDocumentAndLoadRoundTrips() throws Exception {
        Path orderPath = tempDir.resolve("order.dc");
        assertTrue(DlcPackOrder.save(orderPath, List.of("pack-a.zip", "pack-b.zip", "pack-a.zip")));

        DcObject stored = DcDocuments.read(orderPath).toObject();
        DcArray array = stored.getArray("order");
        assertNotNull(array);
        assertEquals(2, array.size());
        assertEquals("pack-a.zip", array.get(0).asString());
        assertEquals("pack-b.zip", array.get(1).asString());
        assertEquals(List.of("pack-a.zip", "pack-b.zip"), DlcPackOrder.load(orderPath));

        Path legacyExt = tempDir.resolve("order.txt");
        Files.writeString(legacyExt, "old-pack.zip\n");
        assertTrue(DlcPackOrder.save(legacyExt, List.of("migrated.zip")));
        assertFalse(Files.exists(legacyExt));
        assertEquals(List.of("migrated.zip"), DlcPackOrder.load(tempDir.resolve("order.txt.dc")));
    }

    @Test
    void loadsLegacyPlainLinesAndMigratesToDcOnSave() throws Exception {
        Path bareLegacy = tempDir.resolve("bare-order.dc");
        Files.writeString(bareLegacy, "pack-a.zip\npack-b.zip\npack-a.zip\n");
        assertEquals(List.of("pack-a.zip", "pack-b.zip"), DlcPackOrder.load(bareLegacy));
        assertTrue(DlcPackOrder.save(bareLegacy, List.of("pack-b.zip", "pack-a.zip")));
        assertEquals(List.of("pack-b.zip", "pack-a.zip"), DlcPackOrder.load(bareLegacy));
        assertNotNull(DcDocuments.read(bareLegacy).toObject().getArray("order"));

        Path bracketLegacy = tempDir.resolve("bracket-order.dc");
        Files.writeString(bracketLegacy, "My Pack [1.0].zip\nsecond.zip\n");
        assertEquals(List.of("My Pack [1.0].zip", "second.zip"), DlcPackOrder.load(bracketLegacy));
        assertTrue(DlcPackOrder.save(bracketLegacy, List.of("My Pack [1.0].zip", "second.zip")));
        assertEquals(List.of("My Pack [1.0].zip", "second.zip"), DlcPackOrder.load(bracketLegacy));
        assertEquals(2, DcDocuments.read(bracketLegacy).toObject().getArray("order").size());
    }

    @Test
    void saveRecoversReadOnlyOrderTarget() throws Exception {
        Path orderPath = tempDir.resolve("readonly-order.dc");
        assertTrue(DlcPackOrder.save(orderPath, List.of("first.zip")));
        setReadOnly(orderPath, true);
        try {
            assertTrue(DlcPackOrder.save(orderPath, List.of("second.zip", "first.zip")));
            assertEquals(List.of("second.zip", "first.zip"), DlcPackOrder.load(orderPath));
            assertEquals(2, DcDocuments.read(orderPath).toObject().getArray("order").size());
        } finally {
            setReadOnly(orderPath, false);
        }
    }

    private static void setReadOnly(Path path, boolean readOnly) throws IOException {
        if (!Files.exists(path)) {
            return;
        }
        DosFileAttributeView dosView = Files.getFileAttributeView(path, DosFileAttributeView.class);
        if (dosView != null) {
            dosView.setReadOnly(readOnly);
        }
        PosixFileAttributeView posixView = Files.getFileAttributeView(path, PosixFileAttributeView.class);
        if (posixView != null) {
            posixView.setPermissions(readOnly
                ? Set.of(PosixFilePermission.OWNER_READ)
                : Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
        }
    }
}
