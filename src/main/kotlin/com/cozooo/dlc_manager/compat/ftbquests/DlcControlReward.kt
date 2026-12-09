package com.cozooo.dlc_manager.compat.ftbquests

import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.ApplyModeOption
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.PromptStyleOption
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.RewardAction
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.RewardRequest
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.RewardScope
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import com.cozooo.dlc_manager.platform.DlcTextCompat
import com.cozooo.dlc_manager.world.DlcWorldSync
import dev.ftb.mods.ftbquests.quest.Quest
import dev.ftb.mods.ftbquests.quest.reward.Reward
import dev.ftb.mods.ftbquests.quest.reward.RewardType
import kotlin.math.min
import net.minecraft.ChatFormatting
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent
import net.minecraft.server.level.ServerPlayer
//? if >=26.1 {
/*import com.mojang.serialization.Codec
import de.marhali.json5.Json5Object
import dev.ftb.mods.ftblibrary.client.config.EditableConfigGroup
import dev.ftb.mods.ftblibrary.client.config.editable.EditableString
import dev.ftb.mods.ftblibrary.json5.Json5Util
import dev.ftb.mods.ftblibrary.util.NameMap
import net.minecraft.core.HolderLookup
import net.minecraft.network.RegistryFriendlyByteBuf
*///?} elif >=1.21.1 {
/*import dev.ftb.mods.ftblibrary.config.ConfigGroup
import dev.ftb.mods.ftblibrary.config.NameMap
import dev.ftb.mods.ftblibrary.config.StringConfig
import net.minecraft.core.HolderLookup
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.StringTag
import net.minecraft.network.RegistryFriendlyByteBuf
*///?} else {
import dev.ftb.mods.ftblibrary.config.ConfigGroup
import dev.ftb.mods.ftblibrary.config.NameMap
import dev.ftb.mods.ftblibrary.config.StringConfig
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.StringTag
//?}

class DlcControlReward : Reward {
    companion object {
        private val ACTION_MAP: NameMap<RewardAction> = NameMap.of(RewardAction.ENABLE, RewardAction.values())
            .id { it.id }
            .name { DlcTextCompat.translatable("dlc_manager.ftbquests.reward_action.${it.id}") }
            .create()
        private val MODE_MAP: NameMap<ApplyModeOption> = NameMap.of(ApplyModeOption.AUTO, ApplyModeOption.values())
            .id { it.id }
            .name { DlcTextCompat.translatable("dlc_manager.ftbquests.apply_mode.${it.id}") }
            .create()
        private val PROMPT_MAP: NameMap<PromptStyleOption> = NameMap.of(PromptStyleOption.AUTO, PromptStyleOption.values())
            .id { it.id }
            .name { DlcTextCompat.translatable("dlc_manager.ftbquests.prompt_style.${it.id}") }
            .create()
        private val SCOPE_MAP: NameMap<RewardScope> = NameMap.of(RewardScope.CLIENT, RewardScope.values())
            .id { it.id }
            .name { DlcTextCompat.translatable("dlc_manager.ftbquests.reward_scope.${it.id}") }
            .create()
    }

    private var action: RewardAction = RewardAction.ENABLE
    private var targets: MutableList<String> = ArrayList()
    private var mode: ApplyModeOption = ApplyModeOption.AUTO
    private var prompt: PromptStyleOption = PromptStyleOption.AUTO
    private var scope: RewardScope = RewardScope.CLIENT
    private var autoReload: Boolean = true
    private var includeDependencies: Boolean = true
    private var message: String = ""

    //? if <1.20.1 {
    /*constructor(quest: Quest) : super(quest)
    *///?} else {
    constructor(id: Long, quest: Quest) : super(id, quest)
    //?}

    override fun getType(): RewardType = DlcFtbQuestsCompat.dlcControlReward()

