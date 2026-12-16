package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.server.DlcServerItem
import com.cozooo.dlc_manager.core.DlcType

sealed interface DlcServerListRow {
    data class GroupHeader(val groupType: DlcType?) : DlcServerListRow

    data class PathHeader(
        val label: String?,
        val items: List<DlcServerItem>?,
        val isRootPath: Boolean,
        val hideTopSeparator: Boolean,
    ) : DlcServerListRow

    data class Item(val item: DlcServerItem?) : DlcServerListRow
}
