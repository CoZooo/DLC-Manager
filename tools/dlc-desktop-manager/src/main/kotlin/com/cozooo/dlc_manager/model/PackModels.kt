package com.cozooo.dlc_manager.model

import com.cozooo.dlc_manager.client.pack.DlcPackMetadata
import com.cozooo.dlc_manager.i18n.I18n

data class PackActionState(
    val refreshDisabled: Boolean,
    val importDisabled: Boolean,
    val importUrlDisabled: Boolean,
    val applyDisabled: Boolean,
    val cancelDisabled: Boolean,
    val cancelVisible: Boolean,
    val applyTextKey: String,
    val cancelTextKey: String,
) {
    companion object {
        fun compute(
            available: Boolean,
            busy: Boolean,
            hasPendingChanges: Boolean,
            busyApplyCanControl: Boolean,
        ): PackActionState {
            if (!available) return idle(true, true, true, true, false, false)
            if (busy) {
                return PackActionState(
                    refreshDisabled = true,
                    importDisabled = true,
                    importUrlDisabled = true,
                    applyDisabled = !busyApplyCanControl,
                    cancelDisabled = false,
                    cancelVisible = true,
                    applyTextKey = if (busyApplyCanControl) "dlc_manager.pack.pause_install" else "dlc_manager.pack.apply",
                    cancelTextKey = "dlc_manager.pack.cancel_install",
                )
            }
            return idle(false, false, false, !hasPendingChanges, false, hasPendingChanges)
        }

        fun computeBusy(
            applying: Boolean,
            paused: Boolean,
            cancelRequested: Boolean,
            cancelApplyRequested: Boolean,
            deleting: Boolean,
        ): PackActionState {
            val applyText = when {
                paused && applying -> "dlc_manager.pack.continue_install"
                applying && cancelRequested && !cancelApplyRequested -> "dlc_manager.pack.pausing"
                applying -> "dlc_manager.pack.pause_install"
                else -> "dlc_manager.pack.apply"
            }
            val cancelText = when {
                applying -> "dlc_manager.pack.cancel_install"
                cancelRequested -> "dlc_manager.pack.canceling"
                else -> "dlc_manager.pack.cancel"
            }
            return PackActionState(
                refreshDisabled = true,
                importDisabled = true,
                importUrlDisabled = true,
                applyDisabled = !applying || (!paused && cancelApplyRequested),
                cancelDisabled = deleting || (cancelRequested && !applying),
                cancelVisible = true,
                applyTextKey = applyText,
                cancelTextKey = cancelText,
            )
        }

        private fun idle(
            refreshDisabled: Boolean,
            importDisabled: Boolean,
            importUrlDisabled: Boolean,
            applyDisabled: Boolean,
            cancelDisabled: Boolean,
            cancelVisible: Boolean,
        ) = PackActionState(
            refreshDisabled = refreshDisabled,
            importDisabled = importDisabled,
            importUrlDisabled = importUrlDisabled,
            applyDisabled = applyDisabled,
            cancelDisabled = cancelDisabled,
            cancelVisible = cancelVisible,
            applyTextKey = "dlc_manager.pack.apply",
            cancelTextKey = "dlc_manager.pack.cancel_changes",
        )
    }
}

data class PackApplyDecision(
    val action: Action,
    val message: String = "",
    val allowRuntimeChanges: Boolean = false,
) {
    enum class Action {
        NOOP,
        DISABLED,
        COMMIT_ORDER_ONLY,
        CONFIRM_REPLACEMENT,
        CONFIRM_RUNTIME,
        START_APPLY,
    }

    companion object {
        fun decide(
            packEnabled: Boolean,
            busy: Boolean,
            hasPendingChanges: Boolean,
            hasOperationChanges: Boolean,
            replacementConfirmText: String?,
            runtimeConfirmText: String?,
        ): PackApplyDecision = when {
            !packEnabled -> PackApplyDecision(Action.DISABLED)
            busy || !hasPendingChanges -> PackApplyDecision(Action.NOOP)
            !hasOperationChanges -> PackApplyDecision(Action.COMMIT_ORDER_ONLY)
            !replacementConfirmText.isNullOrBlank() ->
                PackApplyDecision(Action.CONFIRM_REPLACEMENT, replacementConfirmText.trim())
            !runtimeConfirmText.isNullOrBlank() ->
                PackApplyDecision(Action.CONFIRM_RUNTIME, runtimeConfirmText.trim(), allowRuntimeChanges = true)
            else -> PackApplyDecision(Action.START_APPLY)
        }
    }
}

