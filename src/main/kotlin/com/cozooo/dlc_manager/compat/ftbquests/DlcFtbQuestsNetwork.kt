package com.cozooo.dlc_manager.compat.ftbquests

import com.cozooo.dlc_manager.DlcManager
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.ApplyModeOption
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.ClientDlcSnapshot
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.PromptStyleOption
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.RewardAction
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.RewardRequest
import com.cozooo.dlc_manager.core.control.DlcControlEvents
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import com.mojang.logging.LogUtils
import dev.architectury.event.events.common.LifecycleEvent
import dev.architectury.event.events.common.PlayerEvent
import dev.architectury.networking.NetworkManager
import io.netty.buffer.Unpooled
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.Consumer
import kotlin.math.min
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.server.level.ServerPlayer
//? if >=1.21.1 {
/*import dev.architectury.platform.Platform
import dev.architectury.utils.Env
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
*///?}

object DlcFtbQuestsNetwork {
    private val LOGGER = LogUtils.getLogger()
    private const val MAX_COLLECTION_SIZE = 4096
    private const val MAX_STRING_LENGTH = 32767
    private val COMMON_REGISTERED = AtomicBoolean(false)
    private val CLIENT_REGISTERED = AtomicBoolean(false)

    @Volatile
    private var onSnapshotReceived: Consumer<ServerPlayer>? = null

    @Volatile
    private var onServerDlcChanged: Runnable? = null

    //? if >=26.1 {
    /*private fun createChannelId(path: String): net.minecraft.resources.Identifier =
        net.minecraft.resources.Identifier.fromNamespaceAndPath(DlcManager.MOD_ID, path)
    *///?} elif >=1.21.1 {
    /*private fun createChannelId(path: String): net.minecraft.resources.ResourceLocation =
        net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(DlcManager.MOD_ID, path)
    *///?} else {
    private fun createChannelId(path: String): net.minecraft.resources.ResourceLocation =
        net.minecraft.resources.ResourceLocation(DlcManager.MOD_ID, path)
    //?}

    //? if <1.21.1 {
    private val STATE_CHANNEL = createChannelId("ftbquests_state")
    private val ACTION_CHANNEL = createChannelId("ftbquests_action")
    //?}

    @JvmStatic
    fun setOnSnapshotReceived(callback: Consumer<ServerPlayer>?) {
        onSnapshotReceived = callback
    }

    @JvmStatic
    fun setOnServerDlcChanged(callback: Runnable?) {
        onServerDlcChanged = callback
    }

    @JvmStatic
    fun registerCommon() {
        if (!COMMON_REGISTERED.compareAndSet(false, true)) {
            return
        }
        try {
            //? if >=1.21.1 {
            /*NetworkManager.registerReceiver(NetworkManager.Side.C2S, StatePayload.TYPE, StatePayload.CODEC) { payload, ctx ->
                val snapshot = payload?.snapshot ?: return@registerReceiver
                ctx.queue { handleClientSnapshot(ctx, snapshot) }
            }
            if (Platform.getEnvironment() == Env.SERVER) {
                NetworkManager.registerS2CPayloadType(ActionPayload.TYPE, ActionPayload.CODEC)
            }
            *///?} else {
            NetworkManager.registerReceiver(NetworkManager.Side.C2S, STATE_CHANNEL) { buf, ctx ->
                val snapshot = readSnapshot(buf)
                ctx.queue { handleClientSnapshot(ctx, snapshot) }
            }
            //?}
        } catch (error: Throwable) {
            LOGGER.warn("[dlc-manager] Failed to register FTB Quests common network channel", error)
        }

        PlayerEvent.PLAYER_QUIT.register { player ->
            if (player != null) {
                DlcFtbQuestsLogic.removeSnapshot(player.uuid)
            }
        }
        LifecycleEvent.SERVER_STOPPING.register {
            DlcFtbQuestsLogic.clearSnapshots()
        }
        DlcControlEvents.register(object : DlcControlEvents.Listener() {
            override fun onStateChanged(event: DlcControlEvents.StateChangedEvent) {
                notifyServerDlcChanged()
            }

            override fun onApplied(event: DlcControlEvents.AppliedEvent) {
                notifyServerDlcChanged()
            }

            override fun onPresetChanged(event: DlcControlEvents.PresetChangedEvent) {
                notifyServerDlcChanged()
            }

            override fun onReloadTriggered(event: DlcControlEvents.ReloadTriggeredEvent) {
                if ("done" == event.getPhase()) {
                    notifyServerDlcChanged()
                }
            }
        })
    }

