package com.cozooo.dlc_manager.app

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.cozooo.dlc_manager.client.notice.DlcNoticeConfig
import com.cozooo.dlc_manager.client.notice.DlcNoticeRuntime
import com.cozooo.dlc_manager.client.preset.DlcPresetRuntimeState
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcItem
import com.cozooo.dlc_manager.core.DlcRuntimeState
import com.cozooo.dlc_manager.core.DlcStateConfig
import com.cozooo.dlc_manager.author.AuthorToolsController
import com.cozooo.dlc_manager.author.update.AuthorUpdateController
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.local.LocalDlcManagementTab
import com.cozooo.dlc_manager.local.LocalPackTab
import com.cozooo.dlc_manager.local.LocalPresetTab
import com.cozooo.dlc_manager.local.LocalRemoteDownloadTab
import com.cozooo.dlc_manager.local.LocalUpdateTab
import com.cozooo.dlc_manager.model.ConfigModel
import com.cozooo.dlc_manager.model.RequiredInstallation
import com.cozooo.dlc_manager.platform.DesktopPlatformProvider
import com.cozooo.dlc_manager.platform.LauncherLibrary
import com.cozooo.dlc_manager.platform.LauncherLibraryFullException
import com.cozooo.dlc_manager.platform.LauncherSnapshot
import com.cozooo.dlc_manager.platform.NoGameInstancesException
import com.cozooo.dlc_manager.platform.PlatformDesktop
import com.cozooo.dlc_manager.server.ServerConnectionStore
import com.cozooo.dlc_manager.server.ServerConnectionTab
import com.cozooo.dlc_manager.server.ServerDlcManagementTab
import com.cozooo.dlc_manager.server.ServerDownloadTab
import com.cozooo.dlc_manager.server.ServerFileManagerTab
import com.cozooo.dlc_manager.server.ServerPackTab
import com.cozooo.dlc_manager.server.ServerPresetTab
import com.cozooo.dlc_manager.server.ServerSyncTab
import com.cozooo.dlc_manager.server.ServerUpdateTab
import com.cozooo.dlc_manager.theme.applyPalette
import com.cozooo.dlc_manager.ui.components.ModalController
import com.cozooo.dlc_manager.ui.overlays.RequiredInstallerController
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import dev.nucleusframework.application.NucleusWindow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isDirectory

enum class ViewMode { HOME, LOCAL, REMOTE, AUTHOR }

internal fun LauncherSnapshot.applyAppearance() {
    applyPalette(activeTheme, if (originalLayout) "original" else themeStyle)
}

enum class LocalTab(val labelKey: String) {
    DLC("dlc_manager.tab.dlc"),
    REMOTE("dlc_manager.tab.remote"),
    PRESET("dlc_manager.tab.preset"),
    PACK("dlc_manager.tab.pack"),
    UPDATE("dlc_manager.tab.update"),
}

enum class RemoteTab(val labelKey: String) {
    CONNECTION("dlc_manager.tab.connection"),
    DLC("dlc_manager.tab.dlc"),
    DOWNLOAD("dlc_manager.tab.remote"),
    PRESET("dlc_manager.tab.preset"),
    PACK("dlc_manager.tab.pack"),
    UPDATE("dlc_manager.tab.update"),
    FILES("dlc_manager.tab.files"),
    SYNC("dlc_manager.sync.title"),
}

enum class AuthorTab(val labelKey: String) {
    DC_EDITOR("dlc_manager.author.tab.dc_editor"),
    UPDATE_PACK("dlc_manager.author.tab.update_pack"),
}

sealed interface ActiveOverlay {
    data object None : ActiveOverlay
    data object ManagerSettings : ActiveOverlay
    data object Library : ActiveOverlay
    data class PackPage(val page: PackExtension) : ActiveOverlay
    data class Config(
        val model: ConfigModel,
        val descriptionKey: String,
        val saveKey: String,
        val cancelKey: String,
        val onSaved: (ConfigModel) -> Unit,
    ) : ActiveOverlay
    data class Notice(
        val config: DlcNoticeConfig,
        val allowNeverShow: Boolean,
        val onClosed: () -> Unit,
    ) : ActiveOverlay
}

