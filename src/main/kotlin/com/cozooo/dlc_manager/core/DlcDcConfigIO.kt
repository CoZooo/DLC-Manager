package com.cozooo.dlc_manager.core

import com.cozooo.dclanguage.DcArray
import com.cozooo.dclanguage.DcBoolean
import com.cozooo.dclanguage.DcObject
import com.cozooo.dclanguage.DcValue
import java.io.IOException
import java.nio.file.Path
import java.util.Locale
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists

object DlcDcConfigIO {
    enum class Layout {
        DLC_STRUCTURED,
        GENERIC,
    }

    @JvmStatic
    fun read(path: Path?, layout: Layout): DcObject? {
        if (path == null || !path.exists()) {
            return null
        }
        if (!isDc(path)) {
            return null
        }
        val result = if (layout == Layout.DLC_STRUCTURED && !isNoticeConfigPath(path)) {
            DlcDcFormatUtil.read(path)
        } else {
            DlcDcFormatUtil.readGeneric(path)
        }
        canonicalizeAliases(result)
        return result
    }

    @JvmStatic
    fun write(originalPath: Path?, obj: DcObject?, layout: Layout): Boolean {
        if (originalPath == null || obj == null) {
            return false
        }
        val target = DlcDcFormatUtil.toDcPath(originalPath) ?: return false
        canonicalizeAliases(obj)
        var source = obj
        if (layout == Layout.DLC_STRUCTURED && isInfoPath(target)) {
            source = stripDownloadKeys(obj)
        }
        val written = if (layout == Layout.DLC_STRUCTURED && !isNoticeConfigPath(target)) {
            DlcDcFormatUtil.writeCanonical(target, source)
        } else {
            DlcDcFormatUtil.writeGeneric(target, source)
        }
        if (!written) {
            return false
        }
        if (target != originalPath) {
            try {
                originalPath.deleteIfExists()
            } catch (_: IOException) {
            }
        }
        return true
    }

    @JvmStatic
    fun toDcPath(path: Path?): Path? {
        return DlcDcFormatUtil.toDcPath(path)
    }

    @JvmStatic
    fun isDc(path: Path?): Boolean {
        return path != null &&
            path.fileName != null &&
            DlcDcFormatUtil.isDcName(path.fileName.toString())
    }

    private val aliasGroups = listOf(
        listOf("source", "file_name", "filename"),
        listOf("target", "appliedTarget"),
        listOf("hidden", "isHidden"),
    )

    @JvmStatic
    fun getIgnoreCase(obj: DcObject?, key: String?): DcValue? {
        if (obj == null || key == null) return null
        obj.get(key)?.let { return it }
        findIgnoreCase(obj, key)?.let { return it }
        val group = aliasGroups.firstOrNull { names -> names.any { it.equals(key, true) } } ?: return null
        return group.firstNotNullOfOrNull { findIgnoreCase(obj, it) }
    }

    @JvmStatic
    fun hasIgnoreCase(obj: DcObject?, key: String?): Boolean {
        return getIgnoreCase(obj, key) != null
    }

    @JvmStatic
    fun getObjectIgnoreCase(obj: DcObject?, key: String?): DcObject? {
        return getIgnoreCase(obj, key) as? DcObject
    }

    @JvmStatic
    fun getArrayIgnoreCase(obj: DcObject?, key: String?): DcArray? {
        return getIgnoreCase(obj, key) as? DcArray
    }

    @JvmStatic
    fun getStringIgnoreCase(obj: DcObject?, key: String?): String? {
        val element = getIgnoreCase(obj, key)
        return if (element != null && element.isScalar) element.asString() else null
    }

    @JvmStatic
    fun getBooleanIgnoreCase(obj: DcObject?, key: String?): Boolean? {
        return (getIgnoreCase(obj, key) as? DcBoolean)?.value()
    }

    @JvmStatic
    fun getBooleanIgnoreCase(obj: DcObject?, key: String?, fallback: Boolean): Boolean {
        val value = getBooleanIgnoreCase(obj, key)
        return value ?: fallback
    }

    @JvmStatic
    fun normalizeLangKey(key: String?): String? {
        return key?.lowercase(Locale.ROOT)
    }

    @JvmStatic
    fun removeIgnoreCase(obj: DcObject?, key: String?) {
        if (obj == null || key == null) {
            return
        }
        if (obj.has(key)) {
            obj.remove(key)
            return
        }
        var matched: String? = null
        for (candidate in obj.keySet()) {
            if (candidate != null && candidate.equals(key, ignoreCase = true)) {
                matched = candidate
                break
            }
        }
        if (matched != null) {
            obj.remove(matched)
        }
    }

    @JvmStatic
    fun canonicalizeAliases(obj: DcObject?): Boolean {
        if (obj == null) {
            return false
        }
        var changed = false
        for (group in aliasGroups) {
            val canonical = group.first()
            if (obj.keySet().any { key -> key != canonical && group.any { it.equals(key, true) } }) {
                promoteAlias(obj, canonical, group)
                changed = true
            }
        }
        for ((_, value) in obj.entrySet()) {
            if (value is DcObject) {
                changed = canonicalizeAliases(value) || changed
            } else if (value is DcArray) {
                for (child in value) {
                    if (child is DcObject) {
                        changed = canonicalizeAliases(child) || changed
                    }
                }
            }
        }
        return changed
    }

    private fun promoteAlias(obj: DcObject, canonical: String, group: List<String>) {
        val rebuilt = DcObject()
        for ((key, value) in obj.entrySet()) {
            when {
                key.equals(canonical, true) -> rebuilt.put(canonical, value)
                group.none { key.equals(it, true) } -> rebuilt.put(key, value)
                !obj.has(canonical) && !rebuilt.has(canonical) -> rebuilt.put(canonical, value.deepCopy())
            }
        }
        obj.clear()
        rebuilt.entrySet().forEach { (key, value) -> obj.put(key, value) }
    }

    private fun findIgnoreCase(obj: DcObject, key: String): DcValue? {
        for ((candidate, value) in obj.entrySet()) {
            if (candidate.equals(key, ignoreCase = true)) {
                return value
            }
        }
        return null
    }

    private fun isInfoPath(path: Path?): Boolean {
        if (path == null) {
            return false
        }
        val normalized = path.toString().replace('\\', '/').lowercase(Locale.ROOT)
        return normalized.contains("/info/")
    }

    private fun isNoticeConfigPath(path: Path?): Boolean {
        if (path == null || path.fileName == null) {
            return false
        }
        val base = DlcDcFormatUtil.stripConfigExtension(path.fileName.toString())
        return "notice".equals(base, ignoreCase = true)
    }

    private fun stripDownloadKeys(input: DcObject?): DcObject? {
        if (input == null) {
            return null
        }
        val out = DcObject()
        for ((key, value) in input.entrySet()) {
            if (key == null) {
                continue
            }
            if (key.equals("modrinth_projectid", ignoreCase = true) ||
                key.equals("modrinth_versionid", ignoreCase = true) ||
                key.equals("curseforge_projectid", ignoreCase = true) ||
                key.equals("curseforge_fileid", ignoreCase = true) ||
                key.equals("directUrl", ignoreCase = true) ||
                key.equals("priority", ignoreCase = true)
            ) {
                continue
            }
            out.put(key, value)
        }
        return out
    }

}
