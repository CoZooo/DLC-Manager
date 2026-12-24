package com.cozooo.dlc_manager.app

import com.cozooo.dclanguage.DcDocument
import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dlc_manager.core.DlcDcDefinition
import com.cozooo.dlc_manager.core.DlcDcFormatUtil
import com.cozooo.dlc_manager.core.DlcUserPaths
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.UUID

internal fun pluginKey(instance: Path, id: String): String {
    val root = instance.toAbsolutePath().normalize().toString()
    return UUID.nameUUIDFromBytes((root + "\u0000" + id).toByteArray()).toString()
}

internal class PluginStorage(instance: Path, pluginId: String) {
    private val path = DlcUserPaths.stateDir().resolve("plugins").resolve(pluginKey(instance, pluginId))
        .resolve("plugin-state.dc")

    private fun read(): DcDocument {
        if (Files.notExists(path, NOFOLLOW_LINKS)) return DcDocuments.create()
        require(Files.isRegularFile(path, NOFOLLOW_LINKS) && Files.size(path) <= LIMIT)
        return DcDocuments.read(path).also { document ->
            require(DlcDcDefinition.register("desktop_plugin_state", document.root()).validate(document).valid())
        }
    }

    fun get(key: String): String? = synchronized(lock) {
        require(KEY.matches(key))
        read().getString("values", key)
    }

    fun set(key: String, value: String) = synchronized(lock) {
        require(KEY.matches(key) && value.length <= 4096)
        val document = read()
        document.set("values", key, value)
        require(document.category("values").keySet().size <= 128)
        require(document.toText().toByteArray().size <= LIMIT)
        DlcDcFormatUtil.writeDocument(path, document)
    }

    private companion object {
        const val LIMIT = 64 * 1024
        val KEY = Regex("[A-Za-z0-9_-]{1,64}")
        val lock = Any()
    }
}
