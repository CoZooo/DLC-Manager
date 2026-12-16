package com.cozooo.dlc_manager.client.screen;

import com.cozooo.dlc_manager.client.server.DlcServerFileEntry;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DlcServerFileListTest {
    @Test void editedDirectoryCannotRetargetAnExistingSelection() {
        var file = new DlcServerFileEntry();
        file.name = "same.dc";
        var listing = new DlcServerFileList("remote/a", List.of(file));
        listing.toggle(0);
        assertEquals("remote/a/same.dc", listing.target("remote/a"));
        assertNull(listing.selection("remote/b"));
        assertNull(listing.target("remote/b"));
        assertNull(listing.target(""));
        var refreshed = new DlcServerFileList("remote/b", List.of(file));
        assertNull(refreshed.target("remote/b"));
        refreshed.toggle(0);
        assertEquals("remote/b/same.dc", refreshed.target("remote/b"));
        refreshed.toggle(0);
        assertNull(refreshed.target("remote/b"));
    }

    @Test void rootSelectionRequiresAUsableName() {
        var folder = new DlcServerFileEntry();
        folder.dir = true;
        folder.name = "folder";
        var listing = new DlcServerFileList("", List.of(folder, new DlcServerFileEntry()));
        listing.toggle(0);
        assertEquals("folder", listing.target(""));
        listing.toggle(1);
        assertNull(listing.target(""));
    }
}
