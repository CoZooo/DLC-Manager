package com.cozooo.dlc_manager.client.remote;

import com.cozooo.dlc_manager.client.download.DlcDownloadService;
import com.cozooo.dlc_manager.client.download.DlcSharedService;
import com.cozooo.dlc_manager.core.DlcConfig;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

public final class DlcInlineRemoteDownloader {
    public enum Phase {
        IDLE,
        QUEUED,
        DOWNLOADING,
        CANCELING,
        FAILED
    }

    public static final class Status {
        public static final Status IDLE = new Status(Phase.IDLE, 0.0, null);

        private final Phase phase;
        private final double progress;
        private final String error;

        public Status(Phase phase, double progress, String error) {
            this.phase = phase == null ? Phase.IDLE : phase;
            this.progress = Math.max(0.0, Math.min(1.0, progress));
            this.error = error;
        }

        public Phase getPhase() {
            return phase;
        }

        public double getProgress() {
            return progress;
        }

        public String getError() {
            return error;
        }

        public boolean isActive() {
            return phase == Phase.QUEUED || phase == Phase.DOWNLOADING || phase == Phase.CANCELING;
        }

        public boolean isFailed() {
            return phase == Phase.FAILED;
        }
    }

    @FunctionalInterface
    public interface EntryDownloader {
        String download(
            DlcRemoteEntry entry,
            DlcSharedService.ProgressListener listener,
            DlcSharedService.CancelChecker cancelChecker
        ) throws IOException, InterruptedException;
    }

    private static final class Task {
        final String key;
        final DlcRemoteEntry root;
        volatile Phase phase = Phase.QUEUED;
        volatile double progress = 0.0;
        volatile boolean cancelRequested = false;
        boolean slotAcquired = false;

        Task(String key, DlcRemoteEntry root) {
            this.key = key;
            this.root = root;
        }

        Status toStatus() {
            return new Status(phase, progress, null);
        }
    }

    private static final ConcurrentHashMap<String, Task> ACTIVE_TASKS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, String> ERRORS_BY_KEY = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Object> ENTRY_LOCKS = new ConcurrentHashMap<>();
    private static final AtomicLong COMPLETION_REVISION = new AtomicLong();
    private static final AtomicInteger THREAD_COUNTER = new AtomicInteger();
    private static final ReentrantLock GATE_LOCK = new ReentrantLock();
    private static final Condition GATE_CONDITION = GATE_LOCK.newCondition();
    private static int runningCount = 0;

