package com.cozooo.dlc_manager.client.remote;

import com.cozooo.dlc_manager.client.download.DlcSharedService;
import com.cozooo.dlc_manager.core.DlcConfig;
import com.cozooo.dlc_manager.platform.PlatformServices;
import com.cozooo.dlc_manager.test.TestPlatformProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DlcComplementModeTest {
    @TempDir
    Path tempDir;

    private String previousUserDir;

    @BeforeEach
    void setUp() {
        previousUserDir = System.getProperty("dlc_manager.user.dir");
        System.setProperty("dlc_manager.user.dir", tempDir.resolve("user").toString());
        PlatformServices.setProvider(new TestPlatformProvider(tempDir.resolve("game"), tempDir.resolve("config")));
        DlcConfig.loadClient();
        DlcRemoteRuntime.resetPromptState();
        DlcInlineRemoteDownloader.resetForTests();
    }

    @AfterEach
    void tearDown() {
        DlcInlineRemoteDownloader.resetForTests();
        DlcRemoteRuntime.resetPromptState();
        PlatformServices.setProvider(null);
        if (previousUserDir == null) {
            System.clearProperty("dlc_manager.user.dir");
        } else {
            System.setProperty("dlc_manager.user.dir", previousUserDir);
        }
    }

    @Test
    void pollMissingForManagerPromptOnlyPromptsInSeparateMode() throws Exception {
        Path dlcRoot = tempDir.resolve("game").resolve("DLC");
        writeRemote(dlcRoot, "alpha.dc", """
            identifier = "alpha"
            source = "alpha.jar"
            directUrl = "https://example.com/alpha.jar"
            """);

        DlcConfig.setComplementMode(DlcConfig.COMPLEMENT_MODE_INLINE);
        assertTrue(DlcRemoteRuntime.pollMissingForManagerPrompt().isEmpty());

        DlcConfig.setComplementMode(DlcConfig.COMPLEMENT_MODE_UNIFIED);
        assertTrue(DlcRemoteRuntime.pollMissingForManagerPrompt().isEmpty());

        DlcConfig.setComplementMode(DlcConfig.COMPLEMENT_MODE_SEPARATE);
        List<DlcRemoteEntry> prompted = DlcRemoteRuntime.pollMissingForManagerPrompt();
        assertEquals(1, prompted.size());
        assertEquals("alpha", prompted.get(0).getDlcIdentifier());
        assertTrue(DlcRemoteRuntime.pollMissingForManagerPrompt().isEmpty());

        DlcRemoteRuntime.resetPromptState();
        DlcRemoteMarker.writePartMarker(dlcRoot, DlcRemoteMarker.PART_DLC);
        assertTrue(DlcRemoteRuntime.pollMissingForManagerPrompt().isEmpty());
        assertFalse(Files.exists(dlcRoot.resolve("remote").resolve(DlcRemoteMarker.SKIP_MARKER)));
    }

    @Test
    void inlineDownloaderDownloadsDependenciesBeforeTargetAndReportsProgress() throws Exception {
        Path dlcRoot = tempDir.resolve("game").resolve("DLC");
        writeRemote(dlcRoot, "dep.dc", """
            identifier = "dep"
            source = "dep.jar"
            directUrl = "https://example.com/dep.jar"
            """);
        writeRemote(dlcRoot, "main.dc", """
            identifier = "main"
            source = "main.jar"
            directUrl = "https://example.com/main.jar"
            dependencies = ["dep"]
            """);

        List<DlcRemoteEntry> loaded = DlcRemoteLoader.load(dlcRoot);
        DlcRemoteEntry main = loaded.stream().filter(e -> "main".equals(e.getDlcIdentifier())).findFirst().orElseThrow();

        long revBefore = DlcInlineRemoteDownloader.getCompletionRevision();
        List<String> order = new java.util.concurrent.CopyOnWriteArrayList<>();
        CountDownLatch finished = new CountDownLatch(1);
        CountDownLatch midProgressSeen = new CountDownLatch(1);

        assertTrue(DlcInlineRemoteDownloader.start(main, (target, listener, cancel) -> {
            order.add(target.getDlcIdentifier());
            listener.onProgress(50L, 100L);
            if ("main".equals(target.getDlcIdentifier())) {
                midProgressSeen.countDown();
            }
            Files.createDirectories(target.getTargetPath().getParent());
            Files.writeString(target.getTargetPath(), "ok");
            listener.onProgress(100L, 100L);
            if ("main".equals(target.getDlcIdentifier())) {
                finished.countDown();
            }
            return target.getFileNameHint();
        }));

        assertTrue(midProgressSeen.await(5, TimeUnit.SECONDS));
        assertTrue(finished.await(5, TimeUnit.SECONDS));
        waitUntil(() -> !DlcInlineRemoteDownloader.hasActiveDownloads());

        assertEquals(List.of("dep", "main"), order);
        assertTrue(DlcInlineRemoteDownloader.getCompletionRevision() > revBefore);
        assertEquals(DlcInlineRemoteDownloader.Phase.IDLE, DlcInlineRemoteDownloader.status(main).getPhase());
        assertTrue(DlcRemoteRuntime.collectMissing().isEmpty());
    }

    @Test
    void inlineDownloaderSupportsCancellationFailureAndRetry() throws Exception {
        Path dlcRoot = tempDir.resolve("game").resolve("DLC");
        writeRemote(dlcRoot, "item.dc", """
            identifier = "item"
            source = "item.jar"
            directUrl = "https://example.com/item.jar"
            """);
        DlcRemoteEntry entry = DlcRemoteLoader.load(dlcRoot).get(0);

        CountDownLatch started = new CountDownLatch(1);
        assertTrue(DlcInlineRemoteDownloader.start(entry, (target, listener, cancel) -> {
            started.countDown();
            while (!cancel.isCanceled()) {
                Thread.sleep(10L);
            }
            throw new DlcSharedService.DownloadCanceledException("canceled");
        }));

        assertTrue(started.await(5, TimeUnit.SECONDS));
        assertTrue(DlcInlineRemoteDownloader.cancel(entry));
        waitUntil(() -> !DlcInlineRemoteDownloader.hasActiveDownloads());
        assertEquals(DlcInlineRemoteDownloader.Phase.IDLE, DlcInlineRemoteDownloader.status(entry).getPhase());

        assertTrue(DlcInlineRemoteDownloader.start(entry, (target, listener, cancel) -> {
            throw new IOException("network boom");
        }));
        waitUntil(() -> !DlcInlineRemoteDownloader.hasActiveDownloads());
        DlcInlineRemoteDownloader.Status failed = DlcInlineRemoteDownloader.status(entry);
        assertTrue(failed.isFailed());
        assertEquals("network boom", failed.getError());

        assertTrue(DlcInlineRemoteDownloader.start(entry, (target, listener, cancel) -> {
            Files.createDirectories(target.getTargetPath().getParent());
            Files.writeString(target.getTargetPath(), "ok");
            return target.getFileNameHint();
        }));
        waitUntil(() -> !DlcInlineRemoteDownloader.hasActiveDownloads());
        assertEquals(DlcInlineRemoteDownloader.Phase.IDLE, DlcInlineRemoteDownloader.status(entry).getPhase());
    }

    @Test
    void inlineDownloaderHonorsMaxConcurrentDownloadsAndCancelsQueuedTasks() throws Exception {
        DlcConfig.setMaxConcurrentDownloads(1);
        Path dlcRoot = tempDir.resolve("game").resolve("DLC");
        writeRemote(dlcRoot, "first.dc", """
            identifier = "first"
            source = "first.jar"
            directUrl = "https://example.com/first.jar"
            """);
        writeRemote(dlcRoot, "second.dc", """
            identifier = "second"
            source = "second.jar"
            directUrl = "https://example.com/second.jar"
            """);
        List<DlcRemoteEntry> entries = DlcRemoteLoader.load(dlcRoot);
        DlcRemoteEntry first = entries.stream().filter(e -> "first".equals(e.getDlcIdentifier())).findFirst().orElseThrow();
        DlcRemoteEntry second = entries.stream().filter(e -> "second".equals(e.getDlcIdentifier())).findFirst().orElseThrow();

        CountDownLatch firstRunning = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        AtomicInteger concurrent = new AtomicInteger();

        assertTrue(DlcInlineRemoteDownloader.start(first, (target, listener, cancel) -> {
            assertEquals(1, concurrent.incrementAndGet());
            firstRunning.countDown();
            releaseFirst.await(5, TimeUnit.SECONDS);
            concurrent.decrementAndGet();
            Files.createDirectories(target.getTargetPath().getParent());
            Files.writeString(target.getTargetPath(), "ok");
            return target.getFileNameHint();
        }));
        assertTrue(firstRunning.await(5, TimeUnit.SECONDS));

        AtomicInteger secondStarted = new AtomicInteger();
        assertTrue(DlcInlineRemoteDownloader.start(second, (target, listener, cancel) -> {
            secondStarted.incrementAndGet();
            return target.getFileNameHint();
        }));
        assertEquals(DlcInlineRemoteDownloader.Phase.QUEUED, DlcInlineRemoteDownloader.status(second).getPhase());

        assertTrue(DlcInlineRemoteDownloader.cancel(second));
        waitUntil(() -> DlcInlineRemoteDownloader.status(second).getPhase() == DlcInlineRemoteDownloader.Phase.IDLE);
        assertEquals(0, secondStarted.get());

        releaseFirst.countDown();
        waitUntil(() -> !DlcInlineRemoteDownloader.hasActiveDownloads());
    }

    private static void writeRemote(Path dlcRoot, String fileName, String content) throws IOException {
        Path file = dlcRoot.resolve("remote").resolve(fileName);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    private static void waitUntil(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5_000L;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(10L);
        }
        assertTrue(condition.getAsBoolean(), "Timed out waiting for condition");
    }
}
