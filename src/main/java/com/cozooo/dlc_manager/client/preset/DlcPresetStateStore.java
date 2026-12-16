package com.cozooo.dlc_manager.client.preset;

import com.cozooo.dclanguage.DcObject;
import com.cozooo.dclanguage.DcValue;
import com.cozooo.dlc_manager.core.DlcConfig;
import com.cozooo.dlc_manager.core.DlcDcConfigIO;
import com.cozooo.dlc_manager.core.DlcDcFormatUtil;
import com.cozooo.dlc_manager.core.DlcStateConfig;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

public final class DlcPresetStateStore {
    private static final String PRESETS_KEY = "presets";

    private DlcPresetStateStore() {
    }

    public static Path getStatePath() {
        return DlcConfig.getDlcRoot().resolve("tmp/state.dc");
    }

    public static Map<String, DlcPresetStatus> loadPresetStatus() {
        Map<String, DlcPresetStatus> result = new LinkedHashMap<>();
        DcObject presets = DlcDcConfigIO.getObjectIgnoreCase(DlcDcFormatUtil.readObject(getStatePath()), PRESETS_KEY);
        if (presets == null) {
            presets = DlcDcConfigIO.getObjectIgnoreCase(DlcDcFormatUtil.readObject(DlcStateConfig.legacyStatePath()), PRESETS_KEY);
        }
        if (presets == null) return result;
        for (Map.Entry<String, DcValue> entry : presets.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null || !entry.getValue().isScalar()) {
                continue;
            }
            try {
                String raw = entry.getValue().asString();
                DlcPresetStatus status = DlcPresetStatus.fromString(raw);
                result.put(entry.getKey(), status);
            } catch (Exception ignored) {
            }
        }
        return result;
    }

    public static void savePresetStatus(Map<String, DlcPresetStatus> statuses) {
        if (statuses == null) {
            statuses = Map.of();
        }
        DcObject presets = new DcObject();
        for (Map.Entry<String, DlcPresetStatus> entry : statuses.entrySet()) {
            if (entry.getKey() == null || entry.getKey().isBlank() || entry.getValue() == null) {
                continue;
            }
            presets.put(entry.getKey(), entry.getValue().toConfigValue());
        }
        DlcStateConfig.editStateFile(getStatePath(), root -> {
            String key = root.keySet().stream().filter(PRESETS_KEY::equalsIgnoreCase).findFirst().orElse(PRESETS_KEY);
            root.put(key, presets);
        });
    }
}
