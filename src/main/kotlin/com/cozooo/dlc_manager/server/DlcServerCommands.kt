package com.cozooo.dlc_manager.server

import com.cozooo.dlc_manager.core.control.DlcControlService
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.ArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import com.mojang.brigadier.suggestion.SuggestionProvider
import dev.architectury.event.events.common.CommandRegistrationEvent
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.SharedSuggestionProvider
//? if >=26.1 {
/*import net.minecraft.server.permissions.LevelBasedPermissionSet
import net.minecraft.server.permissions.PermissionLevel
import net.minecraft.server.permissions.PermissionSet
import net.minecraft.server.permissions.Permissions
*///?}

object DlcServerCommands {
    private val LIST_FILTERS = listOf(
        "all",
        "enabled",
        "disabled",
        "pending",
        "mod",
        "resource_pack",
        "data_pack",
        "tacz_pack",
        "dlc_pack",
        "collection",
    )
    private val APPLY_MODES = listOf("auto", "reload", "restart")
    private val PROMPT_STYLES = listOf("auto", "toast", "chat", "dialog", "none")
    private val RELOAD_KINDS = listOf("all", "resources", "datapacks")

    private val TARGET_SUGGESTIONS = SuggestionProvider<CommandSourceStack> { _, builder ->
        SharedSuggestionProvider.suggest(DlcControlService.suggestTargets(), builder)
    }
    private val PRESET_SUGGESTIONS = SuggestionProvider<CommandSourceStack> { _, builder ->
        SharedSuggestionProvider.suggest(DlcControlService.suggestPresets(), builder)
    }
    private val LIST_FILTER_SUGGESTIONS = SuggestionProvider<CommandSourceStack> { _, builder ->
        SharedSuggestionProvider.suggest(LIST_FILTERS, builder)
    }
    private val APPLY_MODE_SUGGESTIONS = SuggestionProvider<CommandSourceStack> { _, builder ->
        SharedSuggestionProvider.suggest(APPLY_MODES, builder)
    }
    private val PROMPT_STYLE_SUGGESTIONS = SuggestionProvider<CommandSourceStack> { _, builder ->
        SharedSuggestionProvider.suggest(PROMPT_STYLES, builder)
    }
    private val RELOAD_KIND_SUGGESTIONS = SuggestionProvider<CommandSourceStack> { _, builder ->
        SharedSuggestionProvider.suggest(RELOAD_KINDS, builder)
    }

    @JvmStatic
    fun register() {
        //? if >=1.19.2 {
        CommandRegistrationEvent.EVENT.register { dispatcher, _, _ -> register(dispatcher) }
        //?} else {
        /*CommandRegistrationEvent.EVENT.register { dispatcher, _ -> register(dispatcher) }
        *///?}
    }

    @JvmStatic
    fun register(dispatcher: CommandDispatcher<CommandSourceStack>?) {
        if (dispatcher == null) {
            return
        }
        val root = buildControlSubtree(literal("dlcmanager"))
            .then(buildServerSubtree())
        dispatcher.register(root)

        if (DlcPlatformServices.isModLoaded("kubejs")) {
            dispatcher.register(literal("kubejs").then(buildControlSubtree(literal("dlc"))))
            //? if >=26.1 {
            /*dispatcher.register(literal("kjs").then(buildControlSubtree(literal("dlc"))))
            *///?}
        }
    }

    private fun buildServerSubtree(): LiteralArgumentBuilder<CommandSourceStack> =
        literal("server")
            .requires(::hasPermission)
            .executes { ctx -> DlcServerCommandHandlers.handleServerManager(ctx.source) }
            .then(
                literal("update")
                    .executes { ctx -> DlcServerCommandHandlers.handleServerUpdate(ctx.source) }
            )
            .then(
                literal("updatemanager")
                    .executes { ctx -> DlcServerCommandHandlers.handleServerUpdateManager(ctx.source) }
            )
            .then(
                literal("selfupdate")
                    .executes { ctx -> DlcServerCommandHandlers.handleServerSelfUpdate(ctx.source) }
            )

