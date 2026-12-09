package com.cozooo.dlc_manager.compat.ftbquests;

import com.cozooo.dlc_manager.DlcManager;
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.ApplyModeOption;
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.ClientDlcSnapshot;
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.PromptStyleOption;
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.RewardAction;
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.RewardRequest;
import com.cozooo.dlc_manager.core.control.DlcControlEvents;
import com.cozooo.dlc_manager.platform.DlcPlatformServices;
import com.mojang.logging.LogUtils;
import dev.architectury.event.events.common.LifecycleEvent;
import dev.architectury.event.events.common.PlayerEvent;
import dev.architectury.networking.NetworkManager;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
//? if >=1.21.1 {
/*import dev.architectury.platform.Platform;
import dev.architectury.utils.Env;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
*///?}

public final class DlcFtbQuestsNetwork {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int MAX_COLLECTION_SIZE = 4096;
    private static final int MAX_STRING_LENGTH = 32767;
    private static final AtomicBoolean COMMON_REGISTERED = new AtomicBoolean(false);
    private static final AtomicBoolean CLIENT_REGISTERED = new AtomicBoolean(false);

    private static volatile Consumer<ServerPlayer> onSnapshotReceived;
    private static volatile Runnable onServerDlcChanged;

    //? if >=26.1 {
    /*private static net.minecraft.resources.Identifier createChannelId(String path) {
        return net.minecraft.resources.Identifier.fromNamespaceAndPath(DlcManager.MOD_ID, path);
    }
    *///?} elif >=1.21.1 {
    /*private static net.minecraft.resources.ResourceLocation createChannelId(String path) {
        return net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(DlcManager.MOD_ID, path);
    }
    *///?} else {
    private static net.minecraft.resources.ResourceLocation createChannelId(String path) {
        return new net.minecraft.resources.ResourceLocation(DlcManager.MOD_ID, path);
    }
    //?}

    //? if <1.21.1 {
    private static final net.minecraft.resources.ResourceLocation STATE_CHANNEL = createChannelId("ftbquests_state");
    private static final net.minecraft.resources.ResourceLocation ACTION_CHANNEL = createChannelId("ftbquests_action");
    //?}

    private DlcFtbQuestsNetwork() {
    }

    public static void setOnSnapshotReceived(Consumer<ServerPlayer> callback) {
        onSnapshotReceived = callback;
    }

    public static void setOnServerDlcChanged(Runnable callback) {
        onServerDlcChanged = callback;
    }

    public static void registerCommon() {
        if (!COMMON_REGISTERED.compareAndSet(false, true)) {
            return;
        }
        try {
            //? if >=1.21.1 {
            /*NetworkManager.registerReceiver(NetworkManager.Side.C2S, StatePayload.TYPE, StatePayload.CODEC, (payload, ctx) -> {
                if (payload == null) {
                    return;
                }
                ClientDlcSnapshot snapshot = payload.snapshot();
                ctx.queue(() -> handleClientSnapshot(ctx, snapshot));
            });
            if (Platform.getEnvironment() == Env.SERVER) {
                NetworkManager.registerS2CPayloadType(ActionPayload.TYPE, ActionPayload.CODEC);
            }
            *///?} else {
            NetworkManager.registerReceiver(NetworkManager.Side.C2S, STATE_CHANNEL, (buf, ctx) -> {
                ClientDlcSnapshot snapshot = readSnapshot(buf);
                ctx.queue(() -> handleClientSnapshot(ctx, snapshot));
            });
            //?}
        } catch (Throwable error) {
            LOGGER.warn("[dlc-manager] Failed to register FTB Quests common network channel", error);
        }

        PlayerEvent.PLAYER_QUIT.register(player -> {
            if (player != null) {
                DlcFtbQuestsLogic.removeSnapshot(player.getUUID());
            }
        });
        LifecycleEvent.SERVER_STOPPING.register(server -> DlcFtbQuestsLogic.clearSnapshots());
        DlcControlEvents.register(new DlcControlEvents.Listener() {
            @Override
            public void onStateChanged(DlcControlEvents.StateChangedEvent event) {
                notifyServerDlcChanged();
            }

            @Override
            public void onApplied(DlcControlEvents.AppliedEvent event) {
                notifyServerDlcChanged();
            }

            @Override
            public void onPresetChanged(DlcControlEvents.PresetChangedEvent event) {
                notifyServerDlcChanged();
            }

            @Override
            public void onReloadTriggered(DlcControlEvents.ReloadTriggeredEvent event) {
                if (event != null && "done".equals(event.getPhase())) {
                    notifyServerDlcChanged();
                }
            }
        });
    }