class PackApplyFlow(private val actions: Actions) {
    interface Actions {
        fun enabled(): Boolean
        fun busy(): Boolean
        fun hasPendingChanges(): Boolean
        fun hasOperationChanges(): Boolean
        fun replacementConfirmText(): String?
        fun runtimeConfirmText(): String?
        fun disabled()
        fun commitOrderOnly()
        fun confirmReplacement(message: String, confirm: () -> Unit)
        fun confirmRuntime(message: String, allowRuntimeChanges: Boolean, confirm: () -> Unit)
        fun startApply(allowRuntimeChanges: Boolean)
    }

    fun start() {
        dispatch(
            PackApplyDecision.decide(
                actions.enabled(),
                actions.busy(),
                actions.hasPendingChanges(),
                actions.hasOperationChanges(),
                actions.replacementConfirmText(),
                null,
            ),
        )
    }

    private fun afterReplacementConfirmed() {
        dispatch(
            PackApplyDecision.decide(
                actions.enabled(),
                actions.busy(),
                actions.hasPendingChanges(),
                actions.hasOperationChanges(),
                null,
                actions.runtimeConfirmText(),
            ),
        )
    }

    private fun dispatch(decision: PackApplyDecision) {
        when (decision.action) {
            PackApplyDecision.Action.DISABLED -> actions.disabled()
            PackApplyDecision.Action.NOOP -> Unit
            PackApplyDecision.Action.COMMIT_ORDER_ONLY -> actions.commitOrderOnly()
            PackApplyDecision.Action.CONFIRM_REPLACEMENT ->
                actions.confirmReplacement(decision.message, ::afterReplacementConfirmed)
            PackApplyDecision.Action.CONFIRM_RUNTIME ->
                actions.confirmRuntime(decision.message, decision.allowRuntimeChanges) {
                    actions.startApply(decision.allowRuntimeChanges)
                }
            PackApplyDecision.Action.START_APPLY -> actions.startApply(decision.allowRuntimeChanges)
        }
    }
}

data class PackDeletePlan(
    val displayName: String,
    val uninstallFirst: Boolean,
    val titleKey: String,
    val confirmMessageKey: String,
    val busyStatusKey: String,
    val successKey: String,
) {
    fun title(): String = I18n.tr(titleKey)
    fun confirmMessage(): String = I18n.tr(confirmMessageKey, displayName)
    fun busyStatus(): String = I18n.tr(busyStatusKey)
    fun successMessage(): String = I18n.tr(successKey, displayName)

    companion object {
        fun of(displayName: String?, uninstallFirst: Boolean): PackDeletePlan = PackDeletePlan(
            displayName = displayName.orEmpty(),
            uninstallFirst = uninstallFirst,
            titleKey = "dlc_manager.pack.delete_archive_title",
            confirmMessageKey = if (uninstallFirst) "dlc_manager.pack.delete_confirm_uninstall" else "dlc_manager.pack.delete_confirm",
            busyStatusKey = if (uninstallFirst) "dlc_manager.pack.operation_uninstalling" else "dlc_manager.status.deleting",
            successKey = if (uninstallFirst) "dlc_manager.pack.delete_uninstalled_success" else "dlc_manager.pack.delete_success",
        )
    }
}

class PackDeleteFlow<T>(private val actions: Actions<T>) {
    interface Actions<T> {
        fun enabled(): Boolean
        fun displayName(item: T): String
        fun installed(item: T): Boolean
        fun disabled()
        fun confirm(plan: PackDeletePlan, onConfirm: () -> Unit)
        fun delete(item: T, plan: PackDeletePlan)
    }