    private fun buildControlSubtree(root: LiteralArgumentBuilder<CommandSourceStack>): LiteralArgumentBuilder<CommandSourceStack> =
        root
            .then(
                literal("help")
                    .requires(::canQuery)
                    .executes { ctx -> DlcServerCommandHandlers.handleHelp(ctx.source) }
            )
            .then(
                literal("status")
                    .requires(::canQuery)
                    .executes { ctx -> DlcServerCommandHandlers.handleStatus(ctx.source) }
            )
            .then(
                literal("version")
                    .requires(::canQuery)
                    .executes { ctx -> DlcServerCommandHandlers.handleVersion(ctx.source) }
            )
            .then(
                literal("pending")
                    .requires(::canQuery)
                    .executes { ctx -> DlcServerCommandHandlers.handlePending(ctx.source) }
            )
            .then(
                literal("list")
                    .requires(::canQuery)
                    .executes { ctx -> DlcServerCommandHandlers.handleList(ctx.source, "all") }
                    .then(
                        argument("filter", StringArgumentType.word())
                            .suggests(LIST_FILTER_SUGGESTIONS)
                            .executes { ctx ->
                                DlcServerCommandHandlers.handleList(ctx.source, StringArgumentType.getString(ctx, "filter"))
                            }
                    )
            )
            .then(
                literal("info")
                    .requires(::canQuery)
                    .then(
                        argument("target", StringArgumentType.string())
                            .suggests(TARGET_SUGGESTIONS)
                            .executes { ctx ->
                                DlcServerCommandHandlers.handleInfo(ctx.source, StringArgumentType.getString(ctx, "target"))
                            }
                    )
            )
            .then(
                literal("check")
                    .requires(::canQuery)
                    .then(
                        argument("target", StringArgumentType.string())
                            .suggests(TARGET_SUGGESTIONS)
                            .executes { ctx ->
                                DlcServerCommandHandlers.handleCheck(ctx.source, StringArgumentType.getString(ctx, "target"))
                            }
                    )
            )
            .then(
                literal("enable")
                    .requires(::hasPermission)
                    .then(
                        argument("target", StringArgumentType.string())
                            .suggests(TARGET_SUGGESTIONS)
                            .executes { ctx ->
                                DlcServerCommandHandlers.handleSetEnabledNow(
                                    ctx.source,
                                    StringArgumentType.getString(ctx, "target"),
                                    true,
                                    "auto",
                                )
                            }
                            .then(
                                argument("mode", StringArgumentType.word())
                                    .suggests(APPLY_MODE_SUGGESTIONS)
                                    .executes { ctx ->
                                        DlcServerCommandHandlers.handleSetEnabledNow(
                                            ctx.source,
                                            StringArgumentType.getString(ctx, "target"),
                                            true,
                                            StringArgumentType.getString(ctx, "mode"),
                                        )
                                    }
                            )
                    )
            )
            .then(
                literal("disable")
                    .requires(::hasPermission)
                    .then(
                        argument("target", StringArgumentType.string())
                            .suggests(TARGET_SUGGESTIONS)
                            .executes { ctx ->
                                DlcServerCommandHandlers.handleSetEnabledNow(
                                    ctx.source,
                                    StringArgumentType.getString(ctx, "target"),
                                    false,
                                    "auto",
                                )
                            }
                            .then(
                                argument("mode", StringArgumentType.word())
                                    .suggests(APPLY_MODE_SUGGESTIONS)
                                    .executes { ctx ->
                                        DlcServerCommandHandlers.handleSetEnabledNow(
                                            ctx.source,
                                            StringArgumentType.getString(ctx, "target"),
                                            false,
                                            StringArgumentType.getString(ctx, "mode"),
                                        )
                                    }
                            )
                    )
            )
            .then(
                literal("toggle")
                    .requires(::hasPermission)
                    .then(
                        argument("target", StringArgumentType.string())
                            .suggests(TARGET_SUGGESTIONS)
                            .executes { ctx ->
                                DlcServerCommandHandlers.handleToggleNow(
                                    ctx.source,
                                    StringArgumentType.getString(ctx, "target"),
                                    "auto",
                                )
                            }
                            .then(
                                argument("mode", StringArgumentType.word())
                                    .suggests(APPLY_MODE_SUGGESTIONS)
                                    .executes { ctx ->
                                        DlcServerCommandHandlers.handleToggleNow(
                                            ctx.source,
                                            StringArgumentType.getString(ctx, "target"),
                                            StringArgumentType.getString(ctx, "mode"),
                                        )
                                    }
                            )
                    )
            )
            .then(
                literal("stage")
                    .requires(::hasPermission)
                    .then(
                        literal("enable")
                            .then(
                                argument("target", StringArgumentType.string())
                                    .suggests(TARGET_SUGGESTIONS)
                                    .executes { ctx ->
                                        DlcServerCommandHandlers.handleStageSetEnabled(
                                            ctx.source,
                                            StringArgumentType.getString(ctx, "target"),
                                            true,
                                        )
                                    }
                            )
                    )
                    .then(
                        literal("disable")
                            .then(
                                argument("target", StringArgumentType.string())
                                    .suggests(TARGET_SUGGESTIONS)
                                    .executes { ctx ->
                                        DlcServerCommandHandlers.handleStageSetEnabled(
                                            ctx.source,
                                            StringArgumentType.getString(ctx, "target"),
                                            false,
                                        )
                                    }
                            )
                    )
                    .then(
                        literal("toggle")
                            .then(
                                argument("target", StringArgumentType.string())
                                    .suggests(TARGET_SUGGESTIONS)
                                    .executes { ctx ->
                                        DlcServerCommandHandlers.handleStageToggle(
                                            ctx.source,
                                            StringArgumentType.getString(ctx, "target"),
                                        )
                                    }
                            )
                    )
                    .then(
                        literal("discard")
                            .executes { ctx -> DlcServerCommandHandlers.handleStageDiscard(ctx.source) }
                    )
            )
            .then(
                literal("apply")
                    .requires(::hasPermission)
                    .executes { ctx -> DlcServerCommandHandlers.handleApply(ctx.source, "auto", "auto") }
                    .then(
                        argument("mode", StringArgumentType.word())
                            .suggests(APPLY_MODE_SUGGESTIONS)
                            .executes { ctx ->
                                DlcServerCommandHandlers.handleApply(
                                    ctx.source,
                                    StringArgumentType.getString(ctx, "mode"),
                                    "auto",
                                )
                            }
                            .then(
                                argument("prompt", StringArgumentType.word())
                                    .suggests(PROMPT_STYLE_SUGGESTIONS)
                                    .executes { ctx ->
                                        DlcServerCommandHandlers.handleApply(
                                            ctx.source,
                                            StringArgumentType.getString(ctx, "mode"),
                                            StringArgumentType.getString(ctx, "prompt"),
                                        )
                                    }
                            )
                    )
            )
            .then(buildPresetSubtree())
            .then(
                literal("reload")
                    .requires(::hasPermission)
                    .executes { ctx -> DlcServerCommandHandlers.handleReload(ctx.source, "all") }
                    .then(
                        argument("kind", StringArgumentType.word())
                            .suggests(RELOAD_KIND_SUGGESTIONS)
                            .executes { ctx ->
                                DlcServerCommandHandlers.handleReload(ctx.source, StringArgumentType.getString(ctx, "kind"))
                            }
                    )
            )
            .then(
                literal("refresh")
                    .requires(::hasPermission)
                    .executes { ctx -> DlcServerCommandHandlers.handleRefresh(ctx.source) }
            )
            .then(buildNotifySubtree())

