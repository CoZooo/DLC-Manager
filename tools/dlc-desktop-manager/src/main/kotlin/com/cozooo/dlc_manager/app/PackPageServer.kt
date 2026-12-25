package com.cozooo.dlc_manager.app

import com.cozooo.dlc_manager.i18n.I18n
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

internal class PackPageServer(
    private val page: PackExtension,
    private val onAction: (PackAction) -> Unit = {},
) : AutoCloseable {
    private val language = if (I18n.currentLanguage == "zh_cn") "zh-CN" else "en-US"
    private val entry = URI(null, null, page.entry, "lang=$language", null).toASCIIString().replace("&", "&amp;")
    private val prefix = "/${UUID.randomUUID()}/"
    private val token = UUID.randomUUID().toString()
    private val navigated = AtomicBoolean()
    private val storage by lazy { PluginStorage(page.instance, requireNotNull(page.plugin).id) }
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 4)
    private val host = "127.0.0.1:${server.address.port}"
    val url = "http://$host$prefix"
    private val assets = "${url}assets/"

    init {
        server.createContext(prefix) { exchange ->
            exchange.use {
                runCatching { serve(exchange) }.onFailure {
                    if (exchange.responseCode == -1) exchange.sendResponseHeaders(404, -1)
                }
            }
        }
        server.start()
    }

    private fun serve(request: HttpExchange) {
        val path = request.requestURI.path
        require(request.requestHeaders.getFirst("Host") == host)
        val headers = request.responseHeaders
        headers.set("Cache-Control", "no-store")
        headers.set("Referrer-Policy", "no-referrer")
        headers.set("X-Content-Type-Options", "nosniff")
        headers.set("Permissions-Policy", "camera=(), microphone=(), geolocation=(), payment=(), usb=()")
        val data = when {
            page.plugin != null && path == "${prefix}call" -> invoke(request, page.plugin)
            request.requestMethod != "GET" -> error("GET required")
            path == prefix -> {
                val nonce = UUID.randomUUID().toString()
                headers.set("Content-Type", "text/html; charset=utf-8")
                headers.set("Content-Security-Policy",
                    "default-src 'none'; style-src 'unsafe-inline'; frame-src $assets; frame-ancestors 'none'; " +
                        "base-uri 'none'; script-src 'nonce-$nonce'; connect-src ${url}call")
                val script = if (page.plugin == null) "" else """<script nonce="$nonce">${relay()}</script>"""
                """<!doctype html><meta charset="utf-8"><style>html,body,iframe{margin:0;width:100%;height:100%;border:0;display:block}</style>
                    $script<iframe title="Modpack" sandbox="allow-scripts" src="assets/$entry"></iframe>""".toByteArray()
            }
            else -> {
                require(path.startsWith("${prefix}assets/"))
                val name = path.removePrefix("${prefix}assets/")
                val type = requireNotNull(types[name.substringAfterLast('.').lowercase()])
                headers.set("Content-Type", type)
                headers.set("Access-Control-Allow-Origin", "null")
                headers.set("Content-Security-Policy",
                    "sandbox allow-scripts; default-src 'none'; script-src 'unsafe-inline' $assets; style-src 'unsafe-inline' $assets; " +
                        "img-src $assets data:; font-src $assets; media-src $assets; base-uri 'none'; form-action 'none'; frame-ancestors 'self'")
                asset(name)
            }
        }
        request.sendResponseHeaders(200, data.size.toLong())
        request.responseBody.write(data)
    }

    private fun asset(name: String): ByteArray {
        val plugin = page.plugin
        if (plugin == null) require(!name.substringBefore('/').equals("plugins", ignoreCase = true))
        if (plugin != null && name.substringAfterLast('/') == "dlc.js") {
            require(name.split('/').none { it.isEmpty() || it.startsWith('.') })
            return sdk.toByteArray()
        }
        val path = if (plugin == null) name else "plugins/${plugin.id}/$name"
        val file = requireNotNull(extensionFile(page.instance, path))
        return Files.newInputStream(file, NOFOLLOW_LINKS).use { input ->
            input.readNBytes(RESOURCE_LIMIT + 1).also { require(it.size <= RESOURCE_LIMIT) }
        }
    }

    private fun invoke(request: HttpExchange, plugin: PackPlugin): ByteArray {
        val headers = request.requestHeaders
        require(request.requestMethod == "POST")
        require(headers.getFirst("Origin") == "http://$host")
        require(headers.getFirst("X-DLC-Page") == token)
        require(headers.getFirst("Content-Type") == "application/json")
        val body = request.requestBody.readNBytes(MAX_MESSAGE + 1)
        require(body.size <= MAX_MESSAGE)
        val call = Json.parseToJsonElement(body.decodeToString(throwOnInvalidSequence = true)) as JsonObject
        val result = dispatch(plugin, call).toString().toByteArray()
        require(result.size <= MAX_MESSAGE)
        request.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
        return result
    }

    private fun dispatch(plugin: PackPlugin, call: JsonObject): JsonElement {
        fun text(field: String) = requireNotNull((call[field] as? JsonPrimitive)?.takeIf { it.isString }).content
        fun key() = text("key").also { require(keyPattern.matches(it)) }
        return when (text("method")) {
            "context" -> {
                require("context" in plugin.capabilities)
                buildJsonObject {
                    put("id", plugin.id)
                    put("packName", page.packName)
                    put("version", page.version)
                    put("theme", page.theme)
                    put("language", language)
                }
            }
            "get" -> {
                require("storage" in plugin.capabilities)
                storage.get(key())?.let(::JsonPrimitive) ?: JsonNull
            }
            "set" -> {
                require("storage" in plugin.capabilities)
                storage.set(key(), text("value").also { require(it.length <= 4096) })
                JsonPrimitive(true)
            }
            "open" -> {
                require("navigate" in plugin.capabilities)
                val action = requireNotNull(navigation[text("action")])
                require(navigated.compareAndSet(false, true))
                onAction(action)
                JsonPrimitive(true)
            }
            else -> error("Unsupported method")
        }
    }

    override fun close() = server.stop(0)

    private fun relay() = """
        addEventListener("message", async event => {
          if (event.source !== frames[0] || event.origin !== "null" || event.ports.length !== 1) return;
          const port = event.ports[0], call = event.data;
          try {
            if (typeof call?.method !== "string") throw new Error();
            if (call.method === "open" && !navigator.userActivation?.isActive) throw new Error();
            const body = JSON.stringify(call);
            if (body.length > $MAX_MESSAGE) throw new Error();
            const response = await fetch("call", {
              method: "POST", credentials: "omit", redirect: "error", referrerPolicy: "origin",
              headers: {"Content-Type":"application/json", "X-DLC-Page":"$token"}, body
            });
            if (!response.ok) throw new Error();
            port.postMessage({ok: true, value: await response.json()});
          } catch {
            port.postMessage({ok: false});
          } finally {
            port.close();
          }
        });
    """.trimIndent()

    private companion object {
        const val MAX_MESSAGE = 32768
        val keyPattern = Regex("[A-Za-z0-9_-]{1,64}")
        val navigation = listOf(
            PackAction.LOCAL, PackAction.REMOTE, PackAction.PRESETS, PackAction.PACKS,
            PackAction.UPDATES, PackAction.DOWNLOADS, PackAction.NOTICE, PackAction.CONFIG,
        ).associateBy { it.name.lowercase() }

        val sdk = """
            (() => {
              const request = data => new Promise((resolve, reject) => {
                const {port1, port2} = new MessageChannel();
                const timer = setTimeout(() => {
                  port1.close();
                  reject(new Error("No response from DLC Manager"));
                }, 5000);
                port1.onmessage = ({data}) => {
                  clearTimeout(timer);
                  port1.close();
                  if (data.ok) resolve(data.value);
                  else reject(new Error("DLC Manager rejected the request"));
                };
                parent.postMessage(data, new URL(location.href).origin, [port2]);
              });
              window.dlc = Object.freeze({
                context: () => request({method: "context"}),
                get: key => request({method: "get", key}),
                set: (key, value) => request({method: "set", key, value}),
                open: action => request({method: "open", action})
              });
            })();
        """.trimIndent()
        val types = mapOf(
            "html" to "text/html; charset=utf-8", "css" to "text/css; charset=utf-8",
            "js" to "text/javascript; charset=utf-8", "mjs" to "text/javascript; charset=utf-8",
            "png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg",
            "svg" to "image/svg+xml", "webp" to "image/webp", "gif" to "image/gif", "avif" to "image/avif",
            "woff" to "font/woff", "woff2" to "font/woff2", "mp3" to "audio/mpeg", "ogg" to "audio/ogg",
            "mp4" to "video/mp4", "webm" to "video/webm",
        )
    }
}
