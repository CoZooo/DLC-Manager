package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.remote.DlcRedirectEntry
import com.cozooo.dlc_manager.client.remote.DlcRemoteEntry
import com.cozooo.dlc_manager.core.DlcItem
import com.cozooo.dlc_manager.core.DlcType

sealed interface DlcListRow {
    data class GroupHeader(val groupType: DlcType?) : DlcListRow

    data class PathHeader(
        val label: String?,
        val items: List<DlcItem>?,
        val isRootPath: Boolean,
        val hideTopSeparator: Boolean,
        val pathKey: String? = label,
        val groupType: DlcType? = null,
        val remoteEntries: List<DlcRemoteEntry> = emptyList(),
    ) : DlcListRow

    data class Item(val item: DlcItem?) : DlcListRow

    data class RemoteItem(val entry: DlcRemoteEntry?) : DlcListRow

    data class RedirectHeader(val label: String?) : DlcListRow

    data class RedirectItem(val entry: DlcRedirectEntry?) : DlcListRow
}
