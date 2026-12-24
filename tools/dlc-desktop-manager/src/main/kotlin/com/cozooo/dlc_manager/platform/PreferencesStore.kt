package com.cozooo.dlc_manager.platform

import java.util.prefs.Preferences

object PreferencesStore {
    private val prefs: Preferences =
        Preferences.userRoot().node("com/cozooo/dlc_manager/desktop")

    fun get(key: String, default: String = ""): String =
        runCatching { prefs.get(key, default) }.getOrDefault(default)

    fun getOrNull(key: String): String? =
        runCatching { prefs.get(key, null) }.getOrNull()

    fun put(key: String, value: String?): Boolean = runCatching {
        if (value == null) prefs.remove(key) else prefs.put(key, value)
        prefs.flush()
    }.isSuccess

    fun remove(key: String) {
        runCatching {
            prefs.remove(key)
            prefs.flush()
        }
    }

    const val KEY_LANGUAGE = "language"
    const val KEY_DOWNLOAD_PROXY = "download.proxy"
    const val KEY_SERVER_NAME = "remote.server.name"
    const val KEY_SERVER_HOST = "remote.server.host"
    const val KEY_SERVER_PORT = "remote.server.port"
    const val KEY_SERVER_PASSWORD = "remote.server.password"
}
