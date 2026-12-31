package com.cozooo.dlc_manager.index;

import com.cozooo.dclanguage.DcDocument;
import com.cozooo.dclanguage.DcDocuments;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dclanguage.DcSchemaCatalog;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import java.util.TreeMap;
import java.util.zip.CRC32;
import java.util.zip.ZipFile;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

public final class UpdateIndex {
    private static final int MAX_PACKAGES = 4096;
    private static final int MAX_MANIFEST = 8 * 1024 * 1024;
    static final int MAX_INDEX = 2 * 1024 * 1024;

    public static void main(String[] args) throws IOException, NoSuchAlgorithmException, InterruptedException {
        if (args.length == 2 && args[0].equals("verify")) {
            new UpdateVerifier().verify(args[1]);
            return;
        }
        if (args.length != 1 || args[0].equals("verify")) {
            throw new IllegalArgumentException("Usage: dlc-update-index <site-directory> | verify <releases.dc URL>");
        }
        var site = Path.of(args[0]).toRealPath();
        int count = publish(site);
        System.out.println(site.resolve("releases.dc") + ": " + count + " releases");
    }

    static int publish(Path site) throws IOException, NoSuchAlgorithmException {
        var index = DcDocuments.create();
        var releases = new DcObject();
        index.root().put("format", 1).put("releases", releases);
        var seen = new HashMap<Edge, String>();
        var sha256 = MessageDigest.getInstance("SHA-256");
        int notesLength = 0;
        for (var entry : packages(site).entrySet()) {
            var file = entry.getValue();
            String name = entry.getKey();
            try {
                var before = Files.readAttributes(file, BasicFileAttributes.class, NOFOLLOW_LINKS);
                var manifest = readManifest(file);
                var edge = Edge.parse(manifest);
                String previous = seen.putIfAbsent(edge, name);
                if (previous != null) throw new IOException("Duplicate platform and version transition: " + previous);
                var release = edge.toObject().put("file", name);
                String notes = changelog(manifest);
                notesLength += notes.length();
                if (notesLength > MAX_INDEX) throw new IOException("Changelogs exceed 2 MiB");
                if (!notes.isEmpty()) release.put("changelog", notes);
                long size;
                try (var input = new DigestInputStream(Files.newInputStream(file, NOFOLLOW_LINKS), sha256)) {
                    size = input.transferTo(OutputStream.nullOutputStream());
                }
                var after = Files.readAttributes(file, BasicFileAttributes.class, NOFOLLOW_LINKS);
                if (size == 0 || size != before.size() || size != after.size() ||
                    !after.lastModifiedTime().equals(before.lastModifiedTime())) {
                    throw new IOException("Package changed during indexing");
                }
                release.put("size", size).put("sha256", HexFormat.of().formatHex(sha256.digest()));
                releases.put("r" + (releases.size() + 1), release);
            } catch (IOException | IllegalArgumentException e) {
                throw new IOException(name + ": " + e.getMessage(), e);
            }
        }

        validate(index);
        byte[] content = DcDocuments.writeText(index).getBytes(UTF_8);
        if (content.length > MAX_INDEX) throw new IOException("releases.dc exceeds 2 MiB");
        var target = site.resolve("releases.dc");
        if (Files.isSymbolicLink(target)) throw new IOException("Refusing to replace a link: " + target);
        var temp = site.getFileSystem().supportedFileAttributeViews().contains("posix")
            ? Files.createTempFile(site, ".releases-", ".tmp", PosixFilePermissions.asFileAttribute(
                Files.exists(target) ? Files.getPosixFilePermissions(target) : PosixFilePermissions.fromString("rw-r--r--")))
            : Files.createTempFile(site, ".releases-", ".tmp");
        try {
            Files.write(temp, content);
            Files.move(temp, target, ATOMIC_MOVE, REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
        return releases.size();
    }

    static DcObject validate(DcDocument index) throws IOException {
        var releases = index.root().getObject("releases");
        if (releases == null) throw new IOException("Missing [releases] in releases.dc");
        if (releases.size() > MAX_PACKAGES) throw new IOException("More than 4096 packages");
        try (var input = UpdateIndex.class.getResourceAsStream("/META-INF/dlc-manager/dlc-definition.json")) {
            if (input == null) throw new IOException("Missing DLC Manager DC definition");
            var catalog = DcSchemaCatalog.fromJson(input);
            var profile = catalog.profile("releases");
            if (profile == null) throw new IOException("Missing releases profile in DLC Manager DC definition");
            var result = catalog.language(profile, index.root()).validate(index);
            if (!result.valid()) {
                var issue = result.issues().get(0);
                throw new IOException("Invalid releases.dc: " + issue.path() + ": " + issue.message());
            }
        }
        return releases;
    }

    private static Map<String, Path> packages(Path site) throws IOException {
        var updates = site.resolve("updates");
        if (!Files.isDirectory(updates, NOFOLLOW_LINKS)) throw new IOException("Expected directory: " + updates);
        var files = new TreeMap<String, Path>(String.CASE_INSENSITIVE_ORDER);
        try (var paths = Files.walk(updates)) {
            var iterator = paths.iterator();
            while (iterator.hasNext()) {
                var path = iterator.next();
                if (Files.isSymbolicLink(path)) throw new IOException("Links are not allowed: " + path);
                if (!path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")) continue;
                String name = site.relativize(path).toString().replace(File.separatorChar, '/');
                if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) throw new IOException("Not a regular file: " + name);
                validatePath(name);
                if (files.put(name, path) != null) throw new IOException("Duplicate package path: " + name);
                if (files.size() > MAX_PACKAGES) throw new IOException("More than 4096 packages");
            }
        }
        return files;
    }

    static void validatePath(String name) throws IOException {
        if (name == null || !name.toLowerCase(Locale.ROOT).endsWith(".zip") ||
            name.codePoints().anyMatch(c -> Character.isISOControl(c) || "\\:?#%".indexOf(c) >= 0)) {
            throw new IOException("Invalid package path: " + name);
        }
        for (String part : name.split("/", -1)) {
            if (part.isEmpty() || part.startsWith(".") || !part.equals(part.strip()) ||
                Character.isSpaceChar(part.charAt(0)) || Character.isSpaceChar(part.charAt(part.length() - 1))) {
                throw new IOException("Invalid package path: " + name);
            }
        }
    }

    static DcDocument readManifest(Path file) throws IOException {
        try (var zip = new ZipFile(file.toFile())) {
            var manifests = zip.stream()
                .filter(e -> e.getName().equals("update.dc") || e.getName().equals("./update.dc"))
                .limit(2).toList();
            if (manifests.size() != 1) throw new IOException("Expected one update.dc in the ZIP root");
            var entry = manifests.get(0);
            if (entry.getSize() > MAX_MANIFEST) throw new IOException("update.dc exceeds 8 MiB");
            try (var input = zip.getInputStream(entry)) {
                byte[] bytes = input.readNBytes(MAX_MANIFEST + 1);
                if (bytes.length > MAX_MANIFEST || bytes.length != entry.getSize()) {
                    throw new IOException("Invalid update.dc size");
                }
                var crc = new CRC32();
                crc.update(bytes);
                if (crc.getValue() != entry.getCrc()) throw new IOException("Corrupt update.dc");
                return DcDocuments.readText(UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
            }
        }
    }

    private static String changelog(DcDocument manifest) {
        var value = manifest.get(List.of(), "changelog");
        if (value == null) value = manifest.get("file", "changelog");
        if (value instanceof DcObject translations) {
            var notes = new StringJoiner("\n\n");
            for (var text : translations.asMap().values()) {
                if (text.isString() && !text.asString().isBlank()) notes.add(text.asString().strip());
            }
            return notes.toString();
        }
        return value != null && value.isString() ? value.asString().strip() : "";
    }

    record Edge(String platform, String version, String target, String dlc, String targetDlc) {
        static Edge parse(DcDocument manifest) throws IOException {
            String platform = field(manifest, "platform").toLowerCase(Locale.ROOT);
            if (platform.isEmpty()) platform = "universal";
            String version = field(manifest, "version", "base");
            String target = field(manifest, "version_new", "base_new");
            String dlc = field(manifest, "dlc", "dlc_old");
            String targetDlc = field(manifest, "dlc_new");
            if (dlc.isEmpty() != targetDlc.isEmpty()) throw new IOException("Expected both dlc and dlc_new");
            if (target.isEmpty() && !dlc.equals(targetDlc)) target = version;
            if (version.isEmpty() || target.isEmpty()) throw new IOException("Missing version or version_new");
            if (version.equals(target) && dlc.equals(targetDlc)) throw new IOException("Unchanged version");
            return new Edge(platform, version, target, dlc, targetDlc);
        }

        private static String field(DcDocument manifest, String... keys) throws IOException {
            for (String key : keys) {
                var value = manifest.get("version", key);
                if (value == null || value.isNull()) continue;
                if (!value.isNumber() && !value.isString()) throw new IOException("Invalid " + key);
                String text = value.asString().strip();
                if (text.codePoints().anyMatch(Character::isISOControl)) {
                    throw new IOException("Invalid " + key);
                }
                if (!text.isEmpty()) return text;
            }
            return "";
        }

        DcObject toObject() {
            var fields = new DcObject().put("platform", platform).put("version", version).put("version_new", target);
            if (!dlc.isEmpty()) fields.put("dlc", dlc).put("dlc_new", targetDlc);
            return fields;
        }
    }
}
