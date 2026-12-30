import { DocumentSchema, DocumentType, ROOT_SECTION_KEY, SectionSchema } from "../models/editor";
import dlcDefinition from "../../../../src/main/resources/META-INF/dlc-manager/dlc-definition.json";
import { registerDefinition } from "../../../dclanguage/js/registry";

const typeOptions = [
  { value: "mod", label: "mod" },
  { value: "resourcepack", label: "resourcepack" },
  { value: "datapack", label: "datapack" },
  { value: "gunpack", label: "gunpack" },
  { value: "collection", label: "collection" },
  { value: "config", label: "config" },
  { value: "others", label: "others" }
];

const remoteTypeOptions = [
  ...typeOptions,
  { value: "dlcpack", label: "dlcpack" }
];

const priorityOptions = [
  { value: "modrinth", label: "modrinth" },
  { value: "curseforge", label: "curseforge" },
  { value: "directUrl", label: "directUrl" }
];

const downloadMirrorModeOptions = [
  { value: "official_only", label: "official_only" },
  { value: "mirror_only", label: "mirror_only" },
  { value: "official_first", label: "official_first" },
  { value: "mirror_first", label: "mirror_first" }
];

const packUpdateChannelOptions = [
  { value: "all", label: "all" },
  { value: "stable", label: "stable" },
  { value: "beta", label: "beta" },
  { value: "alpha", label: "alpha" },
  { value: "nightly", label: "nightly" }
];

const complementModeOptions = [
  { value: "separate", label: "separate" },
  { value: "inline", label: "inline" },
  { value: "unified", label: "unified" }
];

const basicFields = (options?: { includeType?: boolean; includeDlcPackType?: boolean; includeAppliedTarget?: boolean; targetOnlyFor?: string[]; includeCollectionInclude?: boolean }): SectionSchema => ({
  key: "basic",
  label: "[basic]",
  fields: [
    {
      key: "identifier",
      label: "identifier",
      kind: "text",
      help: "static.help.identifier"
    },
    {
      key: "mode",
      label: "mode",
      kind: "select",
      options: [{ value: "hash", label: "hash" }, { value: "name", label: "name" }],
      help: "static.help.matchMode"
    },
    {
      key: "source",
      label: "source",
      kind: "text",
      help: "static.help.fileName"
    },
    ...((options?.includeCollectionInclude ?? false)
      ? [{
          key: "include",
          label: "include",
          kind: "list" as const,
          visibleWhen: { sectionKey: "basic", fieldKey: "type", equals: "collection" },
          help: "static.help.collectionInclude"
        }]
      : []),
    {
      key: "__multiFileEnabled",
      label: "__multiFileEnabled",
      kind: "boolean",
      hiddenInForm: true
    },
    {
      key: "fileNames",
      label: "fileNames",
      kind: "list",
      hiddenInForm: true
    },
    ...((options?.includeType ?? true)
      ? [{
          key: "type",
          label: "type",
          kind: "select" as const,
          options: options?.includeDlcPackType ? remoteTypeOptions : typeOptions,
          help: "static.help.dlcType"
        }]
      : []),
    ...((options?.includeAppliedTarget ?? false)
      ? [{
          key: "target",
          label: "target",
          kind: "text" as const,
          ...((options?.targetOnlyFor && options.targetOnlyFor.length > 0)
            ? {
                visibleWhen: {
                  sectionKey: "basic",
                  fieldKey: "type",
                  oneOf: options.targetOnlyFor
                }
              }
            : {}),
          help: "static.help.target"
        }]
      : []),
    {
      key: "RedirectUrl",
      label: "RedirectUrl",
      kind: "text",
      help: "static.help.redirectUrl"
    },
    {
      key: "hidden",
      label: "hidden",
      kind: "boolean",
      help: "static.help.hiddenLibrary",
      toggleLabels: { checked: "static.label.hidden", unchecked: "static.label.hidden" }
    },
    {
      key: "AllowEnableByAll",
      label: "AllowEnableByAll",
      kind: "boolean",
      help: "static.help.allowEnableByAll"
    },
    {
      key: "alarm",
      label: "alarm",
      kind: "boolean",
      help: "static.help.alarm"
    }
  ]
});

