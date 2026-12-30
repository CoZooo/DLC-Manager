package com.cozooo.dclanguage;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Objects;

public final class DcDocuments {
    private DcDocuments() { }

    public static DcDocument create() { return new DcDocument(new DcObject()); }
    public static DcDocument fromObject(DcObject value) { return new DcDocument(value); }

    public static DcDocument read(Path path) throws IOException {
        return readText(Files.readString(Objects.requireNonNull(path), StandardCharsets.UTF_8));
    }

    public static DcDocument readIgnoringInvalidEntries(Path path, String... doubleQuotedSections) throws IOException {
        return DcRecovery.read(path, doubleQuotedSections).document();
    }

    public static DcDocument readAndCleanInvalidEntries(Path path, String... doubleQuotedSections) throws IOException {
        var recovered = DcRecovery.read(path, doubleQuotedSections);
        if (recovered.changed()) write(path, recovered.document());
        return recovered.document();
    }

    public static java.util.List<DcCategoryHeader> categoryHeaders(String text) throws DcParseException {
        return DcParser.categoryHeaders(Objects.requireNonNull(text));
    }

    public static DcDocument readText(String text) throws DcParseException {
        DcParser.Parsed parsed = DcParser.parse(Objects.requireNonNull(text));
        return new DcDocument(parsed.root(), parsed);
    }

    public static void write(Path path, DcDocument document) throws IOException { write(path, document, DcWriteOptions.PRESERVE_FORMATTING); }

    public static void write(Path path, DcDocument document, DcWriteOptions options) throws IOException {
        String text = writeText(document, options);
        Path target = Objects.requireNonNull(path).toAbsolutePath().normalize();
        if (Files.isSymbolicLink(target)) target = target.toRealPath();
        if (Files.isDirectory(target)) throw new IOException("Document target is a directory: " + path);
        Path parent = target.getParent();
        if (parent == null) throw new IOException("Document target has no parent directory: " + path);
        Files.createDirectories(parent);
        Path staging = Files.createTempFile(parent, ".dclanguage-", ".tmp");
        try {
            Files.writeString(staging, text, StandardCharsets.UTF_8);
            if (Files.exists(target)) copyPermissions(target, staging);
            try { Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (IOException exception) { Files.move(staging, target, StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(staging); }
    }

    private static void copyPermissions(Path source, Path target) {
        try {
            PosixFileAttributeView fromPosix = Files.getFileAttributeView(source, PosixFileAttributeView.class);
            PosixFileAttributeView toPosix = Files.getFileAttributeView(target, PosixFileAttributeView.class);
            if (fromPosix != null && toPosix != null) {
                var permissions = fromPosix.readAttributes().permissions();
                if (permissions.contains(PosixFilePermission.OWNER_WRITE)) {
                    toPosix.setPermissions(permissions);
                }
            }
        } catch (IOException | UnsupportedOperationException | SecurityException ignored) {
        }
    }

    public static String writeValue(DcValue value) {
        String text = DcWriter.formatValue(value, "");
        try {
            var parsed = DcParser.parse("value " + com.cozooo.dclanguage.generated.DcGeneratedSyntax.TOKEN_ASSIGNMENT + " " + text).root().get("value");
            if (!DcValues.same(value == null ? DcNull.INSTANCE : value, parsed)) throw new IllegalStateException("Written value differs from its data");
        } catch (DcParseException exception) { throw new IllegalStateException("Cannot write value without data loss", exception); }
        return text;
    }

    public static String writeText(DcDocument document) { return writeText(document, DcWriteOptions.PRESERVE_FORMATTING); }

    public static String writeText(DcDocument document, DcWriteOptions options) {
        Objects.requireNonNull(document);
        Objects.requireNonNull(options);
        for (var path : document.sectionPaths) {
            var value = DcDocument.valueAt(document.root(), path);
            if (!(value instanceof DcObject)) throw new IllegalArgumentException("Category is missing or is not an object: " + path);
        }
        String text = options == DcWriteOptions.NORMALIZE || document.source == null ? DcWriter.normalize(document) : DcWriter.preserve(document);
        try {
            if (!DcValues.same(DcParser.parse(text).root(), document.root())) throw new IllegalStateException("Written document differs from its values");
        } catch (DcParseException exception) { throw new IllegalStateException("Cannot write document without data loss", exception); }
        return text;
    }
}
