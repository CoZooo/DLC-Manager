package com.cozooo.dlc_manager.compat.ftbquests;

import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.ExpectedState;
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.StatusScope;
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.TargetType;
import com.cozooo.dlc_manager.core.control.DlcControlService;
import com.cozooo.dlc_manager.platform.DlcPlatformServices;
import com.cozooo.dlc_manager.platform.DlcTextCompat;
import com.cozooo.dlc_manager.world.DlcWorldSync;
import dev.ftb.mods.ftbquests.quest.Quest;
import dev.ftb.mods.ftbquests.quest.TeamData;
import dev.ftb.mods.ftbquests.quest.task.Task;
import dev.ftb.mods.ftbquests.quest.task.TaskType;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
//? if >=26.1 {
/*import de.marhali.json5.Json5Object;
import dev.ftb.mods.ftblibrary.client.config.EditableConfigGroup;
import dev.ftb.mods.ftblibrary.json5.Json5Util;
import dev.ftb.mods.ftblibrary.util.NameMap;
import dev.ftb.mods.ftbquests.quest.task.TaskClient;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.RegistryFriendlyByteBuf;
*///?} elif >=1.21.1 {
/*import dev.ftb.mods.ftblibrary.config.ConfigGroup;
import dev.ftb.mods.ftblibrary.config.NameMap;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
*///?} else {
import dev.ftb.mods.ftblibrary.config.ConfigGroup;
import dev.ftb.mods.ftblibrary.config.NameMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
//?}

public class DlcStatusTask extends Task {
    private static final NameMap<TargetType> TARGET_TYPE_MAP = NameMap.of(TargetType.DLC, TargetType.values())
        .id(TargetType::getId)
        .name(value -> DlcTextCompat.translatable("dlc_manager.ftbquests.target_type." + value.getId()))
        .create();
    private static final NameMap<ExpectedState> EXPECTED_STATE_MAP = NameMap.of(ExpectedState.ACTIVE, ExpectedState.values())
        .id(ExpectedState::getId)
        .name(value -> DlcTextCompat.translatable("dlc_manager.ftbquests.expected_state." + value.getId()))
        .create();
    private static final NameMap<StatusScope> STATUS_SCOPE_MAP = NameMap.of(StatusScope.AUTO, StatusScope.values())
        .id(StatusScope::getId)
        .name(value -> DlcTextCompat.translatable("dlc_manager.ftbquests.status_scope." + value.getId()))
        .create();
    private static final AtomicBoolean CHECK_TASK_SEQUENCE_SUPPORTED = new AtomicBoolean(true);

    private TargetType targetType = TargetType.DLC;
    private String target = "";
    private ExpectedState expectedState = ExpectedState.ACTIVE;
    private StatusScope scope = StatusScope.AUTO;
    private boolean openUiOnClick = true;

    //? if <1.20.1 {
    /*public DlcStatusTask(Quest quest) {
        super(quest);
    }
    *///?} else {
    public DlcStatusTask(long id, Quest quest) {
        super(id, quest);
    }
    //?}

    @Override
    public TaskType getType() {
        return DlcFtbQuestsCompat.DLC_STATUS_TASK;
    }

    @Override
    public long getMaxProgress() {
        return 1L;
    }

    @Override
    public String formatMaxProgress() {
        return "1";
    }

    @Override
    public String formatProgress(TeamData teamData, long progress) {
        return progress >= 1L ? "1" : "0";
    }

    @Override
    public int autoSubmitOnPlayerTick() {
        return 0;
    }

    @Override
    public boolean checkOnLogin() {
        return true;
    }

    public boolean canSubmit(TeamData teamData, ServerPlayer player) {
        if (player == null) {
            return false;
        }
        MinecraftServer server = DlcWorldSync.currentServer();
        boolean dedicated = server != null ? server.isDedicatedServer() : DlcPlatformServices.isDedicatedServer();
        boolean localClient = DlcFtbQuestsLogic.isLocalClientPlayer(player.getUUID(), dedicated);
        return DlcFtbQuestsLogic.evaluatePlayerStatus(targetType, target, expectedState, scope, player.getUUID(), localClient);
    }

