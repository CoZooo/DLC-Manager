package com.cozooo.dlc_manager.client

import com.cozooo.dlc_manager.client.screen.DlcConfirmScreen
import com.cozooo.dlc_manager.client.screen.DlcManagerScreen
import com.cozooo.dlc_manager.client.screen.DlcScreenCompat
import com.cozooo.dlc_manager.core.control.DlcClientBridge
import com.cozooo.dlc_manager.platform.DlcTextCompat
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.network.chat.Component

object DlcClientBridgeImpl : DlcClientBridge.Handler {
    @JvmStatic
    fun register() {
        DlcClientBridge.register(this)
    }

    override fun refreshOpenScreen() {
        val minecraft = minecraftOrNull() ?: return
        minecraft.execute { DlcManagerScreen.refreshCurrentOpenScreen() }
    }

    override fun syncResourcePacks(triggerReload: Boolean, source: String): Boolean {
        return DlcClientRuntime.syncResourcePacks(triggerReload, source)
    }

    override fun showToast(title: String, message: String): Boolean {
        val minecraft = minecraftOrNull() ?: return false
        val titleText = DlcTextCompat.literal(
            if (title.isBlank()) DlcTextCompat.translatable("dlc_manager.title").string else title
        )
        val bodyText = DlcTextCompat.literal(message)
        minecraft.execute {
            DlcScreenCompat.addOrUpdatePeriodicNotification(
                DlcScreenCompat.toastManager(minecraft),
                titleText,
                bodyText,
            )
        }
        return true
    }

    override fun sendLocalChat(message: String): Boolean {
        val minecraft = minecraftOrNull() ?: return false
        val component = DlcTextCompat.literal(message)
        minecraft.execute {
            val player = minecraft.player
            if (player != null) {
                sendPlayerChat(player, component)
            } else {
                DlcScreenCompat.addOrUpdatePeriodicNotification(
                    DlcScreenCompat.toastManager(minecraft),
                    DlcTextCompat.translatable("dlc_manager.title"),
                    component,
                )
            }
        }
        return true
    }

    override fun showRestartDialog(message: String): Boolean {
        val minecraft = minecraftOrNull() ?: return false
        val body = DlcTextCompat.literal(
            if (message.isBlank()) DlcTextCompat.translatable("dlc_manager.message.restart").string else message
        )
        minecraft.execute {
            val previous = minecraft.screen
            minecraft.setScreen(
                DlcConfirmScreen(
                    { accepted ->
                        if (accepted) {
                            minecraft.stop()
                        } else {
                            minecraft.setScreen(previous)
                        }
                    },
                    DlcTextCompat.translatable("dlc_manager.title"),
                    body,
                    DlcTextCompat.translatable("dlc_manager.restart_now"),
                    DlcTextCompat.translatable("dlc_manager.restart_later"),
                )
            )
        }
        return true
    }

    override fun showReloadDialog(message: String, onAfterReload: Runnable?): Boolean {
        val minecraft = minecraftOrNull() ?: return false
        val body = DlcTextCompat.literal(
            if (message.isBlank()) DlcTextCompat.translatable("dlc_manager.message.reload_prompt").string else message
        )
        minecraft.execute {
            val previous = minecraft.screen
            minecraft.setScreen(
                DlcConfirmScreen(
                    { accepted ->
                        if (accepted) {
                            DlcClientRuntime.syncResourcePacks(true, "dialog")
                            onAfterReload?.run()
                        }
                        minecraft.setScreen(previous)
                    },
                    DlcTextCompat.translatable("dlc_manager.title"),
                    body,
                    DlcTextCompat.translatable("dlc_manager.reload_now"),
                    DlcTextCompat.translatable("dlc_manager.reload_later"),
                )
            )
        }
        return true
    }

    override fun openScreen(page: String): Boolean {
        return DlcClientRuntime.openUiPageFromCommand(page)
    }

    private fun sendPlayerChat(player: LocalPlayer, component: Component) {
        //? if >=1.19.2 {
        player.sendSystemMessage(component)
        //?} else {
        /*player.sendMessage(component, net.minecraft.Util.NIL_UUID)
        *///?}
    }

    private fun minecraftOrNull(): Minecraft? = try {
        Minecraft.getInstance()
    } catch (_: NullPointerException) {
        null
    }
}
