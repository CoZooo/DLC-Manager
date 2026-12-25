package com.cozooo.dlc_manager.platform

import com.cozooo.dclanguage.DcDocument
import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dlc_manager.core.DlcDcDefinition
import com.cozooo.dlc_manager.core.DlcDcFormatUtil
import com.cozooo.dlc_manager.core.DlcUserPaths
import java.nio.file.NoSuchFileException
import java.nio.file.Path

internal class DesktopConfig(private val file: Path = DlcUserPaths.configFile("desktop.dc")) {
    fun read(): DcDocument = synchronized(lock) {
        val document = try {
            DcDocuments.read(file)
        } catch (_: NoSuchFileException) {
            return@synchronized DcDocuments.create()
        }
        validate(document)
        document
    }

    fun update(edit: DcDocument.() -> Unit): DcDocument = synchronized(lock) {
        val document = read()
        val previous = document.toObject()
        document.edit()
        if (document.root() != previous) {
            validate(document)
            DlcDcFormatUtil.writeDocument(file, document)
        }
        document
    }

    fun language(): String? = runCatching { read().getString("general", "language") }.getOrNull()

    fun setLanguage(value: String?) {
        update {
            if (value == null) remove("general", "language") else set("general", "language", value)
        }
    }

    private companion object {
        val lock = Any()
        val schema = DlcDcDefinition.register("desktop")

        fun validate(document: DcDocument) {
            val result = schema.validate(document)
            require(result.valid()) { result.issues().joinToString() }
        }
    }
}
