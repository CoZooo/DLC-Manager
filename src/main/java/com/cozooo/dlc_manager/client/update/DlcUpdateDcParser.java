package com.cozooo.dlc_manager.client.update;

import com.cozooo.dclanguage.DcArray;
import com.cozooo.dclanguage.DcDocuments;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dclanguage.DcParseException;
import com.cozooo.dclanguage.DcValue;
import java.io.IOException;
import java.nio.file.Path;

final class DlcUpdateDcParser {
    private DlcUpdateDcParser() { }

    static DcObject parse(Path path) {
        if (path == null) return null;
        try {
            DcObject root = DcDocuments.read(path).toObject();
            adaptDeleteLists(root);
            return root;
        } catch (IOException exception) {
            return null;
        }
    }

    static DcObject parse(String text) {
        if (text == null) return null;
        try {
            DcObject root = DcDocuments.readText(text).toObject();
            adaptDeleteLists(root);
            return root;
        } catch (DcParseException exception) {
            return null;
        }
    }

    private static void adaptDeleteLists(DcValue value) {
        if (value instanceof DcArray array) {
            array.forEach(DlcUpdateDcParser::adaptDeleteLists);
        } else if (value instanceof DcObject obj) {
            for (var entry : obj.entrySet()) {
                DcValue child = entry.getValue();
                if ("del".equalsIgnoreCase(entry.getKey()) && child instanceof DcObject childObj
                    && childObj.asMap().values().stream().allMatch(item -> item instanceof DcObject itemObj && itemObj.isEmpty())) {
                    DcArray paths = new DcArray();
                    childObj.keySet().forEach(paths::add);
                    entry.setValue(paths);
                } else adaptDeleteLists(child);
            }
        }
    }
}
