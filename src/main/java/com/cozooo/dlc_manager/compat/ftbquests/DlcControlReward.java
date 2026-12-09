package com.cozooo.dlc_manager.compat.ftbquests;

import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.ApplyModeOption;
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.PromptStyleOption;
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.RewardAction;
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.RewardExecutionResult;
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.RewardRequest;
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsLogic.RewardScope;
import com.cozooo.dlc_manager.platform.DlcPlatformServices;
import com.cozooo.dlc_manager.platform.DlcTextCompat;
import com.cozooo.dlc_manager.world.DlcWorldSync;
import dev.ftb.mods.ftbquests.quest.Quest;
import dev.ftb.mods.ftbquests.quest.reward.Reward;
import dev.ftb.mods.ftbquests.quest.reward.RewardType;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
//? if >=26.1 {
/*import com.mojang.serialization.Codec;
import de.marhali.json5.Json5Object;
import dev.ftb.mods.ftblibrary.client.config.EditableConfigGroup;
import dev.ftb.mods.ftblibrary.client.config.editable.EditableString;
import dev.ftb.mods.ftblibrary.json5.Json5Util;
import dev.ftb.mods.ftblibrary.util.NameMap;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.RegistryFriendlyByteBuf;
*///?} elif >=1.21.1 {
/*import dev.ftb.mods.ftblibrary.config.ConfigGroup;
import dev.ftb.mods.ftblibrary.config.NameMap;
import dev.ftb.mods.ftblibrary.config.StringConfig;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
*///?} else {
import dev.ftb.mods.ftblibrary.config.ConfigGroup;
import dev.ftb.mods.ftblibrary.config.NameMap;
import dev.ftb.mods.ftblibrary.config.StringConfig;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
//?}

public class DlcControlReward extends Reward {
    private static final NameMap<RewardAction> ACTION_MAP = NameMap.of(RewardAction.ENABLE, RewardAction.values())
        .id(RewardAction::getId)
        .name(value -> DlcTextCompat.translatable("dlc_manager.ftbquests.reward_action." + value.getId()))
        .create();
    private static final NameMap<ApplyModeOption> MODE_MAP = NameMap.of(ApplyModeOption.AUTO, ApplyModeOption.values())
        .id(ApplyModeOption::getId)
        .name(value -> DlcTextCompat.translatable("dlc_manager.ftbquests.apply_mode." + value.getId()))
        .create();
    private static final NameMap<PromptStyleOption> PROMPT_MAP = NameMap.of(PromptStyleOption.AUTO, PromptStyleOption.values())
        .id(PromptStyleOption::getId)
        .name(value -> DlcTextCompat.translatable("dlc_manager.ftbquests.prompt_style." + value.getId()))
        .create();
    private static final NameMap<RewardScope> SCOPE_MAP = NameMap.of(RewardScope.CLIENT, RewardScope.values())
        .id(RewardScope::getId)
        .name(value -> DlcTextCompat.translatable("dlc_manager.ftbquests.reward_scope." + value.getId()))
        .create();

    private RewardAction action = RewardAction.ENABLE;
    private List<String> targets = new ArrayList<>();
    private ApplyModeOption mode = ApplyModeOption.AUTO;
    private PromptStyleOption prompt = PromptStyleOption.AUTO;
    private RewardScope scope = RewardScope.CLIENT;
    private boolean autoReload = true;
    private boolean includeDependencies = true;
    private String message = "";

    //? if <1.20.1 {
    /*public DlcControlReward(Quest quest) {
        super(quest);
    }
    *///?} else {
    public DlcControlReward(long id, Quest quest) {
        super(id, quest);
    }
    //?}

    @Override
    public RewardType getType() {
        return DlcFtbQuestsCompat.DLC_CONTROL_REWARD;
    }