const dlcLanguages = registerDefinition(dlcDefinition);
const requiredBasicFields = dlcLanguages.get("required")!.category(["basic"]).fields;

export const requiredBasicDefaults = Object.fromEntries(requiredBasicFields
  .filter((field) => field.defaultValue !== undefined)
  .map((field) => [field.name, field.defaultValue]));

const requiredBasicHelp: Record<string, string> = {
  identifier: "static.help.dependencyIdentifier",
  mode: "static.help.matchMode",
  source: "static.help.downloadFileName",
  target: "static.help.requiredAppliedTarget",
  unzip: "static.help.requiredUnzip"
};

const requiredBasicSection: SectionSchema = {
  key: "basic",
  label: "[basic]",
  fields: requiredBasicFields.map((field) => ({
    key: field.name,
    label: field.name,
    kind: field.type === "boolean" ? "boolean" : field.enumValues.length > 0 ? "select" : "text",
    ...(field.enumValues.length > 0
      ? { options: field.enumValues.map((value) => ({ value, label: value })) }
      : {}),
    help: requiredBasicHelp[field.name] ?? field.description,
    ...(field.name === "unzip"
      ? { toggleLabels: { checked: "static.label.extractZip", unchecked: "static.label.extractZip" } }
      : {}),
    ...(field.name === "target" ? { placeholder: "mods/" } : {})
  }))
};

const dependenciesSection: SectionSchema = {
  key: "dependencies",
  label: "[dependencies]",
  fields: [
    {
      key: "entries",
      label: "dependencies",
      kind: "list",
      help: "static.help.dependencies"
    }
  ]
};

const conflictsSection: SectionSchema = {
  key: "conflicts",
  label: "[conflicts]",
  fields: [
    {
      key: "entries",
      label: "conflicts",
      kind: "list",
      help: "static.help.conflicts"
    }
  ]
};

const collectionRemoteSection: SectionSchema = {
  key: "remote",
  label: "[remote.*]",
  fields: [
    { key: "identifier", label: "identifier", kind: "text" },
    { key: "source", label: "source", kind: "text" },
    { key: "target", label: "target", kind: "text", help: "static.help.target" },
    { key: "modrinth_projectid", label: "modrinth_projectid", kind: "text", help: "static.help.modrinthProject" },
    { key: "modrinth_versionid", label: "modrinth_versionid", kind: "text", help: "static.help.modrinthVersion" },
    { key: "curseforge_projectid", label: "curseforge_projectid", kind: "text", help: "static.help.curseforgeProject" },
    { key: "curseforge_fileid", label: "curseforge_fileid", kind: "text", help: "static.help.curseforgeFile" },
    { key: "directUrl", label: "directUrl", kind: "list", help: "static.help.directUrl" },
    { key: "priority", label: "priority", kind: "ordered-select-list", options: priorityOptions, help: "static.help.priority" }
  ]
};

const packBasicSection: SectionSchema = {
  key: "basic",
  label: "[basic]",
  fields: [
    {
      key: "identifier",
      label: "identifier",
      kind: "text",
      help: "static.help.packIdentifier"
    },
    {
      key: "version",
      label: "version",
      kind: "text",
      help: "static.help.packVersion"
    },
    {
      key: "platform",
      label: "platform",
      kind: "select",
      options: [
        { value: "universal", label: "universal" },
        { value: "client", label: "client" },
        { value: "server", label: "server" }
      ],
      help: "static.help.packPlatform"
    },
    {
      key: "gameVersion",
      label: "gameVersion",
      kind: "text",
      help: "static.help.packGameVersion"
    },
    {
      key: "modLoader",
      label: "modLoader",
      kind: "text",
      help: "static.help.packModLoader"
    },
    {
      key: "author",
      label: "author",
      kind: "list",
      help: "static.help.packAuthor"
    }
  ]
};

const packModpackSection: SectionSchema = {
  key: "modpack",
  label: "[modpack]",
  fields: [
    {
      key: "modpack",
      label: "modpack",
      kind: "list",
      help: "static.help.packModpack"
    },
    {
      key: "base",
      label: "base",
      kind: "list",
      help: "static.help.packBase"
    },
    {
      key: "dlc",
      label: "dlc",
      kind: "list",
      help: "static.help.packDlc"
    }
  ]
};

