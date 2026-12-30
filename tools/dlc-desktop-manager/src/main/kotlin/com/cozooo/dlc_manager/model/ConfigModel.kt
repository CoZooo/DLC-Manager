package com.cozooo.dlc_manager.model

import com.cozooo.dclanguage.DcObject
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.core.DlcDcJsonBridge
import com.cozooo.dlc_manager.i18n.I18n
import com.google.gson.JsonObject
import java.util.EnumMap
import java.util.Locale

class ConfigModel(source: ConfigSource = localSource()) {
    enum class Tab(val labelKey: String) {
        PATHS("dlc_manager.config.tab.paths"),
        SERVER("dlc_manager.config.tab.server"),
        UI("dlc_manager.config.tab.ui"),
        MODPACK("dlc_manager.config.tab.modpack"),
        DOWNLOADS("dlc_manager.config.tab.download");

        fun label(): String = I18n.tr(labelKey)
    }

    enum class OptionType {
        STRING,
        INTEGER,
        BOOLEAN,
        CHOICE,
    }

    interface ConfigSource {
        fun get(section: String, key: String, fallback: String): String
        fun set(section: String, key: String, value: String, type: OptionType)
        fun hasSection(section: String): Boolean
        fun isVisible(name: String): Boolean = true
        fun reload()
        fun apply()
        fun snapshot(): JsonObject
    }

    private class DcConfigSource(
        private val loader: () -> DcObject?,
        private val applier: ((DcObject) -> Unit)?,
        private val visibleOption: (String) -> Boolean = { true },
    ) : ConfigSource {
        private var config: DcObject = DcObject()

        init {
            reload()
        }

        override fun get(section: String, key: String, fallback: String): String {
            val obj = DlcDcConfigIO.getObjectIgnoreCase(config, section) ?: return fallback
            val element = DlcDcConfigIO.getIgnoreCase(obj, key) ?: return fallback
            if (element.isNull || !element.isScalar) return fallback
            return element.asString() ?: fallback
        }

        override fun set(section: String, key: String, value: String, type: OptionType) {
            val obj = DlcDcConfigIO.getObjectIgnoreCase(config, section)
                ?: DcObject().also { config.put(section, it) }
            when (type) {
                OptionType.BOOLEAN -> obj.put(key, value.toBoolean())
                OptionType.INTEGER -> obj.put(key, parseInt(value, 0))
                OptionType.CHOICE, OptionType.STRING -> obj.put(key, value)
            }
        }

        override fun hasSection(section: String): Boolean =
            DlcDcConfigIO.getObjectIgnoreCase(config, section) != null

        override fun isVisible(name: String): Boolean = visibleOption(name)

        override fun reload() {
            config = copyDc(loader())
        }

        override fun apply() {
            applier?.invoke(copyDc(config))
        }

        override fun snapshot(): JsonObject = DlcDcJsonBridge.toGsonObject(config)
    }

    class Option(
        private val source: ConfigSource,
        val name: String,
        private val section: String,
        private val key: String,
        val type: OptionType,
        private val labelKey: String,
        private val commentKey: String?,
        private val defaultValue: String,
        val min: Int? = null,
        val max: Int? = null,
        val choiceValues: List<String> = emptyList(),
        private val choiceLabelPrefix: String? = null,
    ) {
        var value: String = defaultValue
            private set

        val booleanValue: Boolean get() = value.toBoolean()
        val integerValue: Int get() = parseInt(value, parseInt(defaultValue, 0))

        fun label(): String = I18n.tr(labelKey)

        fun comment(): String = if (commentKey.isNullOrBlank()) "" else I18n.tr(commentKey)

        fun choiceLabel(rawValue: String?): String {
            if (rawValue == null) return ""
            val prefix = choiceLabelPrefix ?: return rawValue
            val key = prefix + rawValue
            val translated = I18n.tr(key)
            return if (translated == key) rawValue else translated
        }

        fun load() {
            value = normalize(source.get(section, key, defaultValue))
        }

        fun apply() {
            source.set(section, key, normalize(value), type)
            load()
        }

        fun modified(): Boolean =
            normalize(source.get(section, key, defaultValue)) != normalize(value)

        fun isDefaultValue(): Boolean =
            normalize(defaultValue) == normalize(value)

        fun setValueFromString(next: String?): Boolean {
            val normalized = normalize(next)
            val changed = value != normalized
            value = normalized
            return changed
        }

        fun resetToDefault() {
            value = normalize(defaultValue)
        }

        private fun normalize(raw: String?): String {
            val next = raw.orEmpty()
            return when (type) {
                OptionType.BOOLEAN -> next.toBoolean().toString()
                OptionType.INTEGER -> parseInt(next, parseInt(defaultValue, 0))
                    .coerceIn(min ?: Int.MIN_VALUE, max ?: Int.MAX_VALUE)
                    .toString()
                OptionType.CHOICE -> {
                    val normalized = next.trim().lowercase(Locale.ROOT).replace('-', '_').replace(' ', '_')
                    if (normalized in choiceValues) normalized else defaultValue
                }
                OptionType.STRING -> next
            }
        }
    }

