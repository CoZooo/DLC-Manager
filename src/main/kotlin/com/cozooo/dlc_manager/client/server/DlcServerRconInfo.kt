package com.cozooo.dlc_manager.client.server

data class DlcServerRconInfo @JvmOverloads constructor(
    @JvmField val enabled: Boolean = false,
    @JvmField val port: Int = 0,
    @JvmField val passwordSet: Boolean = false,
)