const packLinksSection: SectionSchema = {
  key: "links",
  label: "[links]",
  fields: [
    {
      key: "homepage",
      label: "homepage",
      kind: "text",
      help: "static.help.packHomepage"
    },
    {
      key: "issue",
      label: "issue",
      kind: "text",
      help: "static.help.packIssue"
    },
    {
      key: "sponsor",
      label: "sponsor",
      kind: "text",
      help: "static.help.packSponsor"
    },
    {
      key: "__localizedLinks",
      label: "localized links",
      kind: "localized-link-group",
      help: "static.help.packLocalizedLinks"
    }
  ]
};

const configPathsSection: SectionSchema = {
  key: "paths",
  label: "[paths]",
  fields: [
    { key: "dlcRoot", label: "dlcRoot", kind: "text", help: "static.help.configDlcRoot" },
    { key: "taczRoot", label: "taczRoot", kind: "text", help: "static.help.configTaczRoot" },
    { key: "resourcepackRoot", label: "resourcepackRoot", kind: "text", help: "static.help.configResourcepackRoot" },
    { key: "datapackRoot", label: "datapackRoot", kind: "text", help: "static.help.configDatapackRoot" }
  ]
};

const configUiSection: SectionSchema = {
  key: "ui",
  label: "[ui]",
  fields: [
    ...dlcLanguages.get("config")!.category(["ui"]).fields
      .filter((field) => field.name === "backgroundImage")
      .map(({ name }) => ({ key: name, label: name, kind: "text" as const, help: "static.help.configBackgroundImage" })),
    { key: "isEnableAllButtonShown", label: "isEnableAllButtonShown", kind: "boolean", help: "static.help.configEnableAllButton" },
    { key: "isConfigButtonShown", label: "isConfigButtonShown", kind: "boolean", help: "static.help.configConfigButton" },
    { key: "isUButtomShown", label: "isUButtomShown", kind: "boolean", help: "static.help.configUButton" },
    { key: "isUpdateManagerOn", label: "isUpdateManagerOn", kind: "boolean", help: "static.help.configUpdateManager" },
    { key: "isSelfUpdateAutoCheckOn", label: "isSelfUpdateAutoCheckOn", kind: "boolean", help: "static.help.configSelfUpdateAutoCheck" },
    { key: "isPresetFuncOn", label: "isPresetFuncOn", kind: "boolean", help: "static.help.configPresetFunc" },
    { key: "isPackFuncOn", label: "isPackFuncOn", kind: "boolean", help: "static.help.configPackFunc" },
    { key: "isPButtomShown", label: "isPButtomShown", kind: "boolean", help: "static.help.configPButton" },
    { key: "showOnFirstRun", label: "showOnFirstRun", kind: "boolean", help: "static.help.configShowOnFirstRun" },
    { key: "complementMode", label: "complementMode", kind: "select", options: complementModeOptions, help: "static.help.configComplementMode" },
    { key: "showDependencyReminder", label: "showDependencyReminder", kind: "boolean", help: "static.help.configShowDependencyReminder" },
    { key: "waitingTime", label: "waitingTime", kind: "number", help: "static.help.configWaitingTime" },
    { key: "apiEnabled", label: "apiEnabled", kind: "boolean", help: "static.help.configApiEnabled" },
    { key: "apiPort", label: "apiPort", kind: "number", help: "static.help.configApiPort" },
    { key: "apiToken", label: "apiToken", kind: "text", help: "static.help.configApiToken" },
    { key: "noticeDisplayMode", label: "noticeDisplayMode", kind: "text", help: "static.help.configNoticeDisplayMode" },
    { key: "noticeButtonAnchor", label: "noticeButtonAnchor", kind: "text", help: "static.help.configNoticeButtonAnchor" },
    { key: "noticeButtonOffsetX", label: "noticeButtonOffsetX", kind: "number", help: "static.help.configNoticeButtonOffset" },
    { key: "noticeButtonOffsetY", label: "noticeButtonOffsetY", kind: "number", help: "static.help.configNoticeButtonOffset" },
    { key: "noticePanelAnchor", label: "noticePanelAnchor", kind: "text", help: "static.help.configNoticePanelAnchor" },
    { key: "noticePanelOffsetX", label: "noticePanelOffsetX", kind: "number", help: "static.help.configNoticePanelOffset" },
    { key: "noticePanelOffsetY", label: "noticePanelOffsetY", kind: "number", help: "static.help.configNoticePanelOffset" },
    { key: "noticePanelWidth", label: "noticePanelWidth", kind: "number", help: "static.help.configNoticePanelSize" },
    { key: "noticePanelHeight", label: "noticePanelHeight", kind: "number", help: "static.help.configNoticePanelSize" },
    { key: "titleAnchor", label: "titleAnchor", kind: "text", help: "static.help.configTitleAnchor" },
    { key: "titleOffsetX", label: "titleOffsetX", kind: "number", help: "static.help.configTitleOffset" },
    { key: "titleOffsetY", label: "titleOffsetY", kind: "number", help: "static.help.configTitleOffset" },
    { key: "titleUpdateAnchor", label: "titleUpdateAnchor", kind: "text", help: "static.help.configTitleUpdateAnchor" },
    { key: "titleUpdateOffsetX", label: "titleUpdateOffsetX", kind: "number", help: "static.help.configTitleUpdateOffset" },
    { key: "titleUpdateOffsetY", label: "titleUpdateOffsetY", kind: "number", help: "static.help.configTitleUpdateOffset" }
  ]
};

