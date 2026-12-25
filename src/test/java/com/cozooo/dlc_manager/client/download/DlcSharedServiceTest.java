package com.cozooo.dlc_manager.client.download;

import com.cozooo.dlc_manager.core.DlcConfig;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class DlcSharedServiceTest {
    @Test
    void catalogRequestSendsJsonAndKeepsApiKeysOffRedirectTargets() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var lookups = new AtomicInteger();
        server.createContext("/lookup", exchange -> {
            try (exchange) {
                lookups.incrementAndGet();
                String input = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                byte[] output = (exchange.getRequestMethod() + ":" + input).getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, output.length);
                exchange.getResponseBody().write(output);
            }
        });
        server.createContext("/catalog", exchange -> {
            try (exchange) {
                boolean validKey = "test-key".equals(exchange.getRequestHeaders().getFirst("x-api-key"));
                exchange.getResponseHeaders().set("Location", "/lookup");
                exchange.sendResponseHeaders(validKey ? 302 : 401, -1);
            }
        });
        server.start();
        try {
            String origin = "http://127.0.0.1:" + server.getAddress().getPort();
            String body = "{\"name\":\"测试\"}";
            assertEquals("POST:" + body, DlcSharedService.catalogRequest(origin + "/lookup", body, null).body());
            assertEquals(302, DlcSharedService.catalogRequest(origin + "/catalog", null, "test-key").statusCode());
            assertEquals(401, DlcSharedService.catalogRequest(origin + "/catalog", null, null).statusCode());
            assertEquals(1, lookups.get());
        } finally {
            server.stop(0);
        }
    }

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