    public static void registerClientActionReceiver(Consumer<RewardRequest> handler) {
        if (handler == null || !CLIENT_REGISTERED.compareAndSet(false, true)) {
            return;
        }
        try {
            //? if >=1.21.1 {
            /*NetworkManager.registerReceiver(NetworkManager.Side.S2C, ActionPayload.TYPE, ActionPayload.CODEC, (payload, ctx) -> {
                if (payload == null) {
                    return;
                }
                RewardRequest request = payload.request();
                ctx.queue(() -> handler.accept(request));
            });
            *///?} else {
            NetworkManager.registerReceiver(NetworkManager.Side.S2C, ACTION_CHANNEL, (buf, ctx) -> {
                RewardRequest request = readRewardRequest(buf);
                ctx.queue(() -> handler.accept(request));
            });
            //?}
        } catch (Throwable error) {
            LOGGER.warn("[dlc-manager] Failed to register FTB Quests client network channel", error);
        }
    }

    public static boolean sendActionToPlayer(ServerPlayer player, RewardRequest request) {
        if (player == null || player.connection == null || request == null) {
            return false;
        }
        try {
            //? if >=1.21.1 {
            /*if (!NetworkManager.canPlayerReceive(player, ActionPayload.TYPE)) {
                return false;
            }
            NetworkManager.sendToPlayer(player, new ActionPayload(request));
            return true;
            *///?} else {
            if (!NetworkManager.canPlayerReceive(player, ACTION_CHANNEL)) {
                return false;
            }
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            writeRewardRequest(buf, request);
            NetworkManager.sendToPlayer(player, ACTION_CHANNEL, buf);
            return true;
            //?}
        } catch (Throwable error) {
            LOGGER.debug("[dlc-manager] Failed to send FTB Quests reward action to player", error);
            return false;
        }
    }

    public static void sendLocalSnapshotToServer() {
        if (DlcPlatformServices.isDedicatedServer() || !DlcPlatformServices.isModLoaded("ftbquests")) {
            return;
        }
        try {
            //? if >=1.21.1 {
            /*if (!NetworkManager.canServerReceive(StatePayload.TYPE)) {
                return;
            }
            ClientDlcSnapshot snapshot = DlcFtbQuestsLogic.captureLocalSnapshot();
            NetworkManager.sendToServer(new StatePayload(snapshot));
            *///?} else {
            if (!NetworkManager.canServerReceive(STATE_CHANNEL)) {
                return;
            }
            ClientDlcSnapshot snapshot = DlcFtbQuestsLogic.captureLocalSnapshot();
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            writeSnapshot(buf, snapshot);
            NetworkManager.sendToServer(STATE_CHANNEL, buf);
            //?}
        } catch (Throwable error) {
            LOGGER.debug("[dlc-manager] Failed to send FTB Quests client snapshot to server", error);
        }
    }

    private static void handleClientSnapshot(NetworkManager.PacketContext ctx, ClientDlcSnapshot snapshot) {
        if (ctx != null && ctx.getPlayer() instanceof ServerPlayer serverPlayer && snapshot != null) {
            DlcFtbQuestsLogic.updateSnapshot(serverPlayer.getUUID(), snapshot);
            Consumer<ServerPlayer> callback = onSnapshotReceived;
            if (callback != null) {
                callback.accept(serverPlayer);
            }
        }
    }

    private static void notifyServerDlcChanged() {
        Runnable callback = onServerDlcChanged;
        if (callback != null) {
            callback.run();
        }
    }

    static void writeSnapshot(FriendlyByteBuf buf, ClientDlcSnapshot snapshot) {
        ClientDlcSnapshot safe = snapshot == null ? DlcFtbQuestsLogic.captureLocalSnapshot() : snapshot;
        writeStringSet(buf, safe.getKnownIds());
        writeStringSet(buf, safe.getKnownIdentifiers());
        writeStringMap(buf, safe.getIdentifierToId());
        writeStringSet(buf, safe.getEnabledIds());
        writeStringSet(buf, safe.getActiveIds());
        writeStringSet(buf, safe.getKnownPresetIds());
        writeStringMap(buf, safe.getPresetAliasToId());
        writeStringSet(buf, safe.getEnabledPresetIds());
        writeStringSet(buf, safe.getActivePresetIds());
    }

    static ClientDlcSnapshot readSnapshot(FriendlyByteBuf buf) {
        Set<String> knownIds = readStringSet(buf);
        Set<String> knownIdentifiers = readStringSet(buf);
        Map<String, String> identifierToId = readStringMap(buf);
        Set<String> enabledIds = readStringSet(buf);
        Set<String> activeIds = readStringSet(buf);
        Set<String> knownPresetIds = readStringSet(buf);
        Map<String, String> presetAliasToId = readStringMap(buf);
        Set<String> enabledPresetIds = readStringSet(buf);
        Set<String> activePresetIds = readStringSet(buf);
        return new ClientDlcSnapshot(
            knownIds,
            knownIdentifiers,
            identifierToId,
            enabledIds,
            activeIds,
            knownPresetIds,
            presetAliasToId,
            enabledPresetIds,
            activePresetIds
        );
    }