const updateGitApiOptions = dlcLanguages.get("config")!.category(["modpack"]).fields
  .find((field) => field.name === "updateGitApi")!.enumValues.map((value) => ({ value, label: value }));

const configModpackSection: SectionSchema = {
  key: "modpack",
  label: "[modpack]",
  fields: [
    { key: "modpack", label: "modpack", kind: "text", help: "static.help.configModpack" },
    { key: "modpackUrl", label: "modpackUrl", kind: "text", help: "static.help.configModpackUrl" },
    { key: "updateGitRepo", label: "updateGitRepo", kind: "text", help: "static.help.configUpdateGitRepo" },
    { key: "updateGitApi", label: "updateGitApi", kind: "select", options: updateGitApiOptions, help: "static.help.configUpdateGitApi" },
    {
      key: "updateGitApiPath",
      label: "updateGitApiPath",
      kind: "text",
      visibleWhen: { sectionKey: "modpack", fieldKey: "updateGitApi", equals: "custom" },
      placeholder: "/api/v5/repos/{owner}/{repo}/releases",
      help: "static.help.configUpdateGitApiPath"
    },
    { key: "autoUpdate", label: "autoUpdate", kind: "boolean", help: "static.help.configModpackAutoUpdate" },
    { key: "forceUpdate", label: "forceUpdate", kind: "boolean", help: "static.help.configModpackForceUpdate" },
    { key: "packUpdateChannel", label: "packUpdateChannel", kind: "select", options: packUpdateChannelOptions, help: "static.help.configPackUpdateChannel" }
  ]
};

const configDownloadsSection: SectionSchema = {
  key: "downloads",
  label: "[downloads]",
  fields: [
    { key: "maxConcurrentDownloads", label: "maxConcurrentDownloads", kind: "number", help: "static.help.configMaxConcurrentDownloads" },
    { key: "maxSegmentsPerFile", label: "maxSegmentsPerFile", kind: "number", help: "static.help.configMaxSegmentsPerFile" },
    { key: "minSegmentMB", label: "minSegmentMB", kind: "number", help: "static.help.configMinSegmentMB" },
    { key: "maxRetryCount", label: "maxRetryCount", kind: "number", help: "static.help.configMaxRetryCount" },
    { key: "connectTimeoutSeconds", label: "connectTimeoutSeconds", kind: "number", help: "static.help.configConnectTimeoutSeconds" },
    { key: "taskTimeoutSeconds", label: "taskTimeoutSeconds", kind: "number", help: "static.help.configTaskTimeoutSeconds" },
    { key: "downloadMirrorMode", label: "downloadMirrorMode", kind: "select", options: downloadMirrorModeOptions, help: "static.help.configDownloadMirrorMode" }
  ]
};

const displayNameSection: SectionSchema = {
  key: "DisplayName",
  label: "[DisplayName]",
  dynamicLocale: {
    valueKind: "textarea",
    help: "static.help.displayName"
  },
  fields: []
};

const tipSection: SectionSchema = {
  key: "tip",
  label: "[tip]",
  dynamicLocale: {
    valueKind: "textarea",
    help: "static.help.tip"
  },
  fields: []
};

