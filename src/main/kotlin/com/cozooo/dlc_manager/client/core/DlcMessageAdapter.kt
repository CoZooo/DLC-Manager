package com.cozooo.dlc_manager.client.core

import com.cozooo.dlc_manager.platform.DlcTextCompat

import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService
import com.cozooo.dlc_manager.client.update.DlcUpdateService
import com.cozooo.dlc_manager.client.update.DlcUpdateService.DlcUpdateMessage
import net.minecraft.network.chat.Component

object DlcMessageAdapter {
    fun toComponent(message: DlcUpdateMessage?): Component {
        if (message == null) {
            return DlcTextCompat.empty()
        }
        return when (message.type) {
            DlcUpdateMessage.Type.EMPTY -> DlcTextCompat.empty()
            DlcUpdateMessage.Type.LITERAL -> DlcTextCompat.literal(message.value)
            DlcUpdateMessage.Type.TRANSLATABLE -> DlcTextCompat.translatable(message.value, *convertArgs(message.args()))
        }
    }

    fun toFailureComponent(result: DlcUpdateService.UpdateApplyResult?): Component {
        return toComponent(DlcUpdateService.toFailureUpdateMessage(result))
    }

    fun toImportValidationComponent(result: DlcUpdateService.ImportValidationResult?): Component {
        return toComponent(DlcUpdateService.toImportValidationUpdateMessage(result))
    }

    fun toCheckFailureComponent(error: String?): Component {
        return toComponent(DlcPackReleaseUpdateService.toCheckFailureUpdateMessage(error))
    }

    fun toDownloadFailureComponent(error: String?): Component {
        return toComponent(DlcPackReleaseUpdateService.toDownloadFailureUpdateMessage(error))
    }

    fun toProgressText(status: String?): String = when {
        status == null -> ""
        status.startsWith("dlc_manager.") -> DlcTextCompat.translatable(status).string
        else -> status
    }

    private fun convertArgs(args: Array<out Any?>): Array<Any?> {
        return Array(args.size) { index ->
            val arg = args[index]
            if (arg is DlcUpdateMessage) toComponent(arg) else arg
        }
    }
}