    //? if >=26.1 {
    /*override fun writeData(json: Json5Object, provider: HolderLookup.Provider) {
        super.writeData(json, provider)
        json.addProperty("action", action.id)
        val normalized = DlcFtbQuestsLogic.normalizeTargets(targets)
        if (normalized.isNotEmpty()) {
            Json5Util.store(json, "targets", Codec.STRING.listOf(), normalized)
        }
        json.addProperty("mode", mode.id)
        json.addProperty("prompt", prompt.id)
        json.addProperty("scope", scope.id)
        json.addProperty("auto_reload", autoReload)
        json.addProperty("include_dependencies", includeDependencies)
        if (message.isNotEmpty()) {
            json.addProperty("message", message)
        }
    }

    override fun readData(json: Json5Object, provider: HolderLookup.Provider) {
        super.readData(json, provider)
        action = RewardAction.fromId(Json5Util.getString(json, "action").orElse(RewardAction.ENABLE.id))
        val loadedTargets = Json5Util.fetch(json, "targets", Codec.STRING.listOf()).orElse(null)
        targets = if (loadedTargets != null) {
            ArrayList(DlcFtbQuestsLogic.normalizeTargets(loadedTargets))
        } else {
            val single = Json5Util.getString(json, "targets").orElse("")
            if (single.isBlank()) ArrayList() else arrayListOf(single.trim())
        }
        mode = ApplyModeOption.fromId(Json5Util.getString(json, "mode").orElse(ApplyModeOption.AUTO.id))
        prompt = PromptStyleOption.fromId(Json5Util.getString(json, "prompt").orElse(PromptStyleOption.AUTO.id))
        scope = RewardScope.fromId(Json5Util.getString(json, "scope").orElse(RewardScope.CLIENT.id))
        autoReload = Json5Util.getBoolean(json, "auto_reload").orElse(true)
        includeDependencies = Json5Util.getBoolean(json, "include_dependencies").orElse(true)
        message = Json5Util.getString(json, "message").orElse("")
    }

    override fun writeNetData(buffer: RegistryFriendlyByteBuf) {
        super.writeNetData(buffer)
        writeCommonNetData(buffer)
    }

    override fun readNetData(buffer: RegistryFriendlyByteBuf) {
        super.readNetData(buffer)
        readCommonNetData(buffer)
    }

    override fun fillConfigGroup(config: EditableConfigGroup) {
        super.fillConfigGroup(config)
        config.addEnum("action", action, { action = it }, ACTION_MAP)
            .setNameKey("dlc_manager.ftbquests.reward.action")
        config.addList("targets", targets, EditableString(), "")
            .setNameKey("dlc_manager.ftbquests.reward.targets")
        config.addEnum("mode", mode, { mode = it }, MODE_MAP)
            .setNameKey("dlc_manager.ftbquests.reward.mode")
        config.addEnum("prompt", prompt, { prompt = it }, PROMPT_MAP)
            .setNameKey("dlc_manager.ftbquests.reward.prompt")
        config.addEnum("scope", scope, { scope = it }, SCOPE_MAP)
            .setNameKey("dlc_manager.ftbquests.reward.scope")
        config.addBool("auto_reload", autoReload, { autoReload = it }, true)
            .setNameKey("dlc_manager.ftbquests.reward.auto_reload")
        config.addBool("include_dependencies", includeDependencies, { includeDependencies = it }, true)
            .setNameKey("dlc_manager.ftbquests.reward.include_dependencies")
        config.addString("message", message, { message = it }, "")
            .setNameKey("dlc_manager.ftbquests.reward.message")
    }

    override fun claim(player: ServerPlayer, notify: Boolean): Boolean = executeClaim(player)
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
        writeCommonNetData(buffer)
    }

    override fun readNetData(buffer: RegistryFriendlyByteBuf) {
        super.readNetData(buffer)
        readCommonNetData(buffer)
    }

    override fun fillConfigGroup(config: ConfigGroup) {
        super.fillConfigGroup(config)
        addCommonConfig(config)
    }

    override fun claim(player: ServerPlayer, notify: Boolean): Boolean = executeClaim(player)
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
        writeCommonNetData(buffer)
    }

    override fun readNetData(buffer: FriendlyByteBuf) {
        super.readNetData(buffer)
        readCommonNetData(buffer)
    }

    override fun fillConfigGroup(config: ConfigGroup) {
        super.fillConfigGroup(config)
        addCommonConfig(config)
    }

    override fun claim(player: ServerPlayer, notify: Boolean) {
        executeClaim(player)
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
        writeCommonNetData(buffer)
    }

    override fun readNetData(buffer: FriendlyByteBuf) {
        super.readNetData(buffer)
        readCommonNetData(buffer)
    }

    override fun getConfig(config: ConfigGroup) {
        super.getConfig(config)
        addCommonConfig(config)
    }

    override fun claim(player: ServerPlayer, notify: Boolean) {
        executeClaim(player)
    }
    *///?}