    private fun buildPresetSubtree(): LiteralArgumentBuilder<CommandSourceStack> =
        literal("preset")
            .then(
                literal("list")
                    .requires(::canQuery)
                    .executes { ctx -> DlcServerCommandHandlers.handlePresetList(ctx.source) }
            )
            .then(
                literal("info")
                    .requires(::canQuery)
                    .then(
                        argument("preset", StringArgumentType.string())
                            .suggests(PRESET_SUGGESTIONS)
                            .executes { ctx ->
                                DlcServerCommandHandlers.handlePresetInfo(ctx.source, StringArgumentType.getString(ctx, "preset"))
                            }
                    )
            )
            .then(
                literal("check")
                    .requires(::canQuery)
                    .then(
                        argument("preset", StringArgumentType.string())
                            .suggests(PRESET_SUGGESTIONS)
                            .executes { ctx ->
                                DlcServerCommandHandlers.handlePresetCheck(ctx.source, StringArgumentType.getString(ctx, "preset"))
                            }
                    )
            )
            .then(
                literal("enable")
                    .requires(::hasPermission)
                    .then(
                        argument("preset", StringArgumentType.string())
                            .suggests(PRESET_SUGGESTIONS)
                            .executes { ctx ->
                                DlcServerCommandHandlers.handlePresetSetEnabledNow(
                                    ctx.source,
                                    StringArgumentType.getString(ctx, "preset"),
                                    true,
                                    "auto",
                                )
                            }
                            .then(
                                argument("mode", StringArgumentType.word())
                                    .suggests(APPLY_MODE_SUGGESTIONS)
                                    .executes { ctx ->
                                        DlcServerCommandHandlers.handlePresetSetEnabledNow(
                                            ctx.source,
                                            StringArgumentType.getString(ctx, "preset"),
                                            true,
                                            StringArgumentType.getString(ctx, "mode"),
                                        )
                                    }
                            )
                    )
            )
            .then(
                literal("disable")
                    .requires(::hasPermission)
                    .then(
                        argument("preset", StringArgumentType.string())
                            .suggests(PRESET_SUGGESTIONS)
                            .executes { ctx ->
                                DlcServerCommandHandlers.handlePresetSetEnabledNow(
                                    ctx.source,
                                    StringArgumentType.getString(ctx, "preset"),
                                    false,
                                    "auto",
                                )
                            }
                            .then(
                                argument("mode", StringArgumentType.word())
                                    .suggests(APPLY_MODE_SUGGESTIONS)
                                    .executes { ctx ->
                                        DlcServerCommandHandlers.handlePresetSetEnabledNow(
                                            ctx.source,
                                            StringArgumentType.getString(ctx, "preset"),
                                            false,
                                            StringArgumentType.getString(ctx, "mode"),
                                        )
                                    }
                            )
                    )
            )
            .then(
                literal("toggle")
                    .requires(::hasPermission)
                    .then(
                        argument("preset", StringArgumentType.string())
                            .suggests(PRESET_SUGGESTIONS)
                            .executes { ctx ->
                                DlcServerCommandHandlers.handlePresetToggleNow(
                                    ctx.source,
                                    StringArgumentType.getString(ctx, "preset"),
                                    "auto",
                                )
                            }
                            .then(
                                argument("mode", StringArgumentType.word())
                                    .suggests(APPLY_MODE_SUGGESTIONS)
                                    .executes { ctx ->
                                        DlcServerCommandHandlers.handlePresetToggleNow(
                                            ctx.source,
                                            StringArgumentType.getString(ctx, "preset"),
                                            StringArgumentType.getString(ctx, "mode"),
                                        )
                                    }
                            )
                    )
            )

