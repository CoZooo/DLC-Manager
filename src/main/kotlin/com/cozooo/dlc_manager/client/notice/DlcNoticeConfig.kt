package com.cozooo.dlc_manager.client.notice

import com.cozooo.dclanguage.DcObject
import com.cozooo.dclanguage.DcString
import com.cozooo.dclanguage.DcValue
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.core.DlcPaths
import java.net.HttpURLConnection
import java.net.URI
import java.io.IOException
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import kotlin.io.path.exists
import kotlin.io.path.readAttributes

class DlcNoticeConfig {
    enum class ShowFrequency(val key: String) {
        PER_LAUNCH_GAME("perlaunchgame"),
        PER_GAME_SESSION("pergamesession"),
        PER_LAUNCH_MANAGER("perlaunchmanager"),
        ONCE("once");

        companion object {
            @JvmStatic
            fun fromString(raw: String?): ShowFrequency =
                entries.firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: PER_LAUNCH_MANAGER
        }
    }

    class LocalizedText {
        val values: MutableMap<String, String> = hashMapOf()

        fun put(key: String?, value: String?) {
            if (key != null && value != null) values[key] = value
        }

        fun resolve(lang: String?): String =
            values[DlcDcConfigIO.normalizeLangKey(lang)] ?: values["en_us"] ?: values.values.firstOrNull().orEmpty()
    }

    class Subhead {
        @JvmField
        var enabled: Boolean = true

        @JvmField
        val text: LocalizedText = LocalizedText()
    }

    private var path: Path? = null
    var dlcRoot: Path? = null
        private set
    private var exists = false
    private var noticeEnabled = true
    private var neverShow = false
    var showFrequency = ShowFrequency.PER_LAUNCH_MANAGER
        private set
    val title = LocalizedText()
    val subhead = Subhead()
    val contents = LocalizedText()
    private val contentUrls = LocalizedText()
    private val remoteText = mutableMapOf<String, Lazy<String?>>()

    fun save() {
        val noticePath = path
        if (noticePath == null || !exists || !noticePath.exists()) {
            return
        }
        val existing = DlcDcConfigIO.read(noticePath, DlcDcConfigIO.Layout.GENERIC) ?: return
        val obj = existing.deepCopy()
        putPreservingKey(obj, "isNoticeEnabled", com.cozooo.dclanguage.DcBoolean.of(noticeEnabled))
        putPreservingKey(obj, "ShowFrequency", DcString.of(showFrequency.key))
        mergeLocalizedSection(obj, "Title", title, false)
        val existingSubhead = DlcDcConfigIO.getObjectIgnoreCase(obj, "Subhead")
        val subheadObj = existingSubhead?.deepCopy() ?: DcObject()
        putPreservingKey(subheadObj, "enabled", com.cozooo.dclanguage.DcBoolean.of(subhead.enabled))
        mergeLocalizedKeys(subheadObj, subhead.text, true)
        putPreservingKey(obj, "Subhead", subheadObj)
        if (contentUrls.values.isNotEmpty()) {
            mergeLocalizedSection(obj, "ContentUrl", contentUrls, false)
        } else {
            DlcDcConfigIO.removeIgnoreCase(obj, "ContentUrl")
        }
        mergeLocalizedSection(obj, "Contents", contents, false)
        DlcDcConfigIO.write(noticePath, obj, DlcDcConfigIO.Layout.GENERIC)
    }

    fun isNoticeEnabled(): Boolean {
        return noticeEnabled
    }

    fun isNeverShow(): Boolean {
        val root = dlcRoot
        if (exists && root != null) {
            return DlcNoticeStateStore.isNeverShow(root)
        }
        return neverShow
    }

    fun persistNeverShow(neverShow: Boolean): Boolean {
        val root = dlcRoot
        if (!exists || root == null) {
            return false
        }
        val written = DlcNoticeStateStore.setNeverShow(root, neverShow)
        if (written) {
            this.neverShow = neverShow
        }
        return written
    }

