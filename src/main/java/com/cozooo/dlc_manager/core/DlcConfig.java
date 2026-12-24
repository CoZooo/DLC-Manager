package com.cozooo.dlc_manager.core;

import com.cozooo.dclanguage.DcBoolean;
import com.cozooo.dclanguage.DcNumber;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dclanguage.DcString;
import com.cozooo.dclanguage.DcValue;
import com.cozooo.dlc_manager.platform.DlcPlatformServices;
import com.cozooo.dlc_manager.platform.PlatformServices;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
public class DlcConfig {
    public static final String MOD_ID = "dlc_manager";
    private static final String CONFIG_DIR = "dlc_manager";
    private static final String CONFIG_NAME = "config";
    private static final String CONFIG_SERVER_NAME = "config-server";

    public static final String DEFAULT_DLC_ROOT = "DLC";
    public static final String DEFAULT_TACZ_ROOT = "tacz";
    public static final String DEFAULT_RESOURCEPACK_ROOT = "resourcepacks";
    public static final String DEFAULT_DATAPACK_ROOT = "datapacks";
    public static final boolean DEFAULT_ENABLE_ALL_SHOWN = true;
    public static final boolean DEFAULT_CONFIG_BUTTON_SHOWN = false;
    public static final boolean DEFAULT_U_BUTTON_SHOWN = true;
    public static final boolean DEFAULT_UPDATE_MANAGER_ON = true;
    public static final boolean DEFAULT_SELF_UPDATE_AUTO_CHECK_ON = false;
    public static final boolean DEFAULT_PRESET_FUNC_ON = true;
    public static final boolean DEFAULT_PACK_FUNC_ON = true;
    public static final boolean DEFAULT_P_BUTTON_SHOWN = true;
    public static final boolean DEFAULT_SHOW_ON_FIRST_RUN = false;
    public static final boolean DEFAULT_SHOW_DEPENDENCY_REMINDER = false;
    public static final int DEFAULT_ALARM_WAITING_TIME = 0;
    public static final String DEFAULT_SERVER_PASSWORD = "";
    public static final boolean DEFAULT_API_ENABLED = false;
    public static final int DEFAULT_API_PORT = 10086;
    public static final String DEFAULT_API_TOKEN = "";
    public static final String DEFAULT_RCON_HOST = "";
    public static final int DEFAULT_RCON_PORT = 25575;
    public static final String DEFAULT_RCON_PASSWORD = "";
    public static final String DEFAULT_TITLE_ANCHOR = "auto";
    public static final String TITLE_ANCHOR_HIDDEN = "hidden";
    public static final int DEFAULT_TITLE_OFFSET_X = 0;
    public static final int DEFAULT_TITLE_OFFSET_Y = 0;
    public static final String DEFAULT_TITLE_UPDATE_ANCHOR = "auto";
    public static final int DEFAULT_TITLE_UPDATE_OFFSET_X = 0;
    public static final int DEFAULT_TITLE_UPDATE_OFFSET_Y = 0;
    public static final String COMPLEMENT_MODE_SEPARATE = "separate";
    public static final String COMPLEMENT_MODE_INLINE = "inline";
    public static final String COMPLEMENT_MODE_UNIFIED = "unified";
    public static final String DEFAULT_COMPLEMENT_MODE = COMPLEMENT_MODE_SEPARATE;
    public static final String DEFAULT_NOTICE_DISPLAY_MODE = "manager_button";
    public static final String DEFAULT_NOTICE_BUTTON_ANCHOR = "bottom_right";
    public static final int DEFAULT_NOTICE_BUTTON_OFFSET_X = 0;
    public static final int DEFAULT_NOTICE_BUTTON_OFFSET_Y = 0;
    public static final String DEFAULT_NOTICE_PANEL_ANCHOR = "top_left";
    public static final int DEFAULT_NOTICE_PANEL_OFFSET_X = 0;
    public static final int DEFAULT_NOTICE_PANEL_OFFSET_Y = 0;
    public static final int DEFAULT_NOTICE_PANEL_WIDTH = 0;
    public static final int DEFAULT_NOTICE_PANEL_HEIGHT = 0;
    public static final int MAX_NOTICE_OFFSET = 1000;
    public static final int MAX_NOTICE_PANEL_SIZE = 1000;
    public static final int DEFAULT_MAX_CONCURRENT_DOWNLOADS = 5;
    public static final int DEFAULT_MAX_SEGMENTS_PER_FILE = 4;
    public static final int DEFAULT_MIN_SEGMENT_MB = 20;
    public static final int DEFAULT_MAX_RETRY = 2;
    public static final int DEFAULT_CONNECT_TIMEOUT_SECONDS = 5;
    public static final int DEFAULT_TASK_TIMEOUT_SECONDS = 60;
    public static final String DOWNLOAD_MIRROR_OFFICIAL_ONLY = "official_only";
    public static final String DOWNLOAD_MIRROR_MIRROR_ONLY = "mirror_only";
    public static final String DOWNLOAD_MIRROR_OFFICIAL_FIRST = "official_first";
    public static final String DOWNLOAD_MIRROR_MIRROR_FIRST = "mirror_first";
    public static final String DEFAULT_DOWNLOAD_MIRROR_MODE = DOWNLOAD_MIRROR_OFFICIAL_ONLY;
    public static final String DEFAULT_MODPACK = "";
    public static final String DEFAULT_MODPACK_URL = "";
    public static final String DEFAULT_UPDATE_GIT_REPO_URL = "";
    public static final boolean DEFAULT_MODPACK_AUTO_UPDATE = false;
    public static final boolean DEFAULT_MODPACK_FORCE_UPDATE = false;
    public static final String DEFAULT_PACK_UPDATE_CHANNEL = "all";

    private static String dlcRoot = DEFAULT_DLC_ROOT;
    private static String taczRoot = DEFAULT_TACZ_ROOT;
    private static String resourcepackRoot = DEFAULT_RESOURCEPACK_ROOT;
    private static String datapackRoot = DEFAULT_DATAPACK_ROOT;

    private static boolean enableAllButtonShown = DEFAULT_ENABLE_ALL_SHOWN;
    private static boolean configButtonShown = DEFAULT_CONFIG_BUTTON_SHOWN;
    private static boolean uButtonShown = DEFAULT_U_BUTTON_SHOWN;
    private static boolean updateManagerOn = DEFAULT_UPDATE_MANAGER_ON;
    private static boolean selfUpdateAutoCheckOn = DEFAULT_SELF_UPDATE_AUTO_CHECK_ON;
    private static boolean presetFuncOn = DEFAULT_PRESET_FUNC_ON;
    private static boolean packFuncOn = DEFAULT_PACK_FUNC_ON;
    private static boolean pButtonShown = DEFAULT_P_BUTTON_SHOWN;
    private static boolean showOnFirstRun = DEFAULT_SHOW_ON_FIRST_RUN;
    private static boolean showDependencyReminder = DEFAULT_SHOW_DEPENDENCY_REMINDER;
    private static int alarmWaitingTime = DEFAULT_ALARM_WAITING_TIME;
    private static String serverPassword = DEFAULT_SERVER_PASSWORD;
    private static boolean apiEnabled = DEFAULT_API_ENABLED;
    private static int apiPort = DEFAULT_API_PORT;
    private static String apiToken = DEFAULT_API_TOKEN;
    private static String serverRconHost = DEFAULT_RCON_HOST;
    private static int serverRconPort = DEFAULT_RCON_PORT;
    private static String serverRconPassword = DEFAULT_RCON_PASSWORD;
    private static String titleAnchor = DEFAULT_TITLE_ANCHOR;
    private static int titleOffsetX = DEFAULT_TITLE_OFFSET_X;
    private static int titleOffsetY = DEFAULT_TITLE_OFFSET_Y;
    private static String titleUpdateAnchor = DEFAULT_TITLE_UPDATE_ANCHOR;
    private static int titleUpdateOffsetX = DEFAULT_TITLE_UPDATE_OFFSET_X;
    private static int titleUpdateOffsetY = DEFAULT_TITLE_UPDATE_OFFSET_Y;
    private static String complementMode = DEFAULT_COMPLEMENT_MODE;
    private static String noticeDisplayMode = DEFAULT_NOTICE_DISPLAY_MODE;
    private static String noticeButtonAnchor = DEFAULT_NOTICE_BUTTON_ANCHOR;
    private static int noticeButtonOffsetX = DEFAULT_NOTICE_BUTTON_OFFSET_X;
    private static int noticeButtonOffsetY = DEFAULT_NOTICE_BUTTON_OFFSET_Y;
    private static String noticePanelAnchor = DEFAULT_NOTICE_PANEL_ANCHOR;
    private static int noticePanelOffsetX = DEFAULT_NOTICE_PANEL_OFFSET_X;
    private static int noticePanelOffsetY = DEFAULT_NOTICE_PANEL_OFFSET_Y;
    private static int noticePanelWidth = DEFAULT_NOTICE_PANEL_WIDTH;
    private static int noticePanelHeight = DEFAULT_NOTICE_PANEL_HEIGHT;
    private static String modpack = DEFAULT_MODPACK;
    private static String modpackUrlClient = DEFAULT_MODPACK_URL;
    private static String updateGitRepoClient = DEFAULT_UPDATE_GIT_REPO_URL;
    private static boolean modpackAutoUpdate = DEFAULT_MODPACK_AUTO_UPDATE;
    private static boolean modpackForceUpdate = DEFAULT_MODPACK_FORCE_UPDATE;
    private static String packUpdateChannel = DEFAULT_PACK_UPDATE_CHANNEL;
    private static int maxConcurrentDownloads = DEFAULT_MAX_CONCURRENT_DOWNLOADS;
    private static int maxSegmentsPerFile = DEFAULT_MAX_SEGMENTS_PER_FILE;
    private static int minSegmentMb = DEFAULT_MIN_SEGMENT_MB;
    private static int maxRetryCount = DEFAULT_MAX_RETRY;
    private static int connectTimeoutSeconds = DEFAULT_CONNECT_TIMEOUT_SECONDS;
    private static int taskTimeoutSeconds = DEFAULT_TASK_TIMEOUT_SECONDS;
    private static String downloadMirrorMode = DEFAULT_DOWNLOAD_MIRROR_MODE;
    private static volatile boolean loaded = false;

