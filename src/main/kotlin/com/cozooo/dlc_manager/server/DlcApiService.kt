package com.cozooo.dlc_manager.server

import com.cozooo.dlc_manager.client.update.DlcUpdateVersion
import com.cozooo.dlc_manager.core.DlcApplyMode
import com.cozooo.dlc_manager.core.DlcApplier
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcItem
import com.cozooo.dlc_manager.core.DlcRuntimeState
import com.cozooo.dlc_manager.core.DlcScanner
import com.cozooo.dlc_manager.core.DlcType
import com.cozooo.dlc_manager.core.control.DlcControlEvents
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcChangeView
import com.cozooo.dlc_manager.core.putStringMap
import com.cozooo.dlc_manager.core.putStrings
import com.cozooo.dlc_manager.core.stringList
import com.cozooo.dlc_manager.core.stringOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.Locale

object DlcApiService {
    data class ApiResult(
        val status: Int,
        val body: JsonObject?,
    )

    fun setClientStateChangedListener(listener: Runnable?) {
        DlcServerApi.setClientStateChangedListener(listener)
    }

    fun ping(): ApiResult {
        ensureEnabled()?.let { return it }
        val server = DlcServerApi.currentServer()
        return ok(
            buildJsonObject {
                put("service", "dlc-api")
                put("running", true)
                put("httpRunning", DlcServerApi.isRunning())
                put("mode", if (server != null && server.isDedicatedServer) "server" else "client")
            },
        )
    }

    fun version(): ApiResult {
        ensureEnabled()?.let { return it }
        val version = DlcUpdateVersion.load(DlcConfig.getDlcRoot())
        return ok(
            buildJsonObject {
                put("base", version.base.orEmpty())
                put("version", version.version.orEmpty())
                put("dlc", version.dlc.orEmpty())
                put("rollback_from", version.rollbackFrom.orEmpty())
                put("changelog_shown", version.changelogShown.orEmpty())
                put("label", DlcServerService.getServerVersionLabel())
            },
        )
    }

    fun state(): ApiResult {
        ensureEnabled()?.let { return it }
        val server = DlcServerApi.currentServer()
        val grouped = scanDlcItems()
        var total = 0
        var enabled = 0
        val counts = buildJsonObject {
            for (type in DlcType.values()) {
                val items = grouped[type].orEmpty()
                put(type.name.lowercase(Locale.ROOT), items.size)
                total += items.size
                enabled += items.count { it.isEnabled() }
            }
        }
        return ok(
            buildJsonObject {
                put("serverRunning", server != null && server.isRunning)
                put("dedicatedServer", server != null && server.isDedicatedServer)
                put("totalItems", total)
                put("enabledItems", enabled)
                put("counts", counts)
            },
        )
    }

    fun listDlc(): ApiResult {
        ensureEnabled()?.let { return it }
        val grouped = scanDlcItemsForApi()
        val groups = buildJsonArray {
            for (type in DlcType.values()) {
                add(
                    buildJsonObject {
                        put("type", type.name.lowercase(Locale.ROOT))
                        putJsonArray("items") {
                            for (item in grouped[type].orEmpty()) {
                                add(
                                    buildJsonObject {
                                        put("id", item.getId().orEmpty())
                                        put("identifier", item.getIdentifier().orEmpty())
                                        put("name", item.getName().orEmpty())
                                        put("type", item.getType()?.name?.lowercase(Locale.ROOT).orEmpty())
                                        put("enabled", item.isEnabled())
                                        put("baselineEnabled", DlcRuntimeState.getBaselineEnabled(item.getId()) == true)
                                        put("pending", DlcRuntimeState.isBaselineDifferent(item.getId(), item.isEnabled()))
                                        put("hidden", item.isHidden())
                                        put("configType", item.isConfigType())
                                        put("alarm", item.isAlarm())
                                        put("allowEnableByAll", item.AllowEnableByAll())
                                        put("target", item.getAppliedTargetRaw().orEmpty())
                                        put("sourcePath", item.getSourcePath()?.toString().orEmpty())
                                        putStrings("sourcePaths", item.getSourcePaths().map { it.toString() })
                                        putStringMap("displayNames", item.getDisplayNames())
                                        putStringMap("tips", item.getTooltips())
                                        putStringMap("alarmTips", item.getAlarmTips())
                                        putStrings("dependencies", item.getDependencies())
                                        putStrings("conflicts", item.getConflicts())
                                    },
                                )
                            }
                        }
                    },
                )
            }
        }
        return ok(buildJsonObject { put("groups", groups) })
    }