    fun setNeverShow(neverShow: Boolean) {
        this.neverShow = neverShow
        val root = dlcRoot
        if (exists && root != null) {
            DlcNoticeStateStore.setNeverShow(root, neverShow)
        }
    }

    @JvmOverloads
    fun getContentUrl(lang: String? = null): String = normalizeUrl(contentUrls.resolve(lang))

    fun hasContent(lang: String?): Boolean = contents.resolve(lang).isNotBlank() || getContentUrl(lang).isNotBlank()

    fun resolveContents(lang: String?): String {
        val url = getContentUrl(lang)
        if (url.isBlank()) return contents.resolve(lang)
        val cached = synchronized(remoteText) { remoteText.getOrPut(url) { lazy { fetchContentUrlText(url) } } }
        return cached.value?.takeIf { it.isNotBlank() } ?: contents.resolve(lang)
    }

    private fun fetchContentUrlText(url: String): String? = try {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 5000
            connection.readTimeout = 10000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", "DLC-Manager-Notice/1.0")
            if (connection.responseCode in 200..299) {
                connection.inputStream.bufferedReader().use { it.readText().removePrefix("\uFEFF") }
            } else null
        } finally {
            connection.disconnect()
        }
    } catch (_: Exception) {
        null
    }

    internal class PanelCache {
        private var attributes: BasicFileAttributes? = null
        private var cached: DlcNoticeConfig? = null

        fun current(): DlcNoticeConfig? {
            val path = resolveNoticePath()
            val current = try {
                path?.readAttributes<BasicFileAttributes>()
            } catch (_: IOException) {
                null
            }
            if (path == null || current == null) {
                cached = null
                attributes = null
                return null
            }
            val previous = attributes
            val config = cached
            if (config?.path == path && previous != null &&
                previous.lastModifiedTime() == current.lastModifiedTime() &&
                previous.size() == current.size() && previous.fileKey() == current.fileKey()
            ) return config
            return load(path).also {
                cached = it
                attributes = current
            }
        }
    }

    companion object {
        @JvmStatic
        fun load(): DlcNoticeConfig = load(resolveNoticePath())

        @JvmStatic
        fun load(path: Path?): DlcNoticeConfig {
            val config = DlcNoticeConfig()
            val resolvedPath = migrateLegacyPath(path)
            config.path = resolvedPath
            config.dlcRoot = DlcNoticeStateStore.resolveDlcRoot() ?: resolvedPath?.parent
            if (resolvedPath == null || !resolvedPath.exists()) {
                config.noticeEnabled = false
                config.exists = false
                return config
            }
            config.exists = true
            val obj = DlcDcConfigIO.read(resolvedPath, DlcDcConfigIO.Layout.GENERIC)
            if (obj == null) {
                config.noticeEnabled = false
                return config
            }
            config.noticeEnabled = getBoolean(obj, "isNoticeEnabled", true)
            config.neverShow = config.dlcRoot?.let { DlcNoticeStateStore.isNeverShow(it) } ?: false
            config.showFrequency = ShowFrequency.fromString(getString(obj, "ShowFrequency"))
            config.title.values.putAll(readLocalized(DlcDcConfigIO.getObjectIgnoreCase(obj, "Title")))
            val subheadObj = DlcDcConfigIO.getObjectIgnoreCase(obj, "Subhead")
            if (subheadObj != null) {
                config.subhead.enabled = getBoolean(subheadObj, "enabled", true)
                config.subhead.text.values.putAll(readLocalized(subheadObj))
            }
            config.contentUrls.values.putAll(readLocalizedUrlValues(DlcDcConfigIO.getIgnoreCase(obj, "ContentUrl")))
            config.contents.values.putAll(readLocalized(DlcDcConfigIO.getObjectIgnoreCase(obj, "Contents")))
            return config
        }

        private fun resolveNoticePath(): Path? {
            val root = firstDlcRoot() ?: return null
            return DlcPaths.resolveNoticeConfigPath(root)
        }

        private fun migrateLegacyPath(path: Path?): Path? {
            if (path == null || path.fileName == null || !path.fileName.toString().equals("notice.dc", ignoreCase = true)) {
                return path
            }
            val info = path.parent
            if (info != null && info.fileName != null && info.fileName.toString().equals("info", ignoreCase = true)) {
                return DlcPaths.resolveNoticeConfigPath(info.parent)
            }
            return path
        }

        private fun firstDlcRoot(): Path? {
            return DlcConfig.getDlcRoots().firstOrNull()
        }

        private fun readLocalized(obj: DcObject?): Map<String, String> {
            val values: MutableMap<String, String> = HashMap()
            if (obj == null) {
                return values
            }
            for ((key, value) in obj.entrySet()) {
                if (value.isScalar && !key.equals("enabled", ignoreCase = true)) {
                    val normalized = DlcDcConfigIO.normalizeLangKey(key)
                    if (normalized != null) {
                        values[normalized] = value.asString()
                    }
                }
            }
            return values
        }

        private fun readLocalizedUrlValues(element: DcValue?): Map<String, String> {
            val values: MutableMap<String, String> = HashMap()
            if (element == null) {
                return values
            }
            if (element.isScalar) {
                val url = normalizeUrl(element.asString())
                if (url.isNotBlank()) {
                    values["en_us"] = url
                }
                return values
            }
            if (element !is DcObject) {
                return values
            }
            for ((key, value) in element.entrySet()) {
                if (value.isScalar) {
                    val url = normalizeUrl(value.asString())
                    val normalized = DlcDcConfigIO.normalizeLangKey(key)
                    if (url.isNotBlank() && normalized != null) {
                        values[normalized] = url
                    }
                }
            }
            return values
        }

        private fun mergeLocalizedSection(parent: DcObject, sectionKey: String, text: LocalizedText, preserveEnabled: Boolean) {
            val existing = DlcDcConfigIO.getObjectIgnoreCase(parent, sectionKey)
            val sectionObj = existing?.deepCopy() ?: DcObject()
            mergeLocalizedKeys(sectionObj, text, preserveEnabled)
            putPreservingKey(parent, sectionKey, sectionObj)
        }

        private fun mergeLocalizedKeys(target: DcObject, text: LocalizedText, preserveEnabled: Boolean) {
            val desired = text.values
            val keys = target.keySet().toList()
            for (existingKey in keys) {
                if (preserveEnabled && existingKey.equals("enabled", ignoreCase = true)) {
                    continue
                }
                val normalized = DlcDcConfigIO.normalizeLangKey(existingKey)
                if (!desired.containsKey(normalized)) {
                    target.remove(existingKey)
                }
            }
            for ((key, value) in desired) {
                putPreservingKey(target, key, DcString.of(value))
            }
        }

        private fun putPreservingKey(obj: DcObject, canonicalKey: String, value: DcValue) {
            if (obj.has(canonicalKey)) {
                obj.put(canonicalKey, value)
                return
            }
            for (candidate in obj.keySet()) {
                if (candidate != null && candidate.equals(canonicalKey, ignoreCase = true)) {
                    obj.put(candidate, value)
                    return
                }
            }
            obj.put(canonicalKey, value)
        }

        private fun getBoolean(obj: DcObject, key: String, fallback: Boolean): Boolean {
            return DlcDcConfigIO.getBooleanIgnoreCase(obj, key, fallback)
        }

        private fun getString(obj: DcObject, key: String): String? {
            return DlcDcConfigIO.getStringIgnoreCase(obj, key)
        }

        private fun normalizeUrl(raw: String?): String {
            return raw?.trim() ?: ""
        }

    }
}
