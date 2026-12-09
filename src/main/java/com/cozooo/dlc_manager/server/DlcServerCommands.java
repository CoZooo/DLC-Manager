package com.cozooo.dlc_manager.server;

import com.cozooo.dlc_manager.core.control.DlcControlService;
import com.cozooo.dlc_manager.platform.DlcPlatformServices;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import dev.architectury.event.events.common.CommandRegistrationEvent;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SharedSuggestionProvider;
//? if >=26.1 {
/*import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.server.permissions.Permissions;
*///?}

public final class DlcServerCommands {
    private static final List<String> LIST_FILTERS = List.of(
        "all",
        "enabled",
        "disabled",
        "pending",
        "mod",
        "resource_pack",
        "data_pack",
        "tacz_pack",
        "dlc_pack",
        "collection"
    );
    private static final List<String> APPLY_MODES = List.of("auto", "reload", "restart");
    private static final List<String> PROMPT_STYLES = List.of("auto", "toast", "chat", "dialog", "none");
    private static final List<String> RELOAD_KINDS = List.of("all", "resources", "datapacks");

    private static final SuggestionProvider<CommandSourceStack> TARGET_SUGGESTIONS =
        (ctx, builder) -> SharedSuggestionProvider.suggest(DlcControlService.suggestTargets(), builder);
    private static final SuggestionProvider<CommandSourceStack> PRESET_SUGGESTIONS =
        (ctx, builder) -> SharedSuggestionProvider.suggest(DlcControlService.suggestPresets(), builder);
    private static final SuggestionProvider<CommandSourceStack> LIST_FILTER_SUGGESTIONS =
        (ctx, builder) -> SharedSuggestionProvider.suggest(LIST_FILTERS, builder);
    private static final SuggestionProvider<CommandSourceStack> APPLY_MODE_SUGGESTIONS =
        (ctx, builder) -> SharedSuggestionProvider.suggest(APPLY_MODES, builder);
    private static final SuggestionProvider<CommandSourceStack> PROMPT_STYLE_SUGGESTIONS =
        (ctx, builder) -> SharedSuggestionProvider.suggest(PROMPT_STYLES, builder);
    private static final SuggestionProvider<CommandSourceStack> RELOAD_KIND_SUGGESTIONS =
        (ctx, builder) -> SharedSuggestionProvider.suggest(RELOAD_KINDS, builder);

    private DlcServerCommands() {
    }

