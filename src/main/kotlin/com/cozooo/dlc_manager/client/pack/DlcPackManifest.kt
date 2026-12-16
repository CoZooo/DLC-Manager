package com.cozooo.dlc_manager.client.pack

import com.cozooo.dlc_manager.core.arrOrNull
import com.cozooo.dlc_manager.core.decodeJsonObject
import com.cozooo.dlc_manager.core.nonBlankString
import com.cozooo.dlc_manager.core.toKxJsonObject
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.inputStream
import kotlin.io.path.isRegularFile

class DlcPackManifest private constructor(
    @JvmField val files: List<FileRef>,
) {
    class FileRef(
        @JvmField val projectId: String,
        @JvmField val fileId: String,
    )

    companion object {
        @JvmStatic
        fun empty(): DlcPackManifest = DlcPackManifest(emptyList())

        @JvmStatic
        fun read(path: Path?): DlcPackManifest {
            if (path == null || !path.isRegularFile()) {
                return empty()
            }
            return try {
                path.inputStream().use { read(it.decodeJsonObject()) }
            } catch (_: IOException) {
                empty()
            } catch (_: RuntimeException) {
                empty()
            }
        }

        fun read(obj: JsonObject?): DlcPackManifest {
            val files = obj?.arrOrNull("files") ?: return empty()
            val out = files.mapNotNull { element ->
                val file = element as? JsonObject ?: return@mapNotNull null
                val projectId = file.nonBlankString("projectID") ?: return@mapNotNull null
                val fileId = file.nonBlankString("fileID") ?: return@mapNotNull null
                FileRef(projectId, fileId)
            }
            return DlcPackManifest(out)
        }

        @JvmStatic
        fun read(obj: com.google.gson.JsonObject?): DlcPackManifest =
            read(obj?.toKxJsonObject())
    }
}
