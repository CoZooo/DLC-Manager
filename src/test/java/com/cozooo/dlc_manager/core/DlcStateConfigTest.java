package com.cozooo.dlc_manager.core;

import com.cozooo.dclanguage.DcArray;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dlc_manager.platform.PlatformServices;
import com.cozooo.dlc_manager.test.TestPlatformProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DlcStateConfigTest {
    @TempDir
    Path tempDir;

    private Path gameDir;
    private Path configDir;

    @BeforeEach
    void setUp() {
        gameDir = tempDir.resolve("game");
        configDir = tempDir.resolve("config");
        PlatformServices.setProvider(new TestPlatformProvider(gameDir, configDir));
        DlcConfig.setDlcRoot("DLC");
    }

    @AfterEach
    void tearDown() {
        PlatformServices.setProvider(null);
    }

    @Test
    void saveAndLoadPersistsStateUnderDlcSection() throws Exception {
        Files.createDirectories(gameDir.resolve("mods"));
        Files.writeString(gameDir.resolve("mods").resolve("a.jar"), "present");
        DlcStateConfig.load();
        DlcStateConfig.DlcState state = new DlcStateConfig.DlcState();
        state.enabled = true;
        state.appliedTargets = List.of("mods/a.jar");
        DlcStateConfig.setState("mod:DLC|a.jar", state);

        DlcStateConfig.save();
        DlcStateConfig.load();

        DlcStateConfig.DlcState loaded = DlcStateConfig.getState("mod:DLC|a.jar");
        assertNotNull(loaded, () -> readStateFile());
        assertTrue(loaded.enabled);
        assertEquals(List.of("mods/a.jar"), loaded.appliedTargets);
    }

    @Test
    void loadClearsInMemoryStateWhenStateFileDoesNotExist() {
        DlcStateConfig.load();
        DlcStateConfig.DlcState state = new DlcStateConfig.DlcState();
        state.enabled = true;
        state.appliedTargets = List.of("mods/a.jar");
        DlcStateConfig.setState("mod:DLC|a.jar", state);

        PlatformServices.setProvider(new TestPlatformProvider(tempDir.resolve("other-game"), tempDir.resolve("other-config")));
        DlcStateConfig.load();

        assertTrue(DlcStateConfig.getAllStates().isEmpty());
    }

    @Test
    void saveKeepsPresetSectionInTempStateFile() throws Exception {
        Path stateFile = gameDir.resolve("DLC/tmp/state.dc");
        Files.createDirectories(stateFile.getParent());
        Files.writeString(stateFile, """
            [presets]
            preset-a = "On"
            """);

        DlcStateConfig.save();

        DcObject root = DlcDcConfigIO.read(stateFile, DlcDcConfigIO.Layout.GENERIC);
        assertEquals("On", DlcDcConfigIO.getObjectIgnoreCase(root, "presets").get("preset-a").asString());
    }

    @Test
    void loadRecoversFlattenedLegacyStateMapAndNormalizesMissingEnabledTargets() throws Exception {
        Path stateFile = configDir.resolve("dlc_manager").resolve("state.dc");
        Files.createDirectories(stateFile.getParent());
        DcObject root = new DcObject();
        root.put("mod:DLC|missing.jar", stateObject("mods/missing.jar"));
        root.put("mod:DLC|present.jar", stateObject("mods/present.jar"));
        DlcDcFormatUtil.writeGeneric(stateFile, root);
        Files.createDirectories(gameDir.resolve("mods"));
        Files.writeString(gameDir.resolve("mods").resolve("present.jar"), "present");

        DlcStateConfig.load();

        assertFalse(DlcStateConfig.getState("mod:DLC|missing.jar").enabled);
        assertTrue(DlcStateConfig.getState("mod:DLC|present.jar").enabled);
    }

    @Test
    void updatingDlcStateRetainsPresetIdsAndExtensionFields() throws Exception {
        Path path = gameDir.resolve("DLC/tmp/state.dc");
        Files.createDirectories(path.getParent());
        Files.writeString(path, """
            [presets]
            fileName = "On"
            source = "Off"

            [DLC]
            "mod:DLC|a.jar" = { enabled = false, custom = "kept", appliedTargets = [] }
            """);

        DlcStateConfig.reloadFromDisk();
        var state = DlcStateConfig.getState("mod:DLC|a.jar");
        assertEquals("hash", state.mode);
        assertEquals(List.of(), state.appliedTargets);
        state.enabled = true;
        DlcStateConfig.save();

        var root = com.cozooo.dclanguage.DcDocuments.read(path).root();
        var saved = root.getObject("DLC").getObject("mod:DLC|a.jar");
        assertTrue(saved.get("enabled").asBoolean());
        assertEquals("kept", saved.get("custom").asString());
        assertEquals("On", root.getObject("presets").get("fileName").asString());
        assertEquals("Off", root.getObject("presets").get("source").asString());
    }

    private String readStateFile() {
        Path stateFile = gameDir.resolve("DLC/tmp/state.dc");
        if (!Files.exists(stateFile)) {
            return "missing state.dc";
        }
        try {
            return Files.readString(stateFile);
        } catch (Exception exception) {
            return exception.toString();
        }
    }

    private static DcObject stateObject(String appliedTarget) {
        DcObject state = new DcObject();
        state.put("enabled", true);
        DcArray targets = new DcArray();
        targets.add(appliedTarget);
        state.put("appliedTargets", targets);
        return state;
    }
}
