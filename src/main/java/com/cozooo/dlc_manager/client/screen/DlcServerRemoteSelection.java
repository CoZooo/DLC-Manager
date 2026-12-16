package com.cozooo.dlc_manager.client.screen;

import com.cozooo.dlc_manager.client.server.DlcServerRemoteItem;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

final class DlcServerRemoteSelection {
    private final Set<String> keys = new LinkedHashSet<>();
    private final Set<String> selected = new LinkedHashSet<>();

    DlcServerRemoteSelection(List<DlcServerRemoteItem> items) {
        for (var item : items) {
            if (item.key != null && !item.key.isBlank()) keys.add(item.key);
        }
        selected.addAll(keys);
    }

    boolean isAllSelected() { return !keys.isEmpty() && selected.size() == keys.size(); }
    boolean hasSelection() { return !selected.isEmpty(); }
    boolean contains(String key) { return selected.contains(key); }

    void toggleAll() {
        if (isAllSelected()) selected.clear();
        else selected.addAll(keys);
    }

    void toggle(String key) {
        if (keys.contains(key) && !selected.add(key)) selected.remove(key);
    }

    List<String> requestKeys() {
        if (selected.isEmpty()) return null;
        return isAllSelected() ? List.of() : List.copyOf(selected);
    }
}