    fun listPendingDlc(): ApiResult {
        ensureEnabled()?.let { return it }
        val grouped = scanDlcItemsForApi()
        val items = buildJsonArray {
            for (type in DlcType.values()) {
                for (item in grouped[type].orEmpty()) {
                    val id = item.getId()
                    if (id.isNullOrBlank()) continue
                    if (!DlcRuntimeState.isBaselineDifferent(id, item.isEnabled())) continue
                    add(
                        buildJsonObject {
                            put("id", id)
                            put("identifier", item.getIdentifier().orEmpty())
                            put("name", resolveApiDisplayName(item))
                            put("type", item.getType()?.name?.lowercase(Locale.ROOT).orEmpty())
                            put("enabled", item.isEnabled())
                            put("baselineEnabled", DlcRuntimeState.getBaselineEnabled(id) == true)
                            put("pending", true)
                        },
                    )
                }
            }
        }
        return ok(
            buildJsonObject {
                put("items", items)
                put("count", items.size)
            },
        )
    }

    fun setDlcEnabled(request: JsonObject?, enabled: Boolean): ApiResult {
        ensureEnabled()?.let { return it }
        val grouped = scanDlcItemsForApi()
        val itemById = linkedMapOf<String, DlcItem>()
        val itemsByIdentifier = linkedMapOf<String, MutableList<DlcItem>>()
        for (group in grouped.values) {
            for (item in group) {
                item.getId()?.let { itemById[it] = item }
                val identifier = item.getIdentifier().orEmpty()
                if (identifier.isNotBlank()) {
                    itemsByIdentifier.getOrPut(identifier) { mutableListOf() }.add(item)
                }
            }
        }

        val ids = buildList {
            request?.stringOrNull("id")?.takeIf { it.isNotBlank() }?.let(::add)
            if (request != null) addAll(request.stringList("ids"))
        }
        val identifiers = buildList {
            request?.stringOrNull("identifier")?.takeIf { it.isNotBlank() }?.let(::add)
            if (request != null) addAll(request.stringList("identifiers"))
        }
        if (ids.isEmpty() && identifiers.isEmpty()) {
            return error(400, "ids_empty", "No DLC id or identifier was provided.")
        }

        val ambiguousIdentifiers = JsonArray(
            identifiers.mapNotNull { identifier ->
                val matches = itemsByIdentifier[identifier]
                if (matches == null || matches.size <= 1) return@mapNotNull null
                buildJsonObject {
                    put("identifier", identifier)
                    putStrings("ids", matches.map { it.getId().orEmpty() })
                    putStrings("names", matches.map { it.getName().orEmpty() })
                }
            },
        )
        if (ambiguousIdentifiers.isNotEmpty()) {
            return ApiResult(
                409,
                buildJsonObject {
                    put("ok", false)
                    putJsonObject("error") {
                        put("code", "ambiguous_identifier")
                        put("message", "One or more identifiers matched multiple DLC entries.")
                        put("ambiguousIdentifiers", ambiguousIdentifiers)
                    }
                },
            )
        }

        val unknownIds = mutableListOf<String>()
        val unknownIdentifiers = mutableListOf<String>()
        val requestedItems = linkedMapOf<String, DlcItem>()
        for (id in ids) {
            val item = itemById[id]
            if (item == null) {
                unknownIds.add(id)
            } else {
                requestedItems.putIfAbsent(id, item)
            }
        }
        for (identifier in identifiers) {
            val matches = itemsByIdentifier[identifier]
            if (matches.isNullOrEmpty()) {
                unknownIdentifiers.add(identifier)
            } else {
                val item = matches.first()
                item.getId()?.let { requestedItems.putIfAbsent(it, item) }
            }
        }
        val unknownIdArray = JsonArray(unknownIds.map(::JsonPrimitive))
        val unknownIdentifierArray = JsonArray(unknownIdentifiers.map(::JsonPrimitive))

        val changedEntries = mutableListOf<JsonObject>()
        val linkedEntries = mutableListOf<JsonObject>()
        val eventChanges = mutableListOf<DlcChangeView>()
        val eventLinkedChanges = mutableListOf<DlcChangeView>()

        if (enabled) {
            val dependencyResult = DlcRuntimeState.collectMissingDependencies(requestedItems.values)
            val plannedItems = LinkedHashMap(requestedItems)
            for (item in dependencyResult.getItemsToEnable()) {
                plannedItems.putIfAbsent(item.getId(), item)
            }
            val conflictResult = DlcRuntimeState.collectConflicts(plannedItems.values)
            if (conflictResult.getLines().isNotEmpty()) {
                return ApiResult(
                    409,
                    buildJsonObject {
                        put("ok", false)
                        putJsonObject("error") {
                            put("code", "conflicts_detected")
                            put("message", "One or more DLC conflicts prevent enabling the requested items.")
                            putJsonArray("conflicts") {
                                for (line in conflictResult.getLines()) {
                                    add(
                                        buildJsonObject {
                                            val left = DlcRuntimeState.getItemByIdentifier(line.getLeftName())
                                            val right = DlcRuntimeState.getItemByIdentifier(line.getRightName())
                                            put("left", toConflictItemJson(left, line.getLeftName()))
                                            put("right", toConflictItemJson(right, line.getRightName()))
                                        },
                                    )
                                }
                            }
                            put("unknownIds", unknownIdArray)
                            put("unknownIdentifiers", unknownIdentifierArray)
                        }
                    },
                )
            }
            for (item in requestedItems.values) {
                applyOverrideState(item, true)
                changedEntries.add(toChangeJson(item, true, false))
                eventChanges.add(toChangeView(item, true, false))
            }
            for (item in dependencyResult.getItemsToEnable()) {
                if (item.getId() in requestedItems) continue
                applyOverrideState(item, true)
                linkedEntries.add(toChangeJson(item, true, true))
                eventLinkedChanges.add(toChangeView(item, true, true))
            }
        } else {
            val linkedToDisable = linkedMapOf<String, DlcItem>()
            for (item in requestedItems.values) {
                for (dependent in DlcRuntimeState.collectDependentsRecursive(item)) {
                    dependent.getId()?.let { linkedToDisable.putIfAbsent(it, dependent) }
                }
            }
            for (item in DlcRuntimeState.collectHiddenDependenciesToDisable(linkedToDisable.values)) {
                item.getId()?.let { linkedToDisable.putIfAbsent(it, item) }
            }
            for (item in requestedItems.values) {
                applyOverrideState(item, false)
                changedEntries.add(toChangeJson(item, false, false))
                eventChanges.add(toChangeView(item, false, false))
            }
            for (item in linkedToDisable.values) {
                if (item.getId() in requestedItems) continue
                applyOverrideState(item, false)
                linkedEntries.add(toChangeJson(item, false, true))
                eventLinkedChanges.add(toChangeView(item, false, true))
            }
        }

        val data = buildJsonObject {
            put("enabled", enabled)
            put("changes", JsonArray(changedEntries))
            put("linkedChanges", JsonArray(linkedEntries))
            put("unknownIds", unknownIdArray)
            put("unknownIdentifiers", unknownIdentifierArray)
        }
        DlcServerApi.notifyClientStateChanged()
        DlcControlEvents.fireStateChanged(enabled, eventChanges, eventLinkedChanges, "api")
        return ok(data)
    }

