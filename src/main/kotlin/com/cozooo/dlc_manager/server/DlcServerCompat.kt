package com.cozooo.dlc_manager.server

import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer

object DlcServerCompat {
    fun executeCommand(server: MinecraftServer?, command: String?): Boolean {
        if (server == null || server.isStopped || command.isNullOrBlank()) return false
        return try {
            server.executeBlocking {
                val source = server.createCommandSourceStack()
                //? if >=1.19.2 {
                server.commands.performPrefixedCommand(source, command)
                //?} else {
                //server.commands.performCommand(source, command)
                //?}
            }
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    fun setStatusDescription(server: MinecraftServer?, description: Component?): Boolean {
        if (server == null || description == null) {
            return false
        }
        server.motd = description.string
        return true
    }
}
