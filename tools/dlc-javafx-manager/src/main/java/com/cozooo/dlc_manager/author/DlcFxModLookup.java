package com.cozooo.dlc_manager.author;

import com.cozooo.dlc_manager.client.download.DlcCurseForgeClient;
import com.cozooo.dlc_manager.client.download.DlcModrinthClient;
import javafx.application.Platform;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

final class DlcFxModLookup {
    private static final String MODRINTH = "https://api.modrinth.com/v2";
    private static final String MIRROR = "https://mod.mcimirror.top/modrinth/v2";
    private static final String CURSEFORGE = "https://api.curseforge.com/v1";
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private static final ThreadPoolExecutor WORKERS = new ThreadPoolExecutor(
            6, 6, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(64), task -> {
                Thread thread = new Thread(task, "dc-editor-mod-lookup");
                thread.setDaemon(true);
                return thread;
            });

    static {
        WORKERS.allowCoreThreadTimeOut(true);
    }

    private final Map<String, Future<?>> pending = new HashMap<>();
    private final String index;
    private final String backend;
    private final String key;
    private final String mode;
    private final String header;
    private final String query;

    DlcFxModLookup() {
        this(loadSettings());
    }

    DlcFxModLookup(Properties settings) {
        index = endpoint(settings.getProperty("MOD_INDEX_URL", "").strip(), true);
        backend = endpoint(settings.getProperty("MOD_SEARCH_API_BASE", "").strip(), false).replaceFirst("/+$", "");
        key = settings.getProperty("MOD_SEARCH_API_KEY", "").strip();
        mode = settings.getProperty("MOD_SEARCH_AUTH_MODE", "").strip().toLowerCase(Locale.ROOT);
        header = settings.getProperty("MOD_SEARCH_AUTH_HEADER", "").strip();
        query = settings.getProperty("MOD_SEARCH_AUTH_QUERY_PARAM", "").strip();
    }

    static Properties loadSettings() {
        Properties settings = new Properties();
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(DlcFxLookupData.KEY, "AES"),
                    new GCMParameterSpec(128, DlcFxLookupData.IV));
            byte[] data = cipher.doFinal(Base64.getDecoder().decode(DlcFxLookupData.DATA));
            settings.load(new ByteArrayInputStream(data));
        } catch (GeneralSecurityException | IOException | IllegalArgumentException ignored) {
            settings.clear();
        }
        return settings;
    }

    private static String endpoint(String raw, boolean allowQuery) {
        if (raw.isEmpty()) return "";
        try {
            URI uri = URI.create(raw);
            String host = uri.getHost();
            if (host == null || uri.getRawUserInfo() != null || uri.getRawFragment() != null
                    || (!allowQuery && uri.getRawQuery() != null)) return "";
            boolean local = host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]");
            return "https".equals(uri.getScheme()) || (local && "http".equals(uri.getScheme())) ? raw : "";
        } catch (IllegalArgumentException ignored) {
            return "";
        }
    }

    Map<String, String> publicSettings() {
        return Map.of("externalIndexUrl", index, "backendBaseUrl", backend);
    }

    void submit(String id, String url, String body, BiConsumer<Integer, String> callback) {
        if (pending.containsKey(id)) {
            throw new IllegalArgumentException("Duplicate lookup request");
        }
        pending.put(id, WORKERS.submit(() -> {
            try {
                Reply result = fetch(url, body);
                complete(id, callback, result.status(), result.text());
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                complete(id, callback, 503, "");
            } catch (IOException | RuntimeException ex) {
                complete(id, callback, 502, "");
            }
        }));
    }

    private void complete(String id, BiConsumer<Integer, String> callback, int status, String text) {
        Platform.runLater(() -> {
            if (pending.remove(id) != null) {
                callback.accept(status, text);
            }
        });
    }

    void cancel(String id) {
        Future<?> task = pending.remove(id);
        if (task != null) {
            task.cancel(true);
        }
    }

    void cancelAll() {
        pending.values().forEach(task -> task.cancel(true));
        pending.clear();
    }

    record Reply(int status, String text) {
        static Reply catalog(String result) {
            return result == null ? new Reply(404, "") : new Reply(200, result);
        }
    }

    Reply fetch(String url, String body) throws IOException, InterruptedException {
        if (url.length() > 8192 || body.length() > 2_000_000) {
            throw new IllegalArgumentException("Lookup request too large");
        }
        if (!index.isEmpty() && index.equals(url) && body.isEmpty()) {
            return send(HttpRequest.newBuilder(URI.create(index)));
        }
        if (!backend.isEmpty() && url.startsWith(backend + "/")) {
            String route = url.substring(backend.length()).split("\\?", 2)[0];
            if (url.contains("#") || !(body.isEmpty()
                    ? route.equals("/v1/search") || route.equals("/v1/versions")
                    : route.equals("/v1/resolve"))) {
                throw new IllegalArgumentException("Invalid search route");
            }
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url));
            if (!body.isEmpty()) {
                request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
            }
            if (!key.isEmpty()) {
                switch (mode) {
                    case "bearer" -> request.header("Authorization",
                            key.regionMatches(true, 0, "Bearer ", 0, 7) ? key : "Bearer " + key);
                    case "custom-header" -> request.header(header.isEmpty() ? "X-API-Key" : header, key);
                    case "query" -> request.uri(URI.create(url + (url.contains("?") ? "&" : "?")
                            + URLEncoder.encode(query.isEmpty() ? "api_key" : query, StandardCharsets.UTF_8)
                            + "=" + URLEncoder.encode(key, StandardCharsets.UTF_8)));
                    default -> request.header("X-API-Key", key);
                }
            }
            return send(request);
        }
        if (body.length() > 4096) throw new IllegalArgumentException("Catalog request too large");
        if (url.startsWith(CURSEFORGE + "/") && body.isEmpty()) {
            return Reply.catalog(DlcCurseForgeClient.fetchCatalog(url.substring(CURSEFORGE.length())));
        }
        boolean mirror = url.startsWith(MIRROR + "/");
        if (mirror || url.startsWith(MODRINTH + "/")) {
            String resource = url.substring(mirror ? MIRROR.length() : MODRINTH.length());
            return Reply.catalog(DlcModrinthClient.fetchCatalog(resource, body.isEmpty() ? null : body, mirror));
        }
        throw new IllegalArgumentException("Unknown catalog");
    }

    private static Reply send(HttpRequest.Builder request) throws IOException, InterruptedException {
        HttpResponse<String> response = HTTP.send(request.timeout(Duration.ofSeconds(10))
                .header("User-Agent", "DLC-Manager").build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        return new Reply(response.statusCode(), response.body());
    }
}
