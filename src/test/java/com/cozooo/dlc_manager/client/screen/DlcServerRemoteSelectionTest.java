package com.cozooo.dlc_manager.client.screen;

import com.cozooo.dlc_manager.client.server.DlcServerRemoteItem;
import org.junit.jupiter.api.Test;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DlcServerRemoteSelectionTest {
    @Test
    void emptySelectionCannotBecomeDownloadAll() {
        var selection = new DlcServerRemoteSelection(List.of(item("a"), item("b")));
        assertEquals(List.of(), selection.requestKeys());
        selection.toggleAll();
        assertFalse(selection.hasSelection());
        assertNull(selection.requestKeys());
        selection.toggle("a");
        var request = selection.requestKeys();
        selection.toggle("b");
        assertEquals(List.of("a"), request);
        assertEquals(List.of(), selection.requestKeys());
        selection.toggle("a");
        selection.toggle("b");
        assertNull(selection.requestKeys());
    }

    @Test
    void keysAreDistinctAndNeverUseASentinel() {
        var selection = new DlcServerRemoteSelection(List.of(item("__ALL__"), item("b"), item("b")));
        selection.toggle("b");
        assertFalse(selection.isAllSelected());
        assertEquals(List.of("__ALL__"), selection.requestKeys());
        selection.toggle("unknown");
        assertEquals(List.of("__ALL__"), selection.requestKeys());
        assertNull(new DlcServerRemoteSelection(List.of(item(null), item(" "))).requestKeys());
    }

    private DlcServerRemoteItem item(String key) {
        var item = new DlcServerRemoteItem();
        item.key = key;
        return item;
    }
}