    public static void register() {
        //? if >=1.19.2 {
        CommandRegistrationEvent.EVENT.register((dispatcher, registryAccess, environment) -> register(dispatcher));
        //?} else {
        /*CommandRegistrationEvent.EVENT.register((dispatcher, environment) -> register(dispatcher));
        *///?}
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        if (dispatcher == null) {
            return;
        }
        LiteralArgumentBuilder<CommandSourceStack> root = buildControlSubtree(literal("dlcmanager"))
            .then(buildServerSubtree());
        dispatcher.register(root);

        if (DlcPlatformServices.isModLoaded("kubejs")) {
            dispatcher.register(literal("kubejs").then(buildControlSubtree(literal("dlc"))));
            //? if >=26.1 {
            /*dispatcher.register(literal("kjs").then(buildControlSubtree(literal("dlc"))));
            *///?}
        }
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildServerSubtree() {
        return literal("server")
            .requires(DlcServerCommands::hasPermission)
            .executes(ctx -> DlcServerCommandHandlers.handleServerManager(ctx.getSource()))
            .then(literal("update")
                .executes(ctx -> DlcServerCommandHandlers.handleServerUpdate(ctx.getSource())))
            .then(literal("updatemanager")
                .executes(ctx -> DlcServerCommandHandlers.handleServerUpdateManager(ctx.getSource())))
            .then(literal("selfupdate")
                .executes(ctx -> DlcServerCommandHandlers.handleServerSelfUpdate(ctx.getSource())));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildControlSubtree(LiteralArgumentBuilder<CommandSourceStack> root) {
        return root
            .then(literal("help")
                .requires(DlcServerCommands::canQuery)
                .executes(ctx -> DlcServerCommandHandlers.handleHelp(ctx.getSource())))
            .then(literal("status")
                .requires(DlcServerCommands::canQuery)
                .executes(ctx -> DlcServerCommandHandlers.handleStatus(ctx.getSource())))
            .then(literal("version")
                .requires(DlcServerCommands::canQuery)
                .executes(ctx -> DlcServerCommandHandlers.handleVersion(ctx.getSource())))
            .then(literal("pending")
                .requires(DlcServerCommands::canQuery)
                .executes(ctx -> DlcServerCommandHandlers.handlePending(ctx.getSource())))
            .then(literal("list")
                .requires(DlcServerCommands::canQuery)
                .executes(ctx -> DlcServerCommandHandlers.handleList(ctx.getSource(), "all"))
                .then(argument("filter", StringArgumentType.word())
                    .suggests(LIST_FILTER_SUGGESTIONS)
                    .executes(ctx -> DlcServerCommandHandlers.handleList(ctx.getSource(), StringArgumentType.getString(ctx, "filter")))))
            .then(literal("info")
                .requires(DlcServerCommands::canQuery)
                .then(argument("target", StringArgumentType.string())
                    .suggests(TARGET_SUGGESTIONS)
                    .executes(ctx -> DlcServerCommandHandlers.handleInfo(ctx.getSource(), StringArgumentType.getString(ctx, "target")))))
            .then(literal("check")
                .requires(DlcServerCommands::canQuery)
                .then(argument("target", StringArgumentType.string())
                    .suggests(TARGET_SUGGESTIONS)
                    .executes(ctx -> DlcServerCommandHandlers.handleCheck(ctx.getSource(), StringArgumentType.getString(ctx, "target")))))
            .then(literal("enable")
                .requires(DlcServerCommands::hasPermission)
                .then(argument("target", StringArgumentType.string())
                    .suggests(TARGET_SUGGESTIONS)
                    .executes(ctx -> DlcServerCommandHandlers.handleSetEnabledNow(ctx.getSource(), StringArgumentType.getString(ctx, "target"), true, "auto"))
                    .then(argument("mode", StringArgumentType.word())
                        .suggests(APPLY_MODE_SUGGESTIONS)
                        .executes(ctx -> DlcServerCommandHandlers.handleSetEnabledNow(
                            ctx.getSource(),
                            StringArgumentType.getString(ctx, "target"),
                            true,
                            StringArgumentType.getString(ctx, "mode")
                        )))))
            .then(literal("disable")
                .requires(DlcServerCommands::hasPermission)
                .then(argument("target", StringArgumentType.string())
                    .suggests(TARGET_SUGGESTIONS)
                    .executes(ctx -> DlcServerCommandHandlers.handleSetEnabledNow(ctx.getSource(), StringArgumentType.getString(ctx, "target"), false, "auto"))
                    .then(argument("mode", StringArgumentType.word())
                        .suggests(APPLY_MODE_SUGGESTIONS)
                        .executes(ctx -> DlcServerCommandHandlers.handleSetEnabledNow(
                            ctx.getSource(),
                            StringArgumentType.getString(ctx, "target"),
                            false,
                            StringArgumentType.getString(ctx, "mode")
                        )))))
            .then(literal("toggle")
                .requires(DlcServerCommands::hasPermission)
                .then(argument("target", StringArgumentType.string())
                    .suggests(TARGET_SUGGESTIONS)
                    .executes(ctx -> DlcServerCommandHandlers.handleToggleNow(ctx.getSource(), StringArgumentType.getString(ctx, "target"), "auto"))
                    .then(argument("mode", StringArgumentType.word())
                        .suggests(APPLY_MODE_SUGGESTIONS)
                        .executes(ctx -> DlcServerCommandHandlers.handleToggleNow(
                            ctx.getSource(),
                            StringArgumentType.getString(ctx, "target"),
                            StringArgumentType.getString(ctx, "mode")
                        )))))
            .then(literal("stage")
                .requires(DlcServerCommands::hasPermission)
                .then(literal("enable")
                    .then(argument("target", StringArgumentType.string())
                        .suggests(TARGET_SUGGESTIONS)
                        .executes(ctx -> DlcServerCommandHandlers.handleStageSetEnabled(ctx.getSource(), StringArgumentType.getString(ctx, "target"), true))))
                .then(literal("disable")
                    .then(argument("target", StringArgumentType.string())
                        .suggests(TARGET_SUGGESTIONS)
                        .executes(ctx -> DlcServerCommandHandlers.handleStageSetEnabled(ctx.getSource(), StringArgumentType.getString(ctx, "target"), false))))
                .then(literal("toggle")
                    .then(argument("target", StringArgumentType.string())
                        .suggests(TARGET_SUGGESTIONS)
                        .executes(ctx -> DlcServerCommandHandlers.handleStageToggle(ctx.getSource(), StringArgumentType.getString(ctx, "target")))))
                .then(literal("discard")
                    .executes(ctx -> DlcServerCommandHandlers.handleStageDiscard(ctx.getSource()))))
            .then(literal("apply")
                .requires(DlcServerCommands::hasPermission)
                .executes(ctx -> DlcServerCommandHandlers.handleApply(ctx.getSource(), "auto", "auto"))
                .then(argument("mode", StringArgumentType.word())
                    .suggests(APPLY_MODE_SUGGESTIONS)
                    .executes(ctx -> DlcServerCommandHandlers.handleApply(ctx.getSource(), StringArgumentType.getString(ctx, "mode"), "auto"))
                    .then(argument("prompt", StringArgumentType.word())
                        .suggests(PROMPT_STYLE_SUGGESTIONS)
                        .executes(ctx -> DlcServerCommandHandlers.handleApply(
                            ctx.getSource(),
                            StringArgumentType.getString(ctx, "mode"),
                            StringArgumentType.getString(ctx, "prompt")
                        )))))
            .then(buildPresetSubtree())
            .then(literal("reload")
                .requires(DlcServerCommands::hasPermission)
                .executes(ctx -> DlcServerCommandHandlers.handleReload(ctx.getSource(), "all"))
                .then(argument("kind", StringArgumentType.word())
                    .suggests(RELOAD_KIND_SUGGESTIONS)
                    .executes(ctx -> DlcServerCommandHandlers.handleReload(ctx.getSource(), StringArgumentType.getString(ctx, "kind")))))
            .then(literal("refresh")
                .requires(DlcServerCommands::hasPermission)
                .executes(ctx -> DlcServerCommandHandlers.handleRefresh(ctx.getSource())))
            .then(buildNotifySubtree());
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildPresetSubtree() {
        return literal("preset")
            .then(literal("list")
                .requires(DlcServerCommands::canQuery)
                .executes(ctx -> DlcServerCommandHandlers.handlePresetList(ctx.getSource())))
            .then(literal("info")
                .requires(DlcServerCommands::canQuery)
                .then(argument("preset", StringArgumentType.string())
                    .suggests(PRESET_SUGGESTIONS)
                    .executes(ctx -> DlcServerCommandHandlers.handlePresetInfo(ctx.getSource(), StringArgumentType.getString(ctx, "preset")))))
            .then(literal("check")
                .requires(DlcServerCommands::canQuery)
                .then(argument("preset", StringArgumentType.string())
                    .suggests(PRESET_SUGGESTIONS)
                    .executes(ctx -> DlcServerCommandHandlers.handlePresetCheck(ctx.getSource(), StringArgumentType.getString(ctx, "preset")))))
            .then(literal("enable")
                .requires(DlcServerCommands::hasPermission)
                .then(argument("preset", StringArgumentType.string())
                    .suggests(PRESET_SUGGESTIONS)
                    .executes(ctx -> DlcServerCommandHandlers.handlePresetSetEnabledNow(ctx.getSource(), StringArgumentType.getString(ctx, "preset"), true, "auto"))
                    .then(argument("mode", StringArgumentType.word())
                        .suggests(APPLY_MODE_SUGGESTIONS)
                        .executes(ctx -> DlcServerCommandHandlers.handlePresetSetEnabledNow(
                            ctx.getSource(),
                            StringArgumentType.getString(ctx, "preset"),
                            true,
                            StringArgumentType.getString(ctx, "mode")
                        )))))
            .then(literal("disable")
                .requires(DlcServerCommands::hasPermission)
                .then(argument("preset", StringArgumentType.string())
                    .suggests(PRESET_SUGGESTIONS)
                    .executes(ctx -> DlcServerCommandHandlers.handlePresetSetEnabledNow(ctx.getSource(), StringArgumentType.getString(ctx, "preset"), false, "auto"))
                    .then(argument("mode", StringArgumentType.word())
                        .suggests(APPLY_MODE_SUGGESTIONS)
                        .executes(ctx -> DlcServerCommandHandlers.handlePresetSetEnabledNow(
                            ctx.getSource(),
                            StringArgumentType.getString(ctx, "preset"),
                            false,
                            StringArgumentType.getString(ctx, "mode")
                        )))))
            .then(literal("toggle")
                .requires(DlcServerCommands::hasPermission)
                .then(argument("preset", StringArgumentType.string())
                    .suggests(PRESET_SUGGESTIONS)
                    .executes(ctx -> DlcServerCommandHandlers.handlePresetToggleNow(ctx.getSource(), StringArgumentType.getString(ctx, "preset"), "auto"))
                    .then(argument("mode", StringArgumentType.word())
                        .suggests(APPLY_MODE_SUGGESTIONS)
                        .executes(ctx -> DlcServerCommandHandlers.handlePresetToggleNow(
                            ctx.getSource(),
                            StringArgumentType.getString(ctx, "preset"),
                            StringArgumentType.getString(ctx, "mode")
                        )))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildNotifySubtree() {
        return literal("notify")
            .requires(DlcServerCommands::hasPermission)
            .then(literal("restart")
                .executes(ctx -> DlcServerCommandHandlers.handleNotify(ctx.getSource(), "restart", "auto", ""))
                .then(argument("style", StringArgumentType.word())
                    .suggests(PROMPT_STYLE_SUGGESTIONS)
                    .executes(ctx -> DlcServerCommandHandlers.handleNotify(
                        ctx.getSource(),
                        "restart",
                        StringArgumentType.getString(ctx, "style"),
                        ""
                    ))
                    .then(argument("message", StringArgumentType.greedyString())
                        .executes(ctx -> DlcServerCommandHandlers.handleNotify(
                            ctx.getSource(),
                            "restart",
                            StringArgumentType.getString(ctx, "style"),
                            StringArgumentType.getString(ctx, "message")
                        )))))
            .then(literal("reload")
                .executes(ctx -> DlcServerCommandHandlers.handleNotify(ctx.getSource(), "reload", "auto", ""))
                .then(argument("style", StringArgumentType.word())
                    .suggests(PROMPT_STYLE_SUGGESTIONS)
                    .executes(ctx -> DlcServerCommandHandlers.handleNotify(
                        ctx.getSource(),
                        "reload",
                        StringArgumentType.getString(ctx, "style"),
                        ""
                    ))
                    .then(argument("message", StringArgumentType.greedyString())
                        .executes(ctx -> DlcServerCommandHandlers.handleNotify(
                            ctx.getSource(),
                            "reload",
                            StringArgumentType.getString(ctx, "style"),
                            StringArgumentType.getString(ctx, "message")
                        )))));
    }

    private static boolean canQuery(CommandSourceStack source) {
        if (source == null) {
            return false;
        }
        if (source.getServer() != null && source.getServer().isSingleplayer()) {
            return true;
        }
        return hasPermission(source);
    }

    private static LiteralArgumentBuilder<CommandSourceStack> literal(String name) {
        return LiteralArgumentBuilder.literal(name);
    }

    private static <T> RequiredArgumentBuilder<CommandSourceStack, T> argument(String name, ArgumentType<T> type) {
        return RequiredArgumentBuilder.argument(name, type);
    }

    private static boolean hasPermission(CommandSourceStack source) {
        if (source == null) {
            return false;
        }
        //? if >=26.1 {
        /*PermissionSet permissions = source.permissions();
        if (permissions == PermissionSet.ALL_PERMISSIONS) {
            return true;
        }
        if (permissions == PermissionSet.NO_PERMISSIONS) {
            return false;
        }
        if (permissions instanceof LevelBasedPermissionSet levelSet) {
            return levelSet.level().isEqualOrHigherThan(PermissionLevel.GAMEMASTERS);
        }
        return permissions.hasPermission(Permissions.COMMANDS_GAMEMASTER);
        *///?} else {
        return source.hasPermission(2);
        //?}
    }
}
