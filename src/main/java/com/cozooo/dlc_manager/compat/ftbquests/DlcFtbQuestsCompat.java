package com.cozooo.dlc_manager.compat.ftbquests;

import com.cozooo.dlc_manager.DlcManager;
import com.cozooo.dlc_manager.world.DlcWorldSync;
import com.mojang.logging.LogUtils;
import dev.architectury.event.events.common.PlayerEvent;
import dev.architectury.hooks.level.entity.PlayerHooks;
import dev.ftb.mods.ftblibrary.icon.Icons;
import dev.ftb.mods.ftbquests.quest.Quest;
import dev.ftb.mods.ftbquests.quest.ServerQuestFile;
import dev.ftb.mods.ftbquests.quest.TeamData;
import dev.ftb.mods.ftbquests.quest.reward.RewardType;
import dev.ftb.mods.ftbquests.quest.reward.RewardTypes;
import dev.ftb.mods.ftbquests.quest.task.Task;
import dev.ftb.mods.ftbquests.quest.task.TaskType;
import dev.ftb.mods.ftbquests.quest.task.TaskTypes;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;

public final class DlcFtbQuestsCompat {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final AtomicBoolean REGISTERED = new AtomicBoolean(false);
    private static final AtomicBoolean USE_OPTIONAL_TEAM_DATA = new AtomicBoolean(true);
    private static final AtomicBoolean WITH_PLAYER_CONTEXT_SUPPORTED = new AtomicBoolean(true);

    public static TaskType DLC_STATUS_TASK;
    public static RewardType DLC_CONTROL_REWARD;

    private DlcFtbQuestsCompat() {
    }

    //? if >=26.1 {
    /*private static net.minecraft.resources.Identifier createId(String path) {
        return net.minecraft.resources.Identifier.fromNamespaceAndPath(DlcManager.MOD_ID, path);
    }
    *///?} elif >=1.21.1 {
    /*private static net.minecraft.resources.ResourceLocation createId(String path) {
        return net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(DlcManager.MOD_ID, path);
    }
    *///?} else {
    private static net.minecraft.resources.ResourceLocation createId(String path) {
        return new net.minecraft.resources.ResourceLocation(DlcManager.MOD_ID, path);
    }
    //?}

    public static void register() {
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        synchronized (TaskTypes.TYPES) {
            try {
                DLC_STATUS_TASK = TaskTypes.register(
                    createId("dlc_status"),
                    DlcStatusTask::new,
                    () -> Icons.SETTINGS
                );
            } catch (Throwable error) {
                LOGGER.warn("[dlc-manager] Failed to register optional FTB Quests DLC Status task type", error);
            }
        }
        synchronized (RewardTypes.TYPES) {
            try {
                DLC_CONTROL_REWARD = RewardTypes.register(
                    createId("dlc_control"),
                    DlcControlReward::new,
                    () -> Icons.CONTROLLER
                );
            } catch (Throwable error) {
                LOGGER.warn("[dlc-manager] Failed to register optional FTB Quests DLC Control reward type", error);
            }
        }
        DlcFtbQuestsNetwork.setOnSnapshotReceived(DlcFtbQuestsCompat::checkTasks);
        DlcFtbQuestsNetwork.setOnServerDlcChanged(() -> checkAllOnlinePlayers(DlcWorldSync.currentServer()));
        PlayerEvent.PLAYER_JOIN.register(DlcFtbQuestsCompat::checkTasks);
    }

    public static void checkTasks(ServerPlayer player) {
        if (player == null || PlayerHooks.isFake(player)) {
            return;
        }
        try {
            //? if >=26.1 {
            /*ServerQuestFile.ifExists(instance -> checkTasksForFile(instance, player));
            *///?} else {
            if (ServerQuestFile.INSTANCE != null) {
                checkTasksForFile(ServerQuestFile.INSTANCE, player);
            }
            //?}
        } catch (Throwable error) {
            LOGGER.warn("[dlc-manager] Failed to evaluate FTB Quests DLC status tasks", error);
        }
    }

    private static void checkTasksForFile(ServerQuestFile file, ServerPlayer player) {
        TeamData data = resolveTeamData(file, player);
        if (data == null || data.isLocked()) {
            return;
        }
        runWithPlayerContext(file, player, () -> {
            for (Task task : file.getAllTasks()) {
                if (task instanceof DlcStatusTask statusTask) {
                    //? if <1.20.1 {
                    /*Quest quest = statusTask.quest;
                    *///?} else {
                    Quest quest = statusTask.getQuest();
                    //?}
                    if (quest != null && data.canStartTasks(quest)) {
                        statusTask.submitTask(data, player);
                    }
                }
            }
        });
    }

    //? if <1.20.1 {
    /*private static TeamData resolveTeamData(ServerQuestFile file, ServerPlayer player) {
        return file.getData(player);
    }

    private static void runWithPlayerContext(ServerQuestFile file, ServerPlayer player, Runnable action) {
        if (WITH_PLAYER_CONTEXT_SUPPORTED.get()) {
            try {
                file.withPlayerContext(player, action);
                return;
            } catch (NoSuchMethodError ignored) {
                WITH_PLAYER_CONTEXT_SUPPORTED.set(false);
            }
        }
        action.run();
    }
    *///?} elif >=1.20.1 && <1.21.1 {
    private static TeamData resolveTeamData(ServerQuestFile file, ServerPlayer player) {
        return file.getOrCreateTeamData(player);
    }

    private static void runWithPlayerContext(ServerQuestFile file, ServerPlayer player, Runnable action) {
        file.withPlayerContext(player, action);
    }
    //?} elif >=1.21.1 && <26.1 {
    /*private static TeamData resolveTeamData(ServerQuestFile file, ServerPlayer player) {
        if (USE_OPTIONAL_TEAM_DATA.get()) {
            try {
                return file.getTeamData(player).orElse(null);
            } catch (NoSuchMethodError ignored) {
                USE_OPTIONAL_TEAM_DATA.set(false);
            }
        }
        return file.getOrCreateTeamData(player);
    }

    private static void runWithPlayerContext(ServerQuestFile file, ServerPlayer player, Runnable action) {
        file.withPlayerContext(player, action);
    }
    *///?} else {
    /*private static TeamData resolveTeamData(ServerQuestFile file, ServerPlayer player) {
        return file.getTeamData(player).orElse(null);
    }

    private static void runWithPlayerContext(ServerQuestFile file, ServerPlayer player, Runnable action) {
        file.withPlayerContext(player, action);
    }
    *///?}

    public static void checkAllOnlinePlayers(MinecraftServer server) {
        if (server == null) {
            return;
        }
        server.execute(() -> {
            if (server.getPlayerList() == null) {
                return;
            }
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                checkTasks(player);
            }
        });
    }
}