    @JvmStatic
    fun registerClientActionReceiver(handler: Consumer<RewardRequest>?) {
        if (handler == null || !CLIENT_REGISTERED.compareAndSet(false, true)) {
            return
        }
        try {
            //? if >=1.21.1 {
            /*NetworkManager.registerReceiver(NetworkManager.Side.S2C, ActionPayload.TYPE, ActionPayload.CODEC) { payload, ctx ->
                val request = payload?.request ?: return@registerReceiver
                ctx.queue { handler.accept(request) }
            }
            *///?} else {
            NetworkManager.registerReceiver(NetworkManager.Side.S2C, ACTION_CHANNEL) { buf, ctx ->
                val request = readRewardRequest(buf)
                ctx.queue { handler.accept(request) }
            }
            //?}
        } catch (error: Throwable) {
            LOGGER.warn("[dlc-manager] Failed to register FTB Quests client network channel", error)
        }
    }

    @JvmStatic
    fun sendActionToPlayer(player: ServerPlayer?, request: RewardRequest?): Boolean {
        val connection: Any? = try {
            player?.connection
        } catch (_: NullPointerException) {
            null
        }
        if (player == null || connection == null || request == null) {
            return false
        }
        return try {
            //? if >=1.21.1 {
            /*if (!NetworkManager.canPlayerReceive(player, ActionPayload.TYPE)) {
                return false
            }
            NetworkManager.sendToPlayer(player, ActionPayload(request))
            true
            *///?} else {
            if (!NetworkManager.canPlayerReceive(player, ACTION_CHANNEL)) {
                return false
            }
            val buf = FriendlyByteBuf(Unpooled.buffer())
            writeRewardRequest(buf, request)
            NetworkManager.sendToPlayer(player, ACTION_CHANNEL, buf)
            true
            //?}
        } catch (error: Throwable) {
            LOGGER.debug("[dlc-manager] Failed to send FTB Quests reward action to player", error)
            false
        }
    }

    @JvmStatic
    fun sendLocalSnapshotToServer() {
        if (DlcPlatformServices.isDedicatedServer() || !DlcPlatformServices.isModLoaded("ftbquests")) {
            return
        }
        try {
            //? if >=1.21.1 {
            /*if (!NetworkManager.canServerReceive(StatePayload.TYPE)) {
                return
            }
            val snapshot = DlcFtbQuestsLogic.captureLocalSnapshot()
            NetworkManager.sendToServer(StatePayload(snapshot))
            *///?} else {
            if (!NetworkManager.canServerReceive(STATE_CHANNEL)) {
                return
            }
            val snapshot = DlcFtbQuestsLogic.captureLocalSnapshot()
            val buf = FriendlyByteBuf(Unpooled.buffer())
            writeSnapshot(buf, snapshot)
            NetworkManager.sendToServer(STATE_CHANNEL, buf)
            //?}
        } catch (error: Throwable) {
            LOGGER.debug("[dlc-manager] Failed to send FTB Quests client snapshot to server", error)
        }
    }

    private fun handleClientSnapshot(ctx: NetworkManager.PacketContext?, snapshot: ClientDlcSnapshot) {
        val player = ctx?.player
        if (player is ServerPlayer) {
            DlcFtbQuestsLogic.updateSnapshot(player.uuid, snapshot)
            onSnapshotReceived?.accept(player)
        }
    }

    private fun notifyServerDlcChanged() {
        onServerDlcChanged?.run()
    }

    @JvmStatic
    internal fun writeSnapshot(buf: FriendlyByteBuf, snapshot: ClientDlcSnapshot?) {
        val safe = snapshot ?: DlcFtbQuestsLogic.captureLocalSnapshot()
        writeStringSet(buf, safe.getKnownIds())
        writeStringSet(buf, safe.getKnownIdentifiers())
        writeStringMap(buf, safe.getIdentifierToId())
        writeStringSet(buf, safe.getEnabledIds())
        writeStringSet(buf, safe.getActiveIds())
        writeStringSet(buf, safe.getKnownPresetIds())
        writeStringMap(buf, safe.getPresetAliasToId())
        writeStringSet(buf, safe.getEnabledPresetIds())
        writeStringSet(buf, safe.getActivePresetIds())
    }

    @JvmStatic
    internal fun readSnapshot(buf: FriendlyByteBuf): ClientDlcSnapshot {
        val knownIds = readStringSet(buf)
        val knownIdentifiers = readStringSet(buf)
        val identifierToId = readStringMap(buf)
        val enabledIds = readStringSet(buf)
        val activeIds = readStringSet(buf)
        val knownPresetIds = readStringSet(buf)
        val presetAliasToId = readStringMap(buf)
        val enabledPresetIds = readStringSet(buf)
        val activePresetIds = readStringSet(buf)
        return ClientDlcSnapshot(
            knownIds,
            knownIdentifiers,
            identifierToId,
            enabledIds,
            activeIds,
            knownPresetIds,
            presetAliasToId,
            enabledPresetIds,
            activePresetIds,
        )
    }

    @JvmStatic
    internal fun writeRewardRequest(buf: FriendlyByteBuf, request: RewardRequest) {
        buf.writeUtf(request.action.id, MAX_STRING_LENGTH)
        writeStringList(buf, request.targets)
        buf.writeUtf(request.mode.id, MAX_STRING_LENGTH)
        buf.writeUtf(request.prompt.id, MAX_STRING_LENGTH)
        buf.writeBoolean(request.isAutoReload)
        buf.writeBoolean(request.isIncludeDependencies)
        buf.writeUtf(request.message, MAX_STRING_LENGTH)
    }

