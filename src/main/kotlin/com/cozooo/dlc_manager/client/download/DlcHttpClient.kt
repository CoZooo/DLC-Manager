package com.cozooo.dlc_manager.client.download

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.retry
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.ProtocolException
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.net.URI
import javax.net.ssl.SSLException

internal object DlcHttpClient {
    private val routing = object : ProxySelector() {
        override fun select(uri: URI): List<Proxy> = getDefault()?.select(uri) ?: listOf(Proxy.NO_PROXY)

        override fun connectFailed(uri: URI, address: SocketAddress, cause: IOException) {
            getDefault()?.connectFailed(uri, address, cause)
        }
    }

    private val shared = lazy {
        HttpClient(OkHttp) {
            followRedirects = false
            expectSuccess = false
            engine {
                config {
                    proxySelector(routing)
                    retryOnConnectionFailure(false)
                    followRedirects(false)
                    followSslRedirects(false)
                }
            }
            install(HttpSend) { maxSendCount = Int.MAX_VALUE }
            install(HttpRequestRetry)
            install(HttpTimeout)
        }
    }

    fun close() {
        if (shared.isInitialized()) shared.value.close()
    }

    @Throws(IOException::class, InterruptedException::class)
    fun request(
        endpoint: String,
        json: String? = null,
        requestHeaders: Map<String, String> = emptyMap(),
        connectTimeoutMs: Int,
        requestTimeoutMs: Int,
        retryLimit: Int = 1,
    ): DlcSharedService.CatalogResponse {
        if (Thread.interrupted()) throw InterruptedException()
        val budget = requestTimeoutMs.coerceAtLeast(1).toLong()
        val client = shared.value
        return runBlocking {
            withTimeoutOrNull(budget) {
                val response = client.request(endpoint) {
                    header(HttpHeaders.UserAgent, "DLC-Manager")
                    requestHeaders.forEach { (name, value) -> header(name, value) }
                    if (json != null) {
                        method = HttpMethod.Post
                        contentType(ContentType.Application.Json)
                        setBody(json.encodeToByteArray())
                    }
                    timeout {
                        connectTimeoutMillis = connectTimeoutMs.coerceAtLeast(1).toLong()
                        socketTimeoutMillis = budget
                        requestTimeoutMillis = budget
                    }
                    retry {
                        maxRetries = retryLimit.coerceAtLeast(0)
                        retryIf { _, reply -> reply.status.value == 429 || reply.status.value in 500..599 }
                        retryOnExceptionIf { _, cause ->
                            cause is IOException && cause !is SSLException && cause !is ProtocolException
                        }
                        delayMillis { attempt -> minOf(250L * attempt, 2_000L) }
                    }
                }
                DlcSharedService.CatalogResponse(response.status.value, response.body<ByteArray>().decodeToString())
            } ?: throw SocketTimeoutException("DLC request timed out")
        }
    }
}