    private val source: ConfigSource = source
    private val groups = EnumMap<Tab, List<Option>>(Tab::class.java)
    private val byName = LinkedHashMap<String, Option>()

    init {
        register(
            Tab.PATHS,
            string("dlcRoot", "paths", "dlcRoot", "dlc_manager.config.paths.dlcRoot", "dlc_manager.config.comment.paths.dlcRoot", DlcConfig.DEFAULT_DLC_ROOT),
            string("taczRoot", "paths", "taczRoot", "dlc_manager.config.paths.taczRoot", "dlc_manager.config.comment.paths.taczRoot", DlcConfig.DEFAULT_TACZ_ROOT),
            string("resourcepackRoot", "paths", "resourcepackRoot", "dlc_manager.config.paths.resourcepackRoot", "dlc_manager.config.comment.paths.resourcepackRoot", DlcConfig.DEFAULT_RESOURCEPACK_ROOT),
            string("datapackRoot", "paths", "datapackRoot", "dlc_manager.config.paths.datapackRoot", "dlc_manager.config.comment.paths.datapackRoot", DlcConfig.DEFAULT_DATAPACK_ROOT),
        )

        val serverOptions = buildList {
            add(bool("apiEnabled", "api", "apiEnabled", "dlc_manager.config.ui.apiEnabled", "dlc_manager.config.comment.ui.apiEnabled", DlcConfig.DEFAULT_API_ENABLED))
            add(integer("apiPort", "api", "apiPort", "dlc_manager.config.ui.apiPort", "dlc_manager.config.comment.ui.apiPort", DlcConfig.DEFAULT_API_PORT, 0, 65535))
            add(string("apiToken", "api", "apiToken", "dlc_manager.config.ui.apiToken", "dlc_manager.config.comment.ui.apiToken", DlcConfig.DEFAULT_API_TOKEN))
            if (this@ConfigModel.source.hasSection("server")) {
                add(string("serverPassword", "server", "serverPassword", "dlc_manager.config.ui.serverPassword", "dlc_manager.config.comment.ui.serverPassword", DlcConfig.DEFAULT_SERVER_PASSWORD))
                add(string("rconHost", "server", "rconHost", "dlc_manager.config.ui.rconHost", "dlc_manager.config.comment.ui.rconHost", DlcConfig.DEFAULT_RCON_HOST))
                add(integer("rconPort", "server", "rconPort", "dlc_manager.config.ui.rconPort", "dlc_manager.config.comment.ui.rconPort", DlcConfig.DEFAULT_RCON_PORT, 1, 65535))
                add(string("rconPassword", "server", "rconPassword", "dlc_manager.config.ui.rconPassword", "dlc_manager.config.comment.ui.rconPassword", DlcConfig.DEFAULT_RCON_PASSWORD))
            }
        }
        register(Tab.SERVER, *serverOptions.toTypedArray())

        register(
            Tab.UI,
            bool("isEnableAllButtonShown", "ui", "isEnableAllButtonShown", "dlc_manager.config.ui.isEnableAllButtonShown", "dlc_manager.config.comment.ui.isEnableAllButtonShown", DlcConfig.DEFAULT_ENABLE_ALL_SHOWN),
            bool("isConfigButtonShown", "ui", "isConfigButtonShown", "dlc_manager.config.ui.isConfigButtonShown", "dlc_manager.config.comment.ui.isConfigButtonShown", DlcConfig.DEFAULT_CONFIG_BUTTON_SHOWN),
            bool("isUButtomShown", "ui", "isUButtomShown", "dlc_manager.config.ui.isUButtomShown", "dlc_manager.config.comment.ui.isUButtomShown", DlcConfig.DEFAULT_U_BUTTON_SHOWN),
            bool("isUpdateManagerOn", "ui", "isUpdateManagerOn", "dlc_manager.config.ui.isUpdateManagerOn", "dlc_manager.config.comment.ui.isUpdateManagerOn", DlcConfig.DEFAULT_UPDATE_MANAGER_ON),
            bool("isSelfUpdateAutoCheckOn", "ui", "isSelfUpdateAutoCheckOn", "dlc_manager.config.ui.isSelfUpdateAutoCheckOn", "dlc_manager.config.comment.ui.isSelfUpdateAutoCheckOn", DlcConfig.DEFAULT_SELF_UPDATE_AUTO_CHECK_ON),
            bool("isPresetFuncOn", "ui", "isPresetFuncOn", "dlc_manager.config.ui.isPresetFuncOn", "dlc_manager.config.comment.ui.isPresetFuncOn", DlcConfig.DEFAULT_PRESET_FUNC_ON),
            bool("isPackFuncOn", "ui", "isPackFuncOn", "dlc_manager.config.ui.isPackFuncOn", "dlc_manager.config.comment.ui.isPackFuncOn", DlcConfig.DEFAULT_PACK_FUNC_ON),
            bool("isPButtomShown", "ui", "isPButtomShown", "dlc_manager.config.ui.isPButtomShown", "dlc_manager.config.comment.ui.isPButtomShown", DlcConfig.DEFAULT_P_BUTTON_SHOWN),
            bool("showOnFirstRun", "ui", "showOnFirstRun", "dlc_manager.config.ui.showOnFirstRun", "dlc_manager.config.comment.ui.showOnFirstRun", DlcConfig.DEFAULT_SHOW_ON_FIRST_RUN),
            choice("complementMode", "ui", "complementMode", "dlc_manager.config.ui.complementMode", "dlc_manager.config.comment.ui.complementMode", DlcConfig.DEFAULT_COMPLEMENT_MODE, COMPLEMENT_MODE_VALUES, "dlc_manager.config.ui.complementMode."),
            bool("showDependencyReminder", "ui", "showDependencyReminder", "dlc_manager.config.ui.showDependencyReminder", "dlc_manager.config.comment.ui.showDependencyReminder", DlcConfig.DEFAULT_SHOW_DEPENDENCY_REMINDER),
            integer("waitingTime", "ui", "waitingTime", "dlc_manager.config.ui.waitingTime", "dlc_manager.config.comment.ui.waitingTime", DlcConfig.DEFAULT_ALARM_WAITING_TIME, 0, 10),
            choice("noticeDisplayMode", "ui", "noticeDisplayMode", "dlc_manager.config.ui.noticeDisplayMode", "dlc_manager.config.comment.ui.noticeDisplayMode", DlcConfig.DEFAULT_NOTICE_DISPLAY_MODE, NOTICE_DISPLAY_MODE_VALUES, "dlc_manager.config.ui.noticeDisplayMode."),
            choice("noticeButtonAnchor", "ui", "noticeButtonAnchor", "dlc_manager.config.ui.noticeButtonAnchor", "dlc_manager.config.comment.ui.noticeButtonAnchor", DlcConfig.DEFAULT_NOTICE_BUTTON_ANCHOR, ANCHOR_VALUES, "dlc_manager.config.ui.noticeButtonAnchor."),
            integer("noticeButtonOffsetX", "ui", "noticeButtonOffsetX", "dlc_manager.config.ui.noticeButtonOffsetX", "dlc_manager.config.comment.ui.noticeButtonOffsetX", DlcConfig.DEFAULT_NOTICE_BUTTON_OFFSET_X, -DlcConfig.MAX_NOTICE_OFFSET, DlcConfig.MAX_NOTICE_OFFSET),
            integer("noticeButtonOffsetY", "ui", "noticeButtonOffsetY", "dlc_manager.config.ui.noticeButtonOffsetY", "dlc_manager.config.comment.ui.noticeButtonOffsetY", DlcConfig.DEFAULT_NOTICE_BUTTON_OFFSET_Y, -DlcConfig.MAX_NOTICE_OFFSET, DlcConfig.MAX_NOTICE_OFFSET),
            choice("noticePanelAnchor", "ui", "noticePanelAnchor", "dlc_manager.config.ui.noticePanelAnchor", "dlc_manager.config.comment.ui.noticePanelAnchor", DlcConfig.DEFAULT_NOTICE_PANEL_ANCHOR, ANCHOR_VALUES, "dlc_manager.config.ui.noticePanelAnchor."),
            integer("noticePanelOffsetX", "ui", "noticePanelOffsetX", "dlc_manager.config.ui.noticePanelOffsetX", "dlc_manager.config.comment.ui.noticePanelOffsetX", DlcConfig.DEFAULT_NOTICE_PANEL_OFFSET_X, -DlcConfig.MAX_NOTICE_OFFSET, DlcConfig.MAX_NOTICE_OFFSET),
            integer("noticePanelOffsetY", "ui", "noticePanelOffsetY", "dlc_manager.config.ui.noticePanelOffsetY", "dlc_manager.config.comment.ui.noticePanelOffsetY", DlcConfig.DEFAULT_NOTICE_PANEL_OFFSET_Y, -DlcConfig.MAX_NOTICE_OFFSET, DlcConfig.MAX_NOTICE_OFFSET),
            integer("noticePanelWidth", "ui", "noticePanelWidth", "dlc_manager.config.ui.noticePanelWidth", "dlc_manager.config.comment.ui.noticePanelWidth", DlcConfig.DEFAULT_NOTICE_PANEL_WIDTH, 0, DlcConfig.MAX_NOTICE_PANEL_SIZE),
            integer("noticePanelHeight", "ui", "noticePanelHeight", "dlc_manager.config.ui.noticePanelHeight", "dlc_manager.config.comment.ui.noticePanelHeight", DlcConfig.DEFAULT_NOTICE_PANEL_HEIGHT, 0, DlcConfig.MAX_NOTICE_PANEL_SIZE),
            choice("titleAnchor", "ui", "titleAnchor", "dlc_manager.config.ui.titleAnchor", "dlc_manager.config.comment.ui.titleAnchor", DlcConfig.DEFAULT_TITLE_ANCHOR, TITLE_ANCHOR_VALUES, "dlc_manager.config.ui.titleAnchor."),
            integer("titleOffsetX", "ui", "titleOffsetX", "dlc_manager.config.ui.titleOffsetX", "dlc_manager.config.comment.ui.titleOffsetX", DlcConfig.DEFAULT_TITLE_OFFSET_X, -10000, 10000),
            integer("titleOffsetY", "ui", "titleOffsetY", "dlc_manager.config.ui.titleOffsetY", "dlc_manager.config.comment.ui.titleOffsetY", DlcConfig.DEFAULT_TITLE_OFFSET_Y, -10000, 10000),
            choice("titleUpdateAnchor", "ui", "titleUpdateAnchor", "dlc_manager.config.ui.titleUpdateAnchor", "dlc_manager.config.comment.ui.titleUpdateAnchor", DlcConfig.DEFAULT_TITLE_UPDATE_ANCHOR, ANCHOR_VALUES_WITH_AUTO, "dlc_manager.config.ui.titleUpdateAnchor."),
            integer("titleUpdateOffsetX", "ui", "titleUpdateOffsetX", "dlc_manager.config.ui.titleUpdateOffsetX", "dlc_manager.config.comment.ui.titleUpdateOffsetX", DlcConfig.DEFAULT_TITLE_UPDATE_OFFSET_X, -10000, 10000),
            integer("titleUpdateOffsetY", "ui", "titleUpdateOffsetY", "dlc_manager.config.ui.titleUpdateOffsetY", "dlc_manager.config.comment.ui.titleUpdateOffsetY", DlcConfig.DEFAULT_TITLE_UPDATE_OFFSET_Y, -10000, 10000),
        )

        register(
            Tab.MODPACK,
            string("modpack", "modpack", "modpack", "dlc_manager.config.modpack.modpack", "dlc_manager.config.comment.modpack.modpack", DlcConfig.DEFAULT_MODPACK),
            string("updateGitRepo", "modpack", "updateGitRepo", "dlc_manager.config.modpack.updateGitRepo", "dlc_manager.config.comment.modpack.updateGitRepo", DlcConfig.DEFAULT_UPDATE_GIT_REPO_URL),
            string("updateGitApi", "modpack", "updateGitApi", "dlc_manager.config.modpack.updateGitApi", "dlc_manager.config.comment.modpack.updateGitApi", DlcConfig.DEFAULT_UPDATE_GIT_API),
            string("updateGitApiPath", "modpack", "updateGitApiPath", "dlc_manager.config.modpack.updateGitApiPath", "dlc_manager.config.comment.modpack.updateGitApiPath", DlcConfig.DEFAULT_UPDATE_GIT_API_PATH),
            bool("autoUpdate", "modpack", "autoUpdate", "dlc_manager.config.modpack.autoUpdate", "dlc_manager.config.comment.modpack.autoUpdate", DlcConfig.DEFAULT_MODPACK_AUTO_UPDATE),
            bool("forceUpdate", "modpack", "forceUpdate", "dlc_manager.config.modpack.forceUpdate", "dlc_manager.config.comment.modpack.forceUpdate", DlcConfig.DEFAULT_MODPACK_FORCE_UPDATE),
            string("packUpdateChannel", "modpack", "packUpdateChannel", "dlc_manager.config.modpack.packUpdateChannel", "dlc_manager.config.comment.modpack.packUpdateChannel", DlcConfig.DEFAULT_PACK_UPDATE_CHANNEL),
        )

        register(
            Tab.DOWNLOADS,
            integer("maxConcurrentDownloads", "downloads", "maxConcurrentDownloads", "dlc_manager.config.download.maxConcurrentDownloads", "dlc_manager.config.comment.download.maxConcurrentDownloads", DlcConfig.DEFAULT_MAX_CONCURRENT_DOWNLOADS, 1, 64),
            integer("maxSegmentsPerFile", "downloads", "maxSegmentsPerFile", "dlc_manager.config.download.maxSegmentsPerFile", "dlc_manager.config.comment.download.maxSegmentsPerFile", DlcConfig.DEFAULT_MAX_SEGMENTS_PER_FILE, 1, 64),
            integer("minSegmentMB", "downloads", "minSegmentMB", "dlc_manager.config.download.minSegmentMB", "dlc_manager.config.comment.download.minSegmentMB", DlcConfig.DEFAULT_MIN_SEGMENT_MB, 1, Int.MAX_VALUE),
            integer("maxRetryCount", "downloads", "maxRetryCount", "dlc_manager.config.download.maxRetryCount", "dlc_manager.config.comment.download.maxRetryCount", DlcConfig.DEFAULT_MAX_RETRY, 1, 100),
            integer("connectTimeoutSeconds", "downloads", "connectTimeoutSeconds", "dlc_manager.config.download.connectTimeoutSeconds", "dlc_manager.config.comment.download.connectTimeoutSeconds", DlcConfig.DEFAULT_CONNECT_TIMEOUT_SECONDS, 1, 36000),
            integer("taskTimeoutSeconds", "downloads", "taskTimeoutSeconds", "dlc_manager.config.download.taskTimeoutSeconds", "dlc_manager.config.comment.download.taskTimeoutSeconds", DlcConfig.DEFAULT_TASK_TIMEOUT_SECONDS, 1, 36000),
            choice("downloadMirrorMode", "downloads", "downloadMirrorMode", "dlc_manager.config.download.downloadMirrorMode", "dlc_manager.config.comment.download.downloadMirrorMode", DlcConfig.DEFAULT_DOWNLOAD_MIRROR_MODE, DOWNLOAD_MIRROR_MODE_VALUES, "dlc_manager.config.download.downloadMirrorMode."),
        )

        loadFromConfig()
    }