    public static void load() {
        loadClient();
    }

    public static void loadClient() {
        loadClientFromDisk();
        ensureClientConfigFile();
        migrateKnownConfigsToDc();
        loaded = true;
    }

    public static void loadServer() {
        loadServerFromDisk();
        ensureServerConfigFile();
        migrateKnownConfigsToDc();
        loaded = true;
    }

    public static boolean isLoaded() {
        return loaded;
    }

    public static void ensureLoaded() {
        if (loaded) {
            return;
        }
        if (DlcPlatformServices.isDedicatedServer()) {
            loadServer();
        } else {
            loadClient();
        }
    }

    public static void reloadFromDisk(boolean server) {
        if (server) loadServerFromDisk(); else loadClientFromDisk();
    }

    public static void save() {
        saveClient();
    }

    public static void saveClient() {
        saveClientToDisk();
    }

    public static void saveServer() {
        saveServerToDisk();
    }

    public static void saveShared() {
        saveClientToDisk();
    }

    public static DcObject buildServerConfig() {
        DcObject root = new DcObject();
        writeShared(root);
        writeServer(root);
        return root;
    }

    public static DcObject buildSyncConfig(DcObject source) {
        DcObject defaults = new DcObject();
        DcObject paths = new DcObject();
        paths.put("dlcRoot", DEFAULT_DLC_ROOT);
        paths.put("taczRoot", DEFAULT_TACZ_ROOT);
        paths.put("resourcepackRoot", DEFAULT_RESOURCEPACK_ROOT);
        paths.put("datapackRoot", DEFAULT_DATAPACK_ROOT);
        defaults.put("paths", paths);
        DcObject ui = new DcObject();
        ui.put("isEnableAllButtonShown", DEFAULT_ENABLE_ALL_SHOWN);
        ui.put("isUpdateManagerOn", DEFAULT_UPDATE_MANAGER_ON);
        ui.put("isSelfUpdateAutoCheckOn", DEFAULT_SELF_UPDATE_AUTO_CHECK_ON);
        ui.put("isPresetFuncOn", DEFAULT_PRESET_FUNC_ON);
        ui.put("waitingTime", DEFAULT_ALARM_WAITING_TIME);
        defaults.put("ui", ui);
        DcObject downloads = new DcObject();
        downloads.put("maxConcurrentDownloads", DEFAULT_MAX_CONCURRENT_DOWNLOADS);
        downloads.put("maxSegmentsPerFile", DEFAULT_MAX_SEGMENTS_PER_FILE);
        downloads.put("minSegmentMB", DEFAULT_MIN_SEGMENT_MB);
        downloads.put("maxRetryCount", DEFAULT_MAX_RETRY);
        downloads.put("connectTimeoutSeconds", DEFAULT_CONNECT_TIMEOUT_SECONDS);
        downloads.put("taskTimeoutSeconds", DEFAULT_TASK_TIMEOUT_SECONDS);
        downloads.put("downloadMirrorMode", DEFAULT_DOWNLOAD_MIRROR_MODE);
        defaults.put("downloads", downloads);
        DcObject modpack = new DcObject();
        modpack.put("modpack", DEFAULT_MODPACK);
        modpack.put("modpackUrl", DEFAULT_MODPACK_URL);
        modpack.put("updateGitRepo", DEFAULT_UPDATE_GIT_REPO_URL);
        modpack.put("autoUpdate", DEFAULT_MODPACK_AUTO_UPDATE);
        modpack.put("forceUpdate", DEFAULT_MODPACK_FORCE_UPDATE);
        modpack.put("packUpdateChannel", DEFAULT_PACK_UPDATE_CHANNEL);
        defaults.put("modpack", modpack);
        for (var section : defaults.entrySet()) {
            DcObject incoming = DlcDcConfigIO.getObjectIgnoreCase(source, section.getKey());
            DcObject values = section.getValue().asObject();
            for (String key : new java.util.ArrayList<>(values.keySet())) {
                DcValue value = DlcDcConfigIO.getIgnoreCase(incoming, key);
                if (value == null && section.getKey().equals("modpack") && key.equals("updateGitRepo")) value = DlcDcConfigIO.getIgnoreCase(incoming, "updateGithubRepo");
                if (value == null || !value.isScalar()) continue;
                DcValue expected = values.get(key);
                if (expected instanceof DcNumber && value instanceof DcNumber number) values.put(key, number.intValue());
                else if ((expected instanceof DcBoolean && value instanceof DcBoolean)
                    || (expected instanceof DcString && value instanceof DcString)) values.put(key, value.deepCopy());
            }
        }
        return defaults;
    }

    public static DcObject buildSharedConfig() {
        DcObject root = new DcObject();
        writeShared(root);
        return root;
    }

    public static void applyServerConfig(DcObject root) {
        if (root == null) {
            return;
        }
        readSection(root, "server", buildServerReaders());
    }

    public static void applySharedConfig(DcObject root) {
        if (root == null) {
            return;
        }
        readSection(root, "api", buildApiReaders());
        readSection(root, "paths", buildPathReaders());
        readSection(root, "ui", buildUiReaders());
        readSection(root, "downloads", buildDownloadReaders());
        readSection(root, "modpack", buildModpackReaders());
    }

    public static Path getDlcRoot() {
        return getDlcRoots().get(0);
    }

    public static Path getTaczRoot() {
        return getTaczRoots().get(0);
    }

    public static Path getResourcepackRoot() {
        return getResourcepackRoots().get(0);
    }

    public static Path getDatapackRoot() {
        return getDatapackRoots().get(0);
    }

    public static List<Path> getDlcRoots() {
        return resolvePaths(getDlcRootRaw(), DEFAULT_DLC_ROOT);
    }

    public static List<Path> getTaczRoots() {
        return resolvePaths(getTaczRootRaw(), DEFAULT_TACZ_ROOT);
    }

    public static List<Path> getResourcepackRoots() {
        return resolvePaths(getResourcepackRootRaw(), DEFAULT_RESOURCEPACK_ROOT);
    }

    public static List<Path> getDatapackRoots() {
        return resolvePaths(getDatapackRootRaw(), DEFAULT_DATAPACK_ROOT);
    }

    public static String getDlcRootRaw() {
        return stringOrDefault(dlcRoot, DEFAULT_DLC_ROOT);
    }

    public static String getTaczRootRaw() {
        return stringOrDefault(taczRoot, DEFAULT_TACZ_ROOT);
    }

    public static String getResourcepackRootRaw() {
        return stringOrDefault(resourcepackRoot, DEFAULT_RESOURCEPACK_ROOT);
    }

    public static String getDatapackRootRaw() {
        return stringOrDefault(datapackRoot, DEFAULT_DATAPACK_ROOT);
    }

    public static boolean isEnableAllButtonShown() {
        return enableAllButtonShown;
    }

    public static boolean isConfigButtonShown() {
        return configButtonShown;
    }

    public static boolean isUButtomShown() {
        return uButtonShown;
    }

    public static boolean isUpdateManagerOn() {
        return updateManagerOn;
    }

    public static boolean isSelfUpdateAutoCheckOn() {
        return selfUpdateAutoCheckOn;
    }

    public static boolean isPresetFuncOn() {
        return presetFuncOn;
    }

    public static boolean isPackFuncOn() {
        return packFuncOn;
    }

    public static boolean isPButtomShown() {
        return pButtonShown;
    }

    public static boolean isShowOnFirstRun() {
        return showOnFirstRun;
    }

