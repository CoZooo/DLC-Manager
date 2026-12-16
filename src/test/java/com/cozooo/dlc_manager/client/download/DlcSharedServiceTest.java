package com.cozooo.dlc_manager.client.download;

import com.cozooo.dlc_manager.core.DlcConfig;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class DlcSharedServiceTest {
    @Test
    void retriesOnlyFailuresAndReportsFinalErrorsAcrossBothModes() throws Exception {
        int original = DlcConfig.getMaxConcurrentDownloads();
        try {
            for (int limit : List.of(1, 3)) {
                DlcConfig.setMaxConcurrentDownloads(limit);
                var attempts = new ConcurrentHashMap<String, Integer>();
                var completed = new AtomicInteger();
                var listener = new DlcSharedService.BatchProgressListener<String>() {
                    @Override public void onEntryComplete(String entry) { completed.incrementAndGet(); }
                };
                var result = DlcSharedService.downloadAll(Arrays.asList("ok", null, "retry", "bad"), listener,
                    () -> false, null, (entry, progress, cancel, source) -> {
                        int count = attempts.merge(entry, 1, Integer::sum);
                        if (entry.equals("bad") || entry.equals("retry") && count == 1) {
                            throw new IOException(entry + "-" + count);
                        }
                        return entry;
                    });
                assertEquals(3, result.total);
                assertEquals(2, result.success);
                assertEquals(5, completed.get());
                assertEquals(1, attempts.get("ok"));
                assertEquals(1, result.errors.size());
                assertEquals("bad", result.errors.get(0).entry);
                assertEquals("bad-2", result.errors.get(0).error.getMessage());
            }
        } finally {
            DlcConfig.setMaxConcurrentDownloads(original);
        }
    }
}