    fun options(tab: Tab): List<Option> = groups[tab].orEmpty()

    fun find(name: String): Option =
        byName[name] ?: throw IllegalArgumentException("Unknown config option: $name")

    fun snapshot(): JsonObject = source.snapshot()

    fun loadFromConfig() {
        source.reload()
        byName.values.forEach(Option::load)
    }

    fun applyToConfig() {
        byName.values.forEach(Option::apply)
        source.apply()
        loadFromConfig()
    }

    fun modified(): Boolean = byName.values.any(Option::modified)

    private fun register(tab: Tab, vararg options: Option) {
        val visible = options.filter { source.isVisible(it.name) }
        groups[tab] = visible
        visible.forEach { byName[it.name] = it }
    }

    private fun string(name: String, section: String, key: String, labelKey: String, commentKey: String, defaultValue: String) =
        Option(source, name, section, key, OptionType.STRING, labelKey, commentKey, defaultValue)

    private fun bool(name: String, section: String, key: String, labelKey: String, commentKey: String, defaultValue: Boolean) =
        Option(source, name, section, key, OptionType.BOOLEAN, labelKey, commentKey, defaultValue.toString())

    private fun integer(name: String, section: String, key: String, labelKey: String, commentKey: String, defaultValue: Int, min: Int, max: Int) =
        Option(source, name, section, key, OptionType.INTEGER, labelKey, commentKey, defaultValue.toString(), min, max)