    public static boolean isShowDependencyReminder() {
        return showDependencyReminder;
    }

    public static int getAlarmWaitingTime() {
        return alarmWaitingTime;
    }

    public static boolean isServerSupportOn() {
        return true;
    }

    public static boolean isServerSupportOnServer() {
        return true;
    }

    public static String getServerPassword() {
        return serverPassword;
    }

    public static boolean isApiEnabled() {
        return apiEnabled;
    }

    public static int getApiPort() {
        return apiPort;
    }

    public static String getApiToken() {
        return apiToken;
    }

    public static String getServerRconHost() {
        return serverRconHost;
    }

    public static int getServerRconPort() {
        return serverRconPort;
    }

    public static String getServerRconPassword() {
        return serverRconPassword;
    }

    public static String getTitleAnchor() {
        return titleAnchor;
    }

    public static boolean isTitleAnchorHidden() {
        return titleAnchor != null && TITLE_ANCHOR_HIDDEN.equalsIgnoreCase(titleAnchor.trim());
    }

    public static int getTitleOffsetX() {
        return titleOffsetX;
    }

    public static int getTitleOffsetY() {
        return titleOffsetY;
    }

    public static String getTitleUpdateAnchor() {
        return titleUpdateAnchor;
    }

    public static int getTitleUpdateOffsetX() {
        return titleUpdateOffsetX;
    }

    public static int getTitleUpdateOffsetY() {
        return titleUpdateOffsetY;
    }

    public static String getComplementMode() {
        return complementMode == null || complementMode.isBlank() ? DEFAULT_COMPLEMENT_MODE : complementMode;
    }

    public static boolean isComplementModeSeparate() {
        return COMPLEMENT_MODE_SEPARATE.equalsIgnoreCase(getComplementMode());
    }

    public static boolean isComplementModeInline() {
        return COMPLEMENT_MODE_INLINE.equalsIgnoreCase(getComplementMode());
    }

    public static boolean isComplementModeUnified() {
        return COMPLEMENT_MODE_UNIFIED.equalsIgnoreCase(getComplementMode());
    }

    public static boolean isComplementPageEnabled() {
        return !isComplementModeInline();
    }

    public static boolean isComplementAutoPromptEnabled() {
        return isComplementModeSeparate();
    }

    public static boolean isComplementSkipPersisted() {
        return isComplementModeSeparate();
    }

    public static boolean isComplementInlineListEnabled() {
        return isComplementModeInline() || isComplementModeUnified();
    }

    public static String getNoticeDisplayMode() {
        return noticeDisplayMode == null ? DEFAULT_NOTICE_DISPLAY_MODE : noticeDisplayMode;
    }

    public static boolean isNoticeDisplayModeManagerButton() {
        return "manager_button".equalsIgnoreCase(getNoticeDisplayMode());
    }

    public static boolean isNoticeDisplayModeMainMenuButton() {
        return "main_menu_button".equalsIgnoreCase(getNoticeDisplayMode());
    }

    public static boolean isNoticeDisplayModeMainMenuPanel() {
        return "main_menu_panel".equalsIgnoreCase(getNoticeDisplayMode());
    }

    public static String getNoticeButtonAnchor() {
        return noticeButtonAnchor == null || noticeButtonAnchor.isBlank() ? DEFAULT_NOTICE_BUTTON_ANCHOR : noticeButtonAnchor;
    }

    public static int getNoticeButtonOffsetX() {
        return noticeButtonOffsetX;
    }

    public static int getNoticeButtonOffsetY() {
        return noticeButtonOffsetY;
    }

    public static String getNoticePanelAnchor() {
        return noticePanelAnchor == null || noticePanelAnchor.isBlank() ? DEFAULT_NOTICE_PANEL_ANCHOR : noticePanelAnchor;
    }

    public static int getNoticePanelOffsetX() {
        return noticePanelOffsetX;
    }

    public static int getNoticePanelOffsetY() {
        return noticePanelOffsetY;
    }

    public static int getNoticePanelWidth() {
        return Math.max(0, noticePanelWidth);
    }

    public static int getNoticePanelHeight() {
        return Math.max(0, noticePanelHeight);
    }

    public static String getModpack() {
        return modpack == null ? DEFAULT_MODPACK : modpack;
    }

    public static String getModpackUrl() {
        return modpackUrlClient == null ? DEFAULT_MODPACK_URL : modpackUrlClient;
    }

    public static String getUpdateGitRepoUrl() {
        return updateGitRepoClient == null ? DEFAULT_UPDATE_GIT_REPO_URL : updateGitRepoClient;
    }

    public static String getServerModpackUrl() {
        return getModpackUrl();
    }

    public static String getServerUpdateGitRepoUrl() {
        return getUpdateGitRepoUrl();
    }

    public static boolean isModpackAutoUpdateOn() {
        return modpackAutoUpdate;
    }

    public static boolean isModpackForceUpdateOn() {
        return modpackForceUpdate;
    }

    public static String getPackUpdateChannel() {
        return packUpdateChannel;
    }

    public static int[] computeTitleButtonPosition(int screenWidth, int screenHeight, int buttonWidth, int buttonHeight, int defaultX, int defaultY) {
        return computeAnchoredPosition(getTitleAnchor(), getTitleOffsetX(), getTitleOffsetY(),
            screenWidth, screenHeight, buttonWidth, buttonHeight, defaultX, defaultY);
    }

    public static int[] computeTitleUpdateButtonPosition(int screenWidth, int screenHeight, int buttonWidth, int buttonHeight, int defaultX, int defaultY) {
        return computeAnchoredPosition(getTitleUpdateAnchor(), getTitleUpdateOffsetX(), getTitleUpdateOffsetY(),
            screenWidth, screenHeight, buttonWidth, buttonHeight, defaultX, defaultY);
    }

    public static int[] computeNoticeButtonPosition(int screenWidth, int screenHeight, int buttonWidth, int buttonHeight, int defaultX, int defaultY) {
        return computeAnchoredPosition(getNoticeButtonAnchor(), getNoticeButtonOffsetX(), getNoticeButtonOffsetY(),
            screenWidth, screenHeight, buttonWidth, buttonHeight, defaultX, defaultY);
    }

    public static int[] computeNoticePanelPosition(int screenWidth, int screenHeight, int panelWidth, int panelHeight, int defaultX, int defaultY) {
        return computeAnchoredPosition(getNoticePanelAnchor(), getNoticePanelOffsetX(), getNoticePanelOffsetY(),
            screenWidth, screenHeight, panelWidth, panelHeight, defaultX, defaultY);
    }

    public static boolean isTitleUpdateAnchorAuto() {
        String anchor = getTitleUpdateAnchor();
        return anchor == null || anchor.isBlank() || "auto".equalsIgnoreCase(anchor);
    }

    public static boolean shouldPlaceTitleUpdateButtonLeftOfTitle() {
        if (!isTitleUpdateAnchorAuto()) {
            return false;
        }
        String anchor = getTitleAnchor();
        if (anchor == null) {
            return false;
        }
        String normalized = anchor.trim().toLowerCase(Locale.ROOT);
        return "top_right".equals(normalized)
            || "right".equals(normalized)
            || "bottom_right".equals(normalized);
    }

    private static int[] computeAnchoredPosition(String anchor, int offsetX, int offsetY,
                                                 int screenWidth, int screenHeight,
                                                 int buttonWidth, int buttonHeight,
                                                 int defaultX, int defaultY) {
        if (anchor == null || anchor.isBlank() || "auto".equalsIgnoreCase(anchor)) {
            return new int[] { defaultX + offsetX, defaultY + offsetY };
        }
        String normalized = anchor.trim().toLowerCase(Locale.ROOT).replace(' ', '_');
        int x;
        int y;
        switch (normalized) {
            case "top_left", "topleft", "top-left" -> {
                x = 0;
                y = 0;
            }
            case "top", "top_center", "topcenter" -> {
                x = (screenWidth - buttonWidth) / 2;
                y = 0;
            }
            case "top_right", "topright", "top-right" -> {
                x = screenWidth - buttonWidth;
                y = 0;
            }
            case "left", "center_left", "centerleft" -> {
                x = 0;
                y = (screenHeight - buttonHeight) / 2;
            }
            case "center", "middle" -> {
                x = (screenWidth - buttonWidth) / 2;
                y = (screenHeight - buttonHeight) / 2;
            }
            case "right", "center_right", "centerright" -> {
                x = screenWidth - buttonWidth;
                y = (screenHeight - buttonHeight) / 2;
            }
            case "bottom_left", "bottomleft", "bottom-left" -> {
                x = 0;
                y = screenHeight - buttonHeight;
            }
            case "bottom", "bottom_center", "bottomcenter" -> {
                x = (screenWidth - buttonWidth) / 2;
                y = screenHeight - buttonHeight;
            }
            case "bottom_right", "bottomright", "bottom-right" -> {
                x = screenWidth - buttonWidth;
                y = screenHeight - buttonHeight;
            }
            default -> {
                x = defaultX;
                y = defaultY;
            }
        }
        return new int[] { x + offsetX, y + offsetY };
    }