    fun applyDlc(request: JsonObject?): ApiResult {
        ensureEnabled()?.let { return it }
        val normalizedMode = request?.stringOrNull("mode")?.lowercase(Locale.ROOT).orEmpty()
        val (applyMode, responseMode) = when {
            normalizedMode.isBlank() || normalizedMode == "restart" -> DlcApplyMode.RESTART_ONLY to "restart"
            normalizedMode == "reload" -> DlcApplyMode.TRY_HOT_RELOAD to "reload"
            else -> return error(400, "invalid_mode", "mode must be either 'restart' or 'reload'.")
        }

        val grouped = scanDlcItemsForApi()
        val items = grouped.values.flatten()
        val appliedChanges = mutableListOf<JsonObject>()
        val eventApplied = mutableListOf<DlcChangeView>()
        for (item in items) {
            val id = item.getId() ?: continue
            if (!DlcRuntimeState.isBaselineDifferent(id, item.isEnabled())) continue
            appliedChanges.add(
                buildJsonObject {
                    put("id", id)
                    put("enabled", item.isEnabled())
                },
            )
            eventApplied.add(
                DlcChangeView(
                    id,
                    item.getIdentifier().orEmpty(),
                    resolveApiDisplayName(item),
                    item.isEnabled(),
                    false,
                    false,
                ),
            )
        }
        if (appliedChanges.isEmpty()) {
            return error(400, "changes_empty", "No pending DLC changes were provided.")
        }

        val result = DlcApplier.apply(items, applyMode)
        for (item in items) {
            val id = item.getId() ?: continue
            DlcRuntimeState.updateBaseline(id, item.isEnabled())
            DlcRuntimeState.clearOverride(id)
        }
        DlcServerApi.notifyClientStateChanged()
        DlcControlEvents.fireApplied(
            responseMode,
            appliedChanges.size,
            eventApplied,
            result.requiresRestart(),
            !result.requiresRestart(),
            result.hotReloaded(),
            result.helperScheduled(),
            result.messages(),
            "api",
        )
        return ok(
            buildJsonObject {
                put("mode", responseMode)
                put("changedCount", appliedChanges.size)
                put("requiresRestart", result.requiresRestart())
                put("hotReloaded", result.hotReloaded())
                put("appliedChanges", JsonArray(appliedChanges))
                putStrings("messages", result.messages().map { it.orEmpty() })
            },
        )
    }