    @Override
    public void submitTask(TeamData teamData, ServerPlayer player, ItemStack craftedItem) {
        //? if <1.20.1 {
        /*if (teamData != null && !teamData.isCompleted(this) && canSubmit(teamData, player)) {
            teamData.setProgress(this, 1L);
        }
        *///?} else {
        if (teamData != null && !teamData.isCompleted(this) && isTaskSequenceReady(teamData) && canSubmit(teamData, player)) {
            teamData.setProgress(this, 1L);
        }
        //?}
    }

    //? if >=1.20.1 {
    private boolean isTaskSequenceReady(TeamData teamData) {
        if (!CHECK_TASK_SEQUENCE_SUPPORTED.get()) {
            return true;
        }
        try {
            return checkTaskSequence(teamData);
        } catch (NoSuchMethodError ignored) {
            CHECK_TASK_SEQUENCE_SUPPORTED.set(false);
            return true;
        }
    }
    //?}

    //? if >=26.1 {
    /*@Override
    public void writeData(Json5Object json, HolderLookup.Provider provider) {
        super.writeData(json, provider);
        json.addProperty("target_type", targetType.getId());
        json.addProperty("target", target);
        json.addProperty("expected_state", expectedState.getId());
        json.addProperty("scope", scope.getId());
        json.addProperty("open_ui_on_click", openUiOnClick);
    }

    @Override
    public void readData(Json5Object json, HolderLookup.Provider provider) {
        super.readData(json, provider);
        targetType = TargetType.fromId(Json5Util.getString(json, "target_type").orElse(TargetType.DLC.getId()));
        target = Json5Util.getString(json, "target").orElse("");
        expectedState = ExpectedState.fromId(Json5Util.getString(json, "expected_state").orElse(ExpectedState.ACTIVE.getId()));
        scope = StatusScope.fromId(Json5Util.getString(json, "scope").orElse(StatusScope.AUTO.getId()));
        openUiOnClick = Json5Util.getBoolean(json, "open_ui_on_click").orElse(true);
    }

    @Override
    public void writeNetData(RegistryFriendlyByteBuf buffer) {
        super.writeNetData(buffer);
        buffer.writeUtf(targetType.getId(), Short.MAX_VALUE);
        buffer.writeUtf(target, Short.MAX_VALUE);
        buffer.writeUtf(expectedState.getId(), Short.MAX_VALUE);
        buffer.writeUtf(scope.getId(), Short.MAX_VALUE);
        buffer.writeBoolean(openUiOnClick);
    }

    @Override
    public void readNetData(RegistryFriendlyByteBuf buffer) {
        super.readNetData(buffer);
        targetType = TargetType.fromId(buffer.readUtf(Short.MAX_VALUE));
        target = buffer.readUtf(Short.MAX_VALUE);
        expectedState = ExpectedState.fromId(buffer.readUtf(Short.MAX_VALUE));
        scope = StatusScope.fromId(buffer.readUtf(Short.MAX_VALUE));
        openUiOnClick = buffer.readBoolean();
    }

    @Override
    public void fillConfigGroup(EditableConfigGroup config) {
        super.fillConfigGroup(config);
        config.addEnum("target_type", targetType, v -> targetType = v, TARGET_TYPE_MAP)
            .setNameKey("dlc_manager.ftbquests.task.target_type");
        config.addString("target", target, v -> target = v, "")
            .setNameKey("dlc_manager.ftbquests.task.target");
        config.addEnum("expected_state", expectedState, v -> expectedState = v, EXPECTED_STATE_MAP)
            .setNameKey("dlc_manager.ftbquests.task.expected_state");
        config.addEnum("scope", scope, v -> scope = v, STATUS_SCOPE_MAP)
            .setNameKey("dlc_manager.ftbquests.task.scope");
        config.addBool("open_ui_on_click", openUiOnClick, v -> openUiOnClick = v, true)
            .setNameKey("dlc_manager.ftbquests.task.open_ui_on_click");
    }

    @Override
    public TaskClient client() {
        return ClientHandler.INSTANCE;
    }

    private enum ClientHandler implements TaskClient {
        INSTANCE;

        @Override
        public void onButtonClicked(Task task, dev.ftb.mods.ftblibrary.client.gui.widget.Button button, boolean canClick) {
            if (!canClick || !(task instanceof DlcStatusTask statusTask)) {
                return;
            }
            DlcFtbQuestsNetwork.sendLocalSnapshotToServer();
            try {
                TaskClient.super.onButtonClicked(task, button, true);
            } catch (Throwable ignored) {
            }
            if (DlcFtbQuestsLogic.shouldOpenUiOnTaskClick(
                statusTask.targetType,
                statusTask.target,
                statusTask.expectedState,
                statusTask.scope,
                statusTask.openUiOnClick,
                DlcWorldSync.currentServer() != null
            )) {
                DlcControlService.openScreen(DlcFtbQuestsLogic.resolveUiPageForTask(statusTask.targetType));
            }
        }
    }
    *///?} elif >=1.21.1 {
    /*@Override
    public void writeData(CompoundTag nbt, HolderLookup.Provider provider) {
        super.writeData(nbt, provider);
        writeNbtFields(nbt);
    }

    @Override
    public void readData(CompoundTag nbt, HolderLookup.Provider provider) {
        super.readData(nbt, provider);
        readNbtFields(nbt);
    }

    @Override
    public void writeNetData(RegistryFriendlyByteBuf buffer) {
        super.writeNetData(buffer);
        buffer.writeUtf(targetType.getId(), Short.MAX_VALUE);
        buffer.writeUtf(target, Short.MAX_VALUE);
        buffer.writeUtf(expectedState.getId(), Short.MAX_VALUE);
        buffer.writeUtf(scope.getId(), Short.MAX_VALUE);
        buffer.writeBoolean(openUiOnClick);
    }

    @Override
    public void readNetData(RegistryFriendlyByteBuf buffer) {
        super.readNetData(buffer);
        targetType = TargetType.fromId(buffer.readUtf(Short.MAX_VALUE));
        target = buffer.readUtf(Short.MAX_VALUE);
        expectedState = ExpectedState.fromId(buffer.readUtf(Short.MAX_VALUE));
        scope = StatusScope.fromId(buffer.readUtf(Short.MAX_VALUE));
        openUiOnClick = buffer.readBoolean();
    }

    @Override
    public void fillConfigGroup(ConfigGroup config) {
        super.fillConfigGroup(config);
        addCommonConfig(config);
    }
    *///?} elif >=1.20.1 {
    @Override
    public void writeData(CompoundTag nbt) {
        super.writeData(nbt);
        writeNbtFields(nbt);
    }

