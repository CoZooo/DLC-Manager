package com.cozooo.dlc_manager.client.screen;

import com.cozooo.dlc_manager.client.remote.DlcRedirectEntry;
import com.cozooo.dlc_manager.client.remote.DlcRemoteEntry;
import com.cozooo.dlc_manager.core.DlcItem;
import com.cozooo.dlc_manager.core.DlcType;

public class DlcListRow {
    public enum RowType {
        GROUP_HEADER,
        PATH_HEADER,
        ITEM,
        REMOTE_ITEM,
        REDIRECT_HEADER,
        REDIRECT_ITEM
    }

    private final RowType type;
    private final String label;
    private final DlcType groupType;
    private final DlcItem item;
    private final DlcRemoteEntry remoteEntry;
    private final java.util.List<DlcItem> items;
    private final java.util.List<DlcRemoteEntry> remoteEntries;
    private final DlcRedirectEntry redirectEntry;
    private final boolean rootPath;
    private final boolean hideTopSeparator;
    private String pathKey;

    private DlcListRow(RowType type, String label, DlcType groupType, DlcItem item, DlcRemoteEntry remoteEntry,
                       java.util.List<DlcItem> items, java.util.List<DlcRemoteEntry> remoteEntries,
                       DlcRedirectEntry redirectEntry, boolean rootPath, boolean hideTopSeparator) {
        this.type = type;
        this.label = label;
        this.groupType = groupType;
        this.item = item;
        this.remoteEntry = remoteEntry;
        this.items = items == null ? java.util.List.of() : items;
        this.remoteEntries = remoteEntries == null ? java.util.List.of() : remoteEntries;
        this.redirectEntry = redirectEntry;
        this.rootPath = rootPath;
        this.hideTopSeparator = hideTopSeparator;
    }

    public static DlcListRow groupHeader(DlcType type) {
        return new DlcListRow(RowType.GROUP_HEADER, null, type, null, null, null, null, null, false, false);
    }

    public static DlcListRow pathHeader(String label, java.util.List<DlcItem> items, boolean rootPath, boolean hideTopSeparator) {
        return new DlcListRow(RowType.PATH_HEADER, label, null, null, null, items, null, null, rootPath, hideTopSeparator);
    }

    public static DlcListRow pathHeader(String label, java.util.List<DlcItem> items, boolean rootPath, boolean hideTopSeparator, String key) {
        DlcListRow row = pathHeader(label, items, rootPath, hideTopSeparator);
        row.pathKey = key;
        return row;
    }

    public static DlcListRow pathHeader(String label, DlcType groupType, java.util.List<DlcItem> items,
                                        java.util.List<DlcRemoteEntry> remoteEntries,
                                        boolean rootPath, boolean hideTopSeparator, String key) {
        DlcListRow row = new DlcListRow(RowType.PATH_HEADER, label, groupType, null, null, items, remoteEntries, null, rootPath, hideTopSeparator);
        row.pathKey = key;
        return row;
    }

    public String getPathKey() { return pathKey == null ? label : pathKey; }

    public static DlcListRow item(DlcItem item) {
        return new DlcListRow(RowType.ITEM, null, null, item, null, null, null, null, false, false);
    }

    public static DlcListRow remoteItem(DlcRemoteEntry entry) {
        return new DlcListRow(RowType.REMOTE_ITEM, null, null, null, entry, null, null, null, false, false);
    }

    public static DlcListRow redirectHeader(String label) {
        return new DlcListRow(RowType.REDIRECT_HEADER, label, null, null, null, null, null, null, false, false);
    }

    public static DlcListRow redirectItem(DlcRedirectEntry entry) {
        return new DlcListRow(RowType.REDIRECT_ITEM, null, null, null, null, null, null, entry, false, false);
    }

    public RowType getType() {
        return type;
    }

    public String getLabel() {
        return label;
    }

    public DlcType getGroupType() {
        return groupType;
    }

    public DlcItem getItem() {
        return item;
    }

    public DlcRemoteEntry getRemoteEntry() {
        return remoteEntry;
    }

    public java.util.List<DlcItem> getItems() {
        return items;
    }

    public java.util.List<DlcRemoteEntry> getRemoteEntries() {
        return remoteEntries;
    }

    public DlcRedirectEntry getRedirectEntry() {
        return redirectEntry;
    }

    public boolean isRootPath() {
        return rootPath;
    }

    public boolean shouldHideTopSeparator() {
        return hideTopSeparator;
    }
}
