package com.cozooo.dlc_manager.compat.ftbquests

import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.ExpectedState
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.StatusScope
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.TargetType
import com.cozooo.dlc_manager.core.control.DlcControlService
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import com.cozooo.dlc_manager.platform.DlcTextCompat
import com.cozooo.dlc_manager.world.DlcWorldSync
import dev.ftb.mods.ftbquests.quest.Quest
import dev.ftb.mods.ftbquests.quest.TeamData
import dev.ftb.mods.ftbquests.quest.task.Task
import dev.ftb.mods.ftbquests.quest.task.TaskType
import java.util.concurrent.atomic.AtomicBoolean
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.MutableComponent
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.item.ItemStack
//? if >=26.1 {
/*import de.marhali.json5.Json5Object
import dev.ftb.mods.ftblibrary.client.config.EditableConfigGroup
import dev.ftb.mods.ftblibrary.json5.Json5Util
import dev.ftb.mods.ftblibrary.util.NameMap
import dev.ftb.mods.ftbquests.quest.task.TaskClient
import net.minecraft.core.HolderLookup
import net.minecraft.network.RegistryFriendlyByteBuf
*///?} elif >=1.21.1 {
/*import dev.ftb.mods.ftblibrary.config.ConfigGroup
import dev.ftb.mods.ftblibrary.config.NameMap
import net.minecraft.core.HolderLookup
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.RegistryFriendlyByteBuf
*///?} else {
import dev.ftb.mods.ftblibrary.config.ConfigGroup
import dev.ftb.mods.ftblibrary.config.NameMap
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.FriendlyByteBuf
//?}

class DlcStatusTask : Task {
    companion object {
        private val TARGET_TYPE_MAP: NameMap<TargetType> = NameMap.of(TargetType.DLC, TargetType.values())
            .id { it.id }
            .name { DlcTextCompat.translatable("dlc_manager.ftbquests.target_type.${it.id}") }
            .create()
        private val EXPECTED_STATE_MAP: NameMap<ExpectedState> = NameMap.of(ExpectedState.ACTIVE, ExpectedState.values())
            .id { it.id }
            .name { DlcTextCompat.translatable("dlc_manager.ftbquests.expected_state.${it.id}") }
            .create()
        private val STATUS_SCOPE_MAP: NameMap<StatusScope> = NameMap.of(StatusScope.AUTO, StatusScope.values())
            .id { it.id }
            .name { DlcTextCompat.translatable("dlc_manager.ftbquests.status_scope.${it.id}") }
            .create()
        private val CHECK_TASK_SEQUENCE_SUPPORTED = AtomicBoolean(true)
    }

    private var targetType: TargetType = TargetType.DLC
    private var target: String = ""
    private var expectedState: ExpectedState = ExpectedState.ACTIVE
    private var scope: StatusScope = StatusScope.AUTO
    private var openUiOnClick: Boolean = true

    //? if <1.20.1 {
    /*constructor(quest: Quest) : super(quest)
    *///?} else {
    constructor(id: Long, quest: Quest) : super(id, quest)
    //?}

    override fun getType(): TaskType = DlcFtbQuestsCompat.dlcStatusTask()

    override fun getMaxProgress(): Long = 1L

    override fun formatMaxProgress(): String = "1"

    override fun formatProgress(teamData: TeamData, progress: Long): String =
        if (progress >= 1L) "1" else "0"

    override fun autoSubmitOnPlayerTick(): Int = 0

    override fun checkOnLogin(): Boolean = true

    fun canSubmit(teamData: TeamData, player: ServerPlayer?): Boolean {
        if (player == null) {
            return false
        }
        val server = DlcWorldSync.currentServer()
        val dedicated = server?.isDedicatedServer ?: DlcPlatformServices.isDedicatedServer()
        val localClient = DlcFtbQuestsLogic.isLocalClientPlayer(player.uuid, dedicated)
        return DlcFtbQuestsLogic.evaluatePlayerStatus(targetType, target, expectedState, scope, player.uuid, localClient)
    }

    override fun submitTask(teamData: TeamData, player: ServerPlayer, craftedItem: ItemStack) {
        //? if <1.20.1 {
        /*if (!teamData.isCompleted(this) && canSubmit(teamData, player)) {
            teamData.setProgress(this, 1L)
        }
        *///?} else {
        if (!teamData.isCompleted(this) && isTaskSequenceReady(teamData) && canSubmit(teamData, player)) {
            teamData.setProgress(this, 1L)
        }
        //?}
    }