    @Override
    public void readData(CompoundTag nbt) {
        super.readData(nbt);
        readNbtFields(nbt);
    }

    @Override
    public void writeNetData(FriendlyByteBuf buffer) {
        super.writeNetData(buffer);
        buffer.writeUtf(targetType.getId(), Short.MAX_VALUE);
        buffer.writeUtf(target, Short.MAX_VALUE);
        buffer.writeUtf(expectedState.getId(), Short.MAX_VALUE);
        buffer.writeUtf(scope.getId(), Short.MAX_VALUE);
        buffer.writeBoolean(openUiOnClick);
    }

    @Override
    public void readNetData(FriendlyByteBuf buffer) {
        super.readNetData(buffer);
        targetType = TargetType.fromId(buffer.readUtf(Short.MAX_VALUE));
        target = buffer.readUtf(Short.MAX_VALUE);
        expectedState = ExpectedState.fromId(buffer.readUtf(Short.MAX_VALUE));
        scope = StatusScope.fromId(buffer.readUtf(Short.MAX_VALUE));
        openUiOnClick = buffer.readBoolean();
    }

    @Override
    public void fillConfigGroup(ConfigGroup config) {
        super.fillConfigGroup(config);
        addCommonConfig(config);
    }
    //?} else {
    /*@Override
    public void writeData(CompoundTag nbt) {
        super.writeData(nbt);
        writeNbtFields(nbt);
    }

    @Override
    public void readData(CompoundTag nbt) {
        super.readData(nbt);
        readNbtFields(nbt);
    }

    @Override
    public void writeNetData(FriendlyByteBuf buffer) {
        super.writeNetData(buffer);
        buffer.writeUtf(targetType.getId(), Short.MAX_VALUE);
        buffer.writeUtf(target, Short.MAX_VALUE);
        buffer.writeUtf(expectedState.getId(), Short.MAX_VALUE);
        buffer.writeUtf(scope.getId(), Short.MAX_VALUE);
        buffer.writeBoolean(openUiOnClick);
    }

    @Override
    public void readNetData(FriendlyByteBuf buffer) {
        super.readNetData(buffer);
        targetType = TargetType.fromId(buffer.readUtf(Short.MAX_VALUE));
        target = buffer.readUtf(Short.MAX_VALUE);
        expectedState = ExpectedState.fromId(buffer.readUtf(Short.MAX_VALUE));
        scope = StatusScope.fromId(buffer.readUtf(Short.MAX_VALUE));
        openUiOnClick = buffer.readBoolean();
    }

    @Override
    public void getConfig(ConfigGroup config) {
        super.getConfig(config);
        addCommonConfig(config);
    }
    *///?}

