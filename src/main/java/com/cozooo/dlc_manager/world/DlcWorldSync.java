package com.cozooo.dlc_manager.world;

import com.cozooo.dlc_manager.bootstrap.DlcStartupRequirements;
import com.cozooo.dlc_manager.platform.DlcPlatformServices;
import com.cozooo.dlc_manager.core.DlcItem;
import com.cozooo.dlc_manager.core.DlcConfig;
import com.cozooo.dlc_manager.core.DlcRuntimeState;
import com.cozooo.dlc_manager.core.DlcScanner;
import com.cozooo.dlc_manager.core.DlcType;
import com.cozooo.dlc_manager.core.control.DlcControlEvents;
import com.cozooo.dlc_manager.server.DlcServerApi;
import com.cozooo.dlc_manager.server.DlcServerDownloadService;
import com.cozooo.dlc_manager.server.DlcServerService;
import com.cozooo.dlc_manager.server.DlcServerUpdateNotifier;
import com.mojang.logging.LogUtils;
import dev.architectury.event.events.common.LifecycleEvent;
import dev.architectury.event.events.common.PlayerEvent;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.repository.PackRepository;
//? if >=26.1 {
/*import net.minecraft.server.permissions.Permissions;
*///?}
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class DlcWorldSync {
    private static final org.slf4j.Logger LOGGER = LogUtils.getLogger();
    private static volatile MinecraftServer activeServer;

    private DlcWorldSync() {
    }

    public static MinecraftServer currentServer() {
        return activeServer;
    }

    public static void register() {
        LifecycleEvent.SERVER_STARTED.register(server -> {
            activeServer = server;
            applyDatapacks(server);
            if (server.isDedicatedServer()) {
                DlcConfig.loadServer();
                DlcServerService.updateServerStatus(server);
                DlcServerApi.start(server);
                if (!DlcStartupRequirements.usesEarlyInstallation()) startServerRequiredDownload(server);
            }
        });
        LifecycleEvent.SERVER_STOPPING.register(server -> {
            if (activeServer == server) {
                activeServer = null;
            }
            DlcServerApi.stop();
        });
        PlayerEvent.PLAYER_JOIN.register(DlcServerUpdateNotifier::onPlayerJoin);
    }

    private static void startServerRequiredDownload(MinecraftServer server) {
        new Thread(() -> {
            boolean didWork = false;
            for (Path root : DlcConfig.getDlcRoots()) {
                DlcServerDownloadService.DownloadResult result = DlcServerDownloadService.downloadAndApplyRequired(root);
                if (result == null || !result.success) {
                    LOGGER.error("[dlc-manager] required resources could not be installed; stopping server: {}", result == null ? "no result" : result.error);
                    server.halt(false);
                    return;
                }
                didWork |= result.didWork();
            }
            if (didWork) {
                LOGGER.info("[dlc-manager] server required download applied, restarting server");
                server.halt(false);
            }
        }, "dlc-manager-server-required").start();
    }

    private static void applyDatapacks(MinecraftServer server) {
        syncDatapacks(server, false, "startup");
    }

    public static boolean syncDatapacks(MinecraftServer server, boolean triggerReload, String source) {
        if (server == null) {
            return false;
        }
        Map<DlcType, List<DlcItem>> grouped = new DlcScanner().scan();
        List<DlcItem> dataPacks = grouped.get(DlcType.DATA_PACK);
        if (!triggerReload && (dataPacks == null || dataPacks.isEmpty())) {
            return false;
        }

        Path worldRoot = server.getWorldPath(LevelResource.ROOT);
        Path datapacksDir = worldRoot.resolve("datapacks");
        try {
            Files.createDirectories(datapacksDir);
        } catch (IOException ignored) {
            return false;
        }

        if (dataPacks != null && !dataPacks.isEmpty()) {
            for (DlcItem item : dataPacks) {
                if (item == null || item.getSourcePath() == null) {
                    continue;
                }
                Path target = datapacksDir.resolve(item.getSourcePath().getFileName().toString());
                try {
                    if (item.isEnabled()) {
                        copyRecursive(item.getSourcePath(), target);
                    } else {
                        deleteRecursive(target);
                    }
                } catch (IOException ignored) {
                }
            }

            updateLevelDat(worldRoot, dataPacks);
        }

        if (!triggerReload) {
            return dataPacks != null && !dataPacks.isEmpty();
        }

        String eventSource = source == null || source.isBlank() ? "api" : source;
        List<DlcItem> snapshot = dataPacks == null ? List.of() : List.copyOf(dataPacks);
        server.execute(() -> {
            try {
                PackRepository repo = server.getPackRepository();
                repo.reload();
                Set<String> selected = new LinkedHashSet<>(repo.getSelectedIds());
                for (DlcItem item : snapshot) {
                    if (item == null || item.getSourcePath() == null) {
                        continue;
                    }
                    String packId = "file/" + item.getSourcePath().getFileName().toString();
                    if (item.isEnabled()) {
                        if (repo.getPack(packId) != null) {
                            selected.add(packId);
                        }
                    } else {
                        selected.remove(packId);
                    }
                }
                repo.setSelected(selected);
                DlcControlEvents.fireReloadTriggered("data_pack", "start", eventSource);
                server.reloadResources(selected).whenComplete((ignored, error) -> {
                    for (DlcItem item : snapshot) {
                        if (item != null && item.getId() != null) {
                            DlcRuntimeState.updateBaseline(item.getId(), item.isEnabled());
                            DlcRuntimeState.clearPendingReload(item.getId());
                        }
                    }
                    DlcControlEvents.fireReloadTriggered("data_pack", "done", eventSource);
                });
            } catch (Throwable error) {
                LOGGER.warn("[dlc-manager] failed to reload server data packs", error);
            }
        });
        return true;
    }

    public static boolean broadcastSystemMessage(MinecraftServer server, Component message, boolean opOnly) {
        if (server == null || message == null) {
            return false;
        }
        server.execute(() -> {
            try {
                sendServerMessage(server, message);
                if (server.getPlayerList() == null) {
                    return;
                }
                for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                    if (player == null) {
                        continue;
                    }
                    if (!opOnly || hasOperatorPermission(player)) {
                        sendPlayerMessage(player, message);
                    }
                }
            } catch (Throwable error) {
                LOGGER.debug("[dlc-manager] failed to broadcast system message", error);
            }
        });
        return true;
    }

    private static boolean hasOperatorPermission(ServerPlayer player) {
        //? if >=26.1 {
        /*return player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
        *///?} else {
        return player.hasPermissions(2);
        //?}
    }

    private static void sendServerMessage(MinecraftServer server, Component message) {
        //? if >=1.19.2 {
        server.sendSystemMessage(message);
        //?} else {
        /*server.sendMessage(message, net.minecraft.Util.NIL_UUID);
        *///?}
    }

    private static void sendPlayerMessage(ServerPlayer player, Component message) {
        //? if >=1.19.2 {
        player.sendSystemMessage(message);
        //?} else {
        /*player.sendMessage(message, net.minecraft.Util.NIL_UUID);
        *///?}
    }

    private static void updateLevelDat(Path worldRoot, List<DlcItem> dataPacks) {
        //? if >=26.1 {
        //if (DlcPlatformServices.mcVersion().startsWith("26.1")) return;
        //?} else {
        Path levelDat = worldRoot.resolve("level.dat");
        if (!Files.exists(levelDat)) {
            return;
        }

        try {
            CompoundTag root = DlcNbtCompat.readCompressed(levelDat);
            CompoundTag data = root.getCompound("Data");
            CompoundTag dataPacksTag = data.getCompound("DataPacks");
            ListTag enabled = dataPacksTag.getList("Enabled", 8);
            ListTag disabled = dataPacksTag.getList("Disabled", 8);

            Set<String> enabledSet = new HashSet<>();
            for (int i = 0; i < enabled.size(); i++) {
                enabledSet.add(enabled.getString(i));
            }
            Set<String> disabledSet = new HashSet<>();
            for (int i = 0; i < disabled.size(); i++) {
                disabledSet.add(disabled.getString(i));
            }

            for (DlcItem item : dataPacks) {
                String packId = "file/" + item.getSourcePath().getFileName().toString();
                if (item.isEnabled()) {
                    enabledSet.add(packId);
                    disabledSet.remove(packId);
                } else {
                    enabledSet.remove(packId);
                    disabledSet.add(packId);
                }
            }

            ListTag newEnabled = new ListTag();
            for (String entry : enabledSet) {
                newEnabled.add(StringTag.valueOf(entry));
            }
            ListTag newDisabled = new ListTag();
            for (String entry : disabledSet) {
                newDisabled.add(StringTag.valueOf(entry));
            }

            dataPacksTag.put("Enabled", newEnabled);
            dataPacksTag.put("Disabled", newDisabled);
            data.put("DataPacks", dataPacksTag);
            root.put("Data", data);

            DlcNbtCompat.writeCompressed(root, levelDat);
        } catch (IOException ignored) {
        }
        //?}
    }

    private static void copyRecursive(Path source, Path target) throws IOException {
        if (Files.isDirectory(source)) {
            Files.walkFileTree(source, new java.nio.file.SimpleFileVisitor<>() {
                @Override
                public java.nio.file.FileVisitResult preVisitDirectory(Path dir, java.nio.file.attribute.BasicFileAttributes attrs) throws IOException {
                    Path relative = source.relativize(dir);
                    Files.createDirectories(target.resolve(relative));
                    return java.nio.file.FileVisitResult.CONTINUE;
                }

                @Override
                public java.nio.file.FileVisitResult visitFile(Path file, java.nio.file.attribute.BasicFileAttributes attrs) throws IOException {
                    Path relative = source.relativize(file);
                    Files.copy(file, target.resolve(relative), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    return java.nio.file.FileVisitResult.CONTINUE;
                }
            });
        } else {
            Files.copy(source, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void deleteRecursive(Path path) throws IOException {
        if (!Files.exists(path)) {
            return;
        }
        Files.walkFileTree(path, new java.nio.file.SimpleFileVisitor<>() {
            @Override
            public java.nio.file.FileVisitResult visitFile(Path file, java.nio.file.attribute.BasicFileAttributes attrs) throws IOException {
                Files.deleteIfExists(file);
                return java.nio.file.FileVisitResult.CONTINUE;
            }

            @Override
            public java.nio.file.FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                Files.deleteIfExists(dir);
                return java.nio.file.FileVisitResult.CONTINUE;
            }
        });
    }
}
