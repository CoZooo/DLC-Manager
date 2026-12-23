package com.cozooo.dlc_manager.model

import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.platform.DlcPlatformServices

object TooltipText {
    fun resolveLocalized(values: Map<String, String>?): String {
        if (values.isNullOrEmpty()) return ""
        val lang = DlcDcConfigIO.normalizeLangKey(DlcPlatformServices.languageCode())
        val localized = lang?.let { values[it] }?.takeIf { it.isNotBlank() }
        return localized ?: values["en_us"]?.takeIf { it.isNotBlank() } ?: values.values.firstOrNull().orEmpty()
    }

    fun appendBlock(builder: StringBuilder, text: String?) {
        if (text.isNullOrBlank()) return
        if (builder.isNotEmpty()) builder.append("\n\n")
        builder.append(text)
    }

    fun appendLine(builder: StringBuilder, text: String?) {
        if (text.isNullOrBlank()) return
        if (builder.isNotEmpty()) builder.append('\n')
        builder.append(text)
    }
}
