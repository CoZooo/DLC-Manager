package com.cozooo.dlc_manager.client.server

object DlcServerVersionUtil {
    private val versionPattern = Regex("""([0-9][A-Za-z0-9._-]*)\+([0-9][A-Za-z0-9._-]*)""")

    @JvmStatic
    fun parse(text: String?): VersionPair? {
        val (base, dlc) = versionPattern.find(text ?: return null)?.destructured ?: return null
        return VersionPair(base, dlc)
    }

    class VersionPair {
        @JvmField
        val base: String

        @JvmField
        val dlc: String

        constructor(base: String, dlc: String) {
            this.base = base
            this.dlc = dlc
        }
    }
}