    private fun buildNotifySubtree(): LiteralArgumentBuilder<CommandSourceStack> =
        literal("notify")
            .requires(::hasPermission)
            .then(
                literal("restart")
                    .executes { ctx -> DlcServerCommandHandlers.handleNotify(ctx.source, "restart", "auto", "") }
                    .then(
                        argument("style", StringArgumentType.word())
                            .suggests(PROMPT_STYLE_SUGGESTIONS)
                            .executes { ctx ->
                                DlcServerCommandHandlers.handleNotify(
                                    ctx.source,
                                    "restart",
                                    StringArgumentType.getString(ctx, "style"),
                                    "",
                                )
                            }
                            .then(
                                argument("message", StringArgumentType.greedyString())
                                    .executes { ctx ->
                                        DlcServerCommandHandlers.handleNotify(
                                            ctx.source,
                                            "restart",
                                            StringArgumentType.getString(ctx, "style"),
                                            StringArgumentType.getString(ctx, "message"),
                                        )
                                    }
                            )
                    )
            )
            .then(
                literal("reload")
                    .executes { ctx -> DlcServerCommandHandlers.handleNotify(ctx.source, "reload", "auto", "") }
                    .then(
                        argument("style", StringArgumentType.word())
                            .suggests(PROMPT_STYLE_SUGGESTIONS)
                            .executes { ctx ->
                                DlcServerCommandHandlers.handleNotify(
                                    ctx.source,
                                    "reload",
                                    StringArgumentType.getString(ctx, "style"),
                                    "",
                                )
                            }
                            .then(
                                argument("message", StringArgumentType.greedyString())
                                    .executes { ctx ->
                                        DlcServerCommandHandlers.handleNotify(
                                            ctx.source,
                                            "reload",
                                            StringArgumentType.getString(ctx, "style"),
                                            StringArgumentType.getString(ctx, "message"),
                                        )
                                    }
                            )
                    )
            )

    private fun canQuery(source: CommandSourceStack?): Boolean {
        if (source == null) {
            return false
        }
        //? if >=26.1 {
        /*val server = try {
            source.server
        } catch (_: NullPointerException) {
            null
        }
        if (server != null && server.isSingleplayer) {
            return true
        }
        *///?} else {
        val server = source.server
        if (server != null && server.isSingleplayer) {
            return true
        }
        //?}
        return hasPermission(source)
    }

    private fun literal(name: String): LiteralArgumentBuilder<CommandSourceStack> =
        LiteralArgumentBuilder.literal(name)

    private fun <T> argument(name: String, type: ArgumentType<T>): RequiredArgumentBuilder<CommandSourceStack, T> =
        RequiredArgumentBuilder.argument(name, type)

    private fun hasPermission(source: CommandSourceStack?): Boolean {
        if (source == null) {
            return false
        }
        //? if >=26.1 {
        /*val permissions = source.permissions()
        if (permissions === PermissionSet.ALL_PERMISSIONS) {
            return true
        }
        if (permissions === PermissionSet.NO_PERMISSIONS) {
            return false
        }
        if (permissions is LevelBasedPermissionSet) {
            return permissions.level().isEqualOrHigherThan(PermissionLevel.GAMEMASTERS)
        }
        return permissions.hasPermission(Permissions.COMMANDS_GAMEMASTER)
        *///?} else {
        return source.hasPermission(2)
        //?}
    }
}