    //? if <26.1 {
    private fun writeNbtFields(nbt: CompoundTag) {
        nbt.putString("action", action.id)
        val targetsTag = ListTag()
        for (target in DlcFtbQuestsLogic.normalizeTargets(targets)) {
            targetsTag.add(StringTag.valueOf(target))
        }
        nbt.put("targets", targetsTag)
        nbt.putString("mode", mode.id)
        nbt.putString("prompt", prompt.id)
        nbt.putString("scope", scope.id)
        nbt.putBoolean("auto_reload", autoReload)
        nbt.putBoolean("include_dependencies", includeDependencies)
        if (message.isNotEmpty()) {
            nbt.putString("message", message)
        }
    }

    private fun readNbtFields(nbt: CompoundTag) {
        action = RewardAction.fromId(nbt.getString("action"))
        val loadedTargets = ArrayList<String>()
        if (nbt.contains("targets", 8)) {
            val single = nbt.getString("targets")
            if (single.isNotBlank()) {
                loadedTargets.add(single.trim())
            }
        } else {
            val targetsTag = nbt.getList("targets", 8)
            for (i in 0 until targetsTag.size) {
                val value = targetsTag.getString(i)
                if (value.isNotBlank()) {
                    loadedTargets.add(value.trim())
                }
            }
        }
        targets = loadedTargets
        mode = ApplyModeOption.fromId(nbt.getString("mode"))
        prompt = PromptStyleOption.fromId(nbt.getString("prompt"))
        scope = RewardScope.fromId(nbt.getString("scope"))
        autoReload = !nbt.contains("auto_reload") || nbt.getBoolean("auto_reload")
        includeDependencies = !nbt.contains("include_dependencies") || nbt.getBoolean("include_dependencies")
        message = nbt.getString("message")
    }

    private fun addCommonConfig(config: ConfigGroup) {
        config.addEnum("action", action, { action = it }, ACTION_MAP)
            .setNameKey("dlc_manager.ftbquests.reward.action")
        config.addList("targets", targets, StringConfig(), "")
            .setNameKey("dlc_manager.ftbquests.reward.targets")
        config.addEnum("mode", mode, { mode = it }, MODE_MAP)
            .setNameKey("dlc_manager.ftbquests.reward.mode")
        config.addEnum("prompt", prompt, { prompt = it }, PROMPT_MAP)
            .setNameKey("dlc_manager.ftbquests.reward.prompt")
        config.addEnum("scope", scope, { scope = it }, SCOPE_MAP)
            .setNameKey("dlc_manager.ftbquests.reward.scope")
        config.addBool("auto_reload", autoReload, { autoReload = it }, true)
            .setNameKey("dlc_manager.ftbquests.reward.auto_reload")
        config.addBool("include_dependencies", includeDependencies, { includeDependencies = it }, true)
            .setNameKey("dlc_manager.ftbquests.reward.include_dependencies")
        config.addString("message", message, { message = it }, "")
            .setNameKey("dlc_manager.ftbquests.reward.message")
    }
    //?}

    private fun writeCommonNetData(buffer: FriendlyByteBuf) {
        buffer.writeUtf(action.id, Short.MAX_VALUE.toInt())
        val normalized = DlcFtbQuestsLogic.normalizeTargets(targets)
        buffer.writeVarInt(normalized.size)
        for (target in normalized) {
            buffer.writeUtf(target, Short.MAX_VALUE.toInt())
        }
        buffer.writeUtf(mode.id, Short.MAX_VALUE.toInt())
        buffer.writeUtf(prompt.id, Short.MAX_VALUE.toInt())
        buffer.writeUtf(scope.id, Short.MAX_VALUE.toInt())
        buffer.writeBoolean(autoReload)
        buffer.writeBoolean(includeDependencies)
        buffer.writeUtf(message, Short.MAX_VALUE.toInt())
    }