    private fun choice(
        name: String,
        section: String,
        key: String,
        labelKey: String,
        commentKey: String,
        defaultValue: String,
        choices: List<String>,
        choiceLabelPrefix: String,
    ) = Option(source, name, section, key, OptionType.CHOICE, labelKey, commentKey, defaultValue, null, null, choices, choiceLabelPrefix)

    companion object {
        private val ANCHOR_VALUES_WITH_AUTO = listOf(
            "auto", "top_left", "top", "top_right", "left", "center", "right", "bottom_left", "bottom", "bottom_right",
        )
        private val TITLE_ANCHOR_VALUES = listOf(
            "auto", DlcConfig.TITLE_ANCHOR_HIDDEN, "top_left", "top", "top_right", "left", "center", "right", "bottom_left", "bottom", "bottom_right",
        )
        private val ANCHOR_VALUES = listOf(
            "top_left", "top", "top_right", "left", "center", "right", "bottom_left", "bottom", "bottom_right",
        )
        private val NOTICE_DISPLAY_MODE_VALUES = listOf(
            "manager_button", "main_menu_button", "main_menu_panel",
        )
        private val COMPLEMENT_MODE_VALUES = listOf(
            DlcConfig.COMPLEMENT_MODE_SEPARATE,
            DlcConfig.COMPLEMENT_MODE_INLINE,
            DlcConfig.COMPLEMENT_MODE_UNIFIED,
        )
        private val DOWNLOAD_MIRROR_MODE_VALUES = listOf(
            DlcConfig.DOWNLOAD_MIRROR_OFFICIAL_ONLY,
            DlcConfig.DOWNLOAD_MIRROR_MIRROR_ONLY,
            DlcConfig.DOWNLOAD_MIRROR_OFFICIAL_FIRST,
            DlcConfig.DOWNLOAD_MIRROR_MIRROR_FIRST,
        )
        private val HIDDEN_SERVER_OPTIONS = setOf("rconHost", "rconPort", "rconPassword")

        fun localSource(): ConfigSource = DcConfigSource(
            loader = DlcConfig::buildSharedConfig,
            applier = { dc ->
                DlcConfig.applySharedConfig(dc)
                DlcConfig.save()
            },
        )

        fun serverSource(config: JsonObject?, onApply: ((JsonObject) -> Unit)?): ConfigSource {
            var current = copyDc(DlcDcJsonBridge.fromGsonObjectOrNull(config))
            return DcConfigSource(
                loader = { current },
                applier = { dc ->
                    current = copyDc(dc)
                    onApply?.invoke(DlcDcJsonBridge.toGsonObject(current))
                },
                visibleOption = { it !in HIDDEN_SERVER_OPTIONS },
            )
        }

        private fun parseInt(value: String?, fallback: Int): Int =
            value?.trim()?.toIntOrNull() ?: fallback

        private fun copyDc(source: DcObject?): DcObject =
            source?.deepCopy() ?: DcObject()
    }
}
