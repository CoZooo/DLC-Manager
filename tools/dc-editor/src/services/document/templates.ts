import { DocumentType, EditorTargetVersion, StructuredModel } from "../../models/editor";
import { requiredBasicDefaults } from "../../schemas/documentSchemas";

export function createEmptyTemplate(type: DocumentType, version: EditorTargetVersion = "5.0"): string {
  if (version === "4.0") {
    return createEmptyTemplate40(type);
  }
  switch (type) {
    case "folder_metadata":
      return "";
    case "info":
      return [
        "[basic]",
        'identifier = ""',
        'source = ""',
        'mode = "hash"',
        'type = "mod"',
        'RedirectUrl = ""',
        "hidden = false",
        "AllowEnableByAll = true",
        "alarm = false",
        "",
        "[dependencies]",
        "",
        "[conflicts]",
        "",
        "[DisplayName]",
        "",
        "[tip]",
        ""
      ].join("\n");
    case "remote":
      return [
        "[download]",
        'modrinth_projectid = ""',
        'modrinth_versionid = ""',
        'curseforge_projectid = ""',
        'curseforge_fileid = ""',
        "directUrl = []",
        'priority = ["curseforge", "modrinth", "directUrl"]',
        "",
        "[basic]",
        'identifier = ""',
        'source = ""',
        'mode = "hash"',
        'type = "mod"',
        'RedirectUrl = ""',
        "hidden = false",
        "AllowEnableByAll = true",
        "alarm = false",
        "",
        "[dependencies]",
        "",
        "[conflicts]",
        "",
        "[DisplayName]",
        "",
        "[tip]",
        ""
      ].join("\n");
    case "required":
      return [
        "[download]",
        'modrinth_projectid = ""',
        'modrinth_versionid = ""',
        'curseforge_projectid = ""',
        'curseforge_fileid = ""',
        "directUrl = []",
        'priority = ["curseforge", "modrinth", "directUrl"]',
        "",
        "[basic]",
        'identifier = ""',
        'source = ""',
        'mode = "hash"',
        'target = ""',
        `unzip = ${requiredBasicDefaults.unzip}`,
        "",
        "[dependencies]",
        ""
      ].join("\n");
    case "preset":
      return [
        "[basic]",
        'identifier = ""',
        "alarm = false",
        "",
        "[dependencies]",
        "",
        "[conflicts]",
        "",
        "[DisplayName]",
        "",
        "[tip]",
        ""
      ].join("\n");
    case "notice":
      return [
        "isNoticeEnabled = false",
        'ShowFrequency = "perlaunchmanager"',
        "",
        "[Title]",
        "",
        "[Subhead]",
        "enabled = false",
        "",
        "[ContentUrl]",
        "",
        "[Contents]",
        ""
      ].join("\n");
    case "redirect":
      return [
        'RedirectUrl = ""',
        'available = ""',
        "",
        "[DisplayName]",
        "",
        "[notice]",
        "",
        "[tip]",
        ""
      ].join("\n");
    case "update":
      return [
        "hidden = false",
        "",
        "[version]",
        'platform = "universal"',
        'version = ""',
        "",
        "[changelog]",
        "",
        "[file]",
        ""
      ].join("\n");
    case "version":
      return [
        "version = \"1.0.0\""
      ].join("\n");
    case "config":
      return [
        "[paths]",
        'dlcRoot = "DLC"',
        'taczRoot = "tacz"',
        'resourcepackRoot = "resourcepacks"',
        'datapackRoot = "datapacks"',
        "",
        "[ui]",
        "isEnableAllButtonShown = true",
        "isConfigButtonShown = false",
        "isUButtomShown = true",
        "isUpdateManagerOn = true",
        "isSelfUpdateAutoCheckOn = true",
        "isPresetFuncOn = true",
        "isPackFuncOn = true",
        "isPButtomShown = true",
        "showOnFirstRun = false",
        'complementMode = "separate"',
        "showDependencyReminder = false",
        "waitingTime = 0",
        "apiEnabled = false",
        "apiPort = 0",
        'apiToken = ""',
        'noticeDisplayMode = "manager_button"',
        'noticeButtonAnchor = "bottom_right"',
        "noticeButtonOffsetX = 0",
        "noticeButtonOffsetY = 0",
        'noticePanelAnchor = "top_left"',
        "noticePanelOffsetX = 0",
        "noticePanelOffsetY = 0",
        "noticePanelWidth = 0",
        "noticePanelHeight = 0",
        'titleAnchor = "auto"',
        "titleOffsetX = 0",
        "titleOffsetY = 0",
        'titleUpdateAnchor = "auto"',
        "titleUpdateOffsetX = 0",
        "titleUpdateOffsetY = 0",
        "",
        "[modpack]",
        'modpack = ""',
        'modpackUrl = ""',
        'updateGitRepo = ""',
        'updateGitApi = "auto"',
        'updateGitApiPath = ""',
        'packUpdateChannel = "all"',
        "",
        "[downloads]",
        "maxConcurrentDownloads = 5",
        "maxSegmentsPerFile = 4",
        "minSegmentMB = 20",
        "maxRetryCount = 2",
        "connectTimeoutSeconds = 10",
        "taskTimeoutSeconds = 60",
        'downloadMirrorMode = "official_only"',
        ""
      ].join("\n");
    case "pack":
      return [
        "[basic]",
        'identifier = ""',
        'version = "1.0.0"',
        'platform = "universal"',
        'gameVersion = ""',
        'modLoader = ""',
        'author = ""',
        "",
        "[modpack]",
        'modpack = ""',
        'base = ""',
        'dlc = ""',
        "",
        "[links]",
        'homepage = ""',
        'issue = ""',
        'sponsor = ""',
        "",
        "[dependencies]",
        "",
        "[conflicts]",
        "",
        "[DisplayName]",
        "",
        "[description]",
        ""
      ].join("\n");
    default:
      return "";
  }
}