    private fun readCommonNetData(buffer: FriendlyByteBuf) {
        action = RewardAction.fromId(buffer.readUtf(Short.MAX_VALUE.toInt()))
        val count = min(4096, buffer.readVarInt().coerceAtLeast(0))
        val loaded = ArrayList<String>(count)
        for (i in 0 until count) {
            val value = buffer.readUtf(Short.MAX_VALUE.toInt())
            if (value.isNotBlank()) {
                loaded.add(value.trim())
            }
        }
        targets = loaded
        mode = ApplyModeOption.fromId(buffer.readUtf(Short.MAX_VALUE.toInt()))
        prompt = PromptStyleOption.fromId(buffer.readUtf(Short.MAX_VALUE.toInt()))
        scope = RewardScope.fromId(buffer.readUtf(Short.MAX_VALUE.toInt()))
        autoReload = buffer.readBoolean()
        includeDependencies = buffer.readBoolean()
        message = buffer.readUtf(Short.MAX_VALUE.toInt())
    }

    private fun executeClaim(player: ServerPlayer): Boolean {
        val request = RewardRequest(action, targets, mode, prompt, autoReload, includeDependencies, message)
        val server = DlcWorldSync.currentServer()
        val dedicated = server?.isDedicatedServer ?: DlcPlatformServices.isDedicatedServer()
        val localClient = DlcFtbQuestsLogic.isLocalClientPlayer(player.uuid, dedicated)

        if (localClient) {
            val result = DlcFtbQuestsLogic.executeRewardLocally(request)
            if (!result.isOk && result.message.isNotBlank()) {
                sendPlayerMessage(player, DlcTextCompat.literal(result.message).withStyle(ChatFormatting.RED))
            }
            DlcFtbQuestsCompat.checkTasks(player)
            return result.isOk
        }

        var ok = true
        if (scope == RewardScope.SERVER || scope == RewardScope.BOTH) {
            val serverResult = DlcFtbQuestsLogic.executeRewardLocally(request)
            if (!serverResult.isOk) {
                ok = false
                if (serverResult.message.isNotBlank()) {
                    sendPlayerMessage(player, DlcTextCompat.literal(serverResult.message).withStyle(ChatFormatting.RED))
                }
            }
            DlcFtbQuestsCompat.checkAllOnlinePlayers(server)
        }
        if (scope == RewardScope.CLIENT || scope == RewardScope.BOTH) {
            if (!DlcFtbQuestsNetwork.sendActionToPlayer(player, request)) {
                ok = false
                sendPlayerMessage(
                    player,
                    DlcTextCompat.translatable("dlc_manager.ftbquests.reward.client_channel_unavailable").withStyle(ChatFormatting.YELLOW),
                )
            }
        }
        return ok
    }

    private fun sendPlayerMessage(player: ServerPlayer, msg: Component) {
        //? if >=1.19.2 {
        player.sendSystemMessage(msg)
        //?} else {
        /*player.sendMessage(msg, net.minecraft.Util.NIL_UUID)
        *///?}
    }

    override fun getAltTitle(): MutableComponent {
        val normalized = DlcFtbQuestsLogic.normalizeTargets(targets)
        val actionLabel = DlcTextCompat.translatable("dlc_manager.ftbquests.reward_action.${action.id}")
        if (normalized.isEmpty()) {
            return DlcTextCompat.translatable("dlc_manager.ftbquests.reward.alt_title_no_target", actionLabel)
        }
        return DlcTextCompat.translatable(
            "dlc_manager.ftbquests.reward.alt_title",
            actionLabel,
            DlcTextCompat.literal(normalized.joinToString(", ")).withStyle(ChatFormatting.YELLOW),
        )
    }
}