    //? if >=26.1 {
    /*@Override
    public void writeData(Json5Object json, HolderLookup.Provider provider) {
        super.writeData(json, provider);
        json.addProperty("action", action.getId());
        List<String> normalized = DlcFtbQuestsLogic.normalizeTargets(targets);
        if (!normalized.isEmpty()) {
            Json5Util.store(json, "targets", Codec.STRING.listOf(), normalized);
        }
        json.addProperty("mode", mode.getId());
        json.addProperty("prompt", prompt.getId());
        json.addProperty("scope", scope.getId());
        json.addProperty("auto_reload", autoReload);
        json.addProperty("include_dependencies", includeDependencies);
        if (!message.isEmpty()) {
            json.addProperty("message", message);
        }
    }

    @Override
    public void readData(Json5Object json, HolderLookup.Provider provider) {
        super.readData(json, provider);
        action = RewardAction.fromId(Json5Util.getString(json, "action").orElse(RewardAction.ENABLE.getId()));
        List<String> loadedTargets = Json5Util.fetch(json, "targets", Codec.STRING.listOf()).orElse(null);
        if (loadedTargets != null) {
            targets = new ArrayList<>(DlcFtbQuestsLogic.normalizeTargets(loadedTargets));
        } else {
            String single = Json5Util.getString(json, "targets").orElse("");
            targets = new ArrayList<>(single.isBlank() ? List.of() : List.of(single.trim()));
        }
        mode = ApplyModeOption.fromId(Json5Util.getString(json, "mode").orElse(ApplyModeOption.AUTO.getId()));
        prompt = PromptStyleOption.fromId(Json5Util.getString(json, "prompt").orElse(PromptStyleOption.AUTO.getId()));
        scope = RewardScope.fromId(Json5Util.getString(json, "scope").orElse(RewardScope.CLIENT.getId()));
        autoReload = Json5Util.getBoolean(json, "auto_reload").orElse(true);
        includeDependencies = Json5Util.getBoolean(json, "include_dependencies").orElse(true);
        message = Json5Util.getString(json, "message").orElse("");
    }

    @Override
    public void writeNetData(RegistryFriendlyByteBuf buffer) {
        super.writeNetData(buffer);
        writeCommonNetData(buffer);
    }

    @Override
    public void readNetData(RegistryFriendlyByteBuf buffer) {
        super.readNetData(buffer);
        readCommonNetData(buffer);
    }

    @Override
    public void fillConfigGroup(EditableConfigGroup config) {
        super.fillConfigGroup(config);
        config.addEnum("action", action, v -> action = v, ACTION_MAP)
            .setNameKey("dlc_manager.ftbquests.reward.action");
        config.addList("targets", targets, new EditableString(), "")
            .setNameKey("dlc_manager.ftbquests.reward.targets");
        config.addEnum("mode", mode, v -> mode = v, MODE_MAP)
            .setNameKey("dlc_manager.ftbquests.reward.mode");
        config.addEnum("prompt", prompt, v -> prompt = v, PROMPT_MAP)
            .setNameKey("dlc_manager.ftbquests.reward.prompt");
        config.addEnum("scope", scope, v -> scope = v, SCOPE_MAP)
            .setNameKey("dlc_manager.ftbquests.reward.scope");
        config.addBool("auto_reload", autoReload, v -> autoReload = v, true)
            .setNameKey("dlc_manager.ftbquests.reward.auto_reload");
        config.addBool("include_dependencies", includeDependencies, v -> includeDependencies = v, true)
            .setNameKey("dlc_manager.ftbquests.reward.include_dependencies");
        config.addString("message", message, v -> message = v, "")
            .setNameKey("dlc_manager.ftbquests.reward.message");
    }

    @Override
    public boolean claim(ServerPlayer player, boolean notify) {
        return executeClaim(player);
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
        writeCommonNetData(buffer);
    }

    @Override
    public void readNetData(RegistryFriendlyByteBuf buffer) {
        super.readNetData(buffer);
        readCommonNetData(buffer);
    }

    @Override
    public void fillConfigGroup(ConfigGroup config) {
        super.fillConfigGroup(config);
        addCommonConfig(config);
    }

    @Override
    public boolean claim(ServerPlayer player, boolean notify) {
        return executeClaim(player);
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
        writeCommonNetData(buffer);
    }

    @Override
    public void readNetData(FriendlyByteBuf buffer) {
        super.readNetData(buffer);
        readCommonNetData(buffer);
    }

    @Override
    public void fillConfigGroup(ConfigGroup config) {
        super.fillConfigGroup(config);
        addCommonConfig(config);
    }

    @Override
    public void claim(ServerPlayer player, boolean notify) {
        executeClaim(player);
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
        writeCommonNetData(buffer);
    }

    @Override
    public void readNetData(FriendlyByteBuf buffer) {
        super.readNetData(buffer);
        readCommonNetData(buffer);
    }

    @Override
    public void getConfig(ConfigGroup config) {
        super.getConfig(config);
        addCommonConfig(config);
    }

    @Override
    public void claim(ServerPlayer player, boolean notify) {
        executeClaim(player);
    }
    *///?}

