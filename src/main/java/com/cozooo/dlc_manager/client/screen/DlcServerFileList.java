package com.cozooo.dlc_manager.client.screen;

import com.cozooo.dlc_manager.client.server.DlcServerFileEntry;
import java.util.List;

final class DlcServerFileList {
    private final String directory;
    final List<DlcServerFileEntry> entries;
    private int selectedIndex = -1;

    DlcServerFileList(String directory, List<DlcServerFileEntry> entries) {
        this.directory = directory;
        this.entries = List.copyOf(entries);
    }

    boolean matches(String path) { return directory.equals(path.strip()); }
    boolean selected(int index) { return selectedIndex == index; }

    void toggle(int index) {
        selectedIndex = selected(index) || index < 0 || index >= entries.size() ? -1 : index;
    }

    DlcServerFileEntry selection(String path) {
        if (selectedIndex < 0 || !matches(path)) return null;
        var file = entries.get(selectedIndex);
        return file.name == null || file.name.isBlank() ? null : file;
    }

    String target(String path) {
        var file = selection(path);
        return file == null ? null : child(directory, file.name);
    }

    static String child(String directory, String name) {
        return directory.isEmpty() ? name : directory + "/" + name;
    }
}