    fun confirmDelete(item: T?) {
        if (!actions.enabled()) {
            actions.disabled()
            return
        }
        if (item == null) return
        val plan = PackDeletePlan.of(actions.displayName(item), actions.installed(item))
        actions.confirm(plan) { actions.delete(item, plan) }
    }
}

class PackImportFlow(private val actions: Actions) {
    fun interface UrlImportPrompt {
        fun submit(url: String?, fileName: String?)
    }

    interface Actions {
        fun enabled(): Boolean
        fun disabled()
        fun refresh()
        fun importArchive()
        fun promptUrlImport(prompt: UrlImportPrompt)
        fun emptyUrl()
        fun importUrl(url: String, fileName: String)
    }

    fun refresh() {
        if (!actions.enabled()) {
            actions.disabled()
            return
        }
        actions.refresh()
    }

    fun importArchive() {
        if (!actions.enabled()) {
            actions.disabled()
            return
        }
        actions.importArchive()
    }

    fun importUrl() {
        if (!actions.enabled()) {
            actions.disabled()
            return
        }
        actions.promptUrlImport(::submitUrl)
    }

    private fun submitUrl(rawUrl: String?, fileName: String?) {
        val url = rawUrl.orEmpty().trim()
        if (url.isBlank()) {
            actions.emptyUrl()
            return
        }
        actions.importUrl(url, fileName.orEmpty().trim())
    }
}

object PackLinkActions {
    fun extractLastUrlLine(message: String?): String? {
        if (message.isNullOrBlank()) return null
        return message.lineSequence()
            .map { it.trim() }
            .lastOrNull { it.startsWith("http://") || it.startsWith("https://") }
    }
}

class PackOrderFlow<T>(private val actions: Actions<T>) {
    interface Actions<T> {
        fun items(): List<T>
        fun collectOrder(reordered: List<T>): List<String>
        fun apply(reordered: List<T>, moved: T, order: List<String>)
    }

    fun move(item: T, direction: Int) {
        val reordered = actions.items().toMutableList()
        val index = reordered.indexOf(item)
        val target = index + direction
        if (index < 0 || target !in reordered.indices) return
        val moved = reordered.removeAt(index)
        reordered.add(target, moved)
        val immutable = reordered.toList()
        actions.apply(immutable, moved, actions.collectOrder(immutable))
    }
}

class PackOrderModel<T>(private val orderKeyResolver: (T) -> String?) {
    private var _entryOrder: List<String> = emptyList()
    private var _currentOrder: List<String> = emptyList()

    val entryOrder: List<String> get() = _entryOrder
    val currentOrder: List<String> get() = _currentOrder

    fun reset(order: List<String>?) {
        _entryOrder = order.orEmpty().toList()
        _currentOrder = _entryOrder.toList()
    }

    fun move(items: List<T>?, item: T, direction: Int): List<T> {
        val reordered = items.orEmpty().toMutableList()
        val index = reordered.indexOf(item)
        val target = index + direction
        if (index < 0 || target !in reordered.indices) return reordered
        val moved = reordered.removeAt(index)
        reordered.add(target, moved)
        _currentOrder = collectOrder(reordered)
        return reordered
    }

    fun setCurrentOrder(order: List<String>?) {
        _currentOrder = order.orEmpty().toList()
    }

    fun commit() {
        _entryOrder = _currentOrder.toList()
    }

    fun cancel() {
        _currentOrder = _entryOrder.toList()
    }

    fun hasOrderChanges(): Boolean = _currentOrder != _entryOrder

    fun collectOrder(items: List<T>?): List<String> =
        items.orEmpty()
            .mapNotNull { orderKeyResolver(it)?.takeIf(String::isNotBlank) }
            .distinct()
}