    //? if <26.1 {
    private void writeNbtFields(CompoundTag nbt) {
        nbt.putString("action", action.getId());
        ListTag targetsTag = new ListTag();
        for (String target : DlcFtbQuestsLogic.normalizeTargets(targets)) {
            targetsTag.add(StringTag.valueOf(target));
        }
        nbt.put("targets", targetsTag);
        nbt.putString("mode", mode.getId());
        nbt.putString("prompt", prompt.getId());
        nbt.putString("scope", scope.getId());
        nbt.putBoolean("auto_reload", autoReload);
        nbt.putBoolean("include_dependencies", includeDependencies);
        if (!message.isEmpty()) {
            nbt.putString("message", message);
        }
    }

    private void readNbtFields(CompoundTag nbt) {
        action = RewardAction.fromId(nbt.getString("action"));
        List<String> loadedTargets = new ArrayList<>();
        if (nbt.contains("targets", 8)) {
            String single = nbt.getString("targets");
            if (!single.isBlank()) {
                loadedTargets.add(single.trim());
            }
        } else {
            ListTag targetsTag = nbt.getList("targets", 8);
            for (int i = 0; i < targetsTag.size(); i++) {
                String value = targetsTag.getString(i);
                if (!value.isBlank()) {
                    loadedTargets.add(value.trim());
                }
            }
        }
        targets = loadedTargets;
        mode = ApplyModeOption.fromId(nbt.getString("mode"));
        prompt = PromptStyleOption.fromId(nbt.getString("prompt"));
        scope = RewardScope.fromId(nbt.getString("scope"));
        autoReload = !nbt.contains("auto_reload") || nbt.getBoolean("auto_reload");
        includeDependencies = !nbt.contains("include_dependencies") || nbt.getBoolean("include_dependencies");
        message = nbt.getString("message");
    }

    private void addCommonConfig(ConfigGroup config) {
        config.addEnum("action", action, v -> action = v, ACTION_MAP)
            .setNameKey("dlc_manager.ftbquests.reward.action");
        config.addList("targets", targets, new StringConfig(), "")
            .setNameKey("dlc_manager.ftbquests.reward.targets");
        config.addEnum("mode", mode, v -> mode = v, MODE_MAP)
            .setNameKey("dlc_manager.ftbquests.reward.mode");
        config.addEnum("prompt", prompt, v -> prompt = v, PROMPT_MAP)
            .setNameKey("dlc_manager.ftbquests.reward.prompt");
        config.addEnum("scope", scope, v -> scope = v, SCOPE_MAP)
            .setNameKey("dlc_manager.ftbquests.reward.scope");
        config.addBool("auto_reload", autoReload, v -> autoReload = v, true)
            .setNameKey("dlc_manager.ftbquests.reward.auto_reload");
        config.addBool("include_dependencies", includeDependencies, v -> includeDependencies = v, true)
            .setNameKey("dlc_manager.ftbquests.reward.include_dependencies");
        config.addString("message", message, v -> message = v, "")
            .setNameKey("dlc_manager.ftbquests.reward.message");
    }
    //?}