@Stable
class AppController(
    val scope: CoroutineScope,
    val provider: DesktopPlatformProvider = DesktopPlatformProvider(),
    val modalController: ModalController = ModalController(),
    var copyToClipboard: (String) -> Unit = {},
    var windowProvider: () -> NucleusWindow? = { null },
    private val library: LauncherLibrary = LauncherLibrary(),
    initialLibrary: Result<LauncherSnapshot> = runCatching { library.read() },
) {
    var launcher by mutableStateOf(initialLibrary.getOrDefault(LauncherSnapshot()))
        private set
    var choosingDirectory by mutableStateOf(false)
        private set
    internal class ImportSummary(val directories: Set<Path>, val added: Int)
    internal var lastImport by mutableStateOf<ImportSummary?>(null)
        private set
    val requiredInstaller = RequiredInstallerController(scope)

    init {
        DlcPlatformServices.setProvider(provider)
    }

    private val _statusText = MutableStateFlow(I18n.tr("dlc_manager.status.ready"))
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    var currentView by mutableStateOf(ViewMode.HOME)
        private set

    var localTab by mutableStateOf(LocalTab.DLC)
        private set

    var remoteTab by mutableStateOf(RemoteTab.CONNECTION)
        private set

    var authorTab by mutableStateOf(AuthorTab.DC_EDITOR)
        private set

    var localGameDirSelected by mutableStateOf(false)
        private set

    var localGameDirText by mutableStateOf("")
        private set

    var localNoticeVisible by mutableStateOf(false)
        private set

    var activeOverlay by mutableStateOf<ActiveOverlay>(ActiveOverlay.None)

    // External hooks wired in Milestones 4 & 5
    var syncBusyProvider: () -> Boolean = { false }
    var onLanguageChangedHooks: MutableList<(String) -> Unit> = mutableListOf()
    var onStorageContextChanged: () -> Unit = {}
    var onEnsureServerRequired: () -> Unit = {}
    var onCloseCleanup: () -> Unit = {}

    private val localPresetSnapshot = LinkedHashSet<String>()
    private val localPresetOwnedDlcIds = LinkedHashSet<String>()
    private var localPresetSnapshotCaptured = false

    val localDlcTab = LocalDlcManagementTab(
        scope = scope,
        provider = provider,
        modalController = modalController,
        copyToClipboard = { copyToClipboard(it) },
        capturePresetSnapshot = ::captureLocalPresetSnapshot,
        restorePresetSnapshot = ::restoreLocalPresetSnapshot,
        resetPresetSnapshot = ::resetLocalPresetSnapshot,
        applyPresetOwnedDlcOverrides = ::applyLocalPresetOwnedDlcOverrides,
    )

    val localRemoteTab = LocalRemoteDownloadTab(scope)

    val localPresetTab = LocalPresetTab(
        scope = scope,
        modalController = modalController,
        capturePresetSnapshot = ::captureLocalPresetSnapshot,
        snapshotDlcState = ::snapshotLocalDlcEffectiveState,
        syncPresetDlcChanges = ::syncLocalPresetOwnedDlcChanges,
        onGoToLocalDlcTab = { selectLocalTab(LocalTab.DLC, promptIfDirty = false) },
    )

    val localPackTab = LocalPackTab(
        scope = scope,
        provider = provider,
        modalController = modalController,
        windowProvider = { windowProvider() },
        copyToClipboard = { copyToClipboard(it) },
        ensureRequiredResources = ::ensureLocalRequiredResources,
    )

    val localUpdateTab = LocalUpdateTab(
        scope = scope,
        modalController = modalController,
        windowProvider = { windowProvider() },
        ensureRequiredResources = ::ensureLocalRequiredResources,
    )

    val serverStore = ServerConnectionStore(
        scope = scope,
        onGlobalStatus = ::setStatus,
        onConnectedReady = ::ensureServerRequiredResources,
    )
    val serverConnectionTab = ServerConnectionTab(serverStore)
    val serverDlcTab = ServerDlcManagementTab(
        store = serverStore,
        modalController = modalController,
        copyToClipboard = { copyToClipboard(it) },
    )
    val serverDownloadTab = ServerDownloadTab(serverStore)
    val serverPresetTab = ServerPresetTab(
        store = serverStore,
        modalController = modalController,
        dlcTabProvider = { serverDlcTab },
        onGoToServerDlcTab = { selectRemoteTab(RemoteTab.DLC) },
    )
    val serverPackTab = ServerPackTab(
        store = serverStore,
        modalController = modalController,
        ensureServerRequiredResources = ::ensureServerRequiredResources,
    )
    val serverUpdateTab = ServerUpdateTab(
        store = serverStore,
        modalController = modalController,
        ensureServerRequiredResources = ::ensureServerRequiredResources,
    )
    val serverFileManagerTab = ServerFileManagerTab(
        store = serverStore,
        modalController = modalController,
        windowProvider = { windowProvider() },
    )
    val serverSyncTab = ServerSyncTab(
        store = serverStore,
        modalController = modalController,
        gameDirTextProvider = { localGameDirText },
        gameDirSelectedProvider = { localGameDirSelected },
        onChooseGameDir = ::chooseLocalGameDirectory,
        onReadLocalFiles = ::scanLocalFilesFromRemoteWorkspace,
    )

    val authorTools = AuthorToolsController(scope) { windowProvider() }
    internal val authorUpdates = AuthorUpdateController(scope)

    init {
        syncBusyProvider = { serverSyncTab.isBusy }
        onStorageContextChanged = { serverSyncTab.onStorageContextChanged() }
        onEnsureServerRequired = ::ensureServerRequiredResources
        onLanguageChangedHooks.add { serverStore.refreshLanguage() }
        onLanguageChangedHooks.add { authorTools.setLocale(it) }
        onCloseCleanup = {
            serverStore.disconnect()
            authorTools.shutdown()
            authorUpdates.shutdown()
        }
        if (initialLibrary.isFailure) {
            libraryError()
        }
        refreshStatusForCurrentView()
    }

    fun setStatus(text: String) {
        _statusText.value = text
    }

    fun syncBusy(): Boolean {
        if (!syncBusyProvider()) return false
        setStatus(I18n.tr("dlc_manager.sync.busy"))
        return true
    }

    fun showHome() {
        if (syncBusy()) return
        launcher = library.refreshSelected(launcher)
        returnToHome()
    }

    private fun returnToHome() {
        currentView = ViewMode.HOME
        refreshStatusForCurrentView()
    }

    val showingLauncherHome: Boolean
        get() = currentView == ViewMode.HOME && !launcher.originalLayout

    fun switchManagerLayout() {
        if (!workspaceNavigationAllowed || syncBusy()) return
        val original = !launcher.originalLayout
        runCatching { library.setOriginalLayout(original) }
            .onFailure { libraryError(); return }
        launcher = launcher.copy(originalLayout = original)
        launcher.applyAppearance()
        returnToHome()
    }

    private fun libraryError(message: String = "library_error") {
        modalController.alert(I18n.tr("dlc_manager.launcher.library"), I18n.tr("dlc_manager.launcher.$message"))
    }

    private fun canChangePack(): Boolean {
        if (syncBusy() || requiredInstaller.isBlocking) return false
        if (!localGameDirSelected) return true
        if (localDlcTab.shellState.busy || localRemoteTab.isBusy || localPackTab.busy || localUpdateTab.busy) {
            libraryError("busy")
            return false
        }
        if (localDlcTab.hasPendingChanges() || localPresetTab.hasPendingChanges() || localPackTab.hasPendingChanges()) {
            libraryError("pending")
            return false
        }
        return true
    }

    fun openLibrary() {
        if (syncBusy()) return
        refreshLibrary()
        activeOverlay = ActiveOverlay.Library
    }

    private fun refreshLibrary() {
        runCatching { library.read() }.onSuccess { launcher = it }.onFailure { libraryError() }
    }

    fun acceptGameLaunch(path: Path) {
        if (!workspaceNavigationAllowed || !canChangePack() || !isGameDirectory(path)) return
        launcher = runCatching { library.selectGameInstance(path) }.getOrElse { libraryError(); return }
        returnToHome()
    }

    fun selectPack(path: Path): Boolean {
        if (path != launcher.selected?.path && !canChangePack()) return false
        if (!isGameDirectory(path)) {
            modalController.alert(
                I18n.tr("dlc_manager.local.invalid_game_dir_title"),
                I18n.tr("dlc_manager.local.invalid_game_dir", path),
            )
            return false
        }
        launcher = runCatching { library.select(path) }.getOrElse { libraryError(); return false }
        finishDirectorySelection(path)
        return true
    }

    fun removePack(path: Path) {
        if (path == launcher.selected?.path && !canChangePack()) return
        launcher = runCatching { library.remove(path) }.getOrElse { libraryError(); return }
        if (localGameDirText == path.toString()) {
            localGameDirSelected = false
            localGameDirText = ""
            onStorageContextChanged()
        }
    }

    fun openPackPage(page: PackExtension) {
        if (!workspaceNavigationAllowed || !showingLauncherHome || syncBusy()) return
        if (pluginKey(page.instance, page.plugin?.id ?: "@home") in launcher.disabledPlugins) return
        if (launcher.selected?.path == page.instance) activeOverlay = ActiveOverlay.PackPage(page)
    }

    internal fun setPluginEnabled(key: String, enabled: Boolean) {
        runCatching { library.setPluginEnabled(key, enabled) }
            .onSuccess { launcher = launcher.copy(disabledPlugins = it) }
            .onFailure { libraryError() }
    }

    internal fun requestPageAction(page: PackExtension, action: PackAction) {
        val plugin = page.plugin ?: return
        if ((activeOverlay as? ActiveOverlay.PackPage)?.page !== page ||
            launcher.selected?.path != page.instance || "navigate" !in plugin.capabilities ||
            pluginKey(page.instance, plugin.id) in launcher.disabledPlugins) return
        dismissOverlay()
        modalController.confirm(
            I18n.tr("dlc_manager.launcher.plugins"),
            I18n.tr("dlc_manager.launcher.plugin_request", plugin.name, I18n.tr(action.labelKey())),
            richText = false,
        ) {
            if (launcher.selected?.path == page.instance && showingLauncherHome &&
                pluginKey(page.instance, plugin.id) !in launcher.disabledPlugins) openDestination(action)
        }
    }

    internal fun openDestination(action: PackAction) {
        when (action) {
            PackAction.LOCAL -> openLocal()
            PackAction.REMOTE -> showRemoteWorkspace()
            PackAction.PRESETS -> openLocal(LocalTab.PRESET)
            PackAction.PACKS -> openLocal(LocalTab.PACK)
            PackAction.UPDATES -> openLocal(LocalTab.UPDATE)
            PackAction.DOWNLOADS -> openLocal(LocalTab.REMOTE)
            PackAction.CONFIG -> openLauncherConfig()
            PackAction.NOTICE -> openLauncherNotice()
            else -> return
        }
    }

    fun setAppearance(
        theme: String = launcher.activeTheme,
        style: String = launcher.themeStyle,
        backdrop: String = launcher.backdropMode,
    ) {
        runCatching { library.setAppearance(theme, style, backdrop, launcher.originalLayout) }
            .onSuccess {
                launcher = launcher.copy(
                    theme = if (launcher.originalLayout) launcher.theme else theme,
                    originalTheme = if (launcher.originalLayout) theme else launcher.originalTheme,
                    themeStyle = style,
                    backdropMode = backdrop,
                )
                launcher.applyAppearance()
            }
            .onFailure { libraryError() }
    }

    fun setAuthorShortcut(enabled: Boolean) {
        runCatching { library.setAuthorShortcut(enabled) }
            .onSuccess {
                launcher = launcher.copy(authorShortcutEnabled = enabled)
            }
            .onFailure { libraryError() }
    }

    val workspaceNavigationAllowed: Boolean
        get() = !choosingDirectory && !authorUpdates.writing && activeOverlay == ActiveOverlay.None &&
            !modalController.isVisibleOrAnimating && !requiredInstaller.isBlocking

    val canUseAuthorShortcut: Boolean
        get() = showingLauncherHome && launcher.authorShortcutEnabled && workspaceNavigationAllowed

    fun openAuthorShortcut() {
        if (canUseAuthorShortcut) showAuthorWorkspace()
    }

    // Browsing the launcher must not run the manager's config migrations or installers.
    private fun prepareSelected(): Boolean {
        if (syncBusy() || requiredInstaller.isBlocking) return false
        val path = launcher.selected?.path
        if (path == null || !isGameDirectory(path)) {
            openLibrary()
            return false
        }
        if (localGameDirSelected && provider.gameDir() == path) return true
        if (!canChangePack()) return false
        loadGameDirectory(path, checkRequired = false)
        return true
    }

    fun openLauncherNotice() {
        if (!prepareSelected()) return
        forceShowLocalNotice()
        if (activeOverlay == ActiveOverlay.None) {
            modalController.alert(I18n.tr("dlc_manager.notice"), I18n.tr("dlc_manager.launcher.no_notice"))
        }
    }

    fun openLauncherConfig() {
        if (prepareSelected()) openLocalConfigOverlay()
    }

    fun openLocal(tab: LocalTab = LocalTab.DLC) {
        if (!prepareSelected()) return
        currentView = ViewMode.LOCAL
        refreshStatusForCurrentView()
        selectLocalTab(tab)
        ensureLocalRequiredResources()
        tryShowManagerNotice()
    }

    // Original local mode and remote mode can both start without a selected game directory.
    private fun prepareOptionalDirectory(): Boolean {
        if (syncBusy() || requiredInstaller.isBlocking) return false
        if (isGameDirectory(launcher.selected?.path)) return prepareSelected()
        if (!localGameDirSelected) return true
        if (!canChangePack()) return false
        localGameDirSelected = false
        localGameDirText = ""
        onStorageContextChanged()
        return true
    }

    fun showLocalWorkspace() {
        if (!prepareOptionalDirectory()) return
        currentView = ViewMode.LOCAL
        refreshStatusForCurrentView()
        notifyLocalTabSelected(localTab)
        ensureLocalRequiredResources()
        tryShowManagerNotice()
    }

    fun showRemoteWorkspace() {
        if (!prepareOptionalDirectory()) return
        currentView = ViewMode.REMOTE
        refreshStatusForCurrentView()
        notifyRemoteTabSelected(remoteTab)
        onEnsureServerRequired()
    }

    fun selectRemoteTab(target: RemoteTab) {
        remoteTab = target
        notifyRemoteTabSelected(target)
    }

    fun selectAuthorTab(target: AuthorTab) {
        if (authorUpdates.writing) return
        authorTab = target
    }

    private fun notifyRemoteTabSelected(tab: RemoteTab) {
        when (tab) {
            RemoteTab.CONNECTION -> Unit
            RemoteTab.DLC -> serverDlcTab.onTabSelected()
            RemoteTab.DOWNLOAD -> serverDownloadTab.onTabSelected()
            RemoteTab.PRESET -> serverPresetTab.onTabSelected()
            RemoteTab.PACK -> serverPackTab.onTabSelected()
            RemoteTab.UPDATE -> serverUpdateTab.onTabSelected()
            RemoteTab.FILES -> serverFileManagerTab.onTabSelected()
            RemoteTab.SYNC -> serverSyncTab.onTabSelected()
        }
    }

    fun ensureServerRequiredResources() {
        if (!serverStore.isConnected) return
        val entry = serverStore.currentEntry() ?: return
        val key = "remote:${entry.host}:${entry.port}"
        requiredInstaller.ensure(
            key = key,
            install = { serverStore.installRequiredResources() },
            onReady = {
                if (currentView == ViewMode.REMOTE) {
                    notifyRemoteTabSelected(remoteTab)
                }
            },
        )
    }

    fun showServerConfigOverlay() {
        if (!serverStore.isConnected) {
            setStatus(I18n.tr("dlc_manager.server.not_connected"))
            return
        }
        setStatus(I18n.tr("dlc_manager.config.loading"))
        serverStore.runAsync(
            action = { serverStore.configGet(it) },
            onSuccess = { response ->
                val config = response.get("config")?.takeIf { it.isJsonObject }?.asJsonObject
                if (config == null) {
                    setStatus(I18n.tr("dlc_manager.config.load_missing_config"))
                    return@runAsync
                }
                val model = ConfigModel(
                    ConfigModel.serverSource(config) { next ->
                        setStatus(I18n.tr("dlc_manager.config.saving"))
                        serverStore.runAsync(
                            action = { serverStore.configSet(it, next) },
                            onSuccess = {
                                setStatus(I18n.tr("dlc_manager.config.saved"))
                                ensureServerRequiredResources()
                            },
                            onError = { err ->
                                setStatus(I18n.tr("dlc_manager.status.failed", ServerConnectionStore.safeMessage(err)))
                            },
                        )
                    },
                )
                activeOverlay = ActiveOverlay.Config(
                    model = model,
                    descriptionKey = "dlc_manager.config.server_desc",
                    saveKey = "dlc_manager.config.save",
                    cancelKey = "dlc_manager.config.cancel",
                    onSaved = {},
                )
            },
            onError = { err ->
                setStatus(I18n.tr("dlc_manager.config.load_failed", ServerConnectionStore.safeMessage(err)))
            },
        )
    }

    fun showServerNoticeOverlay() {
        if (!serverStore.isConnected) {
            setStatus(I18n.tr("dlc_manager.server.not_connected"))
            return
        }
        setStatus(I18n.tr("dlc_manager.notice.loading"))
        serverStore.runAsync(
            action = { serverStore.downloadNoticeTemp(it) },
            onSuccess = { tempPath ->
                val config = DlcNoticeConfig.load(tempPath)
                if (!config.isNoticeEnabled()) {
                    runCatching { Files.deleteIfExists(tempPath) }
                    setStatus(I18n.tr("dlc_manager.notice.unavailable"))
                    return@runAsync
                }
                activeOverlay = ActiveOverlay.Notice(
                    config = config,
                    allowNeverShow = false,
                    onClosed = { runCatching { Files.deleteIfExists(tempPath) } },
                )
            },
            onError = { err ->
                setStatus(I18n.tr("dlc_manager.status.failed", ServerConnectionStore.safeMessage(err)))
            },
        )
    }

    fun showAuthorWorkspace() {
        if (syncBusy()) return
        currentView = ViewMode.AUTHOR
        refreshStatusForCurrentView()
    }

    fun selectLocalTab(target: LocalTab, promptIfDirty: Boolean = true) {
        val current = localTab
        if (current == target) {
            notifyLocalTabSelected(target)
            return
        }
        if (promptIfDirty && localTabHasPendingChanges(current)) {
            modalController.confirm(
                title = I18n.tr("dlc_manager.pending.unapplied_title"),
                message = I18n.tr("dlc_manager.pending.unapplied_message"),
                confirmText = I18n.tr("dlc_manager.local.apply_changes"),
                cancelText = I18n.tr("dlc_manager.local.cancel_changes"),
                richText = false,
                onCancel = {
                    cancelPendingLocalTab(current)
                    localTab = target
                    notifyLocalTabSelected(target)
                },
                onConfirm = {
                    applyPendingLocalTab(current)
                    localTab = target
                    notifyLocalTabSelected(target)
                },
            )
            return
        }
        localTab = target
        notifyLocalTabSelected(target)
    }

    fun chooseLocalGameDirectory() {
        scope.launch { acceptDirectory() }
    }

    fun importPath(input: String) {
        val path = runCatching { Path.of(input.trim().removeSurrounding("\"")) }.getOrNull()
        if (path == null || !path.isAbsolute) {
            libraryError("invalid_path")
            return
        }
        scope.launch { acceptDirectory(path) }
    }

    suspend fun acceptDirectory(gameDir: Path? = null) {
        if (currentView == ViewMode.AUTHOR || choosingDirectory || !canChangePack() || modalController.isShowing ||
            activeOverlay !in listOf(ActiveOverlay.None, ActiveOverlay.Library)) return
        choosingDirectory = true
        try {
            val path = gameDir ?: PlatformDesktop.pickDirectory(
                window = windowProvider(),
                title = I18n.tr("dlc_manager.local.choose_game_dir_title"),
                initialDirectory = launcher.selected?.path?.takeIf { it.isDirectory() }
                    ?: provider.gameDir().takeIf { it.isDirectory() },
                onFailure = { libraryError("picker_error") },
            ) ?: return
            val result = withContext(Dispatchers.IO) {
                runCatching { library.importDirectory(path.toAbsolutePath().normalize()) }
            }.getOrElse { error ->
                when (error) {
                    is NoGameInstancesException -> libraryError("no_instances")
                    is LauncherLibraryFullException -> modalController.alert(
                        I18n.tr("dlc_manager.launcher.library"),
                        I18n.tr("dlc_manager.launcher.library_full", error.limit),
                    )
                    else -> libraryError()
                }
                return
            }
            val previous = launcher.packs.mapTo(hashSetOf()) { it.path }
            launcher = result.snapshot
            if (result.isContainer) {
                val directories = result.instances.toSet()
                lastImport = ImportSummary(directories, directories.count { it !in previous })
                activeOverlay = ActiveOverlay.Library
            } else {
                finishDirectorySelection(result.instances.single())
            }
        } finally {
            choosingDirectory = false
        }
    }

    private fun finishDirectorySelection(normalized: Path) {
        if (activeOverlay == ActiveOverlay.Library) dismissOverlay()
        if ((currentView == ViewMode.LOCAL || currentView == ViewMode.REMOTE) &&
            (!localGameDirSelected || provider.gameDir() != normalized)) {
            loadGameDirectory(normalized, checkRequired = true)
        }
    }

    private fun loadGameDirectory(normalized: Path, checkRequired: Boolean) {
        provider.setGameDir(normalized)
        localGameDirSelected = true
        localGameDirText = normalized.toString()

        DlcConfig.load()
        DlcStateConfig.load()
        DlcRuntimeState.clearOverrides()
        DlcPresetRuntimeState.clearAll()
        onLocalGameDirChanged()
        onStorageContextChanged()
        if (checkRequired) {
            ensureLocalRequiredResources()
        }
    }

    fun onLocalGameDirChanged() {
        clearLocalPresetTracking()
        localDlcTab.onGameDirChanged()
        localRemoteTab.onGameDirChanged()
        localPresetTab.onGameDirChanged()
        localPackTab.onGameDirChanged()
        localUpdateTab.onGameDirChanged()
        updateLocalNoticeButton()
        if (currentView == ViewMode.LOCAL) {
            notifyLocalTabSelected(localTab)
        }
        refreshStatusForCurrentView()
    }

    fun scanLocalFilesFromRemoteWorkspace() {
        if (!localGameDirSelected) {
            refreshStatusForCurrentView()
            return
        }
        localDlcTab.setGameDirSelected(true)
        localDlcTab.scanSelectedGameDir()
        setStatus(I18n.tr("dlc_manager.server.read_local_started"))
    }

    fun openManagerSettings() {
        if (syncBusy()) return
        activeOverlay = ActiveOverlay.ManagerSettings
    }

    fun openLocalConfigOverlay() {
        if (syncBusy()) return
        if (!localGameDirSelected) {
            refreshStatusForCurrentView()
            return
        }
        activeOverlay = ActiveOverlay.Config(
            model = ConfigModel(),
            descriptionKey = "dlc_manager.config.local_desc",
            saveKey = "dlc_manager.config.local_save",
            cancelKey = "dlc_manager.config.local_cancel",
            onSaved = {
                setStatus(I18n.tr("dlc_manager.config.saved_local"))
                onLocalGameDirChanged()
                launcher = library.refreshSelected(launcher)
                updateLocalNoticeButton()
                ensureLocalRequiredResources()
            },
        )
    }

    fun forceShowLocalNotice() {
        if (!localGameDirSelected) {
            refreshStatusForCurrentView()
            return
        }
        DlcNoticeRuntime.forceNoticeConfig()?.let { cfg ->
            activeOverlay = ActiveOverlay.Notice(cfg, allowNeverShow = true, onClosed = {})
        }
    }

    fun tryShowManagerNotice() {
        if (!localGameDirSelected || !DlcConfig.isNoticeDisplayModeManagerButton() || modalController.isShowing || activeOverlay != ActiveOverlay.None) {
            return
        }
        DlcNoticeRuntime.consumeManagerNoticeConfig()?.let { cfg ->
            activeOverlay = ActiveOverlay.Notice(cfg, allowNeverShow = true, onClosed = {})
        }
    }

    fun dismissOverlay() {
        lastImport = null
        activeOverlay = ActiveOverlay.None
    }

    fun notifyLanguageChanged(code: String) {
        onLanguageChangedHooks.forEach { it(code) }
        refreshStatusForCurrentView()
    }

    fun ensureLocalRequiredResources() {
        if (!localGameDirSelected) return
        val gameDir = provider.gameDir()
        requiredInstaller.ensure(
            key = "local:$gameDir",
            install = { RequiredInstallation.installLocal(gameDir) },
            onReady = {
                if (currentView == ViewMode.LOCAL) {
                    notifyLocalTabSelected(localTab)
                    tryShowManagerNotice()
                }
            },
        )
    }

    fun refreshStatusForCurrentView() {
        _statusText.value = if (currentView == ViewMode.LOCAL && !localGameDirSelected) {
            I18n.tr("dlc_manager.status.select_game_dir")
        } else {
            I18n.tr("dlc_manager.status.ready")
        }
    }

    fun shutdown() {
        onCloseCleanup()
    }

    // Preset snapshot tracking
    fun captureLocalPresetSnapshot() {
        if (localPresetSnapshotCaptured || !DlcConfig.isPresetFuncOn()) return
        localPresetSnapshot.clear()
        localPresetSnapshot.addAll(DlcPresetRuntimeState.getEnabledPresetIds())
        localPresetSnapshotCaptured = true
    }

    fun restoreLocalPresetSnapshot() {
        if (!DlcConfig.isPresetFuncOn()) return
        if (!localPresetSnapshotCaptured) captureLocalPresetSnapshot()
        DlcPresetRuntimeState.restoreEnabledPresets(localPresetSnapshot)
        localPresetOwnedDlcIds.clear()
    }

    fun resetLocalPresetSnapshot() {
        localPresetSnapshot.clear()
        localPresetSnapshotCaptured = false
    }

    fun clearLocalPresetTracking() {
        resetLocalPresetSnapshot()
        localPresetOwnedDlcIds.clear()
    }

    fun snapshotLocalDlcEffectiveState(): Map<String, Boolean> = buildMap {
        currentLocalDlcItems().forEach { item ->
            val id = item.getId()?.takeIf { it.isNotBlank() } ?: return@forEach
            put(id, DlcRuntimeState.getOverride(id) ?: item.isEnabled())
        }
    }

    fun syncLocalPresetOwnedDlcChanges(beforeState: Map<String, Boolean>): Boolean {
        val desiredIdentifiers = currentLocalPresetDesiredDlcIdentifiers()
        currentLocalDlcItems().forEach { item ->
            val id = item.getId()?.takeIf { it.isNotBlank() } ?: return@forEach
            DlcRuntimeState.getOverride(id)?.let { item.setEnabled(it) }
            val before = beforeState[id] ?: item.isEnabled()
            if (!before && item.isEnabled() && item.getIdentifier() in desiredIdentifiers) {
                localPresetOwnedDlcIds.add(id)
            }
        }
        applyLocalPresetOwnedDlcOverrides()
        return currentLocalDlcItems().any { DlcRuntimeState.isBaselineDifferent(it.getId(), it.isEnabled()) }
    }

    fun applyLocalPresetOwnedDlcOverrides() {
        if (localPresetOwnedDlcIds.isEmpty()) return
        val desired = currentLocalPresetDesiredDlcIdentifiers()
        val items = currentLocalDlcItems()
        items.forEach { item ->
            val id = item.getId()?.takeIf { it.isNotBlank() } ?: return@forEach
            if (id in localPresetOwnedDlcIds && item.getIdentifier() !in desired) {
                DlcRuntimeState.setOverride(id, false)
                item.setEnabled(false)
            }
        }
        val byId = items.associateBy { it.getId() }
        localPresetOwnedDlcIds.retainAll { id ->
            val item = byId[id]
            item != null && item.getIdentifier() in desired
        }
    }

    internal fun rememberOwnedDlcForTest(id: String) {
        if (id.isNotBlank()) localPresetOwnedDlcIds.add(id)
    }

    internal fun hasOwnedDlcForTest(id: String): Boolean = id in localPresetOwnedDlcIds

    private fun currentLocalPresetDesiredDlcIdentifiers(): Set<String> = buildSet {
        DlcPresetRuntimeState.getEnabledPresetIds().forEach { presetId ->
            addAll(DlcPresetRuntimeState.resolveEffectiveEnableIdentifiers(presetId))
        }
    }

    private fun currentLocalDlcItems(): List<DlcItem> {
        val local = localDlcTab.currentItemsSnapshot()
        return local.ifEmpty { DlcRuntimeState.getIndexedItems().toList() }
    }

    private fun updateLocalNoticeButton() {
        localNoticeVisible = localGameDirSelected &&
            DlcConfig.isNoticeDisplayModeManagerButton() &&
            DlcNoticeRuntime.isNoticeEnabled()
    }

    private fun notifyLocalTabSelected(tab: LocalTab) {
        if (!localGameDirSelected) return
        when (tab) {
            LocalTab.DLC -> localDlcTab.onTabSelected()
            LocalTab.REMOTE -> localRemoteTab.onTabSelected()
            LocalTab.PRESET -> localPresetTab.onTabSelected()
            LocalTab.PACK -> localPackTab.onTabSelected()
            LocalTab.UPDATE -> localUpdateTab.onTabSelected()
        }
    }

    private fun localTabHasPendingChanges(tab: LocalTab): Boolean = when (tab) {
        LocalTab.DLC -> localDlcTab.hasPendingChanges()
        LocalTab.PRESET -> localPresetTab.hasPendingChanges()
        else -> false
    }

    private fun applyPendingLocalTab(tab: LocalTab) = when (tab) {
        LocalTab.DLC -> localDlcTab.applyPendingChanges()
        LocalTab.PRESET -> localPresetTab.applyPendingChanges()
        else -> Unit
    }

    private fun cancelPendingLocalTab(tab: LocalTab) = when (tab) {
        LocalTab.DLC -> localDlcTab.cancelPendingChanges()
        LocalTab.PRESET -> localPresetTab.cancelPendingChanges()
        else -> Unit
    }

    companion object {
        fun isGameDirectory(path: Path?): Boolean = LauncherLibrary.isGameDirectory(path)
    }
}