    static void writeRewardRequest(FriendlyByteBuf buf, RewardRequest request) {
        buf.writeUtf(request.getAction().getId(), MAX_STRING_LENGTH);
        writeStringList(buf, request.getTargets());
        buf.writeUtf(request.getMode().getId(), MAX_STRING_LENGTH);
        buf.writeUtf(request.getPrompt().getId(), MAX_STRING_LENGTH);
        buf.writeBoolean(request.isAutoReload());
        buf.writeBoolean(request.isIncludeDependencies());
        buf.writeUtf(request.getMessage(), MAX_STRING_LENGTH);
    }

    static RewardRequest readRewardRequest(FriendlyByteBuf buf) {
        RewardAction action = RewardAction.fromId(buf.readUtf(MAX_STRING_LENGTH));
        List<String> targets = readStringList(buf);
        ApplyModeOption mode = ApplyModeOption.fromId(buf.readUtf(MAX_STRING_LENGTH));
        PromptStyleOption prompt = PromptStyleOption.fromId(buf.readUtf(MAX_STRING_LENGTH));
        boolean autoReload = buf.readBoolean();
        boolean includeDependencies = buf.readBoolean();
        String message = buf.readUtf(MAX_STRING_LENGTH);
        return new RewardRequest(action, targets, mode, prompt, autoReload, includeDependencies, message);
    }

    private static void writeStringSet(FriendlyByteBuf buf, Set<String> values) {
        int count = Math.min(values.size(), MAX_COLLECTION_SIZE);
        buf.writeVarInt(count);
        int written = 0;
        for (String value : values) {
            if (written >= count) {
                break;
            }
            buf.writeUtf(value == null ? "" : value, MAX_STRING_LENGTH);
            written++;
        }
    }

    private static Set<String> readStringSet(FriendlyByteBuf buf) {
        int size = Math.max(0, Math.min(buf.readVarInt(), MAX_COLLECTION_SIZE));
        Set<String> out = new LinkedHashSet<>(size);
        for (int i = 0; i < size; i++) {
            out.add(buf.readUtf(MAX_STRING_LENGTH));
        }
        return out;
    }

    private static void writeStringList(FriendlyByteBuf buf, List<String> values) {
        int count = Math.min(values.size(), MAX_COLLECTION_SIZE);
        buf.writeVarInt(count);
        for (int i = 0; i < count; i++) {
            String value = values.get(i);
            buf.writeUtf(value == null ? "" : value, MAX_STRING_LENGTH);
        }
    }

    private static List<String> readStringList(FriendlyByteBuf buf) {
        int size = Math.max(0, Math.min(buf.readVarInt(), MAX_COLLECTION_SIZE));
        List<String> out = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            out.add(buf.readUtf(MAX_STRING_LENGTH));
        }
        return out;
    }

    private static void writeStringMap(FriendlyByteBuf buf, Map<String, String> values) {
        int count = Math.min(values.size(), MAX_COLLECTION_SIZE);
        buf.writeVarInt(count);
        int written = 0;
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (written >= count) {
                break;
            }
            buf.writeUtf(entry.getKey() == null ? "" : entry.getKey(), MAX_STRING_LENGTH);
            buf.writeUtf(entry.getValue() == null ? "" : entry.getValue(), MAX_STRING_LENGTH);
            written++;
        }
    }

    private static Map<String, String> readStringMap(FriendlyByteBuf buf) {
        int size = Math.max(0, Math.min(buf.readVarInt(), MAX_COLLECTION_SIZE));
        Map<String, String> out = new LinkedHashMap<>(size);
        for (int i = 0; i < size; i++) {
            String key = buf.readUtf(MAX_STRING_LENGTH);
            String value = buf.readUtf(MAX_STRING_LENGTH);
            out.put(key, value);
        }
        return out;
    }

    //? if >=1.21.1 {
    /*private record StatePayload(ClientDlcSnapshot snapshot) implements CustomPacketPayload {
        private static final CustomPacketPayload.Type<StatePayload> TYPE =
            new CustomPacketPayload.Type<>(createChannelId("ftbquests_state"));
        private static final StreamCodec<RegistryFriendlyByteBuf, StatePayload> CODEC = new StreamCodec<>() {
            @Override
            public StatePayload decode(RegistryFriendlyByteBuf buf) {
                return new StatePayload(readSnapshot(buf));
            }

            @Override
            public void encode(RegistryFriendlyByteBuf buf, StatePayload payload) {
                writeSnapshot(buf, payload.snapshot());
            }
        };

        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    private record ActionPayload(RewardRequest request) implements CustomPacketPayload {
        private static final CustomPacketPayload.Type<ActionPayload> TYPE =
            new CustomPacketPayload.Type<>(createChannelId("ftbquests_action"));
        private static final StreamCodec<RegistryFriendlyByteBuf, ActionPayload> CODEC = new StreamCodec<>() {
            @Override
            public ActionPayload decode(RegistryFriendlyByteBuf buf) {
                return new ActionPayload(readRewardRequest(buf));
            }

            @Override
            public void encode(RegistryFriendlyByteBuf buf, ActionPayload payload) {
                writeRewardRequest(buf, payload.request());
            }
        };

        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }
    *///?}
}
