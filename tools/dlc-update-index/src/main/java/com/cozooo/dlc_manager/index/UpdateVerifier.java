package com.cozooo.dlc_manager.index;

import com.cozooo.dclanguage.DcDocuments;
import com.cozooo.dclanguage.DcObject;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.TreeSet;

import static java.nio.charset.StandardCharsets.UTF_8;

final class UpdateVerifier {
    private final HttpClient client = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NEVER)
        .proxy(HttpClient.Builder.NO_PROXY)
        .connectTimeout(Duration.ofSeconds(5))
        .build();

    void verify(String url) throws IOException, InterruptedException, NoSuchAlgorithmException {
        var index = URI.create(url);
        if (!("http".equalsIgnoreCase(index.getScheme()) || "https".equalsIgnoreCase(index.getScheme())) ||
            index.getHost() == null || index.getUserInfo() != null || index.getFragment() != null ||
            index.getPort() == 0 || index.getPort() > 65535 || index.getRawAuthority().endsWith(":") ||
            !index.getPath().endsWith(".dc") || !index.normalize().equals(index)) {
            throw new IOException("Expected an HTTP(S) index URL ending in .dc");
        }
        var health = send(request(index.resolve("/health")), 200);
        try (var body = health.body()) {
            var bytes = body.readNBytes(17);
            if (bytes.length > 16 || !"ok".equals(new String(bytes, UTF_8).strip())) {
                throw new IOException("Invalid /health response");
            }
        }
        var response = send(request(index), 200);
        byte[] bytes;
        try (var body = response.body()) {
            bytes = body.readNBytes(UpdateIndex.MAX_INDEX + 1);
            if (bytes.length > UpdateIndex.MAX_INDEX) throw new IOException("Index exceeds 2 MiB");
            expect(response, "Content-Length", Long.toString(bytes.length));
        }
        expect(response, "ETag", checkMetadata(index, bytes.length));
        var doc = DcDocuments.readText(UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
        var releases = UpdateIndex.validate(doc);
        System.out.println("OK /health, index GET 200, HEAD 200, If-None-Match 304: " + releases.size() + " releases");
        var paths = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        for (var entry : releases.entrySet()) {
            if (!(entry.getValue() instanceof DcObject release)) throw new IOException("Invalid release: " + entry.getKey());
            var file = release.getString("file");
            UpdateIndex.validatePath(file);
            if (!paths.add(file)) throw new IOException("Duplicate file: " + file);
            try {
                var uri = index.resolve(new URI(null, null, file, null));
                verifyPackage(uri, release);
            } catch (IOException | URISyntaxException | ArithmeticException e) {
                throw new IOException(file + ": " + e.getMessage(), e);
            }
        }
    }

    private void verifyPackage(URI uri, DcObject release) throws IOException, InterruptedException, NoSuchAlgorithmException {
        var expectedSize = release.getNumber("size");
        var hash = release.getString("sha256");
        if (expectedSize == null || hash == null) throw new IOException("Missing size or SHA-256");
        long size = expectedSize.value().longValueExact();
        var tag = checkMetadata(uri, size);
        var invalid = send(request(uri).header("Range", "bytes=" + size + "-"), 416);
        try (var body = invalid.body()) {
            expect(invalid, "Content-Range", "bytes */" + size);
        }

        var temp = Files.createTempFile("dlc-verify-", ".zip");
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            long chunk = Math.min(4L * 1024 * 1024, size / 2 + size % 2);
            int parts = 0;
            try (var out = new DigestOutputStream(Files.newOutputStream(temp), digest)) {
                for (long start = 0; start < size; ) {
                    long count = Math.min(chunk, size - start);
                    String range = start + "-" + (start + count - 1);
                    var response = send(request(uri).header("Range", "bytes=" + range), 206);
                    try (var body = response.body()) {
                        expect(response, "ETag", tag);
                        expect(response, "Content-Range", "bytes " + range + "/" + size);
                        expect(response, "Content-Length", Long.toString(count));
                        if (body.transferTo(out) != count) throw new IOException("Wrong byte count in range " + range);
                    }
                    start += count;
                    parts++;
                }
            }
            if (Files.size(temp) != size) throw new IOException("Reassembled ZIP size mismatch");
            if (!HexFormat.of().formatHex(digest.digest()).equalsIgnoreCase(hash)) throw new IOException("SHA-256 mismatch");
            checkManifest(temp, release);
            System.out.println("OK " + release.getString("file") + ": HEAD 200, 304, 416, " + parts +
                " x 206, " + size + " bytes, SHA-256, update.dc");
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void checkManifest(Path temp, DcObject release) throws IOException {
        var version = UpdateIndex.Edge.parse(UpdateIndex.readManifest(temp)).toObject();
        for (String field : List.of("platform", "version", "version_new", "dlc", "dlc_new")) {
            if (!java.util.Objects.equals(version.get(field), release.get(field))) {
                throw new IOException("update.dc " + field + " differs from releases.dc");
            }
        }
    }

    private String checkMetadata(URI uri, long size) throws IOException, InterruptedException {
        var head = send(request(uri).method("HEAD", HttpRequest.BodyPublishers.noBody()), 200);
        String tag;
        try (var body = head.body()) {
            expect(head, "Content-Length", Long.toString(size));
            expect(head, "Accept-Ranges", "bytes");
            tag = head.headers().firstValue("ETag").orElse("");
            if (tag.isBlank()) throw new IOException("Missing ETag for " + uri.getPath());
        }
        var cached = send(request(uri).header("If-None-Match", tag), 304);
        try (var body = cached.body()) {
            expect(cached, "ETag", tag);
        }
        return tag;
    }

    private static HttpRequest.Builder request(URI uri) {
        return HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(30)).header("Accept-Encoding", "identity");
    }

    private HttpResponse<InputStream> send(HttpRequest.Builder builder, int status) throws IOException, InterruptedException {
        var request = builder.build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() != status) {
            response.body().close();
            throw new IOException(request.method() + " " + request.uri().getPath() +
                ": expected HTTP " + status + ", got " + response.statusCode());
        }
        return response;
    }

    private static void expect(HttpResponse<?> response, String name, String expected) throws IOException {
        var values = response.headers().allValues(name);
        if (!values.equals(List.of(expected))) {
            throw new IOException(response.uri().getPath() + ": expected " + name + " " + expected + ", got " + values);
        }
    }
}