    //? if <26.1 {
    private void writeNbtFields(CompoundTag nbt) {
        nbt.putString("target_type", targetType.getId());
        nbt.putString("target", target);
        nbt.putString("expected_state", expectedState.getId());
        nbt.putString("scope", scope.getId());
        nbt.putBoolean("open_ui_on_click", openUiOnClick);
    }

    private void readNbtFields(CompoundTag nbt) {
        targetType = TargetType.fromId(nbt.getString("target_type"));
        target = nbt.getString("target");
        expectedState = ExpectedState.fromId(nbt.getString("expected_state"));
        scope = StatusScope.fromId(nbt.getString("scope"));
        openUiOnClick = !nbt.contains("open_ui_on_click") || nbt.getBoolean("open_ui_on_click");
    }

    private void addCommonConfig(ConfigGroup config) {
        config.addEnum("target_type", targetType, v -> targetType = v, TARGET_TYPE_MAP)
            .setNameKey("dlc_manager.ftbquests.task.target_type");
        config.addString("target", target, v -> target = v, "")
            .setNameKey("dlc_manager.ftbquests.task.target");
        config.addEnum("expected_state", expectedState, v -> expectedState = v, EXPECTED_STATE_MAP)
            .setNameKey("dlc_manager.ftbquests.task.expected_state");
        config.addEnum("scope", scope, v -> scope = v, STATUS_SCOPE_MAP)
            .setNameKey("dlc_manager.ftbquests.task.scope");
        config.addBool("open_ui_on_click", openUiOnClick, v -> openUiOnClick = v, true)
            .setNameKey("dlc_manager.ftbquests.task.open_ui_on_click");
    }

    private void handleButtonClicked(dev.ftb.mods.ftblibrary.ui.Button button, boolean canClick) {
        if (!canClick) {
            return;
        }
        DlcFtbQuestsNetwork.sendLocalSnapshotToServer();
        try {
            super.onButtonClicked(button, true);
        } catch (Throwable ignored) {
        }
        if (DlcFtbQuestsLogic.shouldOpenUiOnTaskClick(
            targetType,
            target,
            expectedState,
            scope,
            openUiOnClick,
            DlcWorldSync.currentServer() != null
        )) {
            DlcControlService.openScreen(DlcFtbQuestsLogic.resolveUiPageForTask(targetType));
        }
    }
    //?}

    //? if <26.1 && fabric {
    /*@Override
    @net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
    public void onButtonClicked(dev.ftb.mods.ftblibrary.ui.Button button, boolean canClick) {
        handleButtonClicked(button, canClick);
    }
    *///?} elif <26.1 && neoforge {
    /*@Override
    @net.neoforged.api.distmarker.OnlyIn(net.neoforged.api.distmarker.Dist.CLIENT)
    public void onButtonClicked(dev.ftb.mods.ftblibrary.ui.Button button, boolean canClick) {
        handleButtonClicked(button, canClick);
    }
    *///?} elif <26.1 && forge {
    @Override
    @net.minecraftforge.api.distmarker.OnlyIn(net.minecraftforge.api.distmarker.Dist.CLIENT)
    public void onButtonClicked(dev.ftb.mods.ftblibrary.ui.Button button, boolean canClick) {
        handleButtonClicked(button, canClick);
    }
    //?}

    @Override
    public MutableComponent getAltTitle() {
        if (target == null || target.isBlank()) {
            return DlcTextCompat.translatable("ftbquests.task.dlc_manager.dlc_status");
        }
        return DlcTextCompat.translatable(
            "dlc_manager.ftbquests.task.alt_title",
            DlcTextCompat.translatable("dlc_manager.ftbquests.target_type." + targetType.getId()),
            DlcTextCompat.literal(target).withStyle(ChatFormatting.YELLOW),
            DlcTextCompat.translatable("dlc_manager.ftbquests.expected_state." + expectedState.getId())
        );
    }
}