const alarmSection: SectionSchema = {
  key: "Alarm",
  label: "[Alarm]",
  dynamicLocale: {
    valueKind: "textarea",
    help: "static.help.alarmText"
  },
  fields: []
};

const localeTextSection = (key: string, label: string, help: string): SectionSchema => ({
  key,
  label,
  dynamicLocale: {
    valueKind: "text",
    help
  },
  fields: []
});

const localeTextareaSection = (key: string, label: string, help: string): SectionSchema => ({
  key,
  label,
  dynamicLocale: {
    valueKind: "textarea",
    help
  },
  fields: []
});

export const documentSchemas: Record<DocumentType, DocumentSchema> = {
  info: {
    type: "info",
    label: "Info",
    summary: "static.summary.info",
    defaultFileName: "info.dc",
    supportsStructured: true,
    sections: [
      basicFields({ includeAppliedTarget: true, targetOnlyFor: ["others", "config"], includeCollectionInclude: true }),
      dependenciesSection,
      conflictsSection,
      displayNameSection,
      tipSection,
      alarmSection
    ],
    prefixSections: [
      {
        prefix: "remote",
        template: collectionRemoteSection,
        visibleWhen: { sectionKey: "basic", fieldKey: "type", equals: "collection" }
      }
    ]
  },
  remote: {
    type: "remote",
    label: "Remote",
    summary: "static.summary.remote",
    defaultFileName: "remote.dc",
    supportsStructured: true,
    sections: [
      {
        key: "download",
        label: "[download]",
        fields: [
          {
            key: "modrinth_projectid",
            label: "modrinth_projectid",
            kind: "text",
            help: "static.help.modrinthProject"
          },
          {
            key: "modrinth_versionid",
            label: "modrinth_versionid",
            kind: "text",
            help: "static.help.modrinthVersion"
          },
          {
            key: "curseforge_projectid",
            label: "curseforge_projectid",
            kind: "text",
            help: "static.help.curseforgeProject"
          },
          {
            key: "curseforge_fileid",
            label: "curseforge_fileid",
            kind: "text",
            help: "static.help.curseforgeFile"
          },
          {
            key: "directUrl",
            label: "directUrl",
            kind: "list",
            help: "static.help.directUrl"
          },
          {
            key: "priority",
            label: "priority",
            kind: "ordered-select-list",
            options: priorityOptions,
            help: "static.help.priority"
          }
        ]
      },
      basicFields({ includeDlcPackType: true, includeAppliedTarget: true, targetOnlyFor: ["others"] }),
      dependenciesSection,
      conflictsSection,
      displayNameSection,
      tipSection,
      alarmSection
    ]
  },
  required: {
    type: "required",
    label: "Required",
    summary: "static.summary.required",
    defaultFileName: "required.dc",
    supportsStructured: true,
    sections: [
      {
        key: "download",
        label: "[download]",
        fields: [
          {
            key: "modrinth_projectid",
            label: "modrinth_projectid",
            kind: "text",
            help: "static.help.modrinthProject"
          },
          {
            key: "modrinth_versionid",
            label: "modrinth_versionid",
            kind: "text",
            help: "static.help.modrinthVersion"
          },
          {
            key: "curseforge_projectid",
            label: "curseforge_projectid",
            kind: "text",
            help: "static.help.curseforgeProject"
          },
          {
            key: "curseforge_fileid",
            label: "curseforge_fileid",
            kind: "text",
            help: "static.help.curseforgeFile"
          },
          {
            key: "directUrl",
            label: "directUrl",
            kind: "list",
            help: "static.help.directUrl"
          },
          {
            key: "priority",
            label: "priority",
            kind: "ordered-select-list",
            options: priorityOptions,
            help: "static.help.priority"
          }
        ]
      },
      requiredBasicSection,
      dependenciesSection
    ]
  },
  preset: {
    type: "preset",
    label: "Preset",
    summary: "static.summary.preset",
    defaultFileName: "preset.dc",
    supportsStructured: true,
    sections: [
      {
        key: "basic",
        label: "[basic]",
        fields: [
          {
            key: "identifier",
            label: "identifier",
            kind: "text",
            help: "static.help.presetIdentifier"
          },
          {
            key: "alarm",
            label: "alarm",
            kind: "boolean",
            help: "static.help.presetAlarm"
          }
        ]
      },
      dependenciesSection,
      conflictsSection,
      displayNameSection,
      tipSection,
      alarmSection
    ]
  },
  notice: {
    type: "notice",
    label: "Notice",
    summary: "static.summary.notice",
    defaultFileName: "notice.dc",
    supportsStructured: true,
    sections: [
      {
        key: ROOT_SECTION_KEY,
        label: "static.label.rootFields",
        fields: [
          {
            key: "isNoticeEnabled",
            label: "isNoticeEnabled",
            kind: "boolean",
            help: "static.help.noticeEnabled",
            toggleLabels: { checked: "static.label.enabled", unchecked: "static.label.enabled" }
          },
          {
            key: "ShowFrequency",
            label: "ShowFrequency",
            kind: "select",
            options: [
              { value: "perlaunchmanager", label: "perlaunchmanager" },
              { value: "pergamesession", label: "pergamesession" },
              { value: "perlaunchgame", label: "perlaunchgame" },
              { value: "once", label: "once" }
            ],
            help: "static.help.noticeFrequency"
          }
        ]
      },
      {
        ...localeTextareaSection("Title", "[Title]", "static.help.noticeTitle")
      },
      {
        key: "Subhead",
        label: "[Subhead]",
        dynamicLocale: {
          valueKind: "textarea",
          help: "static.help.noticeSubhead"
        },
        fields: [
          {
            key: "enabled",
            label: "enabled",
            kind: "boolean",
            help: "static.help.noticeSubheadEnabled",
            toggleLabels: { checked: "static.label.enabled", unchecked: "static.label.enabled" }
          }
        ]
      },
      {
        ...localeTextSection("ContentUrl", "[ContentUrl]", "static.help.noticeContentUrl")
      },
      {
        ...localeTextareaSection("Contents", "[Contents]", "static.help.noticeContents"),
        dynamicLocale: {
          valueKind: "textarea",
          help: "static.help.noticeContents",
          toolbarMode: "mc-markdown"
        }
      }
    ]
  },
  redirect: {
    type: "redirect",
    label: "Redirect",
    summary: "static.summary.redirect",
    defaultFileName: "redirect.dc",
    supportsStructured: true,
    sections: [
      {
        key: ROOT_SECTION_KEY,
        label: "static.label.rootFields",
        fields: [
          {
            key: "RedirectUrl",
            label: "RedirectUrl",
            kind: "text",
            help: "static.help.redirectTarget"
          },
          {
            key: "available",
            label: "available",
            kind: "language-visibility",
            help: "static.help.visibility"
          }
        ]
      },
      {
        ...localeTextareaSection("DisplayName", "[DisplayName]", "static.help.listName")
      },
      {
        ...localeTextareaSection("notice", "[notice]", "static.help.redirectNotice")
      },
      tipSection
    ]
  },
  update: {
    type: "update",
    label: "Update",
    summary: "static.summary.update",
    defaultFileName: "update.dc",
    supportsStructured: true,
    sections: [
      {
        key: ROOT_SECTION_KEY,
        label: "static.label.rootFields",
        fields: [
          {
            key: "hidden",
            label: "hidden",
            kind: "boolean",
            help: "static.help.updateHidden",
            toggleLabels: { checked: "static.label.hidden", unchecked: "static.label.hidden" }
          },
          {
            key: "UpdateDLCM",
            label: "UpdateDLCM",
            kind: "text",
            help: "static.help.updateDlcm"
          }
        ]
      },
      {
        key: "version",
        label: "[version]",
        fields: [
          {
            key: "platform",
            label: "platform",
            kind: "select",
            options: [
              { value: "universal", label: "universal" },
              { value: "client", label: "client" },
              { value: "server", label: "server" }
            ],
            help: "static.help.updatePlatform"
          },
          {
            key: "version",
            label: "version",
            kind: "text",
            help: "static.help.updateVersion"
          },
          {
            key: "version_new",
            label: "version_new",
            kind: "text",
            help: "static.help.updateVersionNew"
          },
          {
            key: "base",
            label: "base",
            kind: "text",
            hiddenInForm: true,
            help: "static.help.updateBase"
          },
          {
            key: "base_new",
            label: "base_new",
            kind: "text",
            hiddenInForm: true,
            help: "static.help.updateBaseNew"
          },
          {
            key: "dlc",
            label: "dlc",
            kind: "text",
            hiddenInForm: true,
            help: "static.help.updateDlc"
          },
          {
            key: "dlc_new",
            label: "dlc_new",
            kind: "text",
            hiddenInForm: true,
            help: "static.help.updateDlcNew"
          }
        ]
      },
      {
        ...localeTextareaSection("changelog", "[changelog]", "static.help.changelog"),
        dynamicLocale: {
          valueKind: "textarea",
          help: "static.help.changelog",
          toolbarMode: "mc-markdown"
        }
      },
      {
        key: "file_del",
        label: "[file].del",
        fields: [
          {
            key: "entries",
            label: "entries",
            kind: "update-file-del",
            help: "static.help.updateDeletePath"
          }
        ]
      },
      {
        key: "file_add",
        label: "[file].add",
        fields: [
          {
            key: "entries",
            label: "entries",
            kind: "update-file-add",
            help: "static.help.updateAddRule"
          }
        ]
      },
      {
        key: "file_move",
        label: "[file].move",
        fields: [
          {
            key: "entries",
            label: "entries",
            kind: "update-file-move",
            help: "static.help.updateMoveRule"
          }
        ]
      },
      {
        key: "file_modify",
        label: "[file].modify",
        description: "static.help.updateModifyRaw",
        fields: []
      }
    ]
  },
  version: {
    type: "version",
    label: "Version",
    summary: "static.summary.version",
    defaultFileName: "version.dc",
    supportsStructured: true,
    sections: [
      {
        key: ROOT_SECTION_KEY,
        label: "static.label.rootFields",
        fields: [
          {
            key: "version",
            label: "version",
            kind: "text",
            help: "static.help.version"
          },
          {
            key: "base",
            label: "base",
            kind: "text",
            hiddenInForm: true,
            help: "static.help.versionBase"
          },
          {
            key: "dlc",
            label: "dlc",
            kind: "text",
            hiddenInForm: true,
            help: "static.help.versionDlc"
          }
        ]
      }
    ]
  },
  config: {
    type: "config",
    label: "Config",
    summary: "static.summary.config",
    defaultFileName: "config.dc",
    supportsStructured: true,
    sections: [
      configPathsSection,
      configUiSection,
      configModpackSection,
      configDownloadsSection
    ]
  },
  folder_metadata: {
    type: "folder_metadata",
    label: "Folder Metadata",
    summary: "static.summary.folderMetadata",
    defaultFileName: "_metadata.dc",
    supportsStructured: true,
    sections: [],
    sectionTemplate: {
      key: "*",
      label: "*",
      fields: dlcLanguages.get("folder_metadata")!.category(["*"]).fields
        .filter((field) => field.name !== "*").map((field) => ({
          key: field.name,
          label: field.name,
          kind: field.type === "integer" || field.type === "number" ? "number" : "text"
        }))
    }
  },
  pack: {
    type: "pack",
    label: "DLC Pack",
    summary: "static.summary.pack",
    defaultFileName: "pack.dc",
    supportsStructured: true,
    sections: [
      packBasicSection,
      packModpackSection,
      packLinksSection,
      dependenciesSection,
      conflictsSection,
      displayNameSection,
      {
        ...localeTextareaSection("description", "[description]", "static.help.packDescription"),
        dynamicLocale: {
          valueKind: "textarea",
          help: "static.help.packDescription",
          toolbarMode: "mc-markdown"
        }
      }
    ]
  },
  required_notice: {
    type: "required_notice",
    label: "Required Notice",
    summary: "static.summary.requiredNotice",
    defaultFileName: "notice.dc",
    supportsStructured: false,
    sections: []
  }
};

export const orderedDocumentTypes: DocumentType[] = [
  "info",
  "remote",
  "required",
  "preset",
  "notice",
  "redirect",
  "update",
  "version",
  "config",
  "pack",
  "folder_metadata"
];

export const configurableDocumentTypes: DocumentType[] = [
  "info",
  "remote",
  "required",
  "preset",
  "notice",
  "redirect",
  "update",
  "version",
  "config",
  "pack",
  "folder_metadata"
];
