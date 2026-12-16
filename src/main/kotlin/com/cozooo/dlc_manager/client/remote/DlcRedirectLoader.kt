package com.cozooo.dlc_manager.client.remote

import com.cozooo.dclanguage.DcObject
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.isDirectory
import kotlin.io.path.walk

object DlcRedirectLoader {
    @OptIn(ExperimentalPathApi::class)
    @JvmStatic
    fun load(dlcRoot: Path?): List<DlcRedirectEntry> {
        if (dlcRoot == null) {
            return emptyList()
        }
        val redirectRoot = dlcRoot.resolve("remote").resolve("redirect")
        if (!redirectRoot.isDirectory()) {
            return emptyList()
        }
        val entries = ArrayList<DlcRedirectEntry>()
        try {
            redirectRoot.walk()
                .filter { path -> path.fileName != null && DlcDcConfigIO.isDc(path) }
                .forEach { path ->
                    val entry = readEntry(path)
                    if (entry != null) {
                        entries.add(entry)
                    }
                }
        } catch (_: IOException) {
        }
        return entries
    }

    private fun readEntry(path: Path): DlcRedirectEntry? {
        val obj = DlcDcConfigIO.read(path, DlcDcConfigIO.Layout.GENERIC) ?: return null
        val redirectUrl = DlcDcConfigIO.getStringIgnoreCase(obj, "RedirectUrl")
        if (redirectUrl.isNullOrBlank()) {
            return null
        }
        val entry = DlcRedirectEntry()
        entry.setConfigPath(path)
        entry.setRedirectUrl(redirectUrl)
        entry.setAvailable(DlcDcConfigIO.getIgnoreCase(obj, "available"))

        val fileName = path.fileName?.toString() ?: ""
        entry.setFallbackName(stripConfigExtension(fileName))

        entry.getDisplayNames().putAll(readLocalized(DlcDcConfigIO.getObjectIgnoreCase(obj, "DisplayName")))
        entry.getNotices().putAll(readLocalized(DlcDcConfigIO.getObjectIgnoreCase(obj, "notice")))
        entry.getTips().putAll(readLocalized(DlcDcConfigIO.getObjectIgnoreCase(obj, "tip")))
        return entry
    }

    private fun readLocalized(obj: DcObject?): Map<String, String> {
        val values = HashMap<String, String>()
        if (obj == null) {
            return values
        }
        for ((key, value) in obj.entrySet()) {
            if (value.isScalar) {
                val normalized = DlcDcConfigIO.normalizeLangKey(key)
                if (normalized != null) {
                    values[normalized] = value.asString()
                }
            }
        }
        return values
    }

    private fun stripConfigExtension(name: String?): String {
        if (name == null) {
            return ""
        }
        return if (name.lowercase().endsWith(".dc")) name.substring(0, name.length - 3) else name
    }
}
