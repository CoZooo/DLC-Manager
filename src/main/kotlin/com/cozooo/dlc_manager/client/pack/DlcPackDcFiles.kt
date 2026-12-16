package com.cozooo.dlc_manager.client.pack

import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dclanguage.DcObject
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.core.DlcDcFormatUtil
import java.io.IOException
import java.nio.file.Path
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.io.path.deleteIfExists

internal object DlcPackDcFiles {
    private val logger: Logger = Logger.getLogger(DlcPackDcFiles::class.java.name)

    fun writeAtomic(path: Path?, obj: DcObject?): Boolean {
        if (path == null || obj == null) {
            return false
        }
        return try {
            writeAtomicOrThrow(path, obj)
            true
        } catch (ex: IOException) {
            logger.log(Level.WARNING, "Failed to write DLC Pack DC file $path: ${ex.message}", ex)
            false
        } catch (ex: IllegalArgumentException) {
            logger.log(Level.WARNING, "Failed to write DLC Pack DC file $path: ${ex.message}", ex)
            false
        } catch (ex: IllegalStateException) {
            logger.log(Level.WARNING, "Failed to write DLC Pack DC file $path: ${ex.message}", ex)
            false
        }
    }

    @Throws(IOException::class)
    fun writeAtomicOrThrow(path: Path?, obj: DcObject?) {
        if (path == null) {
            throw IOException("Target path is null")
        }
        if (obj == null) {
            throw IOException("Document object is null")
        }
        val target = DlcDcConfigIO.toDcPath(path) ?: throw IOException("Invalid DC target path: $path")
        DlcDcConfigIO.canonicalizeAliases(obj)
        DlcDcFormatUtil.writeDocument(target, DcDocuments.fromObject(obj))
        val resolvedTarget = target.toAbsolutePath().normalize()
        val resolvedOriginal = path.toAbsolutePath().normalize()
        if (resolvedTarget != resolvedOriginal) {
            try {
                resolvedOriginal.deleteIfExists()
            } catch (_: IOException) {
            }
        }
    }
}
