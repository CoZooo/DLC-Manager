package com.cozooo.dlc_manager.core.control

object DlcClientBridge {
    @Volatile
    private var handler: Handler? = null

    @JvmStatic
    fun register(clientHandler: Handler?) {
        handler = clientHandler
    }

    @JvmStatic
    fun clear() {
        handler = null
    }

    @JvmStatic
    fun isAvailable(): Boolean = handler != null

    @JvmStatic
    fun refreshOpenScreen() {
        handler?.refreshOpenScreen()
    }

    @JvmStatic
    fun syncResourcePacks(triggerReload: Boolean, source: String?): Boolean {
        val current = handler ?: return false
        return current.syncResourcePacks(triggerReload, source ?: "")
    }

    @JvmStatic
    fun showToast(title: String?, message: String?): Boolean {
        val current = handler ?: return false
        return current.showToast(title ?: "", message ?: "")
    }

    @JvmStatic
    fun sendLocalChat(message: String?): Boolean {
        val current = handler ?: return false
        return current.sendLocalChat(message ?: "")
    }

    @JvmStatic
    fun showRestartDialog(message: String?): Boolean {
        val current = handler ?: return false
        return current.showRestartDialog(message ?: "")
    }

    @JvmStatic
    fun showReloadDialog(message: String?, onAfterReload: Runnable?): Boolean {
        val current = handler ?: return false
        return current.showReloadDialog(message ?: "", onAfterReload)
    }

    @JvmStatic
    fun openScreen(page: String?): Boolean {
        val current = handler ?: return false
        return current.openScreen(page ?: "")
    }

    interface Handler {
        fun refreshOpenScreen()
        fun syncResourcePacks(triggerReload: Boolean, source: String): Boolean
        fun showToast(title: String, message: String): Boolean
        fun sendLocalChat(message: String): Boolean
        fun showRestartDialog(message: String): Boolean
        fun showReloadDialog(message: String, onAfterReload: Runnable?): Boolean
        fun openScreen(page: String): Boolean
    }
}