    private fun scanDlcItems(): Map<DlcType, List<DlcItem>> {
        val raw = DlcScanner().scan()
        return DlcType.values().associateWith { type -> raw[type]?.filterNotNull().orEmpty() }
    }

    private fun scanDlcItemsForApi(): Map<DlcType, List<DlcItem>> {
        val grouped = scanDlcItems()
        val allItems = mutableListOf<DlcItem>()
        for (group in grouped.values) {
            for (item in group) {
                allItems.add(item)
                DlcRuntimeState.ensureBaseline(item.getId(), item.isEnabled())
                DlcRuntimeState.getOverride(item.getId())?.let { item.setEnabled(it) }
            }
        }
        DlcRuntimeState.updateItemIndex(allItems)
        return grouped
    }

    private fun applyOverrideState(item: DlcItem?, enabled: Boolean) {
        if (item == null || item.getId().isNullOrBlank()) return
        val baseline = DlcRuntimeState.getBaselineEnabled(item.getId())
        if (baseline != null && baseline == enabled) {
            DlcRuntimeState.clearOverride(item.getId())
        } else {
            DlcRuntimeState.setOverride(item.getId(), enabled)
        }
    }

    private fun toChangeView(item: DlcItem?, enabled: Boolean, linked: Boolean): DlcChangeView {
        if (item == null) return DlcChangeView("", "", "", enabled, false, linked)
        return DlcChangeView(
            item.getId().orEmpty(),
            item.getIdentifier().orEmpty(),
            resolveApiDisplayName(item),
            enabled,
            DlcRuntimeState.isBaselineDifferent(item.getId(), enabled),
            linked,
        )
    }

    private fun toChangeJson(item: DlcItem?, enabled: Boolean, linked: Boolean): JsonObject = buildJsonObject {
        if (item == null) {
            put("enabled", enabled)
            put("linked", linked)
        } else {
            put("id", item.getId().orEmpty())
            put("identifier", item.getIdentifier().orEmpty())
            put("name", resolveApiDisplayName(item))
            put("enabled", enabled)
            put("pending", DlcRuntimeState.isBaselineDifferent(item.getId(), enabled))
            put("linked", linked)
        }
    }

    private fun toConflictItemJson(item: DlcItem?, fallbackIdentifier: String?): JsonObject = buildJsonObject {
        put("id", item?.getId().orEmpty())
        put("identifier", (item?.getIdentifier() ?: fallbackIdentifier).orEmpty())
        put("name", if (item == null) fallbackIdentifier.orEmpty() else resolveApiDisplayName(item))
    }

    private fun resolveApiDisplayName(item: DlcItem?): String {
        if (item == null) return ""
        val displayNames = item.getDisplayNames()
        if (displayNames.isNotEmpty()) {
            displayNames["en_us"]?.takeIf { it.isNotBlank() }?.let { return it }
            displayNames.values.firstOrNull { it.isNotBlank() }?.let { return it }
        }
        return item.getName()?.takeIf { it.isNotBlank() } ?: item.getIdentifier().orEmpty()
    }

    private fun ok(data: JsonObject?): ApiResult = ApiResult(
        200,
        buildJsonObject {
            put("ok", true)
            put("data", data ?: JsonObject(emptyMap()))
        },
    )

    private fun ensureEnabled(): ApiResult? =
        if (DlcConfig.isApiEnabled()) null else error(503, "api_disabled", "API is disabled.")

    private fun error(status: Int, code: String, message: String): ApiResult = ApiResult(
        status,
        buildJsonObject {
            put("ok", false)
            putJsonObject("error") {
                put("code", code)
                put("message", message)
            }
        },
    )
}