    //? if >=1.20.1 {
    private fun isTaskSequenceReady(teamData: TeamData): Boolean {
        if (!CHECK_TASK_SEQUENCE_SUPPORTED.get()) {
            return true
        }
        return try {
            checkTaskSequence(teamData)
        } catch (_: NoSuchMethodError) {
            CHECK_TASK_SEQUENCE_SUPPORTED.set(false)
            true
        }
    }
    //?}

    //? if >=26.1 {
    /*override fun writeData(json: Json5Object, provider: HolderLookup.Provider) {
        super.writeData(json, provider)
        json.addProperty("target_type", targetType.id)
        json.addProperty("target", target)
        json.addProperty("expected_state", expectedState.id)
        json.addProperty("scope", scope.id)
        json.addProperty("open_ui_on_click", openUiOnClick)
    }

    override fun readData(json: Json5Object, provider: HolderLookup.Provider) {
        super.readData(json, provider)
        targetType = TargetType.fromId(Json5Util.getString(json, "target_type").orElse(TargetType.DLC.id))
        target = Json5Util.getString(json, "target").orElse("")
        expectedState = ExpectedState.fromId(Json5Util.getString(json, "expected_state").orElse(ExpectedState.ACTIVE.id))
        scope = StatusScope.fromId(Json5Util.getString(json, "scope").orElse(StatusScope.AUTO.id))
        openUiOnClick = Json5Util.getBoolean(json, "open_ui_on_click").orElse(true)
    }

    override fun writeNetData(buffer: RegistryFriendlyByteBuf) {
        super.writeNetData(buffer)
        buffer.writeUtf(targetType.id, Short.MAX_VALUE.toInt())
        buffer.writeUtf(target, Short.MAX_VALUE.toInt())
        buffer.writeUtf(expectedState.id, Short.MAX_VALUE.toInt())
        buffer.writeUtf(scope.id, Short.MAX_VALUE.toInt())
        buffer.writeBoolean(openUiOnClick)
    }

    override fun readNetData(buffer: RegistryFriendlyByteBuf) {
        super.readNetData(buffer)
        targetType = TargetType.fromId(buffer.readUtf(Short.MAX_VALUE.toInt()))
        target = buffer.readUtf(Short.MAX_VALUE.toInt())
        expectedState = ExpectedState.fromId(buffer.readUtf(Short.MAX_VALUE.toInt()))
        scope = StatusScope.fromId(buffer.readUtf(Short.MAX_VALUE.toInt()))
        openUiOnClick = buffer.readBoolean()
    }

    override fun fillConfigGroup(config: EditableConfigGroup) {
        super.fillConfigGroup(config)
        config.addEnum("target_type", targetType, { targetType = it }, TARGET_TYPE_MAP)
            .setNameKey("dlc_manager.ftbquests.task.target_type")
        config.addString("target", target, { target = it }, "")
            .setNameKey("dlc_manager.ftbquests.task.target")
        config.addEnum("expected_state", expectedState, { expectedState = it }, EXPECTED_STATE_MAP)
            .setNameKey("dlc_manager.ftbquests.task.expected_state")
        config.addEnum("scope", scope, { scope = it }, STATUS_SCOPE_MAP)
            .setNameKey("dlc_manager.ftbquests.task.scope")
        config.addBool("open_ui_on_click", openUiOnClick, { openUiOnClick = it }, true)
            .setNameKey("dlc_manager.ftbquests.task.open_ui_on_click")
    }

    override fun client(): TaskClient = ClientHandler

    private object ClientHandler : TaskClient {
        override fun onButtonClicked(
            task: Task,
            button: dev.ftb.mods.ftblibrary.client.gui.widget.Button,
            canClick: Boolean,
        ) {
            if (!canClick || task !is DlcStatusTask) {
                return
            }
            DlcFtbQuestsNetwork.sendLocalSnapshotToServer()
            try {
                super.onButtonClicked(task, button, true)
            } catch (_: Throwable) {
            }
            if (DlcFtbQuestsLogic.shouldOpenUiOnTaskClick(
                    task.targetType,
                    task.target,
                    task.expectedState,
                    task.scope,
                    task.openUiOnClick,
                    DlcWorldSync.currentServer() != null,
                )
            ) {
                DlcControlService.openScreen(DlcFtbQuestsLogic.resolveUiPageForTask(task.targetType))
            }
        }
    }
    *///?} elif >=1.21.1 {
    /*override fun writeData(nbt: CompoundTag, provider: HolderLookup.Provider) {
        super.writeData(nbt, provider)
        writeNbtFields(nbt)
    }

    override fun readData(nbt: CompoundTag, provider: HolderLookup.Provider) {
        super.readData(nbt, provider)
        readNbtFields(nbt)
    }

    override fun writeNetData(buffer: RegistryFriendlyByteBuf) {
        super.writeNetData(buffer)
        buffer.writeUtf(targetType.id, Short.MAX_VALUE.toInt())
        buffer.writeUtf(target, Short.MAX_VALUE.toInt())
        buffer.writeUtf(expectedState.id, Short.MAX_VALUE.toInt())
        buffer.writeUtf(scope.id, Short.MAX_VALUE.toInt())
        buffer.writeBoolean(openUiOnClick)
    }

    override fun readNetData(buffer: RegistryFriendlyByteBuf) {
        super.readNetData(buffer)
        targetType = TargetType.fromId(buffer.readUtf(Short.MAX_VALUE.toInt()))
        target = buffer.readUtf(Short.MAX_VALUE.toInt())
        expectedState = ExpectedState.fromId(buffer.readUtf(Short.MAX_VALUE.toInt()))
        scope = StatusScope.fromId(buffer.readUtf(Short.MAX_VALUE.toInt()))
        openUiOnClick = buffer.readBoolean()
    }

    override fun fillConfigGroup(config: ConfigGroup) {
        super.fillConfigGroup(config)
        addCommonConfig(config)
    }
    *///?} elif >=1.20.1 {
    override fun writeData(nbt: CompoundTag) {
        super.writeData(nbt)
        writeNbtFields(nbt)
    }