    @JvmStatic
    internal fun readRewardRequest(buf: FriendlyByteBuf): RewardRequest {
        val action = RewardAction.fromId(buf.readUtf(MAX_STRING_LENGTH))
        val targets = readStringList(buf)
        val mode = ApplyModeOption.fromId(buf.readUtf(MAX_STRING_LENGTH))
        val prompt = PromptStyleOption.fromId(buf.readUtf(MAX_STRING_LENGTH))
        val autoReload = buf.readBoolean()
        val includeDependencies = buf.readBoolean()
        val message = buf.readUtf(MAX_STRING_LENGTH)
        return RewardRequest(action, targets, mode, prompt, autoReload, includeDependencies, message)
    }

    private fun writeStringSet(buf: FriendlyByteBuf, values: Set<String>) {
        val count = min(values.size, MAX_COLLECTION_SIZE)
        buf.writeVarInt(count)
        var written = 0
        for (value in values) {
            if (written >= count) {
                break
            }
            buf.writeUtf(value, MAX_STRING_LENGTH)
            written++
        }
    }

    private fun readStringSet(buf: FriendlyByteBuf): Set<String> {
        val size = buf.readVarInt().coerceIn(0, MAX_COLLECTION_SIZE)
        val out = LinkedHashSet<String>(size)
        for (i in 0 until size) {
            out.add(buf.readUtf(MAX_STRING_LENGTH))
        }
        return out
    }

    private fun writeStringList(buf: FriendlyByteBuf, values: List<String>) {
        val count = min(values.size, MAX_COLLECTION_SIZE)
        buf.writeVarInt(count)
        for (i in 0 until count) {
            buf.writeUtf(values[i], MAX_STRING_LENGTH)
        }
    }

    private fun readStringList(buf: FriendlyByteBuf): List<String> {
        val size = buf.readVarInt().coerceIn(0, MAX_COLLECTION_SIZE)
        val out = ArrayList<String>(size)
        for (i in 0 until size) {
            out.add(buf.readUtf(MAX_STRING_LENGTH))
        }
        return out
    }

    private fun writeStringMap(buf: FriendlyByteBuf, values: Map<String, String>) {
        val count = min(values.size, MAX_COLLECTION_SIZE)
        buf.writeVarInt(count)
        var written = 0
        for ((key, value) in values) {
            if (written >= count) {
                break
            }
            buf.writeUtf(key, MAX_STRING_LENGTH)
            buf.writeUtf(value, MAX_STRING_LENGTH)
            written++
        }
    }

    private fun readStringMap(buf: FriendlyByteBuf): Map<String, String> {
        val size = buf.readVarInt().coerceIn(0, MAX_COLLECTION_SIZE)
        val out = LinkedHashMap<String, String>(size)
        for (i in 0 until size) {
            val key = buf.readUtf(MAX_STRING_LENGTH)
            val value = buf.readUtf(MAX_STRING_LENGTH)
            out[key] = value
        }
        return out
    }

    //? if >=1.21.1 {
    /*private class StatePayload(
        val snapshot: ClientDlcSnapshot,
    ) : CustomPacketPayload {
        override fun type(): CustomPacketPayload.Type<out CustomPacketPayload> = TYPE

        companion object {
            val TYPE: CustomPacketPayload.Type<StatePayload> =
                CustomPacketPayload.Type(createChannelId("ftbquests_state"))
            val CODEC: StreamCodec<RegistryFriendlyByteBuf, StatePayload> =
                object : StreamCodec<RegistryFriendlyByteBuf, StatePayload> {
                    override fun decode(buf: RegistryFriendlyByteBuf): StatePayload =
                        StatePayload(readSnapshot(buf))

                    override fun encode(buf: RegistryFriendlyByteBuf, payload: StatePayload) {
                        writeSnapshot(buf, payload.snapshot)
                    }
                }
        }
    }

    private class ActionPayload(
        val request: RewardRequest,
    ) : CustomPacketPayload {
        override fun type(): CustomPacketPayload.Type<out CustomPacketPayload> = TYPE

        companion object {
            val TYPE: CustomPacketPayload.Type<ActionPayload> =
                CustomPacketPayload.Type(createChannelId("ftbquests_action"))
            val CODEC: StreamCodec<RegistryFriendlyByteBuf, ActionPayload> =
                object : StreamCodec<RegistryFriendlyByteBuf, ActionPayload> {
                    override fun decode(buf: RegistryFriendlyByteBuf): ActionPayload =
                        ActionPayload(readRewardRequest(buf))

                    override fun encode(buf: RegistryFriendlyByteBuf, payload: ActionPayload) {
                        writeRewardRequest(buf, payload.request)
                    }
                }
        }
    }
    *///?}
}
