package com.cozooo.dlc_manager.index;

import com.cozooo.dclanguage.DcDocuments;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UpdateIndexTest {
    @TempDir Path site;
    private Path index;
    private Path updates;

    @BeforeEach
    void setup() throws IOException {
        updates = Files.createDirectory(site.resolve("updates"));
        index = site.resolve("releases.dc");
    }

    @Test
    void emptySiteHasAReadableIndex() throws Exception {
        assertEquals(0, UpdateIndex.publish(site));
        var doc = DcDocuments.read(index);
        assertEquals(1, doc.root().get("format").asInt());
        assertTrue(doc.category("releases").isEmpty());
    }

    @Test
    void rejectsInvalidChangelogUsingTheSharedReleaseSchema() throws Exception {
        zip("update.zip", """
            [version]
            version = "1"
            version_new = "2"
            """);
        UpdateIndex.publish(site);
        var doc = DcDocuments.read(index);
        doc.category("releases", "r1").put("changelog", 42);
        var failure = assertThrows(IOException.class, () -> UpdateIndex.validate(doc));
        assertTrue(failure.getMessage().contains("changelog"), failure.getMessage());
    }

    @Test
    void indexesHistoryByPathAndPreservesDlcOnlyUpdates() throws Exception {
        zip("server.zip", """
            [version]
            platform = "Server"
            version = "1.1"
            dlc = "3"
            dlc_new = "4"
            """);
        var client = zip("history/客户端 更新.zip", """
            [version]
            platform = "client"
            base = "1.0"
            base_new = "1.1"
            dlc_old = "2"
            dlc_new = "3"
            [changelog]
            en_us = 'New "map"'
            zh_cn = "新地图"
            """);
        assertEquals(2, UpdateIndex.publish(site));
        var text = Files.readString(index);
        assertTrue(text.contains("[releases.r1]"));
        var doc = DcDocuments.readText(text);
        var first = doc.category("releases", "r1");
        assertEquals("updates/history/客户端 更新.zip", first.getString("file"));
        assertEquals(Files.size(client), first.get("size").asLong());
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(client));
        assertEquals(HexFormat.of().formatHex(digest), first.getString("sha256"));
        assertEquals("1.0", first.getString("version"));
        assertEquals("1.1", first.getString("version_new"));
        assertEquals("2", first.getString("dlc"));
        assertEquals("New \"map\"\n\n新地图", first.getString("changelog"));
        var second = doc.category("releases", "r2");
        assertEquals("server", second.getString("platform"));
        assertEquals("1.1", second.getString("version_new"));
        assertEquals("4", second.getString("dlc_new"));
        UpdateIndex.publish(site);
        assertEquals(text, Files.readString(index));
    }

    @Test
    void failedPublicationPreservesPreviousIndex() throws Exception {
        var simple = """
            [version]
            version = "1"
            version_new = "2"
            """;
        zip("first.zip", simple);
        UpdateIndex.publish(site);
        var previous = Files.readString(index);
        var first = DcDocuments.readText(previous).category("releases", "r1");
        assertEquals("universal", first.getString("platform"));
        assertFalse(first.has("dlc"));
        for (String invalid : new String[] {simple, simple + "dlc = '1'", "bad =", " ".repeat(8 * 1024 * 1024 + 1)}) {
            zip("second.zip", invalid);
            assertThrows(IOException.class, () -> UpdateIndex.publish(site));
            assertEquals(previous, Files.readString(index));
        }
        Files.delete(updates.resolve("second.zip"));
        for (String name : new String[] {"unsafe%2fpath.zip", ".hidden/next.zip", " next.zip"}) {
            var invalid = zip(name, simple.replace("\"2\"", "\"3\""));
            assertThrows(IOException.class, () -> UpdateIndex.publish(site));
            assertEquals(previous, Files.readString(index));
            Files.delete(invalid);
        }
    }

    @Test
    void verifiesRangesAndRejectsTamperingAndUnsafePaths() throws Exception {
        var file = zip("测试 包.zip", """
            [version]
            version = "1"
            version_new = "2"
            """);
        UpdateIndex.publish(site);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                switch (exchange.getRequestURI().getPath()) {
                    case "/health" -> respond(exchange, "ok\n".getBytes(UTF_8));
                    case "/releases.dc" -> respond(exchange, Files.readAllBytes(index));
                    case "/updates/测试 包.zip" -> respond(exchange, Files.readAllBytes(file));
                    default -> exchange.sendResponseHeaders(404, -1);
                }
            }
        });
        server.start();
        try {
            var verifier = new UpdateVerifier();
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/releases.dc";
            verifier.verify(url);
            var content = Files.readAllBytes(file);
            content[0] ^= 1;
            Files.write(file, content);
            var corrupt = assertThrows(IOException.class, () -> verifier.verify(url));
            assertTrue(corrupt.getMessage().contains("SHA-256 mismatch"));
            content[0] ^= 1;
            Files.write(file, content);
            var doc = DcDocuments.read(index);
            var fields = doc.category("releases", "r1");
            fields.put("platform", "server");
            DcDocuments.write(index, doc);
            var mismatch = assertThrows(IOException.class, () -> verifier.verify(url));
            assertTrue(mismatch.getMessage().contains("update.dc platform"));
            for (String unsafe : new String[] {"//127.0.0.1/file.zip", "../escape.zip", "updates/%2e%2e/file.zip"}) {
                fields.put("file", unsafe);
                DcDocuments.write(index, doc);
                var error = assertThrows(IOException.class, () -> verifier.verify(url));
                assertTrue(error.getMessage().contains("Invalid package path"));
            }
        } finally {
            server.stop(0);
        }
    }

    private static void respond(HttpExchange exchange, byte[] bytes) throws IOException {
        var headers = exchange.getResponseHeaders();
        var request = exchange.getRequestHeaders();
        String tag = "\"test\"";
        headers.set("ETag", tag);
        headers.set("Accept-Ranges", "bytes");
        String range = request.getFirst("Range");
        if (exchange.getRequestMethod().equals("HEAD")) {
            headers.set("Content-Length", Integer.toString(bytes.length));
            exchange.sendResponseHeaders(200, -1);
        } else if (tag.equals(request.getFirst("If-None-Match"))) {
            exchange.sendResponseHeaders(304, -1);
        } else if (range == null) {
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
        } else if (range.equals("bytes=" + bytes.length + "-")) {
            headers.set("Content-Range", "bytes */" + bytes.length);
            exchange.sendResponseHeaders(416, -1);
        } else {
            String[] limits = range.substring("bytes=".length()).split("-");
            int start = Integer.parseInt(limits[0]);
            int end = Integer.parseInt(limits[1]);
            headers.set("Content-Range", "bytes " + start + "-" + end + "/" + bytes.length);
            exchange.sendResponseHeaders(206, end - start + 1);
            exchange.getResponseBody().write(bytes, start, end - start + 1);
        }
    }

    private Path zip(String name, String manifest) throws IOException {
        var file = updates.resolve(name);
        Files.createDirectories(file.getParent());
        try (var zip = new ZipOutputStream(Files.newOutputStream(file))) {
            zip.putNextEntry(new ZipEntry("update.dc"));
            zip.write(manifest.getBytes(UTF_8));
        }
        return file;
    }
}
