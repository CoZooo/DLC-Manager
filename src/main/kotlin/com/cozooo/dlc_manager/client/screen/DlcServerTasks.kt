package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.server.DlcServerConnection
import com.cozooo.dlc_manager.client.server.DlcServerEntry
import com.cozooo.dlc_manager.platform.DlcTextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import net.minecraft.client.Minecraft

internal fun serverPageScope() = CoroutineScope(SupervisorJob() + Minecraft.getInstance().asCoroutineDispatcher())

internal suspend fun <T> serverRequest(request: () -> T?): T? = try {
    withContext(Dispatchers.IO) { request() }
} catch (error: CancellationException) {
    throw error
} catch (_: Exception) {
    null
}

internal suspend fun DlcServerEntry?.fetchInfo() =
    serverRequest { DlcServerConnection.fetchServerInfo(this, 5000) }

internal fun serverNotification(key: String) {
    DlcScreenCompat.addOrUpdatePeriodicNotification(
        DlcScreenCompat.toastManager(Minecraft.getInstance()),
        DlcTextCompat.translatable(key),
        DlcTextCompat.empty(),
    )
}

internal suspend fun <T : Any> pollServer(
    initial: T,
    finished: (T) -> Boolean,
    maxFailures: Int = 1,
    progress: (T) -> Unit,
    fetch: suspend () -> T?,
): T? {
    var status = initial
    var failures = 0
    progress(status)
    while (!finished(status)) {
        val next = fetch()
        if (next == null) {
            if (++failures >= maxFailures) return null
        } else {
            failures = 0
            status = next
            progress(status)
        }
        if (!finished(status)) delay(200)
    }
    return status
}
