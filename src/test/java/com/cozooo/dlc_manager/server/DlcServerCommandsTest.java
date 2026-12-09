package com.cozooo.dlc_manager.server;

import com.cozooo.dlc_manager.client.preset.DlcPresetRuntimeState;
import com.cozooo.dlc_manager.core.DlcConfig;
import com.cozooo.dlc_manager.core.DlcRuntimeState;
import com.cozooo.dlc_manager.core.DlcStateConfig;
import com.cozooo.dlc_manager.core.control.DlcClientBridge;
import com.cozooo.dlc_manager.core.control.DlcControlEvents;
import com.cozooo.dlc_manager.core.control.DlcControlService;
import com.cozooo.dlc_manager.platform.DlcPlatformServices;
import com.cozooo.dlc_manager.platform.DlcTextCompat;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.tree.CommandNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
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

class DlcServerCommandsTest {
    @TempDir
    Path tempDir;

    private Path gameDir;
    private Path dlcRoot;
    private String prefix;

    @BeforeEach
    void setUp(TestInfo info) throws IOException {
        prefix = info.getTestMethod().map(m -> m.getName() + "-").orElse("cmd-");
        gameDir = tempDir.resolve("game");
        dlcRoot = gameDir.resolve("DLC");
        Files.createDirectories(dlcRoot.resolve("info"));
        Files.createDirectories(dlcRoot.resolve("preset"));
        Files.createDirectories(tempDir.resolve("config/dlc_manager"));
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
    void registersKubeJsSubtreeOnlyWhenKubeJsIsLoaded() {
        DlcPlatformServices.setProvider(new LocalProvider(gameDir, tempDir.resolve("config"), false));
        CommandDispatcher<CommandSourceStack> withoutKubeJs = new CommandDispatcher<>();
        DlcServerCommands.register(withoutKubeJs);

        CommandNode<CommandSourceStack> dlcRootNode = withoutKubeJs.getRoot().getChild("dlcmanager");
        assertNotNull(dlcRootNode);
        for (String sub : List.of("help", "status", "version", "pending", "list", "info", "check", "enable", "disable", "toggle", "stage", "apply", "preset", "reload", "refresh", "notify", "server")) {
            assertNotNull(dlcRootNode.getChild(sub), "Missing /dlcmanager " + sub);
        }
        assertNull(withoutKubeJs.getRoot().getChild("kubejs"));
        assertNull(withoutKubeJs.getRoot().getChild("kjs"));

        DlcPlatformServices.setProvider(new LocalProvider(gameDir, tempDir.resolve("config"), true));
        CommandDispatcher<CommandSourceStack> withKubeJs = new CommandDispatcher<>();
        DlcServerCommands.register(withKubeJs);

        CommandNode<CommandSourceStack> kubeJsNode = withKubeJs.getRoot().getChild("kubejs");
        assertNotNull(kubeJsNode);
        assertNotNull(kubeJsNode.getChild("dlc"));
        assertNotNull(kubeJsNode.getChild("dlc").getChild("enable"));
        //? if >=26.1 {
        /*CommandNode<CommandSourceStack> kjsNode = withKubeJs.getRoot().getChild("kjs");
        assertNotNull(kjsNode);
        assertNotNull(kjsNode.getChild("dlc"));
        *///?} else {
        assertNull(withKubeJs.getRoot().getChild("kjs"));
        //?}
    }

    @Test
    void executesCommandsAndCheckReturnsEnabledStateCode() throws Exception {
        DlcPlatformServices.setProvider(new LocalProvider(gameDir, tempDir.resolve("config"), true));
        DlcConfig.loadClient();
        DlcConfig.setDlcRoot("DLC");
        DlcConfig.setResourcepackRoot("resourcepacks");
        DlcConfig.setDatapackRoot("datapacks");
        DlcConfig.setTaczRoot("tacz");
        DlcStateConfig.load();
        DlcControlService.resetForTest();

        String packId = prefix + "pack";
        String zipName = prefix + "pack.zip";
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(dlcRoot.resolve(zipName)))) {
            zos.putNextEntry(new ZipEntry("pack.mcmeta"));
            zos.write("{\"pack\":{\"pack_format\":15,\"description\":\"test\"}}".getBytes());
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("assets/test/lang/en_us.json"));
            zos.write("{}".getBytes());
            zos.closeEntry();
        }
        Files.writeString(
            dlcRoot.resolve("info/" + packId + ".dc"),
            "[basic]\nidentifier = \"" + packId + "\"\nsource = \"" + zipName + "\"\ntype = \"resourcepack\"\n"
        );

        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        DlcServerCommands.register(dispatcher);

        List<String> output = new ArrayList<>();
        CommandSourceStack source = createSource(output);

        assertEquals(0, dispatcher.execute("dlcmanager check " + packId, source));
        assertEquals(1, dispatcher.execute("kubejs dlc enable " + packId + " auto", source));
        assertEquals(1, dispatcher.execute("dlcmanager check " + packId, source));
        assertTrue(DlcControlService.isEnabled(packId));

        assertEquals(1, dispatcher.execute("dlcmanager stage disable " + packId, source));
        assertFalse(DlcControlService.isEnabled(packId));
        assertEquals(1, dispatcher.execute("dlcmanager stage discard", source));
        assertTrue(DlcControlService.isEnabled(packId));

        assertEquals(1, dispatcher.execute("dlcmanager toggle " + packId, source));
        assertFalse(DlcControlService.isEnabled(packId));
        assertFalse(output.isEmpty());
    }

    private static CommandSourceStack createSource(List<String> output) {
        CommandSource recorder = new CommandSource() {
            //? if >=1.19.2 {
            @Override
            public void sendSystemMessage(Component component) {
                output.add(component.getString());
            }
            //?} else {
            /*@Override
            public void sendMessage(Component component, java.util.UUID senderUuid) {
                output.add(component.getString());
            }
            *///?}

            @Override
            public boolean acceptsSuccess() {
                return true;
            }

            @Override
            public boolean acceptsFailure() {
                return true;
            }

            @Override
            public boolean shouldInformAdmins() {
                return false;
            }
        };
        return new CommandSourceStack(
            recorder,
            Vec3.ZERO,
            Vec2.ZERO,
            null,
            //? if >=26.1 {
            /*net.minecraft.server.permissions.PermissionSet.ALL_PERMISSIONS,
            *///?} else {
            2,
            //?}
            "Tester",
            DlcTextCompat.literal("Tester"),
            null,
            null
        );
    }

    private record LocalProvider(Path gameDir, Path configDir, boolean kubeJsLoaded)
        implements DlcPlatformServices.Provider {
        @Override
        public Path configDir() {
            return configDir;
        }

        @Override
        public boolean isModLoaded(String modId) {
            return kubeJsLoaded && "kubejs".equals(modId);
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
}