class PackPendingActionModel<T>(
    private val identifierResolver: (T) -> String?,
    private val versionResolver: (T) -> String?,
) {
    enum class Action {
        INSTALL,
        UNINSTALL,
        UPGRADE,
        DOWNGRADE,
        PENDING_INSTALL,
        PENDING_UNINSTALL,
        PENDING_UPGRADE,
        PENDING_DOWNGRADE;

        val translationKey: String
            get() = when (this) {
                INSTALL -> "dlc_manager.pack.install"
                UNINSTALL -> "dlc_manager.pack.uninstall"
                UPGRADE -> "dlc_manager.pack.upgrade"
                DOWNGRADE -> "dlc_manager.pack.downgrade"
                PENDING_INSTALL -> "dlc_manager.pack.pending_install"
                PENDING_UNINSTALL -> "dlc_manager.pack.pending_uninstall"
                PENDING_UPGRADE -> "dlc_manager.pack.pending_upgrade"
                PENDING_DOWNGRADE -> "dlc_manager.pack.pending_downgrade"
            }
    }

    private val _pendingInstalls = LinkedHashMap<String, T>()
    private val _pendingUninstallIds = LinkedHashSet<String>()

    val pendingInstalls: Map<String, T> get() = _pendingInstalls
    val pendingUninstallIds: Set<String> get() = _pendingUninstallIds

    fun toggle(entry: T?, installedEntry: T?) {
        toggleWithInstalledVersion(entry, versionOf(installedEntry))
    }

    fun toggleWithInstalledVersion(entry: T?, installedVersion: String?) {
        val identifier = identifierOf(entry)
        if (identifier.isBlank() || entry == null) return
        when {
            _pendingUninstallIds.remove(identifier) -> _pendingInstalls.remove(identifier)
            _pendingInstalls[identifier] == entry -> _pendingInstalls.remove(identifier)
            sameVersion(entry, installedVersion) -> {
                _pendingUninstallIds += identifier
                _pendingInstalls.remove(identifier)
            }
            else -> {
                _pendingInstalls[identifier] = entry
                _pendingUninstallIds.remove(identifier)
            }
        }
    }

    fun action(entry: T?, installedEntry: T?): Action =
        actionWithInstalledVersion(entry, versionOf(installedEntry))

    fun actionWithInstalledVersion(entry: T?, installedVersion: String?): Action {
        val identifier = identifierOf(entry)
        val installed = !installedVersion.isNullOrBlank()
        val compare = if (installed) DlcPackMetadata.compareVersionStrings(versionOf(entry), installedVersion) else 0
        if (entry != null && _pendingInstalls[identifier] == entry) {
            return when {
                !installed -> Action.PENDING_INSTALL
                compare > 0 -> Action.PENDING_UPGRADE
                compare < 0 -> Action.PENDING_DOWNGRADE
                else -> Action.PENDING_INSTALL
            }
        }
        if (identifier in _pendingUninstallIds) return Action.PENDING_UNINSTALL
        if (installed && compare == 0) return Action.UNINSTALL
        if (installed) return if (compare > 0) Action.UPGRADE else Action.DOWNGRADE
        return Action.INSTALL
    }

    fun remove(identifier: String?) {
        if (identifier == null) return
        _pendingInstalls.remove(identifier)
        _pendingUninstallIds.remove(identifier)
    }

    fun clear() {
        _pendingInstalls.clear()
        _pendingUninstallIds.clear()
    }

    fun hasOperationChanges(): Boolean = _pendingInstalls.isNotEmpty() || _pendingUninstallIds.isNotEmpty()

    private fun sameVersion(entry: T, installedVersion: String?): Boolean =
        !installedVersion.isNullOrBlank() && versionOf(entry) == installedVersion

    private fun identifierOf(entry: T?): String = entry?.let(identifierResolver).orEmpty()

    private fun versionOf(entry: T?): String = entry?.let(versionResolver).orEmpty()
}

object PackReplacementConfirmModel {
    enum class Kind { UPGRADE, DOWNGRADE, REPLACE }

    data class Line(
        val kind: Kind,
        val displayName: String,
        val installedVersion: String,
        val targetVersion: String,
    )

