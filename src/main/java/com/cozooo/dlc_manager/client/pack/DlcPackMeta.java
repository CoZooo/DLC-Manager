package com.cozooo.dlc_manager.client.pack;

import com.cozooo.dclanguage.DcArray;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dclanguage.DcValue;
import com.cozooo.dlc_manager.core.DlcDcConfigIO;
import com.cozooo.dlc_manager.core.DlcPathUtil;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

public class DlcPackMeta {
    public String identifier;
    public String version;
    public String format;
    public String timestamp;
    public final List<String> installedPaths = new ArrayList<>();

    public DlcPackMeta(String identifier, String version, String format, String timestamp, Collection<String> installedPaths) {
        this.identifier = identifier;
        this.version = version;
        this.format = format;
        this.timestamp = timestamp;
        addInstalledPaths(installedPaths);
    }

    public void addInstalledPath(String path) {
        String normalized = normalizeRelativePath(path);
        if (normalized != null && !installedPaths.contains(normalized)) {
            installedPaths.add(normalized);
        }
    }

    public void addInstalledPaths(Collection<String> paths) {
        if (paths == null) {
            return;
        }
        for (String path : paths) {
            addInstalledPath(path);
        }
    }

    public boolean save(Path path) {
        if (path == null) {
            return false;
        }
        return DlcPackDcFiles.writeAtomic(path, toDcObject());
    }

    public void saveOrThrow(Path path) throws IOException {
        DlcPackDcFiles.writeAtomicOrThrow(path, toDcObject());
    }

    private DcObject toDcObject() {
        DcObject obj = new DcObject();
        DcObject basic = new DcObject();
        basic.put("identifier", identifier);
        basic.put("version", version);
        basic.put("format", format);
        basic.put("timestamp", timestamp);
        obj.put("basic", basic);
        DcArray files = new DcArray();
        for (String installed : installedPaths) {
            files.add(installed);
        }
        obj.put("installed", files);
        return obj;
    }

    public static DlcPackMeta load(Path path) {
        if (path == null || !Files.exists(path)) {
            return null;
        }
        DcObject obj = DlcDcConfigIO.read(path, DlcDcConfigIO.Layout.GENERIC);
        if (obj == null) {
            return null;
        }
        DcObject basic = DlcDcConfigIO.getObjectIgnoreCase(obj, "basic");
        String identifier = trim(DlcDcConfigIO.getStringIgnoreCase(basic, "identifier"));
        String version = trim(DlcDcConfigIO.getStringIgnoreCase(basic, "version"));
        if (!DlcPackMetadata.isValidIdentifier(identifier) || !DlcPackMetadata.isValidVersion(version)) {
            return null;
        }
        String format = trim(DlcDcConfigIO.getStringIgnoreCase(basic, "format"));
        String timestamp = trim(DlcDcConfigIO.getStringIgnoreCase(basic, "timestamp"));
        List<String> installed = new ArrayList<>();
        DcArray array = DlcDcConfigIO.getArrayIgnoreCase(obj, "installed");
        if (array != null) {
            for (DcValue element : array) {
                if (element != null && element.isScalar()) {
                    String normalized = normalizeRelativePath(element.asString());
                    if (normalized != null) {
                        installed.add(normalized);
                    }
                }
            }
        }
        return new DlcPackMeta(identifier, version, format == null ? "" : format, timestamp == null ? "" : timestamp, installed);
    }

    public static String normalizeRelativePath(String path) {
        return DlcPathUtil.normalizeRelativePath(path);
    }

    private static String trim(String value) {
        return value == null ? null : value.trim();
    }

}
