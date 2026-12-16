package com.cozooo.dlc_manager.client.notice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class DlcNoticeContent(private val scope: CoroutineScope) {
    private var source: DlcNoticeConfig? = null
    private var pending: Job? = null
    var language: String? = null
        private set
    var title = ""
        private set
    var subhead = ""
        private set
    var text: String? = null
        private set

    fun resolve(config: DlcNoticeConfig, lang: String, onLoaded: () -> Unit): Boolean {
        if (source === config && language == lang) return false
        pending?.cancel()
        source = config
        language = lang
        title = config.title.resolve(lang)
        subhead = if (config.subhead.enabled) config.subhead.text.resolve(lang) else ""
        if (config.getContentUrl(lang).isBlank()) {
            text = config.contents.resolve(lang)
            pending = null
        } else {
            text = null
            pending = scope.launch {
                text = try {
                    withContext(Dispatchers.IO) { config.resolveContents(lang) }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    config.contents.resolve(lang)
                }
                pending = null
                onLoaded()
            }
        }
        return true
    }

    fun clear() {
        pending?.cancel()
        pending = null
        source = null
        language = null
        text = null
    }
}