    fun <T> lines(
        entries: Iterable<T>?,
        pendingInstallPredicate: (T) -> Boolean,
        installedVersionResolver: (T) -> String?,
        targetVersionResolver: (T) -> String?,
        displayNameResolver: (T) -> String?,
    ): List<Line> {
        if (entries == null) return emptyList()
        return buildList {
            for (entry in entries) {
                if (entry == null || !pendingInstallPredicate(entry)) continue
                val installed = installedVersionResolver(entry)
                if (installed.isNullOrBlank()) continue
                val target = targetVersionResolver(entry).orEmpty()
                val cmp = DlcPackMetadata.compareVersionStrings(target, installed)
                val kind = when {
                    cmp > 0 -> Kind.UPGRADE
                    cmp < 0 -> Kind.DOWNGRADE
                    else -> Kind.REPLACE
                }
                add(Line(kind, displayNameResolver(entry).orEmpty(), installed, target))
            }
        }
    }

    fun message(lines: List<Line>?, translator: ((String, Array<Any?>) -> String)?): String? {
        if (lines.isNullOrEmpty()) return null
        val rendered = lines.map { line ->
            val key = when (line.kind) {
                Kind.UPGRADE -> "dlc_manager.pack.apply_confirm_upgrade"
                Kind.DOWNGRADE -> "dlc_manager.pack.apply_confirm_downgrade"
                Kind.REPLACE -> "dlc_manager.pack.apply_confirm_replace"
            }
            val args: Array<Any?> = if (line.kind == Kind.REPLACE) {
                arrayOf(line.displayName, line.installedVersion)
            } else {
                arrayOf(line.displayName, line.installedVersion, line.targetVersion)
            }
            translator?.invoke(key, args) ?: key
        }
        return rendered.joinToString("\n").takeIf { it.isNotEmpty() }
    }
}

data class PackRowState(
    val showMoveUp: Boolean,
    val showMoveDown: Boolean,
    val showHomepageHint: Boolean,
    val showIssueAction: Boolean,
    val showSponsorAction: Boolean,
    val canSwitchVersion: Boolean,
    val currentVersion: Boolean,
) {
    companion object {
        fun of(
            rowIndex: Int,
            rowCount: Int,
            versionCount: Int,
            links: Map<String, String>?,
            currentVersion: Boolean,
        ): PackRowState = PackRowState(
            showMoveUp = rowIndex > 0,
            showMoveDown = rowIndex in 0 until (rowCount - 1),
            showHomepageHint = hasLink(links, "homepage"),
            showIssueAction = hasLink(links, "issue"),
            showSponsorAction = hasLink(links, "sponsor"),
            canSwitchVersion = versionCount > 1,
            currentVersion = currentVersion,
        )

        fun hasLink(links: Map<String, String>?, key: String?): Boolean {
            if (links == null || key.isNullOrBlank()) return false
            return !links[key].isNullOrBlank()
        }
    }
}

class PackToggleFlow<G, E>(private val actions: Actions<G, E>) {
    interface Actions<G, E> {
        fun enabled(): Boolean
        fun displayEntry(group: G): E?
        fun disabled()
        fun toggle(group: G, entry: E)
        fun refresh()
    }

    fun toggle(group: G) {
        if (!actions.enabled()) {
            actions.disabled()
            return
        }
        val entry = actions.displayEntry(group) ?: return
        actions.toggle(group, entry)
        actions.refresh()
    }
}

class PackVersionFlow<G, E>(private val actions: Actions<G, E>) {
    interface Actions<G, E> {
        fun groupIdentifier(group: G): String
        fun entryKey(entry: E): String
        fun select(entry: E)
        fun updateGroup(identifier: String, selectedVersionKey: String)
        fun refresh()
    }

    fun select(group: G?, entry: E?) {
        if (group == null || entry == null) return
        actions.select(entry)
        actions.updateGroup(actions.groupIdentifier(group), actions.entryKey(entry))
        actions.refresh()
    }
}

class PackVersionSelectionModel<T>(
    private val selectedVersionByIdentifier: MutableMap<String, String>,
    private val pendingModel: PackPendingActionModel<T>,
    private val identifierResolver: (T) -> String?,
    private val versionKeyResolver: (T) -> String?,
) {
    fun select(entry: T) {
        val identifier = identifierResolver(entry).orEmpty()
        if (identifier.isBlank()) return
        selectedVersionByIdentifier[identifier] = versionKeyResolver(entry).orEmpty()
        pendingModel.remove(identifier)
    }
}
