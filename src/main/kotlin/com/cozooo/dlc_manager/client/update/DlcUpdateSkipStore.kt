package com.cozooo.dlc_manager.client.update

import com.cozooo.dclanguage.DcObject
import com.cozooo.dlc_manager.core.DlcDcFormatUtil
import com.cozooo.dlc_manager.core.DlcDcFormatUtil.Record
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import java.time.Instant

object DlcUpdateSkipStore {
    const val SECTION_SELF_UPDATE = "self_update"
    const val SECTION_HOT_UPDATE = "hot_update"
    const val SECTION_PACK_UPDATE = "pack_update"

    private val path get() = DlcPlatformServices.configDir().resolve("dlc_manager/update_skip.dc")
    private val lock = Any()

    internal data class Span(val fromBase: String, val fromDlc: String, val toBase: String, val toDlc: String)

    internal data class Self(val fileId: String, val latestVersion: String, val fileName: String) {
        fun matches(other: Self) = fileId.isNotBlank() && fileId == other.fileId ||
            latestVersion.isNotBlank() && latestVersion == other.latestVersion ||
            fileName.isNotBlank() && fileName == other.fileName
    }

    private fun read(key: String) = synchronized(lock) { DlcDcFormatUtil.readRecord(path)?.section(key) }

    private fun edit(key: String, update: Record.() -> Unit) {
        synchronized(lock) {
            DlcDcFormatUtil.editRecord(path) { editSection(key, update) }
        }
    }

    internal fun saveSelf(value: Self) = edit(SECTION_SELF_UPDATE) {
        this["fileId"] = value.fileId
        this["latestVersion"] = value.latestVersion
        remove("fileName", "file_name")
        this["source"] = value.fileName
        this["skippedAt"] = Instant.now().toString()
    }

    internal fun matchesSelf(value: Self): Boolean = read(SECTION_SELF_UPDATE)?.run {
        Self(text("fileId").orEmpty(), text("latestVersion").orEmpty(), text("source").orEmpty()).matches(value)
    } ?: false

    private fun Record.saveSpan(value: Span) {
        this["fromBase"] = value.fromBase
        this["fromDlc"] = value.fromDlc
        this["toBase"] = value.toBase
        this["toDlc"] = value.toDlc
        this["skippedAt"] = Instant.now().toString()
    }

    private fun Record.span(): Span {
        fun version(key: String) = text(key)?.trim()?.takeIf(String::isNotEmpty) ?: "1.0.0"
        return Span(version("fromBase"), version("fromDlc"), version("toBase"), version("toDlc"))
    }

    internal fun saveHot(value: Span) = edit(SECTION_HOT_UPDATE) { saveSpan(value) }

    internal fun matchesHot(value: Span) = read(SECTION_HOT_UPDATE)?.span() == value

    internal fun savePack(side: DlcPackReleaseUpdateService.Side, source: String, value: Span) = edit(SECTION_PACK_UPDATE) {
        editSection(side.name.lowercase()) {
            this["manifestUrl"] = source
            saveSpan(value)
        }
    }

    internal fun matchesPack(side: DlcPackReleaseUpdateService.Side, source: String, value: Span): Boolean {
        val saved = read(SECTION_PACK_UPDATE)?.section(side.name.lowercase()) ?: return false
        return saved.text("manifestUrl").orEmpty().trim() == source && saved.span() == value
    }

    internal fun clearPack(side: DlcPackReleaseUpdateService.Side) = edit(SECTION_PACK_UPDATE) {
        remove(side.name.lowercase())
    }

    @JvmStatic
    fun readSection(sectionKey: String?): DcObject? = sectionKey?.let { read(it)?.fields }

    @JvmStatic
    fun writeSection(sectionKey: String?, section: DcObject?) {
        if (sectionKey == null) return
        synchronized(lock) {
            DlcDcFormatUtil.editRecord(path) {
                if (section == null || section.isEmpty) fields.remove(sectionKey)
                else fields.put(sectionKey, section.deepCopy())
            }
        }
    }

    @JvmStatic
    fun removeSection(sectionKey: String?) = writeSection(sectionKey, null)
}
