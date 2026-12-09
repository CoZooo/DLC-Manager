package com.cozooo.dlc_manager.compat.kubejs;

import com.cozooo.dlc_manager.client.preset.DlcPresetRuntimeState;
import com.cozooo.dlc_manager.core.DlcConfig;
import com.cozooo.dlc_manager.core.DlcRuntimeState;
import com.cozooo.dlc_manager.core.DlcStateConfig;
import com.cozooo.dlc_manager.core.control.DlcClientBridge;
import com.cozooo.dlc_manager.core.control.DlcControlEvents;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcActionResult;
import com.cozooo.dlc_manager.core.control.DlcControlService;
import com.cozooo.dlc_manager.platform.DlcPlatformServices;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DlcKubeJsApiTest {
    @TempDir
    Path tempDir;

    private Path gameDir;
    private Path dlcRoot;
    private String prefix;

    @BeforeEach
    void setUp(TestInfo info) throws IOException {
        prefix = info.getTestMethod().map(m -> m.getName() + "-").orElse("kjs-");
        gameDir = tempDir.resolve("game");
        dlcRoot = gameDir.resolve("DLC");
        Files.createDirectories(dlcRoot.resolve("info"));
        Files.createDirectories(dlcRoot.resolve("preset"));
        Files.createDirectories(tempDir.resolve("config/dlc_manager"));
        DlcPlatformServices.setProvider(new LocalProvider(gameDir, tempDir.resolve("config")));
        DlcConfig.loadClient();
        DlcConfig.setDlcRoot("DLC");
        DlcConfig.setResourcepackRoot("resourcepacks");
        DlcConfig.setDatapackRoot("datapacks");
        DlcConfig.setTaczRoot("tacz");
        DlcConfig.setPresetFuncOn(true);
        DlcStateConfig.load();
        DlcControlService.resetForTest();
    }

    @AfterEach
    void tearDown() {
        DlcControlEvents.clear();
        DlcClientBridge.clear();
        for (String id : List.copyOf(DlcRuntimeState.getPendingRestartIds())) {
            DlcRuntimeState.clearPendingRestart(id);
        }
        DlcRuntimeState.clearAllPendingReload();
        DlcRuntimeState.clearOverrides();
        DlcRuntimeState.updateItemIndex(null);
        DlcPresetRuntimeState.clearAll();
        DlcControlService.resetForTest();
        DlcPlatformServices.setProvider(null);
    }

    @Test
    void apiWorksWithoutKubeJsInstalledAndHandlesArrayAndPromptOverloads() throws Exception {
        String idA = prefix + "alpha";
        String idB = prefix + "beta";
        createResourcePack(idA, "alpha.zip");
        createResourcePack(idB, "beta.zip");

        RecordingBridge bridge = new RecordingBridge();
        DlcClientBridge.register(bridge);

        assertTrue(DlcKubeJsApi.INSTANCE.isAvailable());
        assertFalse(DlcKubeJsApi.INSTANCE.hasKubeJs());
        assertEquals(2, DlcKubeJsApi.INSTANCE.list().size());

        DlcActionResult enabled = DlcKubeJsApi.INSTANCE.enableNow(
            new Object[] { idA, idB },
            Map.of("mode", "reload", "prompt", "none")
        );
        assertTrue(enabled.isOk());
        assertTrue(DlcKubeJsApi.INSTANCE.isEnabled(idA));
        assertTrue(DlcKubeJsApi.INSTANCE.isEnabled(idB));

        assertTrue(DlcKubeJsApi.INSTANCE.promptRestart("chat"));
        assertFalse(bridge.chats.isEmpty());

        assertTrue(DlcKubeJsApi.INSTANCE.promptRestart("Custom restart text"));
        assertTrue(bridge.toasts.stream().anyMatch(entry -> entry.contains("Custom restart text")));

        assertTrue(DlcKubeJsApi.INSTANCE.promptReload("dialog", "Reload resources?"));
        assertEquals(List.of("Reload resources?"), bridge.reloadDialogs);

        assertTrue(DlcKubeJsApi.INSTANCE.openManager());
        assertTrue(DlcKubeJsApi.INSTANCE.openPresets());
        assertEquals(List.of("manager", "presets"), bridge.openedPages);

        DlcActionResult toggled = DlcKubeJsApi.INSTANCE.toggleNow(idA, Map.of("prompt", "none"));
        assertTrue(toggled.isOk());
        assertFalse(DlcKubeJsApi.INSTANCE.isEnabled(idA));
    }

    @Test
    void packagedJarShipsKubeJsIntegrationWithoutRequiringKubeJsDependency() throws Exception {
        try (JarFile jar = artifact()) {
            String classFilter = read(jar, "kubejs.classfilter.txt");
            assertTrue(classFilter.contains("+com.cozooo.dlc_manager.compat.kubejs"));
            assertTrue(classFilter.contains("+com.cozooo.dlc_manager.compat.kubejs.DlcKubeJsApi"));
            assertTrue(classFilter.contains("+com.cozooo.dlc_manager.core.control"));

            //? if fabric && >=1.21.1 {
            /*boolean hasOfficialKubeJs = false;
            *///?} else {
            boolean hasOfficialKubeJs = true;
            //?}

            if (hasOfficialKubeJs) {
                String plugins = read(jar, "kubejs.plugins.txt");
                assertTrue(plugins.contains("com.cozooo.dlc_manager.compat.kubejs.DlcKubeJsPlugin"));
                assertNull(jar.getJarEntry("kubejs.bindings.txt"));
            } else {
                String bindings = read(jar, "kubejs.bindings.txt");
                assertTrue(bindings.contains("DlcManager com.cozooo.dlc_manager.compat.kubejs.DlcKubeJsApi INSTANCE"));
                assertNull(jar.getJarEntry("kubejs.plugins.txt"));
            }

            String loader = System.getProperty("dlc_manager.test.loader");
            if ("fabric".equals(loader)) {
                var json = JsonParser.parseString(read(jar, "fabric.mod.json")).getAsJsonObject();
                var depends = json.getAsJsonObject("depends");
                assertFalse(depends != null && depends.has("kubejs"));
            } else if ("neoforge".equals(loader)) {
                String toml = read(jar, "META-INF/neoforge.mods.toml");
                assertFalse(toml.contains("modId=\"kubejs\"") || toml.contains("modId = \"kubejs\""));
            } else {
                String toml = read(jar, "META-INF/mods.toml");
                assertFalse(toml.contains("modId=\"kubejs\"") || toml.contains("modId = \"kubejs\""));
            }
        }
    }

    private JarFile artifact() throws Exception {
        JarFile jar = new JarFile(System.getProperty("dlc_manager.test.jar"));
        var payload = jar.getJarEntry("META-INF/dlc-manager/mod.jar");
        if (payload == null) {
            return jar;
        }
        Path extracted = Files.createTempFile(tempDir, "mod-", ".jar");
        try (jar; InputStream input = jar.getInputStream(payload)) {
            Files.copy(input, extracted, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        return new JarFile(extracted.toFile());
    }

    private String read(JarFile jar, String path) throws Exception {
        var entry = jar.getJarEntry(path);
        assertNotNull(entry, "Missing archive entry: " + path);
        try (InputStream input = jar.getInputStream(entry)) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private void createResourcePack(String identifier, String zipSuffix) throws IOException {
        String fileName = prefix + zipSuffix;
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(dlcRoot.resolve(fileName)))) {
            zos.putNextEntry(new ZipEntry("pack.mcmeta"));
            zos.write("{\"pack\":{\"pack_format\":15,\"description\":\"test\"}}".getBytes());
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("assets/test/lang/en_us.json"));
            zos.write("{}".getBytes());
            zos.closeEntry();
        }
        Files.writeString(
            dlcRoot.resolve("info/" + identifier + ".dc"),
            "[basic]\nidentifier = \"" + identifier + "\"\nsource = \"" + fileName + "\"\ntype = \"resourcepack\"\n"
        );
    }

    private record LocalProvider(Path gameDir, Path configDir) implements DlcPlatformServices.Provider {
        @Override
        public Path configDir() {
            return configDir;
        }

        @Override
        public boolean isModLoaded(String modId) {
            return false;
        }

        @Override
        public boolean isDedicatedServer() {
            return false;
        }

        @Override
        public String languageCode() {
            return "en_us";
        }

        @Override
        public String loaderName() {
            return "fabric";
        }

        @Override
        public String mcVersion() {
            return "1.20.1";
        }

        @Override
        public String modVersion(String modId) {
            return "5.0.0-test";
        }

        @Override
        public Path modFilePath(String modId) {
            return null;
        }

        @Override
        public String playerName() {
            return "Tester";
        }

        @Override
        public String playerUuid() {
            return "00000000-0000-0000-0000-000000000000";
        }
    }

    private static final class RecordingBridge implements DlcClientBridge.Handler {
        final List<String> toasts = new ArrayList<>();
        final List<String> chats = new ArrayList<>();
        final List<String> restartDialogs = new ArrayList<>();
        final List<String> reloadDialogs = new ArrayList<>();
        final List<String> openedPages = new ArrayList<>();

        @Override
        public void refreshOpenScreen() {
        }

        @Override
        public boolean syncResourcePacks(boolean triggerReload, String source) {
            return true;
        }

        @Override
        public boolean showToast(String title, String message) {
            toasts.add(title + ":" + message);
            return true;
        }

        @Override
        public boolean sendLocalChat(String message) {
            chats.add(message);
            return true;
        }

        @Override
        public boolean showRestartDialog(String message) {
            restartDialogs.add(message);
            return true;
        }

        @Override
        public boolean showReloadDialog(String message, Runnable onAfterReload) {
            reloadDialogs.add(message);
            return true;
        }

        @Override
        public boolean openScreen(String page) {
            openedPages.add(page);
            return true;
        }
    }
}