    private void writeCommonNetData(FriendlyByteBuf buffer) {
        buffer.writeUtf(action.getId(), Short.MAX_VALUE);
        List<String> normalized = DlcFtbQuestsLogic.normalizeTargets(targets);
        buffer.writeVarInt(normalized.size());
        for (String target : normalized) {
            buffer.writeUtf(target, Short.MAX_VALUE);
        }
        buffer.writeUtf(mode.getId(), Short.MAX_VALUE);
        buffer.writeUtf(prompt.getId(), Short.MAX_VALUE);
        buffer.writeUtf(scope.getId(), Short.MAX_VALUE);
        buffer.writeBoolean(autoReload);
        buffer.writeBoolean(includeDependencies);
        buffer.writeUtf(message, Short.MAX_VALUE);
    }

    private void readCommonNetData(FriendlyByteBuf buffer) {
        action = RewardAction.fromId(buffer.readUtf(Short.MAX_VALUE));
        int count = Math.max(0, Math.min(buffer.readVarInt(), 4096));
        List<String> loaded = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String value = buffer.readUtf(Short.MAX_VALUE);
            if (!value.isBlank()) {
                loaded.add(value.trim());
            }
        }
        targets = loaded;
        mode = ApplyModeOption.fromId(buffer.readUtf(Short.MAX_VALUE));
        prompt = PromptStyleOption.fromId(buffer.readUtf(Short.MAX_VALUE));
        scope = RewardScope.fromId(buffer.readUtf(Short.MAX_VALUE));
        autoReload = buffer.readBoolean();
        includeDependencies = buffer.readBoolean();
        message = buffer.readUtf(Short.MAX_VALUE);
    }

    private boolean executeClaim(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        RewardRequest request = new RewardRequest(action, targets, mode, prompt, autoReload, includeDependencies, message);
        MinecraftServer server = DlcWorldSync.currentServer();
        boolean dedicated = server != null ? server.isDedicatedServer() : DlcPlatformServices.isDedicatedServer();
        boolean localClient = DlcFtbQuestsLogic.isLocalClientPlayer(player.getUUID(), dedicated);

        if (localClient) {
            RewardExecutionResult result = DlcFtbQuestsLogic.executeRewardLocally(request);
            if (!result.isOk() && !result.getMessage().isBlank()) {
                sendPlayerMessage(player, DlcTextCompat.literal(result.getMessage()).withStyle(ChatFormatting.RED));
            }
            DlcFtbQuestsCompat.checkTasks(player);
            return result.isOk();
        }

        boolean ok = true;
        if (scope == RewardScope.SERVER || scope == RewardScope.BOTH) {
            RewardExecutionResult serverResult = DlcFtbQuestsLogic.executeRewardLocally(request);
            if (!serverResult.isOk()) {
                ok = false;
                if (!serverResult.getMessage().isBlank()) {
                    sendPlayerMessage(player, DlcTextCompat.literal(serverResult.getMessage()).withStyle(ChatFormatting.RED));
                }
            }
            DlcFtbQuestsCompat.checkAllOnlinePlayers(server);
        }
        if (scope == RewardScope.CLIENT || scope == RewardScope.BOTH) {
            if (!DlcFtbQuestsNetwork.sendActionToPlayer(player, request)) {
                ok = false;
                sendPlayerMessage(
                    player,
                    DlcTextCompat.translatable("dlc_manager.ftbquests.reward.client_channel_unavailable").withStyle(ChatFormatting.YELLOW)
                );
            }
        }
        return ok;
    }

    private static void sendPlayerMessage(ServerPlayer player, Component msg) {
        //? if >=1.19.2 {
        player.sendSystemMessage(msg);
        //?} else {
        /*player.sendMessage(msg, net.minecraft.Util.NIL_UUID);
        *///?}
    }

    @Override
    public MutableComponent getAltTitle() {
        List<String> normalized = DlcFtbQuestsLogic.normalizeTargets(targets);
        MutableComponent actionLabel = DlcTextCompat.translatable("dlc_manager.ftbquests.reward_action." + action.getId());
        if (normalized.isEmpty()) {
            return DlcTextCompat.translatable("dlc_manager.ftbquests.reward.alt_title_no_target", actionLabel);
        }
        return DlcTextCompat.translatable(
            "dlc_manager.ftbquests.reward.alt_title",
            actionLabel,
            DlcTextCompat.literal(String.join(", ", normalized)).withStyle(ChatFormatting.YELLOW)
        );
    }
}