    override fun readData(nbt: CompoundTag) {
        super.readData(nbt)
        readNbtFields(nbt)
    }

    override fun writeNetData(buffer: FriendlyByteBuf) {
        super.writeNetData(buffer)
        buffer.writeUtf(targetType.id, Short.MAX_VALUE.toInt())
        buffer.writeUtf(target, Short.MAX_VALUE.toInt())
        buffer.writeUtf(expectedState.id, Short.MAX_VALUE.toInt())
        buffer.writeUtf(scope.id, Short.MAX_VALUE.toInt())
        buffer.writeBoolean(openUiOnClick)
    }

    override fun readNetData(buffer: FriendlyByteBuf) {
        super.readNetData(buffer)
        targetType = TargetType.fromId(buffer.readUtf(Short.MAX_VALUE.toInt()))
        target = buffer.readUtf(Short.MAX_VALUE.toInt())
        expectedState = ExpectedState.fromId(buffer.readUtf(Short.MAX_VALUE.toInt()))
        scope = StatusScope.fromId(buffer.readUtf(Short.MAX_VALUE.toInt()))
        openUiOnClick = buffer.readBoolean()
    }

    override fun fillConfigGroup(config: ConfigGroup) {
        super.fillConfigGroup(config)
        addCommonConfig(config)
    }
    //?} else {
    /*override fun writeData(nbt: CompoundTag) {
        super.writeData(nbt)
        writeNbtFields(nbt)
    }

    override fun readData(nbt: CompoundTag) {
        super.readData(nbt)
        readNbtFields(nbt)
    }

    override fun writeNetData(buffer: FriendlyByteBuf) {
        super.writeNetData(buffer)
        buffer.writeUtf(targetType.id, Short.MAX_VALUE.toInt())
        buffer.writeUtf(target, Short.MAX_VALUE.toInt())
        buffer.writeUtf(expectedState.id, Short.MAX_VALUE.toInt())
        buffer.writeUtf(scope.id, Short.MAX_VALUE.toInt())
        buffer.writeBoolean(openUiOnClick)
    }

    override fun readNetData(buffer: FriendlyByteBuf) {
        super.readNetData(buffer)
        targetType = TargetType.fromId(buffer.readUtf(Short.MAX_VALUE.toInt()))
        target = buffer.readUtf(Short.MAX_VALUE.toInt())
        expectedState = ExpectedState.fromId(buffer.readUtf(Short.MAX_VALUE.toInt()))
        scope = StatusScope.fromId(buffer.readUtf(Short.MAX_VALUE.toInt()))
        openUiOnClick = buffer.readBoolean()
    }

    override fun getConfig(config: ConfigGroup) {
        super.getConfig(config)
        addCommonConfig(config)
    }
    *///?}

