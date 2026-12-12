package com.cozooo.dlc_manager.compat.ftbquests

import com.cozooo.dlc_manager.DlcManager
import com.cozooo.dlc_manager.world.DlcWorldSync
import com.mojang.logging.LogUtils
import dev.architectury.event.events.common.PlayerEvent
import dev.architectury.hooks.level.entity.PlayerHooks
import dev.ftb.mods.ftblibrary.icon.Icons
import dev.ftb.mods.ftbquests.quest.ServerQuestFile
import dev.ftb.mods.ftbquests.quest.TeamData
import dev.ftb.mods.ftbquests.quest.reward.RewardType
import dev.ftb.mods.ftbquests.quest.reward.RewardTypes
import dev.ftb.mods.ftbquests.quest.task.TaskType
import dev.ftb.mods.ftbquests.quest.task.TaskTypes
import java.util.concurrent.atomic.AtomicBoolean
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer

object DlcFtbQuestsCompat {
    private val LOGGER = LogUtils.getLogger()
    private val REGISTERED = AtomicBoolean(false)
    private val USE_OPTIONAL_TEAM_DATA = AtomicBoolean(true)
    private val WITH_PLAYER_CONTEXT_SUPPORTED = AtomicBoolean(true)

    @JvmField
    var DLC_STATUS_TASK: TaskType? = null

    @JvmField
    var DLC_CONTROL_REWARD: RewardType? = null

    //? if >=26.1 {
    /*private fun createId(path: String): net.minecraft.resources.Identifier =
        net.minecraft.resources.Identifier.fromNamespaceAndPath(DlcManager.MOD_ID, path)
    *///?} elif >=1.21.1 {
    /*private fun createId(path: String): net.minecraft.resources.ResourceLocation =
        net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(DlcManager.MOD_ID, path)
    *///?} else {
    private fun createId(path: String): net.minecraft.resources.ResourceLocation =
        net.minecraft.resources.ResourceLocation(DlcManager.MOD_ID, path)
    //?}

    @JvmStatic
    fun dlcStatusTask(): TaskType =
        DLC_STATUS_TASK ?: error("DLC Status task type is not registered")

    @JvmStatic
    fun dlcControlReward(): RewardType =
        DLC_CONTROL_REWARD ?: error("DLC Control reward type is not registered")

    @JvmStatic
    fun register() {
        if (!REGISTERED.compareAndSet(false, true)) {
            return
        }
        synchronized(TaskTypes.TYPES) {
            try {
                DLC_STATUS_TASK = TaskTypes.register(
                    createId("dlc_status"),
                    //? if <1.20.1 {
                    /*{ quest -> DlcStatusTask(quest) },
                    *///?} else {
                    { id, quest -> DlcStatusTask(id, quest) },
                    //?}
                    { Icons.SETTINGS },
                )
            } catch (error: Throwable) {
                LOGGER.warn("[dlc-manager] Failed to register optional FTB Quests DLC Status task type", error)
            }
        }
        synchronized(RewardTypes.TYPES) {
            try {
                DLC_CONTROL_REWARD = RewardTypes.register(
                    createId("dlc_control"),
                    //? if <1.20.1 {
                    /*{ quest -> DlcControlReward(quest) },
                    *///?} else {
                    { id, quest -> DlcControlReward(id, quest) },
                    //?}
                    { Icons.CONTROLLER },
                )
            } catch (error: Throwable) {
                LOGGER.warn("[dlc-manager] Failed to register optional FTB Quests DLC Control reward type", error)
            }
        }
        DlcFtbQuestsNetwork.setOnSnapshotReceived { player -> checkTasks(player) }
        DlcFtbQuestsNetwork.setOnServerDlcChanged { checkAllOnlinePlayers(DlcWorldSync.currentServer()) }
        PlayerEvent.PLAYER_JOIN.register { player -> checkTasks(player) }
    }

    @JvmStatic
    fun checkTasks(player: ServerPlayer?) {
        if (player == null || PlayerHooks.isFake(player)) {
            return
        }
        try {
            //? if >=26.1 {
            /*ServerQuestFile.ifExists { instance -> checkTasksForFile(instance, player) }
            *///?} else {
            val serverFile = ServerQuestFile.INSTANCE ?: return
            checkTasksForFile(serverFile, player)
            //?}
        } catch (error: Throwable) {
            LOGGER.warn("[dlc-manager] Failed to evaluate FTB Quests DLC status tasks", error)
        }
    }

    private fun checkTasksForFile(file: ServerQuestFile, player: ServerPlayer) {
        val data = resolveTeamData(file, player)
        if (data == null || data.isLocked()) {
            return
        }
        runWithPlayerContext(file, player) {
            for (task in file.getAllTasks()) {
                if (task is DlcStatusTask) {
                    val quest = try {
                        //? if <1.20.1 {
                        /*task.quest
                        *///?} else {
                        task.getQuest()
                        //?}
                    } catch (_: NullPointerException) {
                        null
                    }
                    if (quest != null && data.canStartTasks(quest)) {
                        task.submitTask(data, player)
                    }
                }
            }
        }
    }

    //? if <1.20.1 {
    /*private fun resolveTeamData(file: ServerQuestFile, player: ServerPlayer): TeamData? =
        file.getData(player)

    private fun runWithPlayerContext(file: ServerQuestFile, player: ServerPlayer, action: Runnable) {
        if (WITH_PLAYER_CONTEXT_SUPPORTED.get()) {
            try {
                file.withPlayerContext(player, action)
                return
            } catch (_: NoSuchMethodError) {
                WITH_PLAYER_CONTEXT_SUPPORTED.set(false)
            }
        }
        action.run()
    }
    *///?} elif >=1.20.1 && <1.21.1 {
    private fun resolveTeamData(file: ServerQuestFile, player: ServerPlayer): TeamData? =
        file.getOrCreateTeamData(player)

    private fun runWithPlayerContext(file: ServerQuestFile, player: ServerPlayer, action: Runnable) {
        file.withPlayerContext(player, action)
    }
    //?} elif >=1.21.1 && <26.1 {
    /*private fun resolveTeamData(file: ServerQuestFile, player: ServerPlayer): TeamData? {
        if (USE_OPTIONAL_TEAM_DATA.get()) {
            try {
                return file.getTeamData(player).orElse(null)
            } catch (_: NoSuchMethodError) {
                USE_OPTIONAL_TEAM_DATA.set(false)
            }
        }
        return file.getOrCreateTeamData(player)
    }

    private fun runWithPlayerContext(file: ServerQuestFile, player: ServerPlayer, action: Runnable) {
        file.withPlayerContext(player, action)
    }
    *///?} else {
    /*private fun resolveTeamData(file: ServerQuestFile, player: ServerPlayer): TeamData? =
        file.getTeamData(player).orElse(null)

    private fun runWithPlayerContext(file: ServerQuestFile, player: ServerPlayer, action: Runnable) {
        file.withPlayerContext(player, action)
    }
    *///?}

    @JvmStatic
    fun checkAllOnlinePlayers(server: MinecraftServer?) {
        if (server == null) {
            return
        }
        server.execute {
            val playerList = try {
                server.playerList
            } catch (_: NullPointerException) {
                null
            } ?: return@execute
            for (player in playerList.players) {
                checkTasks(player)
            }
        }
    }
}
