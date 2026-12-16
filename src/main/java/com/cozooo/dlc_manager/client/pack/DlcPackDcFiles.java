package com.cozooo.dlc_manager.client.pack;

import com.cozooo.dclanguage.DcDocuments;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dlc_manager.core.DlcDcConfigIO;
import com.cozooo.dlc_manager.core.DlcDcFormatUtil;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Level;
import java.util.logging.Logger;

final class DlcPackDcFiles {
    private static final Logger LOGGER = Logger.getLogger(DlcPackDcFiles.class.getName());

    private DlcPackDcFiles() {
    }

    static boolean writeAtomic(Path path, DcObject obj) {
        if (path == null || obj == null) {
            return false;
        }
        try {
            writeAtomicOrThrow(path, obj);
            return true;
        } catch (IOException | IllegalArgumentException | IllegalStateException ex) {
            LOGGER.log(Level.WARNING, "Failed to write DLC Pack DC file " + path + ": " + ex.getMessage(), ex);
            return false;
        }
    }

    static void writeAtomicOrThrow(Path path, DcObject obj) throws IOException {
        if (path == null) {
            throw new IOException("Target path is null");
        }
        if (obj == null) {
            throw new IOException("Document object is null");
        }
        Path target = DlcDcConfigIO.toDcPath(path);
        if (target == null) {
            throw new IOException("Invalid DC target path: " + path);
        }
        DlcDcConfigIO.canonicalizeAliases(obj);
        DlcDcFormatUtil.writeDocument(target, DcDocuments.fromObject(obj));
        Path resolvedTarget = target.toAbsolutePath().normalize();
        Path resolvedOriginal = path.toAbsolutePath().normalize();
        if (!resolvedTarget.equals(resolvedOriginal)) {
            try {
                Files.deleteIfExists(resolvedOriginal);
            } catch (IOException ignored) {
            }
        }
    }
}