    private static final ExecutorService EXECUTOR = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "dlc-inline-remote-" + THREAD_COUNTER.incrementAndGet());
        thread.setDaemon(true);
        return thread;
    });

    private DlcInlineRemoteDownloader() {
    }

    public static String keyFor(DlcRemoteEntry entry) {
        if (entry == null) {
            return "";
        }
        Path config = entry.getConfigPath();
        if (config != null) {
            return config.toAbsolutePath().normalize().toString();
        }
        String unique = entry.getUniqueKey();
        return unique == null ? "" : unique;
    }

    public static Status status(DlcRemoteEntry entry) {
        String key = keyFor(entry);
        if (key.isEmpty()) {
            return Status.IDLE;
        }
        Task task = ACTIVE_TASKS.get(key);
        if (task != null) {
            return task.toStatus();
        }
        String error = ERRORS_BY_KEY.get(key);
        if (error != null) {
            return new Status(Phase.FAILED, 0.0, error);
        }
        return Status.IDLE;
    }

    public static boolean hasActiveDownloads() {
        return !ACTIVE_TASKS.isEmpty();
    }

    public static long getCompletionRevision() {
        return COMPLETION_REVISION.get();
    }

    public static void clearError(DlcRemoteEntry entry) {
        String key = keyFor(entry);
        if (!key.isEmpty()) {
            ERRORS_BY_KEY.remove(key);
        }
    }

    public static boolean start(DlcRemoteEntry entry) {
        return start(entry, null);
    }

    public static boolean start(DlcRemoteEntry entry, EntryDownloader downloader) {
        String key = keyFor(entry);
        if (entry == null || key.isEmpty()) {
            return false;
        }
        Task task = new Task(key, entry);
        if (ACTIVE_TASKS.putIfAbsent(key, task) != null) {
            return false;
        }
        ERRORS_BY_KEY.remove(key);
        EntryDownloader actualDownloader = downloader != null
            ? downloader
            : (target, listener, cancelChecker) -> DlcRemoteService.downloadOne(target, listener::onProgress, cancelChecker::isCanceled);
        try {
            EXECUTOR.submit(() -> runTask(task, actualDownloader));
            return true;
        } catch (Throwable ex) {
            ACTIVE_TASKS.remove(key, task);
            ERRORS_BY_KEY.put(key, messageOf(ex));
            return false;
        }
    }

    public static boolean cancel(DlcRemoteEntry entry) {
        String key = keyFor(entry);
        if (key.isEmpty()) {
            return false;
        }
        Task task = ACTIVE_TASKS.get(key);
        if (task == null) {
            return false;
        }
        task.cancelRequested = true;
        task.phase = Phase.CANCELING;
        GATE_LOCK.lock();
        try {
            GATE_CONDITION.signalAll();
        } finally {
            GATE_LOCK.unlock();
        }
        return true;
    }

    public static void resetForTests() {
        GATE_LOCK.lock();
        try {
            for (Task task : ACTIVE_TASKS.values()) {
                task.cancelRequested = true;
                task.phase = Phase.CANCELING;
            }
            GATE_CONDITION.signalAll();
        } finally {
            GATE_LOCK.unlock();
        }
        ACTIVE_TASKS.clear();
        ERRORS_BY_KEY.clear();
        ENTRY_LOCKS.clear();
        COMPLETION_REVISION.set(0L);
    }

    private static void runTask(Task task, EntryDownloader downloader) {
        try {
            if (!acquireSlot(task)) {
                return;
            }
            task.phase = Phase.DOWNLOADING;
            List<DlcRemoteEntry> expanded = DlcRemoteService.expandMissingWithDependencies(List.of(task.root));
            if (expanded.isEmpty()) {
                task.progress = 1.0;
                COMPLETION_REVISION.incrementAndGet();
                return;
            }
            List<DlcRemoteEntry> targets = new ArrayList<>(expanded);
            Collections.reverse(targets);
            int total = targets.size();
            for (int index = 0; index < total; index++) {
                if (task.cancelRequested || Thread.currentThread().isInterrupted()) {
                    throw new DlcSharedService.DownloadCanceledException("canceled");
                }
                DlcRemoteEntry target = targets.get(index);
                int targetIndex = index;
                Object entryLock = ENTRY_LOCKS.computeIfAbsent(lockKeyFor(target), ignored -> new Object());
                synchronized (entryLock) {
                    if (task.cancelRequested || Thread.currentThread().isInterrupted()) {
                        throw new DlcSharedService.DownloadCanceledException("canceled");
                    }
                    if (DlcRemoteService.isMissing(target)) {
                        downloader.download(
                            target,
                            (downloadedBytes, totalBytes) -> {
                                double fraction = totalBytes > 0
                                    ? Math.max(0.0, Math.min(1.0, downloadedBytes / (double) totalBytes))
                                    : 0.0;
                                task.progress = Math.max(task.progress, (targetIndex + fraction) / total);
                            },
                            () -> task.cancelRequested || Thread.currentThread().isInterrupted()
                        );
                    }
                }
                task.progress = Math.max(task.progress, (index + 1.0) / total);
                COMPLETION_REVISION.incrementAndGet();
            }
        } catch (Throwable ex) {
            if (!task.cancelRequested && !isCanceledException(ex)) {
                ERRORS_BY_KEY.put(task.key, messageOf(ex));
            }
        } finally {
            ACTIVE_TASKS.remove(task.key, task);
            releaseSlot(task);
            if (Thread.currentThread().isInterrupted()) {
                Thread.interrupted();
            }
        }
    }

    private static boolean acquireSlot(Task task) {
        GATE_LOCK.lock();
        try {
            while (!task.cancelRequested && !Thread.currentThread().isInterrupted()) {
                int maxConcurrent = Math.max(1, DlcConfig.getMaxConcurrentDownloads());
                if (runningCount < maxConcurrent) {
                    runningCount++;
                    task.slotAcquired = true;
                    return true;
                }
                try {
                    GATE_CONDITION.await(200L, TimeUnit.MILLISECONDS);
                } catch (InterruptedException ex) {
                    return false;
                }
            }
            return false;
        } finally {
            GATE_LOCK.unlock();
        }
    }

    private static void releaseSlot(Task task) {
        GATE_LOCK.lock();
        try {
            if (task.slotAcquired) {
                task.slotAcquired = false;
                runningCount = Math.max(0, runningCount - 1);
                GATE_CONDITION.signalAll();
            }
        } finally {
            GATE_LOCK.unlock();
        }
    }

    private static String lockKeyFor(DlcRemoteEntry entry) {
        if (entry == null) {
            return "";
        }
        String unique = entry.getUniqueKey();
        if (unique != null && !unique.isBlank()) {
            return unique;
        }
        return keyFor(entry);
    }

    private static boolean isCanceledException(Throwable ex) {
        Throwable current = ex;
        while (current != null) {
            if (current instanceof DlcSharedService.DownloadCanceledException
                || current instanceof DlcDownloadService.DownloadCanceledException
                || current instanceof InterruptedException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static String messageOf(Throwable ex) {
        if (ex == null) {
            return "";
        }
        String message = ex.getMessage();
        return message == null || message.isBlank() ? ex.getClass().getSimpleName() : message;
    }
}
