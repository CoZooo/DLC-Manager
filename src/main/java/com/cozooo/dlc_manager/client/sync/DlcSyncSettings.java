package com.cozooo.dlc_manager.client.sync;

import com.cozooo.dclanguage.DcDocuments;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dclanguage.DcValue;
import com.cozooo.dlc_manager.core.*;
import com.cozooo.dlc_manager.sync.DlcSyncFailure;
import com.cozooo.dlc_manager.sync.DlcSyncModel.*;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class DlcSyncSettings {
    private DlcSyncSettings() {}
    static Item item(String key, Path path) throws IOException {
        JsonObject values = DlcDcJsonBridge.toGsonObject(DlcConfig.buildSyncConfig(read(path)));
        byte[] bytes = values.toString().getBytes(StandardCharsets.UTF_8);
        return new Item(key, "config", new File(key, bytes.length, DlcFileMatch.hash(new java.io.ByteArrayInputStream(bytes))), List.of(), null,
            Map.of(), Map.of(), null, values);
    }
    private static DcObject read(Path path) throws IOException {
        if (!Files.exists(path)) return new DcObject();
        return DcDocuments.read(path).toObject();
    }
    static void write(Path path, JsonObject incoming, Journal journal) throws IOException {
        DcObject incomingDc = DlcDcJsonBridge.fromGsonObject(incoming);
        DcObject values = DlcConfig.buildSyncConfig(incomingDc), original = read(path), previous = DlcConfig.buildSyncConfig(original);
        for (var section : values.entrySet()) {
            String category = existingKey(original, section.getKey());
            DcObject target = DlcDcConfigIO.getObjectIgnoreCase(original, category);
            DcObject incomingSection = DlcDcConfigIO.getObjectIgnoreCase(incomingDc, section.getKey());
            DcObject previousSection = previous.getObject(section.getKey());
            for (var entry : section.getValue().asObject().entrySet()) {
                DcValue prevVal = previousSection == null ? null : previousSection.get(entry.getKey());
                if (DlcDcConfigIO.getIgnoreCase(incomingSection, entry.getKey()) == null || Objects.equals(entry.getValue(), prevVal)) continue;
                if (target == null) { target = new DcObject(); original.put(category, target); }
                String key = existingKey(target, entry.getKey());
                if (section.getKey().equals("modpack") && entry.getKey().equals("updateGitRepo") && DlcDcConfigIO.getIgnoreCase(target, "updateGithubRepo") != null) {
                    target.put(existingKey(target, "updateGithubRepo"), entry.getValue().deepCopy());
                }
                target.put(key, entry.getValue().deepCopy());
            }
        }
        journal.capture(path);
        Files.createDirectories(path.getParent());
        if (!DlcDcConfigIO.write(path, original, DlcDcConfigIO.Layout.GENERIC)) throw new DlcSyncFailure("settings_save");
    }
    private static String existingKey(DcObject object, String key) {
        for (String existing : object.keySet()) if (existing.equalsIgnoreCase(key)) return existing;
        return key;
    }
}