    public static int getMaxConcurrentDownloads() {
        int value = maxConcurrentDownloads;
        if (value < 1) {
            return DEFAULT_MAX_CONCURRENT_DOWNLOADS;
        }
        return value;
    }

    public static int getMaxSegmentsPerFile() {
        int value = maxSegmentsPerFile;
        if (value < 1) {
            return DEFAULT_MAX_SEGMENTS_PER_FILE;
        }
        return value;
    }

    public static long getMinSegmentBytes() {
        int value = minSegmentMb;
        if (value < 1) {
            value = DEFAULT_MIN_SEGMENT_MB;
        }
        return (long) value * DlcFileSize.MIB;
    }

    public static int getMaxRetryCount() {
        int value = maxRetryCount;
        if (value < 1) {
            return DEFAULT_MAX_RETRY;
        }
        return value;
    }

    public static int getConnectTimeoutMs() {
        int value = connectTimeoutSeconds;
        if (value < 1) {
            value = DEFAULT_CONNECT_TIMEOUT_SECONDS;
        }
        return value * 1000;
    }

    public static int getTaskTimeoutMs() {
        int value = taskTimeoutSeconds;
        if (value < 1) {
            value = DEFAULT_TASK_TIMEOUT_SECONDS;
        }
        return value * 1000;
    }

    public static String getDownloadMirrorMode() {
        return normalizeDownloadMirrorMode(downloadMirrorMode);
    }


    public static void setDlcRoot(String value) {
        if (value != null) {
            dlcRoot = value;
        }
    }

    public static void setTaczRoot(String value) {
        if (value != null) {
            taczRoot = value;
        }
    }

    public static void setResourcepackRoot(String value) {
        if (value != null) {
            resourcepackRoot = value;
        }
    }

    public static void setDatapackRoot(String value) {
        if (value != null) {
            datapackRoot = value;
        }
    }

    public static void setEnableAllButtonShown(boolean value) {
        enableAllButtonShown = value;
    }

    public static void setConfigButtonShown(boolean value) {
        configButtonShown = value;
    }

    public static void setUButtomShown(boolean value) {
        uButtonShown = value;
    }

    public static void setUpdateManagerOn(boolean value) {
        updateManagerOn = value;
    }

    public static void setSelfUpdateAutoCheckOn(boolean value) {
        selfUpdateAutoCheckOn = value;
    }

    public static void setPresetFuncOn(boolean value) {
        presetFuncOn = value;
    }

    public static void setPackFuncOn(boolean value) {
        packFuncOn = value;
    }

    public static void setPButtomShown(boolean value) {
        pButtonShown = value;
    }

    public static void setShowOnFirstRun(boolean value) {
        showOnFirstRun = value;
    }

    public static void setShowDependencyReminder(boolean value) {
        showDependencyReminder = value;
    }

    public static void setAlarmWaitingTime(int value) {
        alarmWaitingTime = clampInt(value, 0, 10, DEFAULT_ALARM_WAITING_TIME);
    }

    public static void setServerSupportOnServer(boolean value) {
    }

    public static void setServerPassword(String value) {
        serverPassword = value == null ? DEFAULT_SERVER_PASSWORD : value;
    }

    public static void setApiEnabled(boolean value) {
        apiEnabled = value;
    }

    public static void setApiPort(int value) {
        apiPort = clampInt(value, 0, 65535, DEFAULT_API_PORT);
    }

    public static void setApiToken(String value) {
        apiToken = value == null ? DEFAULT_API_TOKEN : value;
    }

    public static void setServerRconHost(String value) {
        serverRconHost = value == null ? DEFAULT_RCON_HOST : value;
    }

    public static void setServerRconPort(int value) {
        serverRconPort = clampInt(value, 1, 65535, DEFAULT_RCON_PORT);
    }

    public static void setServerRconPassword(String value) {
        serverRconPassword = value == null ? DEFAULT_RCON_PASSWORD : value;
    }

    public static void setTitleAnchor(String value) {
        titleAnchor = value == null ? DEFAULT_TITLE_ANCHOR : value;
    }

    public static void setTitleOffsetX(int value) {
        titleOffsetX = value;
    }

    public static void setTitleOffsetY(int value) {
        titleOffsetY = value;
    }

    public static void setTitleUpdateAnchor(String value) {
        titleUpdateAnchor = value == null ? DEFAULT_TITLE_UPDATE_ANCHOR : value;
    }

    public static void setTitleUpdateOffsetX(int value) {
        titleUpdateOffsetX = value;
    }

    public static void setTitleUpdateOffsetY(int value) {
        titleUpdateOffsetY = value;
    }

    public static void setComplementMode(String value) {
        complementMode = normalizeComplementMode(value);
    }

    public static void setNoticeDisplayMode(String value) {
        noticeDisplayMode = normalizeNoticeDisplayMode(value);
    }

    public static void setNoticeButtonAnchor(String value) {
        noticeButtonAnchor = value == null || value.isBlank() ? DEFAULT_NOTICE_BUTTON_ANCHOR : value;
    }

    public static void setNoticeButtonOffsetX(int value) {
        noticeButtonOffsetX = Math.max(-MAX_NOTICE_OFFSET, Math.min(MAX_NOTICE_OFFSET, value));
    }

    public static void setNoticeButtonOffsetY(int value) {
        noticeButtonOffsetY = Math.max(-MAX_NOTICE_OFFSET, Math.min(MAX_NOTICE_OFFSET, value));
    }

    public static void setNoticePanelAnchor(String value) {
        noticePanelAnchor = value == null || value.isBlank() ? DEFAULT_NOTICE_PANEL_ANCHOR : value;
    }

    public static void setNoticePanelOffsetX(int value) {
        noticePanelOffsetX = Math.max(-MAX_NOTICE_OFFSET, Math.min(MAX_NOTICE_OFFSET, value));
    }

    public static void setNoticePanelOffsetY(int value) {
        noticePanelOffsetY = Math.max(-MAX_NOTICE_OFFSET, Math.min(MAX_NOTICE_OFFSET, value));
    }

    public static void setNoticePanelWidth(int value) {
        noticePanelWidth = Math.max(0, Math.min(MAX_NOTICE_PANEL_SIZE, value));
    }

    public static void setNoticePanelHeight(int value) {
        noticePanelHeight = Math.max(0, Math.min(MAX_NOTICE_PANEL_SIZE, value));
    }

    public static void setModpack(String value) {
        modpack = value == null ? DEFAULT_MODPACK : value;
    }

    public static void setModpackUrl(String value) {
        modpackUrlClient = value == null ? DEFAULT_MODPACK_URL : value;
    }

    public static void setUpdateGitRepoUrl(String value) {
        updateGitRepoClient = value == null ? DEFAULT_UPDATE_GIT_REPO_URL : value;
    }

    public static void setModpackAutoUpdateOn(boolean value) {
        modpackAutoUpdate = value;
    }

    public static void setModpackForceUpdateOn(boolean value) {
        modpackForceUpdate = value;
    }

    public static void setPackUpdateChannel(String value) {
        packUpdateChannel = normalizePackUpdateChannel(value);
    }

