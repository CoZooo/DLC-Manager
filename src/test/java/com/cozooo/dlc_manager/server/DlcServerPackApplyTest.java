package com.cozooo.dlc_manager.server;

import com.cozooo.dlc_manager.client.server.DlcServerSession;
import com.cozooo.dlc_manager.core.DlcConfig;
import com.cozooo.dlc_manager.platform.PlatformServices;
import com.cozooo.dlc_manager.test.TestPlatformProvider;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class DlcServerPackApplyTest {
    @TempDir Path game;
    private String password;
    private String root;
    private TestPlatformProvider platform;

    @BeforeEach
    void setup() throws IOException {
        platform = new TestPlatformProvider(game, game.resolve("config"));
        PlatformServices.setProvider(platform);
        root = DlcConfig.getDlcRootRaw();
        DlcConfig.setDlcRoot("DLC");
        password = DlcConfig.getServerPassword();
        DlcConfig.setServerPassword("test");
        Files.createDirectories(game.resolve("DLC/pack"));
    }

    @AfterEach
    void reset() {
        DlcConfig.setDlcRoot(root);
        DlcConfig.setServerPassword(password);
        PlatformServices.setProvider(null);
    }

    @Test
    void listsValidPacksAndKeepsCompletedStatusAfterLateCommands() throws Exception {
        archive("sample.mrpack", "{\"formatVersion\":1,\"game\":\"minecraft\",\"files\":[]}");
        archive("bad.mrpack", "{}");
        withServer(session -> {
            var packs = session.packList().getAsJsonArray("packs");
            assertEquals(1, packs.size());
            assertEquals("sample.mrpack", packs.get(0).getAsJsonObject().get("archivePath").getAsString());
            assertFalse(Files.exists(game.resolve("config/sample.txt")));
            session.packApplyStart(List.of("sample"), List.of(), List.of("sample.mrpack"));
            var done = awaitFinished(session);
            assertTrue(done.get("success").getAsBoolean(), done::toString);
            assertEquals(1, done.get("completedCount").getAsInt());
            assertEquals(1f, done.get("progress").getAsFloat());
            assertEquals("installed", Files.readString(game.resolve("config/sample.txt")));
            assertEquals(done, status(session.packApplyCancel()));
            assertEquals(done, status(session.packApplyPause()));
            session.packApplyStart(List.of(), List.of("sample"), List.of("missing.zip"));
            var failed = awaitFinished(session);
            assertFalse(failed.get("success").getAsBoolean());
            assertFalse(failed.get("canceled").getAsBoolean());
            assertEquals("invalid pack archive", failed.get("error").getAsString());
            assertEquals(1, failed.get("completedCount").getAsInt());
            assertEquals(-1f, failed.get("progress").getAsFloat());
            assertFalse(Files.exists(game.resolve("config/sample.txt")));
            assertEquals(failed, status(session.packApplyCancel()));
        });
    }

    @Test
    void cancelWhilePausedReleasesInstallerAndPreservesOriginalFiles() throws Exception {
        archive("sample.mrpack", "{\"formatVersion\":1,\"game\":\"minecraft\",\"files\":[]}");
        Path original = game.resolve("config/sample.txt");
        Files.createDirectories(original.getParent());
        Files.writeString(original, "original");
        var inspecting = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        withServer(session -> {
            var provider = PlatformServices.Provider.class;
            PlatformServices.setProvider((PlatformServices.Provider) Proxy.newProxyInstance(
                provider.getClassLoader(), new Class<?>[]{provider}, (proxy, method, args) -> {
                    if (method.getName().equals("isDedicatedServer")) {
                        inspecting.countDown();
                        if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("test timeout");
                    }
                    return method.invoke(platform, args);
                }));
            try {
                session.packApplyStart(List.of(), List.of(), List.of("sample.mrpack"));
                assertTrue(inspecting.await(5, TimeUnit.SECONDS));
                assertTrue(status(session.packApplyPause()).get("paused").getAsBoolean());
                assertFalse(status(session.packApplyResume()).get("paused").getAsBoolean());
                session.packApplyPause();
                assertTrue(status(session.packApplyStart()).get("paused").getAsBoolean());
                var canceling = status(session.packApplyCancel());
                assertFalse(canceling.get("paused").getAsBoolean());
                assertEquals("dlc_manager.pack.canceling", canceling.get("message").getAsString());
            } finally {
                release.countDown();
            }
            var done = awaitFinished(session);
            assertTrue(done.get("canceled").getAsBoolean(), done::toString);
            assertFalse(done.get("success").getAsBoolean());
            assertFalse(done.get("paused").getAsBoolean());
            assertEquals(0, done.get("completedCount").getAsInt());
            assertEquals("original", Files.readString(original));
            assertFalse(Files.exists(game.resolve("DLC/tmp/pack/sample/meta.dc")));
        });
    }

    @Test
    void acceptsMatchingLegacyStatusButRejectsErrorsAndUnrelatedResponses() throws Exception {
        withServer(socket -> {
            var reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            var writer = new PrintWriter(socket.getOutputStream(), true, StandardCharsets.UTF_8);
            String status = "\"status\":{\"running\":false,\"finished\":true}";
            for (String response : List.of(
                "{\"type\":\"hello\",\"ok\":true}",
                "{\"type\":\"pack_apply_status\"," + status + "}",
                "{\"type\":\"pack_apply_pause\"," + status + "}",
                "{\"type\":\"pack_apply_resume\"," + status + "}",
                "{\"type\":\"pack_apply_cancel\"," + status + "}",
                "{\"type\":\"pack_apply_pause\",\"ok\":false," + status + "}",
                "{\"type\":\"pack_apply_status\"," + status + "}",
                "{\"type\":\"pack_apply_cancel\",\"status\":{}}",
                "{\"type\":\"config_get\"," + status + "}"
            )) {
                assertNotNull(reader.readLine());
                writer.println(response);
            }
        }, session -> {
            assertTrue(session.packApplyStatus().getAsJsonObject("status").get("finished").getAsBoolean());
            assertEquals("pack_apply_pause", session.packApplyPause().get("type").getAsString());
            assertEquals("pack_apply_resume", session.packApplyResume().get("type").getAsString());
            assertEquals("pack_apply_cancel", session.packApplyCancel().get("type").getAsString());
            assertThrows(IOException.class, session::packApplyPause);
            assertThrows(IOException.class, session::packApplyResume);
            assertThrows(IOException.class, session::packApplyCancel);
            assertThrows(IOException.class, session::configGet);
        });
    }

    private void archive(String name, String manifest) throws IOException {
        try (var zip = new ZipOutputStream(Files.newOutputStream(game.resolve("DLC/pack").resolve(name)))) {
            zip.putNextEntry(new ZipEntry("modrinth.index.json"));
            zip.write(manifest.getBytes(StandardCharsets.UTF_8));
            zip.putNextEntry(new ZipEntry("overrides/metadata/pack.dc"));
            zip.write("[basic]\nidentifier='sample'\nversion='1.0.0'\n".getBytes(StandardCharsets.UTF_8));
            zip.putNextEntry(new ZipEntry("overrides/config/sample.txt"));
            zip.write("installed".getBytes(StandardCharsets.UTF_8));
        }
    }

    private JsonObject status(JsonObject response) {
        assertTrue(response.get("ok").getAsBoolean(), response::toString);
        var status = response.getAsJsonObject("status");
        assertNotEquals(status.get("running").getAsBoolean(), status.get("finished").getAsBoolean());
        return status;
    }

    private JsonObject awaitFinished(DlcServerSession session) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        do {
            var value = status(session.packApplyStatus());
            if (value.get("finished").getAsBoolean()) return value;
            Thread.sleep(10);
        } while (System.nanoTime() < deadline);
        return fail("Pack task did not finish");
    }

    private void withServer(SessionTest test) throws Exception {
        withServer(DlcServerService::handleClient, test);
    }

    private void withServer(Handler handler, SessionTest test) throws Exception {
        var executor = Executors.newSingleThreadExecutor();
        try (var listener = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            var server = executor.submit(() -> {
                try (Socket socket = listener.accept()) {
                    socket.getInputStream().readNBytes(5);
                    handler.run(socket);
                }
                return null;
            });
            try (var session = DlcServerSession.connect("127.0.0.1", listener.getLocalPort(), "test", 5000, "en_us", null, null)) {
                test.run(session);
            }
            server.get(5, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
    }

    private interface Handler {
        void run(Socket socket) throws IOException;
    }

    private interface SessionTest {
        void run(DlcServerSession session) throws Exception;
    }
}
