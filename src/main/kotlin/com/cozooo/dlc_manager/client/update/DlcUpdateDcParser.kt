package com.cozooo.dlc_manager.client.update

import com.cozooo.dclanguage.DcArray
import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dclanguage.DcObject
import com.cozooo.dclanguage.DcParseException
import com.cozooo.dclanguage.DcValue
import java.io.IOException
import java.nio.file.Path

object DlcUpdateDcParser {
    @JvmStatic
    fun parse(path: Path?): DcObject? {
        if (path == null) return null
        return try {
            DcDocuments.read(path).toObject().also(::adaptDeleteLists)
        } catch (_: IOException) {
            null
        }
    }

    @JvmStatic
    fun parse(text: String?): DcObject? {
        if (text == null) return null
        return try {
            DcDocuments.readText(text).toObject().also(::adaptDeleteLists)
        } catch (_: DcParseException) {
            null
        }
    }

    private fun adaptDeleteLists(value: DcValue) {
        if (value is DcArray) {
            value.forEach(::adaptDeleteLists)
        } else if (value is DcObject) {
            for (entry in value.entrySet()) {
                val child = entry.value
                if (entry.key.equals("del", ignoreCase = true) && child is DcObject &&
                    child.asMap().values.all { it is DcObject && it.isEmpty }
                ) {
                    val paths = DcArray()
                    child.keySet().forEach(paths::add)
                    entry.setValue(paths)
                } else adaptDeleteLists(child)
            }
        }
    }
}
