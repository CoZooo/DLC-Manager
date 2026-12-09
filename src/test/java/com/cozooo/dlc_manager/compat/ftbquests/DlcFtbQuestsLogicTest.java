package com.cozooo.dlc_manager.compat.ftbquests;

import com.cozooo.dlc_manager.client.preset.DlcPresetRuntimeState;
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.ApplyModeOption;
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.ClientDlcSnapshot;
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.ExpectedState;
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.PromptStyleOption;
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.RewardAction;
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.RewardExecutionResult;
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.RewardRequest;
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.StatusScope;
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.TargetType;
import com.cozooo.dlc_manager.core.DlcConfig;
import com.cozooo.dlc_manager.core.DlcRuntimeState;
import com.cozooo.dlc_manager.core.DlcStateConfig;
import com.cozooo.dlc_manager.core.control.DlcClientBridge;
import com.cozooo.dlc_manager.core.control.DlcControlEvents;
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
import java.util.Set;
import java.util.UUID;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DlcFtbQuestsLogicTest {
    @TempDir
    Path tempDir;

    private Path gameDir;
    private Path dlcRoot;
    private String prefix;

    @BeforeEach
    void setUp(TestInfo info) throws IOException {
        prefix = info.getTestMethod().map(m -> m.getName() + "-").orElse("ftbq-");
        gameDir = tempDir.resolve("game");
        dlcRoot = gameDir.resolve("DLC");
        Files.createDirectories(dlcRoot.resolve("info"));
        Files.createDirectories(dlcRoot.resolve("preset"));
        Files.createDirectories(gameDir.resolve("mods"));
        Files.createDirectories(gameDir.resolve("resourcepacks"));
        Files.createDirectories(tempDir.resolve("config/dlc_manager"));
        DlcPlatformServices.setProvider(new TestProvider(gameDir, tempDir.resolve("config"), false, false, "00000000-0000-0000-0000-000000000001"));
        DlcConfig.loadClient();
        DlcConfig.setDlcRoot("DLC");
        DlcConfig.setResourcepackRoot("resourcepacks");
        DlcConfig.setDatapackRoot("datapacks");
        DlcConfig.setTaczRoot("tacz");
        DlcConfig.setPresetFuncOn(true);
        DlcStateConfig.load();
        DlcControlService.resetForTest();
        DlcFtbQuestsLogic.clearSnapshots();
    }

    @AfterEach
    void tearDown() {
        DlcFtbQuestsLogic.clearSnapshots();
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
    void integrationGuardsWhenFtbQuestsNotInstalledWithoutClassloadingError() {
        DlcFtbQuestsIntegration.register();
        assertFalse(DlcPlatformServices.isModLoaded("ftbquests"));
    }

    @Test
    void evaluatesDlcAndPresetStatusForActiveEnabledDisabledAndScopes() throws Exception {
        String activePack = prefix + "active-pack";
        String pendingMod = prefix + "pending-mod";
        String disabledPack = prefix + "disabled-pack";
        createResourcePack(activePack, "active-pack.zip", true);
        createModDlc(pendingMod, "pending-mod.jar");
        createResourcePack(disabledPack, "disabled-pack.zip", false);

        String presetActive = prefix + "preset-active";
        String presetPending = prefix + "preset-pending";
        Files.writeString(
            dlcRoot.resolve("preset/" + presetActive + ".dc"),
            """
            [basic]
            id = "%s"

            [DisplayName]
            en_us = "Active Preset Display"

            [dependencies]
            "%s"
            """.formatted(presetActive, activePack)
        );
        Files.writeString(
            dlcRoot.resolve("preset/" + presetPending + ".dc"),
            """
            [basic]
            id = "%s"

            [DisplayName]
            en_us = "Pending Preset Display"

            [dependencies]
            "%s"
            """.formatted(presetPending, pendingMod)
        );

        DlcControlService.refresh();
        DlcClientBridge.register(new RecordingBridge());
        assertTrue(DlcControlService.setEnabledNow(
            List.of(activePack),
            true,
            com.cozooo.dlc_manager.core.control.DlcControlModels.DlcApplyOptions.defaults("test").withPrompt("none")
        ).isOk());
        String activeDlcId = DlcControlService.get(activePack).getId();
        DlcRuntimeState.updateBaseline(activeDlcId, true);
        DlcRuntimeState.clearPendingReload(activeDlcId);

        assertTrue(DlcControlService.applyPreset(
            presetActive,
            true,
            com.cozooo.dlc_manager.core.control.DlcControlModels.DlcApplyOptions.defaults("test").withPrompt("none")
        ).isOk());

        // Enable pendingMod (mod DLCs require restart so enabled=true, active=false)
        RewardExecutionResult enableMod = DlcFtbQuestsLogic.executeRewardLocally(new RewardRequest(
            RewardAction.ENABLE,
            List.of(pendingMod),
            ApplyModeOption.AUTO,
            PromptStyleOption.NONE,
            true,
            true,
            ""
        ));
        assertTrue(enableMod.isOk());

        UUID localPlayer = UUID.fromString("00000000-0000-0000-0000-000000000001");
        assertTrue(DlcFtbQuestsLogic.isLocalClientPlayer(localPlayer, false));
        assertFalse(DlcFtbQuestsLogic.isLocalClientPlayer(localPlayer, true));

        // Local player evaluation covers active, enabled, disabled for DLCs & presets
        assertTrue(DlcFtbQuestsLogic.evaluatePlayerStatus(TargetType.DLC, activePack, ExpectedState.ACTIVE, StatusScope.AUTO, localPlayer, true));
        assertTrue(DlcFtbQuestsLogic.evaluatePlayerStatus(TargetType.DLC, activePack, ExpectedState.ENABLED, StatusScope.AUTO, localPlayer, true));
        assertFalse(DlcFtbQuestsLogic.evaluatePlayerStatus(TargetType.DLC, activePack, ExpectedState.DISABLED, StatusScope.AUTO, localPlayer, true));

        assertFalse(DlcFtbQuestsLogic.evaluatePlayerStatus(TargetType.DLC, pendingMod, ExpectedState.ACTIVE, StatusScope.AUTO, localPlayer, true));
        assertTrue(DlcFtbQuestsLogic.evaluatePlayerStatus(TargetType.DLC, pendingMod, ExpectedState.ENABLED, StatusScope.AUTO, localPlayer, true));
        assertFalse(DlcFtbQuestsLogic.evaluatePlayerStatus(TargetType.DLC, pendingMod, ExpectedState.DISABLED, StatusScope.AUTO, localPlayer, true));

        assertFalse(DlcFtbQuestsLogic.evaluatePlayerStatus(TargetType.DLC, disabledPack, ExpectedState.ENABLED, StatusScope.AUTO, localPlayer, true));
        assertTrue(DlcFtbQuestsLogic.evaluatePlayerStatus(TargetType.DLC, disabledPack, ExpectedState.DISABLED, StatusScope.AUTO, localPlayer, true));

        // Active preset matches by ID, fileName, and displayName
        assertTrue(DlcFtbQuestsLogic.evaluatePlayerStatus(TargetType.PRESET, presetActive, ExpectedState.ACTIVE, StatusScope.AUTO, localPlayer, true));
        assertTrue(DlcFtbQuestsLogic.evaluatePlayerStatus(TargetType.PRESET, "Active Preset Display", ExpectedState.ACTIVE, StatusScope.AUTO, localPlayer, true));
        assertTrue(DlcFtbQuestsLogic.evaluatePlayerStatus(TargetType.PRESET, presetActive + ".dc", ExpectedState.ENABLED, StatusScope.AUTO, localPlayer, true));
        assertTrue(DlcFtbQuestsLogic.evaluatePlayerStatus(TargetType.PRESET, presetPending, ExpectedState.DISABLED, StatusScope.AUTO, localPlayer, true));

        // Remote multiplayer player without snapshot yet: CLIENT fails, SERVER reads server local state
        UUID remotePlayer = UUID.fromString("00000000-0000-0000-0000-000000000099");
        assertFalse(DlcFtbQuestsLogic.evaluatePlayerStatus(TargetType.DLC, activePack, ExpectedState.ACTIVE, StatusScope.CLIENT, remotePlayer, false));
        assertTrue(DlcFtbQuestsLogic.evaluatePlayerStatus(TargetType.DLC, activePack, ExpectedState.ACTIVE, StatusScope.SERVER, remotePlayer, false));

        // Remote player with snapshot: AUTO uses client snapshot first when known on client, and falls back to server for server-only DLCs
        ClientDlcSnapshot remoteSnapshot = new ClientDlcSnapshot(
            Set.of("client/item.zip"),
            Set.of("client_only_dlc", activePack),
            Map.of("client_only_dlc", "client/item.zip", activePack, "DLC/" + prefix + "active-pack.zip"),
            Set.of("client/item.zip"),
            Set.of("client/item.zip"),
            Set.of("client_preset"),
            Map.of("client_preset", "client_preset"),
            Set.of("client_preset"),
            Set.of("client_preset")
        );
        DlcFtbQuestsLogic.updateSnapshot(remotePlayer, remoteSnapshot);

        assertTrue(DlcFtbQuestsLogic.evaluatePlayerStatus(TargetType.DLC, "client_only_dlc", ExpectedState.ACTIVE, StatusScope.CLIENT, remotePlayer, false));
        assertFalse(DlcFtbQuestsLogic.evaluatePlayerStatus(TargetType.DLC, activePack, ExpectedState.ACTIVE, StatusScope.AUTO, remotePlayer, false));
        assertTrue(DlcFtbQuestsLogic.evaluatePlayerStatus(TargetType.DLC, pendingMod, ExpectedState.ENABLED, StatusScope.AUTO, remotePlayer, false));
        assertTrue(DlcFtbQuestsLogic.evaluatePlayerStatus(TargetType.PRESET, "client_preset", ExpectedState.ACTIVE, StatusScope.CLIENT, remotePlayer, false));

        DlcFtbQuestsLogic.removeSnapshot(remotePlayer);
        assertFalse(DlcFtbQuestsLogic.evaluatePlayerStatus(TargetType.DLC, "client_only_dlc", ExpectedState.ACTIVE, StatusScope.CLIENT, remotePlayer, false));

        // Click behavior: open DLC UI only when enabled AND not already satisfied on the local client
        assertFalse(DlcFtbQuestsLogic.shouldOpenUiOnTaskClick(TargetType.DLC, disabledPack, ExpectedState.ACTIVE, StatusScope.AUTO, false, true));
        assertFalse(DlcFtbQuestsLogic.shouldOpenUiOnTaskClick(TargetType.DLC, activePack, ExpectedState.ACTIVE, StatusScope.AUTO, true, true));
        assertTrue(DlcFtbQuestsLogic.shouldOpenUiOnTaskClick(TargetType.DLC, disabledPack, ExpectedState.ACTIVE, StatusScope.AUTO, true, true));
        assertFalse(DlcFtbQuestsLogic.shouldOpenUiOnTaskClick(TargetType.DLC, disabledPack, ExpectedState.ACTIVE, StatusScope.SERVER, true, false));
        assertTrue(DlcFtbQuestsLogic.shouldOpenUiOnTaskClick(TargetType.DLC, disabledPack, ExpectedState.ACTIVE, StatusScope.SERVER, true, true));
    }

    @Test
    void rewardActionsSupportTogglePresetsPromptsUiAndErrorReporting() throws Exception {
        String packA = prefix + "alpha";
        String packB = prefix + "beta";
        createResourcePack(packA, "alpha.zip", false);
        createResourcePack(packB, "beta.zip", false);
        String presetId = prefix + "bundle";
        Files.writeString(
            dlcRoot.resolve("preset/" + presetId + ".dc"),
            """
            [basic]
            id = "%s"

            [dependencies]
            "%s"
            "%s"
            """.formatted(presetId, packA, packB)
        );
        DlcControlService.refresh();

        RecordingBridge bridge = new RecordingBridge();
        DlcClientBridge.register(bridge);

        RewardExecutionResult enablePreset = DlcFtbQuestsLogic.executeRewardLocally(new RewardRequest(
            RewardAction.ENABLE_PRESET,
            List.of(presetId),
            ApplyModeOption.RELOAD,
            PromptStyleOption.NONE,
            true,
            true,
            ""
        ));
        assertTrue(enablePreset.isOk());
        assertTrue(DlcControlService.isPresetEnabled(presetId));
        assertTrue(DlcControlService.isEnabled(packA));
        assertTrue(DlcControlService.isEnabled(packB));

        RewardExecutionResult togglePreset = DlcFtbQuestsLogic.executeRewardLocally(new RewardRequest(
            RewardAction.TOGGLE_PRESET,
            List.of(presetId),
            ApplyModeOption.RELOAD,
            PromptStyleOption.NONE,
            true,
            true,
            ""
        ));
        assertTrue(togglePreset.isOk());
        assertFalse(DlcControlService.isPresetEnabled(presetId));

        RewardExecutionResult toggleDlc = DlcFtbQuestsLogic.executeRewardLocally(new RewardRequest(
            RewardAction.TOGGLE,
            List.of(" " + packA + " "),
            ApplyModeOption.AUTO,
            PromptStyleOption.NONE,
            true,
            true,
            ""
        ));
        assertTrue(toggleDlc.isOk());
        assertTrue(DlcControlService.isEnabled(packA));

        assertTrue(DlcFtbQuestsLogic.executeRewardLocally(new RewardRequest(
            RewardAction.PROMPT_RESTART,
            List.of(),
            ApplyModeOption.AUTO,
            PromptStyleOption.DIALOG,
            true,
            true,
            "Please restart client"
        )).isOk());
        assertEquals(List.of("Please restart client"), bridge.restartDialogs);

        assertTrue(DlcFtbQuestsLogic.executeRewardLocally(new RewardRequest(
            RewardAction.PROMPT_RELOAD,
            List.of(),
            ApplyModeOption.AUTO,
            PromptStyleOption.DIALOG,
            true,
            true,
            "Reload now?"
        )).isOk());
        assertEquals(List.of("Reload now?"), bridge.reloadDialogs);

        assertTrue(DlcFtbQuestsLogic.executeRewardLocally(new RewardRequest(
            RewardAction.OPEN_UI,
            List.of("presets"),
            ApplyModeOption.AUTO,
            PromptStyleOption.NONE,
            true,
            true,
            ""
        )).isOk());
        assertEquals(List.of("presets"), bridge.openedPages);

        RewardExecutionResult missingTarget = DlcFtbQuestsLogic.executeRewardLocally(new RewardRequest(
            RewardAction.ENABLE,
            List.of("nonexistent-dlc"),
            ApplyModeOption.AUTO,
            PromptStyleOption.NONE,
            true,
            true,
            ""
        ));
        assertFalse(missingTarget.isOk());
        assertEquals("unknown_target", missingTarget.getCode());
    }

    @Test
    void packagedJarShipsFtbQuestsClassesWithoutRequiringFtbDependencies() throws Exception {
        try (JarFile jar = artifact()) {
            for (String entry : List.of(
                "com/cozooo/dlc_manager/compat/ftbquests/DlcFtbQuestsLogic.class",
                "com/cozooo/dlc_manager/compat/ftbquests/DlcFtbQuestsNetwork.class",
                "com/cozooo/dlc_manager/compat/ftbquests/DlcFtbQuestsClientNetwork.class",
                "com/cozooo/dlc_manager/compat/ftbquests/DlcFtbQuestsIntegration.class",
                "com/cozooo/dlc_manager/compat/ftbquests/DlcFtbQuestsCompat.class",
                "com/cozooo/dlc_manager/compat/ftbquests/DlcStatusTask.class",
                "com/cozooo/dlc_manager/compat/ftbquests/DlcControlReward.class"
            )) {
                assertNotNull(jar.getJarEntry(entry), "Missing FTB Quests class in jar: " + entry);
            }

            String loader = System.getProperty("dlc_manager.test.loader");
            if ("fabric".equals(loader)) {
                var json = JsonParser.parseString(read(jar, "fabric.mod.json")).getAsJsonObject();
                var depends = json.getAsJsonObject("depends");
                assertFalse(depends != null && (depends.has("ftbquests") || depends.has("ftblibrary")));
            } else if ("neoforge".equals(loader)) {
                String toml = read(jar, "META-INF/neoforge.mods.toml");
                assertFalse(toml.contains("modId=\"ftbquests\"") || toml.contains("modId = \"ftbquests\""));
                assertFalse(toml.contains("modId=\"ftblibrary\"") || toml.contains("modId = \"ftblibrary\""));
            } else {
                String toml = read(jar, "META-INF/mods.toml");
                assertFalse(toml.contains("modId=\"ftbquests\"") || toml.contains("modId = \"ftbquests\""));
                assertFalse(toml.contains("modId=\"ftblibrary\"") || toml.contains("modId = \"ftblibrary\""));
            }
        }
    }

    @Test
    void packagedControlRewardIncludesVoidClaimCompatBridge() throws Exception {
        try (JarFile jar = artifact()) {
            var entry = jar.getJarEntry("com/cozooo/dlc_manager/compat/ftbquests/DlcControlReward.class");
            assertNotNull(entry);
            byte[] bytes;
            try (InputStream input = jar.getInputStream(entry)) {
                bytes = input.readAllBytes();
            }
            List<String> claimDescriptors = new ArrayList<>();
            new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                    if ("claim".equals(name)) {
                        claimDescriptors.add(descriptor);
                    }
                    return null;
                }
            }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);

            assertTrue(
                claimDescriptors.stream().anyMatch(d -> d.startsWith("(L") && d.endsWith(";Z)V")),
                "Missing void claim bridge method on DlcControlReward: " + claimDescriptors
            );
            for (String descriptor : claimDescriptors) {
                if (descriptor.startsWith("(L") && descriptor.endsWith(";Z)Z")) {
                    String matchingVoid = descriptor.substring(0, descriptor.length() - 1) + "V";
                    assertTrue(
                        claimDescriptors.contains(matchingVoid),
                        "Missing matching void claim bridge for " + descriptor + " in " + claimDescriptors
                    );
                }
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

    private void createModDlc(String identifier, String jarSuffix) throws IOException {
        String fileName = prefix + jarSuffix;
        Files.writeString(dlcRoot.resolve(fileName), "jar-bytes");
        Files.writeString(
            dlcRoot.resolve("info/" + identifier + ".dc"),
            "[basic]\nidentifier = \"" + identifier + "\"\nsource = \"" + fileName + "\"\ntype = \"mod\"\n"
        );
    }

    private void createResourcePack(String identifier, String zipSuffix, boolean preEnabled) throws IOException {
        String fileName = prefix + zipSuffix;
        Path sourceZip = dlcRoot.resolve(fileName);
        writeZip(sourceZip);
        if (preEnabled) {
            writeZip(gameDir.resolve("resourcepacks/" + fileName));
        }
        Files.writeString(
            dlcRoot.resolve("info/" + identifier + ".dc"),
            "[basic]\nidentifier = \"" + identifier + "\"\nsource = \"" + fileName + "\"\ntype = \"resourcepack\"\nmode = \"name\"\n"
        );
    }

    private static void writeZip(Path path) throws IOException {
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(path))) {
            zos.putNextEntry(new ZipEntry("pack.mcmeta"));
            zos.write("{\"pack\":{\"pack_format\":15,\"description\":\"test\"}}".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("assets/test/lang/en_us.json"));
            zos.write("{}".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
    }

    private record TestProvider(Path gameDir, Path configDir, boolean ftbLoaded, boolean dedicatedServer, String playerUuid)
        implements DlcPlatformServices.Provider {
        @Override
        public Path configDir() {
            return configDir;
        }

        @Override
        public boolean isModLoaded(String modId) {
            return ftbLoaded && "ftbquests".equals(modId);
        }

        @Override
        public boolean isDedicatedServer() {
            return dedicatedServer;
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
    }

    private static final class RecordingBridge implements DlcClientBridge.Handler {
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
            return true;
        }

        @Override
        public boolean sendLocalChat(String message) {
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
