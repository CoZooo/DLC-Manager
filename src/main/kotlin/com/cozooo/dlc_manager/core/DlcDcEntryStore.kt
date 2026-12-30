package com.cozooo.dlc_manager.core

import com.cozooo.dclanguage.DcDocument
import com.cozooo.dclanguage.DcDocuments
import java.io.IOException
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.io.path.isRegularFile
import kotlin.io.path.notExists

internal class DlcDcEntryStore(private val section: String) {
    private val logger = Logger.getLogger(DlcDcEntryStore::class.java.name)

    fun contains(path: Path, key: String): Boolean =
        read(path)?.entryNames(section)?.contains(key) == true

    fun edit(path: Path, change: MutableSet<String>.() -> Boolean): Boolean {
        val document = read(path) ?: return false
        val keys = document.entryNames(section).toMutableSet()
        if (!keys.change()) return true
        return try {
            document.setEntries(section, keys)
            DlcDcFormatUtil.writeDocument(path, document)
            true
        } catch (e: IllegalArgumentException) {
            logger.log(Level.WARNING, "Failed to update state in $path", e)
            false
        } catch (e: IOException) {
            logger.log(Level.WARNING, "Failed to save state to $path", e)
            false
        }
    }

    private fun read(path: Path): DcDocument? {
        if (!DlcDcConfigIO.isDc(path)) return null
        if (path.notExists(LinkOption.NOFOLLOW_LINKS)) return DcDocuments.create()
        if (!path.isRegularFile(LinkOption.NOFOLLOW_LINKS)) return null
        return try {
            DcDocuments.readAndCleanInvalidEntries(path, section)
        } catch (e: IOException) {
            logger.log(Level.WARNING, "Failed to read state from $path", e)
            null
        }
    }
}
