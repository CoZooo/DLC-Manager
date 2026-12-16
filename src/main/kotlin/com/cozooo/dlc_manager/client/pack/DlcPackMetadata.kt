package com.cozooo.dlc_manager.client.pack

import com.cozooo.dclanguage.DcArray
import com.cozooo.dclanguage.DcObject
import com.cozooo.dclanguage.DcString
import com.cozooo.dclanguage.DcValue
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.core.DlcDcFormatUtil
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.util.Locale

class DlcPackMetadata(
    @JvmField val identifier: String,
    @JvmField val version: String,
    @JvmField val platform: String,
    @JvmField val gameVersion: String,
    @JvmField val modLoader: String,
    @JvmField val authors: List<String>,
    @JvmField val modpacks: List<String>,
    @JvmField val modpackAnyWildcard: Boolean,
    @JvmField val baseVersions: List<String>,
    @JvmField val dlcVersions: List<String>,
    @JvmField val displayNames: Map<String, String>,
    @JvmField val descriptions: Map<String, String>,
    @JvmField val links: Map<String, String>,
    @JvmField val dependencies: List<String>,
    @JvmField val conflicts: List<String>,
) {
    fun resolveDisplayName(lang: String?): String {
        return resolveLocalized(displayNames, lang, identifier)
    }

    fun resolveDescription(lang: String?): String {
        return resolveLocalized(descriptions, lang, "")
    }

    companion object {
        private val LINK_KEYS = setOf("homepage", "issue", "sponsor")
        private val VERSION_PATTERN = Regex("""^\d+(?:\.\d+)*(?:[-+][A-Za-z0-9_.-]+)?$""")
        private val FORBIDDEN_IDENTIFIER_CHARS = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|', '\u0000')

        @JvmStatic
        fun read(path: Path?): Result {
            if (path == null || !DlcDcConfigIO.isDc(path)) {
                return Result.invalid("missing pack.dc")
            }
            val document = DlcDcFormatUtil.readDocument(path) ?: return Result.invalid("missing pack.dc")
            val obj = document.toObject()
            DlcDcConfigIO.canonicalizeAliases(obj)
            return read(obj)
        }

        @JvmStatic
        fun read(obj: DcObject?): Result {
            if (obj == null) {
                return Result.invalid("missing pack.dc")
            }
            val basic = DlcDcConfigIO.getObjectIgnoreCase(obj, "basic")
            val identifier = DlcDcConfigIO.getStringIgnoreCase(basic, "identifier")?.trim()
            if (!isValidIdentifier(identifier)) {
                return Result.invalid("invalid identifier")
            }
            val version = DlcDcConfigIO.getStringIgnoreCase(basic, "version")?.trim()
            if (!isValidVersion(version)) {
                return Result.invalid("invalid version")
            }
            val modpack = DlcDcConfigIO.getObjectIgnoreCase(obj, "modpack")
            val metadata = DlcPackMetadata(
                identifier!!,
                version!!,
                normalizePlatform(DlcDcConfigIO.getStringIgnoreCase(basic, "platform")),
                readRuleString(DlcDcConfigIO.getIgnoreCase(basic, "gameVersion")),
                readRuleString(DlcDcConfigIO.getIgnoreCase(basic, "modLoader")),
                readStringList(DlcDcConfigIO.getIgnoreCase(basic, "author")).ifEmpty { listOf("Unknown Author") },
                readRuleList(DlcDcConfigIO.getIgnoreCase(modpack, "modpack")),
                false,
                readRuleList(DlcDcConfigIO.getIgnoreCase(modpack, "base")),
                readRuleList(DlcDcConfigIO.getIgnoreCase(modpack, "dlc")),
                readLocalized(DlcDcConfigIO.getObjectIgnoreCase(obj, "DisplayName")),
                readLocalized(DlcDcConfigIO.getObjectIgnoreCase(obj, "description")),
                readLinks(obj),
                readStringSection(DlcDcConfigIO.getIgnoreCase(obj, "dependencies")),
                readStringSection(DlcDcConfigIO.getIgnoreCase(obj, "conflicts")),
            )
            return Result.valid(metadata)
        }

        @JvmStatic
        fun isValidIdentifier(value: String?): Boolean {
            if (value.isNullOrBlank() || value != value.trim()) {
                return false
            }
            for (ch in value) {
                if (ch.code < 32 || FORBIDDEN_IDENTIFIER_CHARS.contains(ch)) {
                    return false
                }
            }
            return try {
                Path.of(value)
                true
            } catch (_: InvalidPathException) {
                false
            }
        }

        @JvmStatic
        fun isValidVersion(value: String?): Boolean {
            return !value.isNullOrBlank() && VERSION_PATTERN.matches(value.trim())
        }

        @JvmStatic
        fun normalizePlatform(value: String?): String {
            val trimmed = value?.trim().orEmpty()
            return if (trimmed.isEmpty()) "universal" else trimmed.lowercase(Locale.ROOT)
        }

        @JvmStatic
        fun currentPlatform(): String {
            return if (DlcPlatformServices.isDedicatedServer()) "server" else "client"
        }

        @JvmStatic
        fun platformMatches(rule: String?, current: String?): Boolean {
            val normalized = normalizePlatform(rule)
            if (normalized == "universal") {
                return true
            }
            return normalized == current?.trim()?.lowercase(Locale.ROOT)
        }

        @JvmStatic
        fun versionMatches(rule: String?, current: String?): Boolean {
            val normalized = rule?.trim()
            if (normalized.isNullOrEmpty()) {
                return true
            }
            val currentValue = current?.trim()
            if (currentValue.isNullOrEmpty()) {
                return false
            }
            if (normalized.endsWith(".x", ignoreCase = true)) {
                return currentValue.startsWith(normalized.substring(0, normalized.length - 1))
            }
            val split = normalized.split("~", limit = 2)
            if (split.size == 2) {
                val lower = split[0].trim()
                val upper = split[1].trim()
                if (lower.isNotEmpty() && compareVersions(currentValue, lower) < 0) {
                    return false
                }
                if (upper.isNotEmpty() && compareVersions(currentValue, upper) > 0) {
                    return false
                }
                return true
            }
            return currentValue == normalized
        }

        @JvmStatic
        fun anyVersionMatches(rules: List<String>?, current: String?): Boolean {
            if (rules.isNullOrEmpty()) {
                return true
            }
            for (rule in rules) {
                if (versionMatches(rule, current)) {
                    return true
                }
            }
            return false
        }

        @JvmStatic
        fun anyStringMatches(rules: List<String>?, current: String?): Boolean {
            return anyStringMatches(rules, current, true)
        }

        @JvmStatic
        fun anyStringMatches(rules: List<String>?, current: String?, allowAnyWildcard: Boolean): Boolean {
            if (rules.isNullOrEmpty()) {
                return true
            }
            val currentValue = current?.trim().orEmpty()
            if (currentValue.isEmpty()) {
                return false
            }
            return rules.any {
                val normalized = it.trim()
                normalized.isEmpty() ||
                    currentValue.equals(normalized, ignoreCase = true)
            }
        }

        @JvmStatic
        fun stringRuleMatches(rule: String?, current: String?): Boolean {
            val normalized = rule?.trim().orEmpty()
            if (normalized.isEmpty()) {
                return true
            }
            val currentValue = current?.trim().orEmpty()
            return currentValue.isNotEmpty() && currentValue.equals(normalized, ignoreCase = true)
        }

        @JvmStatic
        fun compareVersionStrings(left: String?, right: String?): Int {
            return compareVersions(left?.trim().orEmpty(), right?.trim().orEmpty())
        }

        private fun resolveLocalized(values: Map<String, String>, lang: String?, fallback: String): String {
            if (values.isEmpty()) {
                return fallback
            }
            val current = DlcDcConfigIO.normalizeLangKey(lang)
            if (!current.isNullOrBlank()) {
                val exact = values[current]
                if (!exact.isNullOrBlank()) {
                    return exact
                }
            }
            val english = values["en_us"]
            if (!english.isNullOrBlank()) {
                return english
            }
            return values.values.firstOrNull { it.isNotBlank() } ?: fallback
        }

        private fun readLocalized(obj: DcObject?): Map<String, String> {
            if (obj == null) {
                return emptyMap()
            }
            val out = LinkedHashMap<String, String>()
            for ((key, value) in obj.entrySet()) {
                val lang = DlcDcConfigIO.normalizeLangKey(key) ?: continue
                val text = primitiveString(value)?.trimEnd() ?: continue
                out[lang] = text
            }
            return out
        }

        private fun readLinks(root: DcObject?): Map<String, String> {
            if (root == null) {
                return emptyMap()
            }
            val out = LinkedHashMap<String, String>()
            val links = DlcDcConfigIO.getObjectIgnoreCase(root, "links")
            readLinksInto(out, links)
            val lang = DlcDcConfigIO.normalizeLangKey(DlcPlatformServices.languageCode())
            if (!lang.isNullOrBlank()) {
                readLinksInto(out, DlcDcConfigIO.getObjectIgnoreCase(links, lang))
            }
            return out
        }

        private fun readLinksInto(out: MutableMap<String, String>?, obj: DcObject?) {
            if (out == null || obj == null) {
                return
            }
            for (key in LINK_KEYS) {
                val value = DlcDcConfigIO.getStringIgnoreCase(obj, key)?.trim()
                if (!value.isNullOrEmpty()) {
                    out[key] = value
                }
            }
        }

        private fun readRuleString(element: DcValue?): String {
            return if (element is DcString && element.quoted()) element.value().trim() else ""
        }

        private fun readRuleList(element: DcValue?): List<String> {
            if (element is DcString && element.quoted()) {
                val value = element.value().trim()
                return if (value.isEmpty()) emptyList() else listOf(value)
            }
            if (element is DcArray) {
                val out = ArrayList<String>()
                for (item in element) {
                    if (item is DcString && item.quoted()) {
                        val value = item.value().trim()
                        if (value.isNotEmpty()) {
                            out.add(value)
                        }
                    }
                }
                return out
            }
            return emptyList()
        }

        private fun readStringList(element: DcValue?): List<String> {
            if (element == null || element.isNull) {
                return emptyList()
            }
            if (element is DcArray) {
                return readStringArray(element)
            }
            val value = primitiveString(element)?.trim()
            return if (value.isNullOrEmpty()) emptyList() else listOf(value)
        }

        private fun readStringSection(element: DcValue?): List<String> {
            if (element == null || element.isNull) {
                return emptyList()
            }
            if (element !is DcObject) {
                return readStringList(element)
            }
            val out = ArrayList<String>()
            for ((key, value) in element.entrySet()) {
                val values = readStringList(value)
                if (values.isNotEmpty()) {
                    out.addAll(values)
                    continue
                }
                if (value is DcObject) {
                    val identifier = DlcDcConfigIO.getStringIgnoreCase(value, "identifier")?.trim()
                    if (!identifier.isNullOrEmpty()) {
                        out.add(identifier)
                    } else if (!key.isNullOrBlank()) {
                        out.add(key.trim())
                    }
                } else if (!key.isNullOrBlank()) {
                    out.add(key.trim())
                }
            }
            return out
        }

        private fun readStringArray(array: DcArray): List<String> {
            val out = ArrayList<String>()
            for (item in array) {
                val value = primitiveString(item)?.trim()
                if (!value.isNullOrEmpty()) {
                    out.add(value)
                }
            }
            return out
        }

        private fun primitiveString(element: DcValue?): String? {
            if (element == null || !element.isScalar) {
                return null
            }
            return try {
                element.asString()
            } catch (_: Exception) {
                null
            }
        }

        private fun compareVersions(left: String, right: String): Int {
            val leftParts = left.lowercase(Locale.ROOT).split(Regex("[.+_-]"))
            val rightParts = right.lowercase(Locale.ROOT).split(Regex("[.+_-]"))
            val count = maxOf(leftParts.size, rightParts.size)
            for (i in 0 until count) {
                val l = leftParts.getOrNull(i) ?: "0"
                val r = rightParts.getOrNull(i) ?: "0"
                val ln = l.toLongOrNull()
                val rn = r.toLongOrNull()
                val cmp = if (ln != null && rn != null) {
                    ln.compareTo(rn)
                } else {
                    l.compareTo(r)
                }
                if (cmp != 0) {
                    return cmp
                }
            }
            return 0
        }
    }

    class Result private constructor(
        @JvmField val valid: Boolean,
        @JvmField val metadata: DlcPackMetadata?,
        @JvmField val error: String?,
    ) {
        companion object {
            @JvmStatic
            fun valid(metadata: DlcPackMetadata): Result = Result(true, metadata, null)

            @JvmStatic
            fun invalid(error: String): Result = Result(false, null, error)
        }
    }
}