    //? if <26.1 {
    private fun writeNbtFields(nbt: CompoundTag) {
        nbt.putString("target_type", targetType.id)
        nbt.putString("target", target)
        nbt.putString("expected_state", expectedState.id)
        nbt.putString("scope", scope.id)
        nbt.putBoolean("open_ui_on_click", openUiOnClick)
    }

    private fun readNbtFields(nbt: CompoundTag) {
        targetType = TargetType.fromId(nbt.getString("target_type"))
        target = nbt.getString("target")
        expectedState = ExpectedState.fromId(nbt.getString("expected_state"))
        scope = StatusScope.fromId(nbt.getString("scope"))
        openUiOnClick = !nbt.contains("open_ui_on_click") || nbt.getBoolean("open_ui_on_click")
    }

    private fun addCommonConfig(config: ConfigGroup) {
        config.addEnum("target_type", targetType, { targetType = it }, TARGET_TYPE_MAP)
            .setNameKey("dlc_manager.ftbquests.task.target_type")
        config.addString("target", target, { target = it }, "")
            .setNameKey("dlc_manager.ftbquests.task.target")
        config.addEnum("expected_state", expectedState, { expectedState = it }, EXPECTED_STATE_MAP)
            .setNameKey("dlc_manager.ftbquests.task.expected_state")
        config.addEnum("scope", scope, { scope = it }, STATUS_SCOPE_MAP)
            .setNameKey("dlc_manager.ftbquests.task.scope")
        config.addBool("open_ui_on_click", openUiOnClick, { openUiOnClick = it }, true)
            .setNameKey("dlc_manager.ftbquests.task.open_ui_on_click")
    }

    private fun handleButtonClicked(button: dev.ftb.mods.ftblibrary.ui.Button, canClick: Boolean) {
        if (!canClick) {
            return
        }
        DlcFtbQuestsNetwork.sendLocalSnapshotToServer()
        try {
            super.onButtonClicked(button, true)
        } catch (_: Throwable) {
        }
        if (DlcFtbQuestsLogic.shouldOpenUiOnTaskClick(
                targetType,
                target,
                expectedState,
                scope,
                openUiOnClick,
                DlcWorldSync.currentServer() != null,
            )
        ) {
            DlcControlService.openScreen(DlcFtbQuestsLogic.resolveUiPageForTask(targetType))
        }
    }
    //?}

    //? if <26.1 && fabric {
    /*@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
    override fun onButtonClicked(button: dev.ftb.mods.ftblibrary.ui.Button, canClick: Boolean) {
        handleButtonClicked(button, canClick)
    }
    *///?} elif <26.1 && neoforge {
    /*@net.neoforged.api.distmarker.OnlyIn(net.neoforged.api.distmarker.Dist.CLIENT)
    override fun onButtonClicked(button: dev.ftb.mods.ftblibrary.ui.Button, canClick: Boolean) {
        handleButtonClicked(button, canClick)
    }
    *///?} elif <26.1 && forge {
    @net.minecraftforge.api.distmarker.OnlyIn(net.minecraftforge.api.distmarker.Dist.CLIENT)
    override fun onButtonClicked(button: dev.ftb.mods.ftblibrary.ui.Button, canClick: Boolean) {
        handleButtonClicked(button, canClick)
    }
    //?}

    override fun getAltTitle(): MutableComponent {
        if (target.isBlank()) {
            return DlcTextCompat.translatable("ftbquests.task.dlc_manager.dlc_status")
        }
        return DlcTextCompat.translatable(
            "dlc_manager.ftbquests.task.alt_title",
            DlcTextCompat.translatable("dlc_manager.ftbquests.target_type.${targetType.id}"),
            DlcTextCompat.literal(target).withStyle(ChatFormatting.YELLOW),
            DlcTextCompat.translatable("dlc_manager.ftbquests.expected_state.${expectedState.id}"),
        )
    }
}
