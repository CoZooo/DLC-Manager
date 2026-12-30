package com.cozooo.dlc_manager.author

import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dclanguage.DcLanguageService
import com.cozooo.dclanguage.DcParseException
import com.cozooo.dlc_manager.core.DlcDcDefinition
import com.cozooo.dlc_manager.core.DlcUserPaths
import com.cozooo.dlc_manager.platform.PlatformDesktop
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import dev.nucleusframework.application.NucleusWindow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.SecureRandom
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.encoding.Base64

class DcEditorHostServer(
    private val lookup: ModLookupService = ModLookupService(),
    private val dialogs: FileDialogBridge = DesktopFileDialogBridge { null },
    private val resourceLoader: (String) -> ByteArray? = ::loadClasspathResource,
    private val onCursorChange: (String) -> Unit = {},
    private val localeProvider: (() -> String)? = null,
    draftDirectory: Path = DlcUserPaths.stateDir().resolve("dc-editor"),
) {
    data class OpenedFile(val name: String, val path: String, val text: String)
    data class PickedFile(val name: String, val path: String)
    data class SavedFile(val name: String, val path: String)

    interface FileDialogBridge {
        fun openDcFiles(): List<OpenedFile>
        fun pickAnyFile(): PickedFile?
        fun saveDcFile(suggestedName: String, text: String, path: String?): SavedFile
        fun saveZipFile(suggestedName: String, bytes: ByteArray): SavedFile
    }

    internal val token: String = generateToken()
    private val dc by lazy { DcLanguageService(DlcDcDefinition.catalog()) }
    private val drafts = DcEditorDrafts(draftDirectory)
    @Volatile private var closeRequest: Pair<String, CompletableDeferred<Boolean>>? = null
    private var server: HttpServer? = null
    private var executor: ExecutorService? = null

    val port: Int
        get() = server?.address?.port ?: 0

    val isRunning: Boolean
        get() = server != null

    fun isBundleAvailable(): Boolean = resourceLoader(INDEX_RESOURCE) != null

    @Synchronized
    fun start(): Int {
        server?.let { return it.address.port }
        val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val threadCounter = AtomicInteger(0)
        val pool = Executors.newCachedThreadPool { task ->
            Thread(task, "dc-editor-host-${threadCounter.incrementAndGet()}").apply { isDaemon = true }
        }
        http.executor = pool
        http.createContext("/", ::handleRequest)
        http.start()
        server = http
        executor = pool
        return http.address.port
    }

    @Synchronized
    fun stop() {
        closeRequest?.second?.complete(false)
        lookup.cancelAll()
        server?.stop(0)
        server = null
        executor?.shutdownNow()
        executor = null
    }

    internal suspend fun flushDraft(evaluate: (String) -> Unit): Boolean {
        val id = UUID.randomUUID().toString()
        val result = CompletableDeferred<Boolean>()
        closeRequest = id to result
        return try {
            evaluate("window.dlcEditorHost?.flushDraft?.('$id')")
            withTimeoutOrNull(3000) { result.await() } ?: false
        } finally {
            if (closeRequest?.first == id) closeRequest = null
        }
    }

    fun indexUrl(locale: String): String {
        val currentPort = start()
        val normalized = normalizeLocale(locale)
        return "http://127.0.0.1:$currentPort/index.html#embedded=1&locale=$normalized"
    }

    private fun handleRequest(exchange: HttpExchange) {
        try {
            if (!isAllowedHost(exchange.requestHeaders.getFirst("Host"))) {
                sendText(exchange, 403, "Forbidden host", "text/plain; charset=utf-8")
                return
            }
            val rawPath = exchange.requestURI.rawPath ?: "/"
            val path = exchange.requestURI.path ?: "/"
            if (path.startsWith(BRIDGE_PREFIX)) {
                handleBridge(exchange, path)
                return
            }
            if (exchange.requestMethod != "GET" && exchange.requestMethod != "HEAD") {
                sendText(exchange, 405, "Method not allowed", "text/plain; charset=utf-8")
                return
            }
            if (rawPath.contains("..") || path.contains("..") || rawPath.contains('\\') || rawPath.contains('\u0000')) {
                sendText(exchange, 403, "Forbidden path", "text/plain; charset=utf-8")
                return
            }
            handleStatic(exchange, path)
        } catch (ex: Exception) {
            runCatching {
                sendText(exchange, 500, ex.message ?: ex.javaClass.simpleName, "text/plain; charset=utf-8")
            }
        } finally {
            exchange.close()
        }
    }

    private fun handleStatic(exchange: HttpExchange, path: String) {
        if (path == "/" || path == "/index.html") {
            val rawIndex = resourceLoader(INDEX_RESOURCE)
            if (rawIndex == null) {
                sendText(exchange, 404, "DC Editor frontend is not included in this build.", "text/plain; charset=utf-8")
                return
            }
            val html = injectHostBridge(String(rawIndex, Charsets.UTF_8))
            sendBytes(exchange, 200, html.toByteArray(Charsets.UTF_8), "text/html; charset=utf-8", cacheImmutable = false)
            return
        }

        val resourcePath = "$BUNDLE_PREFIX$path"
        val bytes = resourceLoader(resourcePath)
        if (bytes == null) {
            sendText(exchange, 404, "Not found", "text/plain; charset=utf-8")
            return
        }
        sendBytes(exchange, 200, bytes, contentTypeFor(path), cacheImmutable = path.startsWith("/assets/"))
    }

    private fun handleBridge(exchange: HttpExchange, path: String) {
        if (exchange.requestMethod != "POST") {
            sendText(exchange, 405, "Method not allowed", "text/plain; charset=utf-8")
            return
        }
        val providedToken = exchange.requestHeaders.getFirst(TOKEN_HEADER)
        if (providedToken != token) {
            sendText(exchange, 403, "Invalid host token", "text/plain; charset=utf-8")
            return
        }
        val bodyText = exchange.requestBody.use {
            if (path == "$BRIDGE_PREFIX/save-draft") {
                val max = DcEditorDrafts.LIMIT + 1024
                val bytes = it.readNBytes(max + 1)
                if (bytes.size > max) {
                    sendText(exchange, 413, "Editor draft too large", "text/plain; charset=utf-8")
                    return
                }
                bytes.decodeToString(throwOnInvalidSequence = true)
            } else String(it.readAllBytes(), Charsets.UTF_8)
        }
        val payload = if (bodyText.isBlank()) {
            JsonObject(emptyMap())
        } else {
            runCatching { Json.parseToJsonElement(bodyText) as? JsonObject }.getOrNull()
                ?: run {
                    sendText(exchange, 400, "Invalid JSON body", "text/plain; charset=utf-8")
                    return
                }
        }

        when (path) {
            "$BRIDGE_PREFIX/load-draft" -> {
                sendText(exchange, 200, drafts.load().toString(), "application/json; charset=utf-8")
            }

            "$BRIDGE_PREFIX/save-draft" -> {
                val state = payload["state"] as? JsonObject
                val revision = payload.strOrNull("revision")
                val session = payload.strOrNull("session")
                if (state == null || revision == null || session == null) {
                    sendText(exchange, 400, "Missing draft data", "text/plain; charset=utf-8")
                    return
                }
                val reply = drafts.save(state, revision, session)
                sendText(exchange, 200, reply.toString(), "application/json; charset=utf-8")
            }

            "$BRIDGE_PREFIX/draft-flushed" -> {
                closeRequest?.takeIf { it.first == payload.str("id") }?.second
                    ?.complete(payload["saved"] == JsonPrimitive(true))
                exchange.sendResponseHeaders(204, -1)
            }

            "$BRIDGE_PREFIX/diagnostics" -> {
                val diagnostics = dc.diagnostics("", payload.str("text"), payload.str("profile"))
                val issues = buildJsonArray {
                    diagnostics.forEach { diagnostic ->
                        add(buildJsonObject {
                            put("source", diagnostic.code())
                            put("severity", when (diagnostic.severity()) {
                                1 -> "error"
                                2 -> "warning"
                                else -> "info"
                            })
                            put("line", diagnostic.range().start().line() + 1)
                            put("message", diagnostic.message())
                        })
                    }
                }
                sendText(exchange, 200, issues.toString(), "application/json; charset=utf-8")
            }

            "$BRIDGE_PREFIX/open-files" -> {
                try {
                    val files = dialogs.openDcFiles()
                    val arr = buildJsonArray {
                        files.forEach { file ->
                            add(buildJsonObject {
                                put("name", file.name)
                                put("path", file.path)
                                put("text", file.text)
                            })
                        }
                    }
                    sendText(exchange, 200, arr.toString(), "application/json; charset=utf-8")
                } catch (ex: IOException) {
                    sendText(exchange, 400, ex.message ?: "Failed to open files", "text/plain; charset=utf-8")
                }
            }

            "$BRIDGE_PREFIX/pick-file" -> {
                val picked = dialogs.pickAnyFile()
                if (picked == null) {
                    sendText(exchange, 200, "null", "application/json; charset=utf-8")
                } else {
                    val obj = buildJsonObject {
                        put("name", picked.name)
                        put("path", picked.path)
                    }
                    sendText(exchange, 200, obj.toString(), "application/json; charset=utf-8")
                }
            }

            "$BRIDGE_PREFIX/save-file" -> {
                val suggestedName = payload.str("suggestedName").ifBlank { "config.dc" }
                val text = payload.str("text")
                val requestedPath = payload.strOrNull("path")
                try {
                    val saved = dialogs.saveDcFile(suggestedName, text, requestedPath)
                    val obj = buildJsonObject {
                        put("name", saved.name)
                        put("path", saved.path)
                    }
                    sendText(exchange, 200, obj.toString(), "application/json; charset=utf-8")
                } catch (ex: IOException) {
                    sendText(exchange, 400, ex.message ?: "Save failed", "text/plain; charset=utf-8")
                }
            }

            "$BRIDGE_PREFIX/save-archive" -> {
                val suggestedName = payload.str("suggestedName").ifBlank { "archive.zip" }
                val base64 = payload.str("base64")
                try {
                    val bytes = Base64.decode(base64)
                    val saved = dialogs.saveZipFile(suggestedName, bytes)
                    val obj = buildJsonObject {
                        put("name", saved.name)
                        put("path", saved.path)
                    }
                    sendText(exchange, 200, obj.toString(), "application/json; charset=utf-8")
                } catch (ex: IllegalArgumentException) {
                    sendText(exchange, 400, ex.message ?: "Invalid base64 payload", "text/plain; charset=utf-8")
                } catch (ex: IOException) {
                    sendText(exchange, 400, ex.message ?: "Save archive failed", "text/plain; charset=utf-8")
                }
            }

            "$BRIDGE_PREFIX/mod-lookup" -> {
                val id = payload.str("id")
                val url = payload.str("url")
                val reqBody = payload.str("body")
                val reply = try {
                    lookup.fetchTracked(id, url, reqBody)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    ModLookupService.Reply(503, "")
                } catch (_: IOException) {
                    ModLookupService.Reply(502, "")
                } catch (_: RuntimeException) {
                    ModLookupService.Reply(502, "")
                }
                val obj = buildJsonObject {
                    put("status", reply.status)
                    put("text", reply.text)
                }
                sendText(exchange, 200, obj.toString(), "application/json; charset=utf-8")
            }

            "$BRIDGE_PREFIX/mod-lookup-cancel" -> {
                val id = payload.str("id")
                if (id.isNotBlank()) lookup.cancel(id)
                exchange.sendResponseHeaders(204, -1)
            }

            "$BRIDGE_PREFIX/cursor" -> {
                onCursorChange(payload.str("cursor"))
                exchange.sendResponseHeaders(204, -1)
            }

            else -> sendText(exchange, 404, "Unknown host endpoint", "text/plain; charset=utf-8")
        }
    }

    private fun isAllowedHost(hostHeader: String?): Boolean {
        if (hostHeader.isNullOrBlank()) return false
        val normalized = hostHeader.trim().lowercase(Locale.ROOT)
        val p = port
        return normalized == "127.0.0.1:$p" || normalized == "localhost:$p"
    }

    private fun injectHostBridge(html: String): String {
        val publicJson = buildJsonObject {
            lookup.publicSettings().forEach { (k, v) -> put(k, v) }
        }.toString()
        val configLiteral = JsonPrimitive(publicJson).toString().replace("</", "<\\/")
        val tokenLiteral = JsonPrimitive(token).toString()
        val liveLocaleSnippet = localeProvider?.let { provider ->
            val liveLocale = normalizeLocale(provider())
            """
  try {
    if (window.history && typeof window.history.replaceState === 'function') {
      window.history.replaceState(null, '', '#embedded=1&locale=$liveLocale');
    }
  } catch {}
"""
        }.orEmpty()
        val script = """
<script>
(() => {
  document.documentElement.classList.add('embedded-editor');$liveLocaleSnippet
  const TOKEN = $tokenLiteral;
  const MOD_CONFIG = $configLiteral;
  const pendingLookups = new Map();
  const postHost = async (endpoint, payload) => {
    const res = await fetch('$BRIDGE_PREFIX/' + endpoint, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        '$TOKEN_HEADER': TOKEN
      },
      body: JSON.stringify(payload ?? {})
    });
    const text = await res.text();
    if (!res.ok) throw new Error(text || ('Host error ' + res.status));
    return text;
  };
  window.dlcEditorHost = {
    modLookupConfig: () => MOD_CONFIG,
    openFiles: () => postHost('open-files', {}),
    diagnostics: (profile, text) => postHost('diagnostics', { profile, text }),
    loadDraft: () => postHost('load-draft', {}),
    saveDraft: (state, revision, session) => postHost('save-draft', { state, revision, session }),
    flushDraft: async (id) => {
      let saved = false;
      try { saved = await window.__dlcEditorFlushDraft?.() ?? true; }
      finally { await postHost('draft-flushed', { id, saved }); }
    },
    pickFile: () => postHost('pick-file', {}),
    saveFile: (suggestedName, text, path) => postHost('save-file', { suggestedName, text, path: path ?? null }),
    saveArchive: (suggestedName, base64) => postHost('save-archive', { suggestedName, base64 }),
    requestModLookup: (id, url, body, callback) => {
      const controller = new AbortController();
      pendingLookups.set(id, controller);
      fetch('$BRIDGE_PREFIX/mod-lookup', {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          '$TOKEN_HEADER': TOKEN
        },
        body: JSON.stringify({ id, url, body }),
        signal: controller.signal
      }).then(async (res) => {
        pendingLookups.delete(id);
        if (!res.ok) {
          callback.complete(res.status, '');
          return;
        }
        const data = await res.json();
        callback.complete(data.status, data.text);
      }).catch((err) => {
        pendingLookups.delete(id);
        if (err && err.name === 'AbortError') return;
        callback.complete(502, '');
      });
    },
    cancelModLookup: (id) => {
      const controller = pendingLookups.get(id);
      if (controller) {
        pendingLookups.delete(id);
        controller.abort();
      }
      fetch('$BRIDGE_PREFIX/mod-lookup-cancel', {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          '$TOKEN_HEADER': TOKEN
        },
        body: JSON.stringify({ id })
      }).catch(() => {});
    }
  };
  let lastCursor = '';
  let pendingTarget = null;
  let cursorRaf = 0;
  const resolveEffectiveCursor = (rawTarget) => {
    const start = rawTarget && rawTarget.nodeType === 3 ? rawTarget.parentElement : rawTarget;
    if (!(start instanceof Element)) return 'default';
    const computed = (window.getComputedStyle(start).cursor || '').trim().toLowerCase();
    const parts = computed.split(',');
    const keyword = (parts[parts.length - 1] || '').trim();
    if (keyword && keyword !== 'auto') return keyword;
    if (start.closest('input:not([type=button]):not([type=submit]):not([type=reset]):not([type=checkbox]):not([type=radio]):not([type=range]):not([type=color]), textarea, [contenteditable="true"], .cm-content, .cm-line')) {
      return 'text';
    }
    if (start.closest('a[href], button:not(:disabled), [role="button"]:not([aria-disabled="true"]), select:not(:disabled), label[for], summary')) {
      return 'pointer';
    }
    return 'default';
  };
  const sendCursor = (next) => {
    const normalized = (next || 'default').trim().toLowerCase() || 'default';
    if (normalized === lastCursor) return;
    lastCursor = normalized;
    fetch('$BRIDGE_PREFIX/cursor', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        '$TOKEN_HEADER': TOKEN
      },
      body: JSON.stringify({ cursor: normalized }),
      keepalive: true
    }).catch(() => {});
  };
  const scheduleCursorSync = (target) => {
    pendingTarget = target;
    if (cursorRaf) return;
    cursorRaf = window.requestAnimationFrame(() => {
      cursorRaf = 0;
      sendCursor(resolveEffectiveCursor(pendingTarget));
    });
  };
  document.addEventListener('pointermove', (e) => scheduleCursorSync(e.target), { passive: true, capture: true });
  document.addEventListener('pointerdown', (e) => scheduleCursorSync(e.target), { passive: true, capture: true });
  document.addEventListener('pointerup', (e) => scheduleCursorSync(e.target), { passive: true, capture: true });
  document.addEventListener('pointerleave', () => {
    if (cursorRaf) {
      window.cancelAnimationFrame(cursorRaf);
      cursorRaf = 0;
    }
    sendCursor('default');
  });
  window.addEventListener('blur', () => {
    if (cursorRaf) {
      window.cancelAnimationFrame(cursorRaf);
      cursorRaf = 0;
    }
    sendCursor('default');
  });
})();
</script>
""".trimIndent()
        val headClose = html.indexOf("</head>", ignoreCase = true)
        return if (headClose >= 0) {
            html.substring(0, headClose) + script + "\n" + html.substring(headClose)
        } else {
            script + "\n" + html
        }
    }

    private fun sendText(exchange: HttpExchange, status: Int, text: String, contentType: String) {
        sendBytes(exchange, status, text.toByteArray(Charsets.UTF_8), contentType, cacheImmutable = false)
    }

    private fun sendBytes(
        exchange: HttpExchange,
        status: Int,
        bytes: ByteArray,
        contentType: String,
        cacheImmutable: Boolean,
    ) {
        exchange.responseHeaders.set("Content-Type", contentType)
        exchange.responseHeaders.set("X-Content-Type-Options", "nosniff")
        if (cacheImmutable) {
            exchange.responseHeaders.set("Cache-Control", "public, max-age=31536000, immutable")
        } else {
            exchange.responseHeaders.set("Cache-Control", "no-store")
        }
        if (exchange.requestMethod == "HEAD") {
            exchange.sendResponseHeaders(status, -1)
        } else {
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
    }

    private fun JsonObject.str(key: String): String =
        (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull.orEmpty()

    private fun JsonObject.strOrNull(key: String): String? =
        (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    class DesktopFileDialogBridge(
        private val windowProvider: () -> NucleusWindow?,
    ) : FileDialogBridge {
        override fun openDcFiles(): List<OpenedFile> = runBlocking {
            val picked = PlatformDesktop.pickMultipleFiles(
                window = windowProvider(),
                title = "打开 .dc 配置",
                extensions = setOf("dc"),
            )
            picked.map { path ->
                OpenedFile(
                    name = path.fileName.toString(),
                    path = path.toAbsolutePath().toString(),
                    text = readEditorSource(path),
                )
            }
        }

        override fun pickAnyFile(): PickedFile? = runBlocking {
            val picked = PlatformDesktop.pickSingleFile(
                window = windowProvider(),
                title = "选择文件",
            ) ?: return@runBlocking null
            PickedFile(
                name = picked.fileName.toString(),
                path = picked.toAbsolutePath().toString(),
            )
        }

        override fun saveDcFile(suggestedName: String, text: String, path: String?): SavedFile = runBlocking {
            val requested = path?.takeIf { it.isNotBlank() }?.let {
                runCatching { Path.of(it).toAbsolutePath().normalize() }.getOrNull()
            }
            val initialDir = requested?.parent?.takeIf { Files.isDirectory(it) }
            val name = requested?.fileName?.toString() ?: suggestedName
            val target = PlatformDesktop.saveFile(
                window = windowProvider(),
                suggestedName = name,
                extension = "dc",
                title = "导出 .dc 配置",
                initialDirectory = initialDir,
            ) ?: throw IOException("用户取消了导出。")
            atomicWrite(target, text.toByteArray(Charsets.UTF_8))
            SavedFile(target.fileName.toString(), target.toAbsolutePath().toString())
        }

        override fun saveZipFile(suggestedName: String, bytes: ByteArray): SavedFile = runBlocking {
            val target = PlatformDesktop.saveFile(
                window = windowProvider(),
                suggestedName = suggestedName,
                extension = "zip",
                title = "导出 ZIP 压缩包",
            ) ?: throw IOException("用户取消了导出。")
            atomicWrite(target, bytes)
            SavedFile(target.fileName.toString(), target.toAbsolutePath().toString())
        }
    }

    companion object {
        const val TOKEN_HEADER = "X-Dlc-Host-Token"
        private const val BRIDGE_PREFIX = "/__dlc_host"
        private const val BUNDLE_PREFIX = "/author-tools/dc-editor"
        private const val INDEX_RESOURCE = "$BUNDLE_PREFIX/index.html"

        fun normalizeLocale(locale: String?): String =
            if (locale.equals("en_us", ignoreCase = true)) "en_us" else "zh_cn"

        fun loadClasspathResource(path: String): ByteArray? {
            val resource = if (path == "$BUNDLE_PREFIX/favicon.png") "/assets/dlc_manager/textures/gui/icon.png" else path
            return DcEditorHostServer::class.java.getResourceAsStream(resource)?.use { it.readBytes() }
        }

        internal fun readEditorSource(path: Path): String = try {
            DcDocuments.read(path).toText()
        } catch (_: DcParseException) {
            Files.readString(path, Charsets.UTF_8)
        }

        internal fun atomicWrite(target: Path, content: ByteArray) {
            val absolute = target.toAbsolutePath().normalize()
            absolute.parent?.let { Files.createDirectories(it) }
            val temporary = absolute.resolveSibling("${absolute.fileName}.tmp-${System.nanoTime()}")
            try {
                Files.write(temporary, content)
                try {
                    Files.move(temporary, absolute, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (_: IOException) {
                    Files.move(temporary, absolute, StandardCopyOption.REPLACE_EXISTING)
                }
            } finally {
                runCatching { Files.deleteIfExists(temporary) }
            }
        }

        private fun generateToken(): String {
            val bytes = ByteArray(32)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }

        private fun contentTypeFor(path: String): String {
            val lower = path.lowercase(Locale.ROOT)
            return when {
                lower.endsWith(".html") -> "text/html; charset=utf-8"
                lower.endsWith(".js") || lower.endsWith(".mjs") -> "application/javascript; charset=utf-8"
                lower.endsWith(".css") -> "text/css; charset=utf-8"
                lower.endsWith(".json") -> "application/json; charset=utf-8"
                lower.endsWith(".svg") -> "image/svg+xml"
                lower.endsWith(".png") -> "image/png"
                lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
                lower.endsWith(".webp") -> "image/webp"
                lower.endsWith(".ico") -> "image/x-icon"
                lower.endsWith(".ttf") -> "font/ttf"
                lower.endsWith(".woff2") -> "font/woff2"
                lower.endsWith(".wasm") -> "application/wasm"
                else -> "application/octet-stream"
            }
        }
    }
}