    private static String normalizePackUpdateChannel(String value) {
        if (value == null || value.isBlank()) {
            return DEFAULT_PACK_UPDATE_CHANNEL;
        }
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "stable", "beta", "alpha", "nightly" -> value.trim().toLowerCase(Locale.ROOT);
            default -> DEFAULT_PACK_UPDATE_CHANNEL;
        };
    }

    public static void setServerModpackUrl(String value) {
        setModpackUrl(value);
    }

    public static void setServerUpdateGitRepoUrl(String value) {
        setUpdateGitRepoUrl(value);
    }

    public static void setMaxConcurrentDownloads(int value) {
        maxConcurrentDownloads = Math.max(1, value);
    }

    public static void setMaxSegmentsPerFile(int value) {
        maxSegmentsPerFile = Math.max(1, value);
    }

    public static void setMinSegmentBytes(long value) {
        long mb = Math.max(1L, DlcFileSize.ceilMiB(value));
        long clamped = Math.min(Integer.MAX_VALUE, mb);
        minSegmentMb = (int) clamped;
    }

    public static void setMaxRetryCount(int value) {
        maxRetryCount = Math.max(1, value);
    }

    public static void setConnectTimeoutMs(int value) {
        int seconds = Math.max(1, (int) Math.ceil(value / 1000.0));
        connectTimeoutSeconds = seconds;
    }

    public static void setTaskTimeoutMs(int value) {
        int seconds = Math.max(1, (int) Math.ceil(value / 1000.0));
        taskTimeoutSeconds = seconds;
    }

    public static void setDownloadMirrorMode(String value) {
        downloadMirrorMode = normalizeDownloadMirrorMode(value);
    }


    private static void resetDefaults() {
        dlcRoot = DEFAULT_DLC_ROOT;
        taczRoot = DEFAULT_TACZ_ROOT;
        resourcepackRoot = DEFAULT_RESOURCEPACK_ROOT;
        datapackRoot = DEFAULT_DATAPACK_ROOT;
        enableAllButtonShown = DEFAULT_ENABLE_ALL_SHOWN;
        configButtonShown = DEFAULT_CONFIG_BUTTON_SHOWN;
        uButtonShown = DEFAULT_U_BUTTON_SHOWN;
        updateManagerOn = DEFAULT_UPDATE_MANAGER_ON;
        selfUpdateAutoCheckOn = DEFAULT_SELF_UPDATE_AUTO_CHECK_ON;
        presetFuncOn = DEFAULT_PRESET_FUNC_ON;
        packFuncOn = DEFAULT_PACK_FUNC_ON;
        pButtonShown = DEFAULT_P_BUTTON_SHOWN;
        showOnFirstRun = DEFAULT_SHOW_ON_FIRST_RUN;
        showDependencyReminder = DEFAULT_SHOW_DEPENDENCY_REMINDER;
        alarmWaitingTime = DEFAULT_ALARM_WAITING_TIME;
        serverPassword = DEFAULT_SERVER_PASSWORD;
        apiEnabled = DEFAULT_API_ENABLED;
        apiPort = DEFAULT_API_PORT;
        apiToken = DEFAULT_API_TOKEN;
        serverRconHost = DEFAULT_RCON_HOST;
        serverRconPort = DEFAULT_RCON_PORT;
        serverRconPassword = DEFAULT_RCON_PASSWORD;
        titleAnchor = DEFAULT_TITLE_ANCHOR;
        titleOffsetX = DEFAULT_TITLE_OFFSET_X;
        titleOffsetY = DEFAULT_TITLE_OFFSET_Y;
        titleUpdateAnchor = DEFAULT_TITLE_UPDATE_ANCHOR;
        titleUpdateOffsetX = DEFAULT_TITLE_UPDATE_OFFSET_X;
        titleUpdateOffsetY = DEFAULT_TITLE_UPDATE_OFFSET_Y;
        complementMode = DEFAULT_COMPLEMENT_MODE;
        noticeDisplayMode = DEFAULT_NOTICE_DISPLAY_MODE;
        noticeButtonAnchor = DEFAULT_NOTICE_BUTTON_ANCHOR;
        noticeButtonOffsetX = DEFAULT_NOTICE_BUTTON_OFFSET_X;
        noticeButtonOffsetY = DEFAULT_NOTICE_BUTTON_OFFSET_Y;
        noticePanelAnchor = DEFAULT_NOTICE_PANEL_ANCHOR;
        noticePanelOffsetX = DEFAULT_NOTICE_PANEL_OFFSET_X;
        noticePanelOffsetY = DEFAULT_NOTICE_PANEL_OFFSET_Y;
        noticePanelWidth = DEFAULT_NOTICE_PANEL_WIDTH;
        noticePanelHeight = DEFAULT_NOTICE_PANEL_HEIGHT;
        modpack = DEFAULT_MODPACK;
        modpackUrlClient = DEFAULT_MODPACK_URL;
        updateGitRepoClient = DEFAULT_UPDATE_GIT_REPO_URL;
        modpackAutoUpdate = DEFAULT_MODPACK_AUTO_UPDATE;
        modpackForceUpdate = DEFAULT_MODPACK_FORCE_UPDATE;
        packUpdateChannel = DEFAULT_PACK_UPDATE_CHANNEL;
        maxConcurrentDownloads = DEFAULT_MAX_CONCURRENT_DOWNLOADS;
        maxSegmentsPerFile = DEFAULT_MAX_SEGMENTS_PER_FILE;
        minSegmentMb = DEFAULT_MIN_SEGMENT_MB;
        maxRetryCount = DEFAULT_MAX_RETRY;
        connectTimeoutSeconds = DEFAULT_CONNECT_TIMEOUT_SECONDS;
        taskTimeoutSeconds = DEFAULT_TASK_TIMEOUT_SECONDS;
        downloadMirrorMode = DEFAULT_DOWNLOAD_MIRROR_MODE;
    }

    private static void loadClientFromDisk() {
        resetDefaults();
        Path configDir = DlcPlatformServices.configDir().resolve(CONFIG_DIR);
        Path dcPath = resolveManagerConfigPath(configDir, CONFIG_NAME);
        if (Files.exists(dcPath)) {
            loadFromDc(dcPath);
        }
    }

    private static void loadServerFromDisk() {
        Path configDir = DlcPlatformServices.configDir().resolve(CONFIG_DIR);
        resetDefaults();
        Path clientPath = resolveManagerConfigPath(configDir, CONFIG_NAME);
        if (Files.exists(clientPath)) {
            loadFromDc(clientPath);
        }
        Path serverPath = resolveManagerConfigPath(configDir, CONFIG_SERVER_NAME);
        if (Files.exists(serverPath)) {
            loadFromServerDc(serverPath);
        }
    }

    private static void resetServerDefaults() {
        serverPassword = DEFAULT_SERVER_PASSWORD;
        serverRconHost = DEFAULT_RCON_HOST;
        serverRconPort = DEFAULT_RCON_PORT;
        serverRconPassword = DEFAULT_RCON_PASSWORD;
    }

    private static void loadFromDc(Path dcPath) {
        DcObject root = DlcDcConfigIO.read(dcPath, DlcDcConfigIO.Layout.GENERIC);
        if (root == null) {
            return;
        }
        readSection(root, "api", buildApiReaders());
        readSection(root, "paths", buildPathReaders());
        readSection(root, "ui", buildUiReaders());
        readSection(root, "downloads", buildDownloadReaders());
        readSection(root, "modpack", buildModpackReaders());
    }

    private static void loadFromServerDc(Path dcPath) {
        resetServerDefaults();
        DcObject root = DlcDcConfigIO.read(dcPath, DlcDcConfigIO.Layout.GENERIC);
        if (root == null) {
            return;
        }
        readSection(root, "server", buildServerReaders());
    }

    private static void ensureClientConfigFile() {
        Path configDir = DlcPlatformServices.configDir().resolve(CONFIG_DIR);
        Path dcPath = resolveManagerConfigPath(configDir, CONFIG_NAME);
        if (Files.exists(dcPath)) {
            return;
        }
        saveClientToDisk();
    }

    private static void ensureServerConfigFile() {
        Path configDir = DlcPlatformServices.configDir().resolve(CONFIG_DIR);
        Path serverPath = resolveManagerConfigPath(configDir, CONFIG_SERVER_NAME);
        if (Files.exists(serverPath)) {
            return;
        }
        saveServerToDisk();
    }

    private static void saveClientToDisk() {
        Path configDir = DlcPlatformServices.configDir().resolve(CONFIG_DIR);
        Path dcPath = managerConfigPath(configDir, CONFIG_NAME);
        try {
            Files.createDirectories(configDir);
        } catch (IOException ignored) {
            return;
        }
        DcObject root = new DcObject();
        writeShared(root);
        DcObject existing = DlcDcFormatUtil.readGeneric(dcPath);
        if (existing != null) {
            for (var entry : existing.entrySet()) {
                var current = DlcDcConfigIO.getIgnoreCase(root, entry.getKey());
                if (current == null) {
                    root.put(entry.getKey(), entry.getValue());
                } else if (current instanceof DcObject section && entry.getValue() instanceof DcObject previous) {
                    for (var field : previous.entrySet()) {
                        if (!DlcDcConfigIO.hasIgnoreCase(section, field.getKey())) section.put(field.getKey(), field.getValue());
                    }
                }
            }
        }
        DlcDcFormatUtil.writeGeneric(dcPath, root);
    }

    private static void saveServerToDisk() {
        Path configDir = DlcPlatformServices.configDir().resolve(CONFIG_DIR);
        Path serverPath = managerConfigPath(configDir, CONFIG_SERVER_NAME);
        try {
            Files.createDirectories(configDir);
        } catch (IOException ignored) {
            return;
        }
        DcObject root = new DcObject();
        writeServer(root);
        writeDc(root, serverPath);
    }

    private static void writeDc(DcObject root, Path path) {
        DlcDcConfigIO.write(path, root, DlcDcConfigIO.Layout.GENERIC);
    }

    private static void writeShared(DcObject root) {
        writeApi(root);
        writePaths(root);
        writeUi(root);
        writeDownloads(root);
        writeModpack(root);
    }

    private static Path resolveManagerConfigPath(Path configDir, String baseName) {
        if (configDir == null || baseName == null || baseName.isBlank()) {
            return null;
        }
        migrateManagerLegacyJson(configDir, baseName);
        Path path = managerConfigPath(configDir, baseName);
        if (Files.exists(path)) {
            return path;
        }
        return path;
    }

    private static Path managerConfigPath(Path configDir, String baseName) {
        return configDir.resolve(baseName + DlcDcFormatUtil.DC_EXTENSION);
    }

    private static void migrateManagerLegacyJson(Path configDir, String baseName) {
    }

    private static void writePaths(DcObject root) {
        DcObject obj = new DcObject();
        obj.put("dlcRoot", dlcRoot);
        obj.put("taczRoot", taczRoot);
        obj.put("resourcepackRoot", resourcepackRoot);
        obj.put("datapackRoot", datapackRoot);
        root.put("paths", obj);
    }

    private static void writeApi(DcObject root) {
        DcObject obj = new DcObject();
        obj.put("apiEnabled", apiEnabled);
        obj.put("apiPort", apiPort);
        obj.put("apiToken", apiToken);
        root.put("api", obj);
    }

    private static void writeUi(DcObject root) {
        DcObject obj = new DcObject();
        obj.put("isEnableAllButtonShown", enableAllButtonShown);
        obj.put("isConfigButtonShown", configButtonShown);
        obj.put("isUButtomShown", uButtonShown);
        obj.put("isUpdateManagerOn", updateManagerOn);
        obj.put("isSelfUpdateAutoCheckOn", selfUpdateAutoCheckOn);
        obj.put("isPresetFuncOn", presetFuncOn);
        obj.put("isPackFuncOn", packFuncOn);
        obj.put("isPButtomShown", pButtonShown);
        obj.put("showOnFirstRun", showOnFirstRun);
        obj.put("showDependencyReminder", showDependencyReminder);
        obj.put("waitingTime", alarmWaitingTime);
        obj.put("titleAnchor", titleAnchor);
        obj.put("titleOffsetX", titleOffsetX);
        obj.put("titleOffsetY", titleOffsetY);
        obj.put("titleUpdateAnchor", titleUpdateAnchor);
        obj.put("titleUpdateOffsetX", titleUpdateOffsetX);
        obj.put("titleUpdateOffsetY", titleUpdateOffsetY);
        obj.put("complementMode", getComplementMode());
        obj.put("noticeDisplayMode", noticeDisplayMode);
        obj.put("noticeButtonAnchor", noticeButtonAnchor);
        obj.put("noticeButtonOffsetX", noticeButtonOffsetX);
        obj.put("noticeButtonOffsetY", noticeButtonOffsetY);
        obj.put("noticePanelAnchor", noticePanelAnchor);
        obj.put("noticePanelOffsetX", noticePanelOffsetX);
        obj.put("noticePanelOffsetY", noticePanelOffsetY);
        obj.put("noticePanelWidth", noticePanelWidth);
        obj.put("noticePanelHeight", noticePanelHeight);
        root.put("ui", obj);
    }

    private static void writeDownloads(DcObject root) {
        DcObject obj = new DcObject();
        obj.put("maxConcurrentDownloads", maxConcurrentDownloads);
        obj.put("maxSegmentsPerFile", maxSegmentsPerFile);
        obj.put("minSegmentMB", minSegmentMb);
        obj.put("maxRetryCount", maxRetryCount);
        obj.put("connectTimeoutSeconds", connectTimeoutSeconds);
        obj.put("taskTimeoutSeconds", taskTimeoutSeconds);
        obj.put("downloadMirrorMode", getDownloadMirrorMode());
        root.put("downloads", obj);
    }

    private static void writeServer(DcObject root) {
        DcObject obj = new DcObject();
        obj.put("serverPassword", serverPassword);
        if (!DEFAULT_RCON_HOST.equals(serverRconHost) || serverRconPort != DEFAULT_RCON_PORT || !DEFAULT_RCON_PASSWORD.equals(serverRconPassword)) {
            obj.put("rconHost", serverRconHost);
            obj.put("rconPort", serverRconPort);
            obj.put("rconPassword", serverRconPassword);
        }
        root.put("server", obj);
    }

    private static void writeModpack(DcObject root) {
        DcObject obj = new DcObject();
        obj.put("modpack", modpack);
        obj.put("modpackUrl", modpackUrlClient);
        obj.put("updateGitRepo", updateGitRepoClient);
        obj.put("autoUpdate", modpackAutoUpdate);
        obj.put("forceUpdate", modpackForceUpdate);
        obj.put("packUpdateChannel", packUpdateChannel);
        root.put("modpack", obj);
    }

    private static void readSection(DcObject root, String section, Map<String, Consumer<DcValue>> keyMap) {
        if (root == null || keyMap.isEmpty()) {
            return;
        }
        DcObject obj = DlcDcConfigIO.getObjectIgnoreCase(root, section);
        if (obj == null) {
            return;
        }
        for (Map.Entry<String, Consumer<DcValue>> entry : keyMap.entrySet()) {
            DcValue value = DlcDcConfigIO.getIgnoreCase(obj, entry.getKey());
            if (value != null) {
                entry.getValue().accept(value);
            }
        }
    }

    private static Map<String, Consumer<DcValue>> buildPathReaders() {
        Map<String, Consumer<DcValue>> map = new HashMap<>();
        map.put("dlcRoot", value -> dlcRoot = asString(value, DEFAULT_DLC_ROOT));
        map.put("taczRoot", value -> taczRoot = asString(value, DEFAULT_TACZ_ROOT));
        map.put("resourcepackRoot", value -> resourcepackRoot = asString(value, DEFAULT_RESOURCEPACK_ROOT));
        map.put("datapackRoot", value -> datapackRoot = asString(value, DEFAULT_DATAPACK_ROOT));
        return map;
    }

    private static Map<String, Consumer<DcValue>> buildApiReaders() {
        Map<String, Consumer<DcValue>> map = new HashMap<>();
        map.put("apiEnabled", value -> apiEnabled = asBoolean(value, DEFAULT_API_ENABLED));
        map.put("apiPort", value -> apiPort = clampInt(asInt(value, DEFAULT_API_PORT), 0, 65535, DEFAULT_API_PORT));
        map.put("apiToken", value -> apiToken = asString(value, DEFAULT_API_TOKEN));
        return map;
    }

    private static Map<String, Consumer<DcValue>> buildUiReaders() {
        Map<String, Consumer<DcValue>> map = new HashMap<>();
        map.put("isEnableAllButtonShown", value -> enableAllButtonShown = asBoolean(value, DEFAULT_ENABLE_ALL_SHOWN));
        map.put("isConfigButtonShown", value -> configButtonShown = asBoolean(value, DEFAULT_CONFIG_BUTTON_SHOWN));
        map.put("isUButtomShown", value -> uButtonShown = asBoolean(value, DEFAULT_U_BUTTON_SHOWN));
        map.put("isUpdateManagerOn", value -> updateManagerOn = asBoolean(value, DEFAULT_UPDATE_MANAGER_ON));
        map.put("isSelfUpdateAutoCheckOn", value -> selfUpdateAutoCheckOn = asBoolean(value, DEFAULT_SELF_UPDATE_AUTO_CHECK_ON));
        map.put("isPresetFuncOn", value -> presetFuncOn = asBoolean(value, DEFAULT_PRESET_FUNC_ON));
        map.put("isPackFuncOn", value -> packFuncOn = asBoolean(value, DEFAULT_PACK_FUNC_ON));
        map.put("isPButtomShown", value -> pButtonShown = asBoolean(value, DEFAULT_P_BUTTON_SHOWN));
        map.put("ShowOnFirstRun", value -> showOnFirstRun = asBoolean(value, DEFAULT_SHOW_ON_FIRST_RUN));
        map.put("showOnFirstRun", value -> showOnFirstRun = asBoolean(value, DEFAULT_SHOW_ON_FIRST_RUN));
        map.put("showDependencyReminder", value -> showDependencyReminder = asBoolean(value, DEFAULT_SHOW_DEPENDENCY_REMINDER));
        map.put("WaitingTime", value -> alarmWaitingTime = clampInt(asInt(value, DEFAULT_ALARM_WAITING_TIME), 0, 10, DEFAULT_ALARM_WAITING_TIME));
        map.put("waitingTime", value -> alarmWaitingTime = clampInt(asInt(value, DEFAULT_ALARM_WAITING_TIME), 0, 10, DEFAULT_ALARM_WAITING_TIME));
        map.put("titleAnchor", value -> titleAnchor = asString(value, DEFAULT_TITLE_ANCHOR));
        map.put("titleOffsetX", value -> titleOffsetX = asInt(value, DEFAULT_TITLE_OFFSET_X));
        map.put("titleOffsetY", value -> titleOffsetY = asInt(value, DEFAULT_TITLE_OFFSET_Y));
        map.put("titleUpdateAnchor", value -> titleUpdateAnchor = asString(value, DEFAULT_TITLE_UPDATE_ANCHOR));
        map.put("titleUpdateOffsetX", value -> titleUpdateOffsetX = asInt(value, DEFAULT_TITLE_UPDATE_OFFSET_X));
        map.put("titleUpdateOffsetY", value -> titleUpdateOffsetY = asInt(value, DEFAULT_TITLE_UPDATE_OFFSET_Y));
        map.put("complementMode", value -> complementMode = normalizeComplementMode(asString(value, DEFAULT_COMPLEMENT_MODE)));
        map.put("noticeDisplayMode", value -> noticeDisplayMode = normalizeNoticeDisplayMode(asString(value, DEFAULT_NOTICE_DISPLAY_MODE)));
        map.put("noticeButtonAnchor", value -> noticeButtonAnchor = asString(value, DEFAULT_NOTICE_BUTTON_ANCHOR));
        map.put("noticeButtonOffsetX", value -> noticeButtonOffsetX = Math.max(-MAX_NOTICE_OFFSET, Math.min(MAX_NOTICE_OFFSET, asInt(value, DEFAULT_NOTICE_BUTTON_OFFSET_X))));
        map.put("noticeButtonOffsetY", value -> noticeButtonOffsetY = Math.max(-MAX_NOTICE_OFFSET, Math.min(MAX_NOTICE_OFFSET, asInt(value, DEFAULT_NOTICE_BUTTON_OFFSET_Y))));
        map.put("noticePanelAnchor", value -> noticePanelAnchor = asString(value, DEFAULT_NOTICE_PANEL_ANCHOR));
        map.put("noticePanelOffsetX", value -> noticePanelOffsetX = Math.max(-MAX_NOTICE_OFFSET, Math.min(MAX_NOTICE_OFFSET, asInt(value, DEFAULT_NOTICE_PANEL_OFFSET_X))));
        map.put("noticePanelOffsetY", value -> noticePanelOffsetY = Math.max(-MAX_NOTICE_OFFSET, Math.min(MAX_NOTICE_OFFSET, asInt(value, DEFAULT_NOTICE_PANEL_OFFSET_Y))));
        map.put("noticePanelWidth", value -> noticePanelWidth = Math.max(0, Math.min(MAX_NOTICE_PANEL_SIZE, asInt(value, DEFAULT_NOTICE_PANEL_WIDTH))));
        map.put("noticePanelHeight", value -> noticePanelHeight = Math.max(0, Math.min(MAX_NOTICE_PANEL_SIZE, asInt(value, DEFAULT_NOTICE_PANEL_HEIGHT))));
        map.put("updateGithubRepo", value -> updateGitRepoClient = asString(value, DEFAULT_UPDATE_GIT_REPO_URL));
        return map;
    }

    private static Map<String, Consumer<DcValue>> buildServerReaders() {
        Map<String, Consumer<DcValue>> map = new HashMap<>();
        map.put("serverPassword", value -> serverPassword = asString(value, DEFAULT_SERVER_PASSWORD));
        map.put("rconHost", value -> serverRconHost = asString(value, DEFAULT_RCON_HOST));
        map.put("rconPort", value -> serverRconPort = clampInt(asInt(value, DEFAULT_RCON_PORT), 1, 65535, DEFAULT_RCON_PORT));
        map.put("rconPassword", value -> serverRconPassword = asString(value, DEFAULT_RCON_PASSWORD));
        return map;
    }

    private static Map<String, Consumer<DcValue>> buildModpackReaders() {
        Map<String, Consumer<DcValue>> map = new LinkedHashMap<>();
        map.put("modpack", value -> modpack = asString(value, DEFAULT_MODPACK));
        map.put("modpackUrl", value -> modpackUrlClient = asString(value, DEFAULT_MODPACK_URL));
        map.put("updateGithubRepo", value -> updateGitRepoClient = asString(value, DEFAULT_UPDATE_GIT_REPO_URL));
        map.put("updateGitRepo", value -> updateGitRepoClient = asString(value, DEFAULT_UPDATE_GIT_REPO_URL));
        map.put("autoUpdate", value -> modpackAutoUpdate = asBoolean(value, DEFAULT_MODPACK_AUTO_UPDATE));
        map.put("forceUpdate", value -> modpackForceUpdate = asBoolean(value, DEFAULT_MODPACK_FORCE_UPDATE));
        map.put("packUpdateChannel", value -> packUpdateChannel = normalizePackUpdateChannel(asString(value, DEFAULT_PACK_UPDATE_CHANNEL)));
        return map;
    }

    private static Map<String, Consumer<DcValue>> buildDownloadReaders() {
        Map<String, Consumer<DcValue>> map = new HashMap<>();
        map.put("maxConcurrentDownloads", value -> maxConcurrentDownloads = Math.max(1, asInt(value, DEFAULT_MAX_CONCURRENT_DOWNLOADS)));
        map.put("maxSegmentsPerFile", value -> maxSegmentsPerFile = Math.max(1, asInt(value, DEFAULT_MAX_SEGMENTS_PER_FILE)));
        map.put("minSegmentMB", value -> minSegmentMb = Math.max(1, asInt(value, DEFAULT_MIN_SEGMENT_MB)));
        map.put("maxRetryCount", value -> maxRetryCount = Math.max(1, asInt(value, DEFAULT_MAX_RETRY)));
        map.put("connectTimeoutSeconds", value -> connectTimeoutSeconds = Math.max(1, asInt(value, DEFAULT_CONNECT_TIMEOUT_SECONDS)));
        map.put("taskTimeoutSeconds", value -> taskTimeoutSeconds = Math.max(1, asInt(value, DEFAULT_TASK_TIMEOUT_SECONDS)));
        map.put("downloadMirrorMode", value -> downloadMirrorMode = normalizeDownloadMirrorMode(asString(value, DEFAULT_DOWNLOAD_MIRROR_MODE)));
        return map;
    }

    public static String normalizeDownloadMirrorMode(String value) {
        String normalized = value == null ? "" : value.trim().toLowerCase(Locale.ROOT).replace('-', '_');
        return switch (normalized) {
            case DOWNLOAD_MIRROR_OFFICIAL_ONLY -> DOWNLOAD_MIRROR_OFFICIAL_ONLY;
            case DOWNLOAD_MIRROR_MIRROR_ONLY -> DOWNLOAD_MIRROR_MIRROR_ONLY;
            case DOWNLOAD_MIRROR_OFFICIAL_FIRST -> DOWNLOAD_MIRROR_OFFICIAL_FIRST;
            case DOWNLOAD_MIRROR_MIRROR_FIRST -> DOWNLOAD_MIRROR_MIRROR_FIRST;
            default -> DEFAULT_DOWNLOAD_MIRROR_MODE;
        };
    }


    private static String stringOrDefault(String value, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        return value;
    }

    private static int asInt(DcValue element, int fallback) {
        if (element == null || element.isNull()) {
            return fallback;
        }
        try {
            if (element instanceof DcNumber number) {
                return number.intValue();
            }
            if (element instanceof DcString str) {
                return Integer.parseInt(str.value().trim());
            }
        } catch (Exception ignored) {
        }
        return fallback;
    }

    private static boolean asBoolean(DcValue element, boolean fallback) {
        if (element == null || element.isNull()) {
            return fallback;
        }
        try {
            if (element instanceof DcBoolean bool) {
                return bool.value();
            }
            if (element instanceof DcString str) {
                return Boolean.parseBoolean(str.value());
            }
        } catch (Exception ignored) {
        }
        return fallback;
    }

    private static String asString(DcValue element, String fallback) {
        if (element == null || element.isNull()) {
            return fallback;
        }
        try {
            if (element.isScalar()) {
                String value = element.asString();
                if (value != null) {
                    return value;
                }
            }
        } catch (Exception ignored) {
        }
        return fallback;
    }

    private static int clampInt(int value, int min, int max, int fallback) {
        if (value < min || value > max) {
            return fallback;
        }
        return value;
    }

    public static String normalizeComplementMode(String value) {
        if (value == null || value.isBlank()) {
            return DEFAULT_COMPLEMENT_MODE;
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
        return switch (normalized) {
            case COMPLEMENT_MODE_SEPARATE -> COMPLEMENT_MODE_SEPARATE;
            case COMPLEMENT_MODE_INLINE -> COMPLEMENT_MODE_INLINE;
            case COMPLEMENT_MODE_UNIFIED -> COMPLEMENT_MODE_UNIFIED;
            default -> DEFAULT_COMPLEMENT_MODE;
        };
    }

    private static String normalizeNoticeDisplayMode(String value) {
        if (value == null || value.isBlank()) {
            return DEFAULT_NOTICE_DISPLAY_MODE;
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
        return switch (normalized) {
            case "manager", "managerbutton", "manager_button", "dlc_manager_button" -> "manager_button";
            case "mainmenubutton", "main_menu_button", "title_button" -> "main_menu_button";
            case "mainmenupanel", "main_menu_panel", "title_panel" -> "main_menu_panel";
            default -> DEFAULT_NOTICE_DISPLAY_MODE;
        };
    }

    private static Path resolvePath(String value, String fallback) {
        String raw = value == null || value.isBlank() ? fallback : value;
        Path path = DlcPaths.parsePathLenient(raw);
        if (path == null) {
            path = DlcPaths.parsePathLenient(fallback);
        }
        if (path == null) {
            return DlcPlatformServices.gameDir().toAbsolutePath().normalize();
        }
        if (!path.isAbsolute()) {
            path = DlcPlatformServices.gameDir().resolve(path);
        }
        return path.normalize();
    }

    private static List<Path> resolvePaths(String value, String fallback) {
        String raw = value == null || value.isBlank() ? fallback : value;
        String[] parts = raw.split(",");
        List<Path> paths = new ArrayList<>();
        for (String part : parts) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            paths.add(resolvePath(trimmed, fallback));
        }
        if (paths.isEmpty()) {
            paths.add(resolvePath(fallback, fallback));
        }
        return paths;
    }

    private static void migrateKnownConfigsToDc() {
        Path configDir = DlcPlatformServices.configDir().resolve(CONFIG_DIR);
        migrateLocalConfigDirToDc(configDir);
        for (Path dlcRootPath : getDlcRoots()) {
            migrateDlcConfigTreeToDc(dlcRootPath);
        }
    }

    private static void migrateLocalConfigDirToDc(Path configDir) {
        if (configDir == null || !Files.isDirectory(configDir)) {
            return;
        }
        try (var stream = Files.walk(configDir)) {
            stream.filter(Files::isRegularFile)
                .filter(path -> path.getFileName() != null)
                .filter(path -> DlcDcFormatUtil.isDcName(path.getFileName().toString()))
                .filter(path -> !isManagerConfigFile(path))
                .forEach(path -> {
                });
        } catch (IOException ignored) {
        }
    }

    private static boolean isManagerConfigFile(Path path) {
        if (path == null || path.getFileName() == null) {
            return false;
        }
        String base = DlcDcFormatUtil.stripConfigExtension(path.getFileName().toString());
        return CONFIG_NAME.equalsIgnoreCase(base) || CONFIG_SERVER_NAME.equalsIgnoreCase(base);
    }

    private static void migrateDlcConfigTreeToDc(Path dlcRootPath) {
        if (dlcRootPath == null || !Files.isDirectory(dlcRootPath)) {
            return;
        }
        List<String> configDirs = List.of("info", "remote", "required", "preset", "tmp", "update");
        for (String dirName : configDirs) {
            Path target = dlcRootPath.resolve(dirName);
            if ("info".equals(dirName)) {
                migrateInfoConfigsToDc(target);
            } else if ("remote".equals(dirName)) {
                migrateRemoteConfigsToDc(target);
            } else {
                migrateTreeConfigsToDc(target);
            }
        }
    }

    private static void migrateTreeConfigsToDc(Path root) {
        if (root == null || !Files.isDirectory(root)) {
            return;
        }
        try (var stream = Files.walk(root)) {
            stream.filter(Files::isRegularFile)
                .filter(path -> path.getFileName() != null)
                .filter(path -> DlcDcFormatUtil.isDcName(path.getFileName().toString()))
                .forEach(path -> {
                });
        } catch (IOException ignored) {
        }
    }

    private static void migrateInfoConfigsToDc(Path infoRoot) {
        if (infoRoot == null || !Files.isDirectory(infoRoot)) {
            return;
        }
        try (var stream = Files.walk(infoRoot)) {
            stream.filter(Files::isRegularFile)
                .filter(path -> path.getFileName() != null)
                .filter(path -> DlcDcFormatUtil.isDcName(path.getFileName().toString()))
                .forEach(path -> {
                    String baseName = DlcDcFormatUtil.stripConfigExtension(path.getFileName().toString());
                    if ("version".equalsIgnoreCase(baseName) || "notice".equalsIgnoreCase(baseName)) {
                        return;
                    }
                    migrateInfoEntryConfig(path);
                });
        } catch (IOException ignored) {
        }
    }

    private static void migrateInfoEntryConfig(Path path) {
        if (path == null || !Files.exists(path) || path.getFileName() == null) {
            return;
        }
        DcObject obj = DlcDcConfigIO.read(path, DlcDcConfigIO.Layout.DLC_STRUCTURED);
        if (obj == null) {
            return;
        }
        String fallbackName = DlcDcFormatUtil.stripConfigExtension(path.getFileName().toString());
        DcObject normalized = normalizeInfoEntry(obj, fallbackName);
        DlcDcConfigIO.write(path, normalized, DlcDcConfigIO.Layout.DLC_STRUCTURED);
    }

    private static DcObject normalizeInfoEntry(DcObject input, String fallbackName) {
        DcObject out = new DcObject();
        if (input != null) {
            for (Map.Entry<String, DcValue> entry : input.entrySet()) {
                String key = entry.getKey();
                if (key == null || key.isBlank()) {
                    continue;
                }
                out.put(key, entry.getValue());
            }
        }

        String fileName = DlcDcConfigIO.getStringIgnoreCase(out, "source");
        if (fileName == null || fileName.isBlank()) {
            fileName = fallbackName == null ? "" : fallbackName;
            DlcDcConfigIO.removeIgnoreCase(out, "source");
            out.put("source", fileName);
        }

        String identifier = DlcDcConfigIO.getStringIgnoreCase(out, "identifier");
        if (identifier == null || identifier.isBlank()) {
            identifier = fileName;
            DlcDcConfigIO.removeIgnoreCase(out, "identifier");
            out.put("identifier", identifier == null ? "" : identifier);
        }

        if (!DlcDcConfigIO.hasIgnoreCase(out, "type")) {
            out.put("type", "others");
        }
        if (!DlcDcConfigIO.hasIgnoreCase(out, "hidden")) {
            out.put("hidden", false);
        }
        if (!DlcDcConfigIO.hasIgnoreCase(out, "AllowEnableByAll")) {
            out.put("AllowEnableByAll", true);
        }
        if (!DlcDcConfigIO.hasIgnoreCase(out, "dependencies")) {
            out.put("dependencies", "");
        }
        if (!DlcDcConfigIO.hasIgnoreCase(out, "conflicts")) {
            out.put("conflicts", "");
        }
        if (!DlcDcConfigIO.hasIgnoreCase(out, "alarm")) {
            out.put("alarm", false);
        }

        normalizeLocalizedField(out, "DisplayName", fileName);
        normalizeLocalizedField(out, "tip", null);
        return out;
    }

    private static void normalizeLocalizedField(DcObject obj, String key, String defaultEnUs) {
        DcObject localized = new DcObject();
        DcObject fromObject = DlcDcConfigIO.getObjectIgnoreCase(obj, key);
        if (fromObject != null) {
            for (Map.Entry<String, DcValue> entry : fromObject.entrySet()) {
                DcValue value = entry.getValue();
                if (value == null || !value.isScalar()) {
                    continue;
                }
                String lang = DlcDcConfigIO.normalizeLangKey(entry.getKey());
                if (lang == null || lang.isBlank()) {
                    continue;
                }
                localized.put(lang, value.asString());
            }
        } else {
            String single = DlcDcConfigIO.getStringIgnoreCase(obj, key);
            if (single != null && !single.isBlank()) {
                localized.put("en_us", single);
            }
        }
        if (localized.isEmpty() && defaultEnUs != null && !defaultEnUs.isBlank()) {
            localized.put("en_us", defaultEnUs);
        }
        DlcDcConfigIO.removeIgnoreCase(obj, key);
        obj.put(key, localized);
    }

    private static void migrateRemoteConfigsToDc(Path remoteRoot) {
        if (remoteRoot == null || !Files.isDirectory(remoteRoot)) {
            return;
        }
        Path redirectRoot = remoteRoot.resolve("redirect").normalize();
        try (var stream = Files.walk(remoteRoot)) {
            stream.filter(Files::isRegularFile)
                .filter(path -> path.getFileName() != null)
                .filter(path -> DlcDcFormatUtil.isDcName(path.getFileName().toString()))
                .forEach(path -> {
                    Path normalized = path.normalize();
                    if (normalized.startsWith(redirectRoot)) {
                        return;
                    }
                    migrateRemoteEntryConfig(path);
                });
        } catch (IOException ignored) {
        }
    }

    private static void migrateRemoteEntryConfig(Path path) {
        if (path == null || !Files.exists(path) || path.getFileName() == null) {
            return;
        }
        String lower = path.getFileName().toString().toLowerCase(Locale.ROOT);
        if (lower.endsWith(DlcDcFormatUtil.DC_EXTENSION)) {
            DcObject obj = readRemoteDcObject(path);
            if (obj == null) {
                return;
            }
            DlcDcFormatUtil.write(path, obj);
        }
    }

    private static DcObject readRemoteDcObject(Path path) {
        if (path == null || !Files.exists(path)) {
            return null;
        }
        return DlcDcFormatUtil.read(path);
    }
}