function createEmptyTemplate40(type: DocumentType): string {
  switch (type) {
    case "info":
      return [
        "[basic]",
        'identifier = ""',
        'source = ""',
        'type = "mod"',
        'RedirectUrl = ""',
        "isInList = false",
        "hidden = false",
        "AllowEnableByAll = true",
        "alarm = false",
        "",
        "[dependencies]",
        "",
        "[conflicts]",
        "",
        "[DisplayName]",
        "",
        "[tip]",
        ""
      ].join("\n");
    case "remote":
      return [
        "[download]",
        'modrinth_projectid = ""',
        'modrinth_versionid = ""',
        'curseforge_projectid = ""',
        'curseforge_fileid = ""',
        "directUrl = []",
        'priority = ["curseforge", "modrinth", "directUrl"]',
        "",
        "[basic]",
        'identifier = ""',
        'source = ""',
        'type = "mod"',
        'RedirectUrl = ""',
        "isInList = false",
        "hidden = false",
        "AllowEnableByAll = true",
        "alarm = false",
        "",
        "[dependencies]",
        "",
        "[conflicts]",
        "",
        "[DisplayName]",
        "",
        "[tip]",
        ""
      ].join("\n");
    case "required":
      return [
        "[download]",
        'modrinth_projectid = ""',
        'modrinth_versionid = ""',
        'curseforge_projectid = ""',
        'curseforge_fileid = ""',
        "directUrl = []",
        'priority = ["curseforge", "modrinth", "directUrl"]',
        "",
        "[basic]",
        'identifier = ""',
        'source = ""',
        'target = ""',
        'RedirectUrl = ""',
        "isInList = false",
        "hidden = false",
        "",
        "[dependencies]",
        ""
      ].join("\n");
    case "preset":
      return [
        "[basic]",
        'identifier = ""',
        "alarm = false",
        "",
        "[dependencies]",
        "",
        "[conflicts]",
        "",
        "[DisplayName]",
        "",
        "[tip]",
        ""
      ].join("\n");
    case "notice":
      return [
        "isNoticeEnabled = false",
        "neverShow = false",
        'ShowFrequency = "perlaunchmanager"',
        "",
        "[Title]",
        "",
        "[Subhead]",
        "enabled = false",
        "",
        "[ContentUrl]",
        "",
        "[Contents]",
        ""
      ].join("\n");
    case "redirect":
      return [
        'RedirectUrl = ""',
        'available = ""',
        "",
        "[DisplayName]",
        "",
        "[notice]",
        "",
        "[tip]",
        ""
      ].join("\n");
    case "update":
      return [
        "hidden = false",
        "",
        "[version]",
        'platform = "universal"',
        'base = ""',
        'base_new = ""',
        'dlc = ""',
        'dlc_new = ""',
        "",
        "[changelog]",
        "",
        "[file]",
        ""
      ].join("\n");
    case "version":
      return [
        'base = "1.0.0"',
        'dlc = ""'
      ].join("\n");
    case "config":
      return [
        "[paths]",
        'dlcRoot = "DLC"',
        'taczRoot = "tacz"',
        'resourcepackRoot = "resourcepacks"',
        'datapackRoot = "datapacks"',
        "",
        "[ui]",
        "isEnableAllButtonShown = true",
        "isConfigButtonShown = false",
        "isUButtomShown = true",
        "isUpdateManagerOn = true",
        "isSelfUpdateAutoCheckOn = true",
        "isPresetFuncOn = true",
        "isPackFuncOn = true",
        "isPButtomShown = true",
        "ShowOnFirstRun = false",
        "WaitingTime = 0",
        "serverSupport = true",
        "apiEnabled = false",
        "apiPort = 0",
        'apiToken = ""',
        'noticeDisplayMode = "manager_button"',
        'noticeButtonAnchor = "bottom_right"',
        "noticeButtonOffsetX = 0",
        "noticeButtonOffsetY = 0",
        'noticePanelAnchor = "top_left"',
        "noticePanelOffsetX = 0",
        "noticePanelOffsetY = 0",
        "noticePanelWidth = 0",
        "noticePanelHeight = 0",
        'titleAnchor = "auto"',
        "titleOffsetX = 0",
        "titleOffsetY = 0",
        'titleUpdateAnchor = "auto"',
        "titleUpdateOffsetX = 0",
        "titleUpdateOffsetY = 0",
        "",
        "[modpack]",
        'modpack = ""',
        'modpackUrl = ""',
        'updateGitRepo = ""',
        "",
        "[downloads]",
        "maxConcurrentDownloads = 5",
        "maxSegmentsPerFile = 4",
        "minSegmentMB = 20",
        "maxRetryCount = 2",
        "connectTimeoutSeconds = 10",
        "taskTimeoutSeconds = 60",
        'downloadMirrorMode = "smart_precheck"',
        "downloadMirrorProbeCount = 3",
        'downloadMirrorProbeStrategy = "single_best"'
      ].join("\n");
    case "pack":
      return [
        "[basic]",
        'identifier = ""',
        'version = "1.0.0"',
        'platform = "universal"',
        'gameVersion = ""',
        'modLoader = ""',
        'author = ""',
        "",
        "[modpack]",
        'modpack = ""',
        'base = ""',
        'dlc = ""',
        "",
        "[links]",
        'homepage = ""',
        'issue = ""',
        'sponsor = ""',
        "",
        "[dependencies]",
        "",
        "[conflicts]",
        "",
        "[DisplayName]",
        "",
        "[description]",
        ""
      ].join("\n");
    default:
      return "";
  }
}

export function emptyStructuredModel(): StructuredModel {
  return {};
}
