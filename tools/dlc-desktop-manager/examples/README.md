[简体中文](README.zh.md) · [Back to Desktop Manager](../README.md)

# Customize a modpack home screen

Copy the [desktop](desktop) folder into the game's `config/dlc_manager/` directory and select the instance again. **Field guide** opens an interactive page. **Choose a preset** takes players straight to their presets. Include the folder with your modpack when you distribute it.

## Arrange the home screen

Edit `desktop/extension.dc`. This example puts the guide before the wiki, changes the first primary button to open presets, and shortens the More actions menu.

```dc
[home]
header = ["guide", "wiki"]
actions = ["local", "remote"]
shortcuts = ["config", "mods", "diagnostics"]
showLinks = false

[controls.guide]
label = "Field guide"
labelZh = "探索手册"
action = "page"
entry = "index.html"

[controls.local]
action = "presets"
label = "Choose a preset"
```

| Field | Effect |
| --- | --- |
| `title` | Replace the instance name on the home screen |
| `header` | Up to two buttons below the title |
| `actions` | Up to two main buttons at the bottom, with emphasis on the first |
| `shortcuts` | Up to 12 entries in More actions |
| `showOverview`, `showVersion` | Show or hide the overview and Minecraft version |
| `showLinks`, `showDirectory` | Show or hide the right sidebar and the directory shortcut and path |

Buttons appear in list order. Omit a field to keep its default, or use `[]` to hide a group. To add a button, include its name in a list and define its action and label in `[controls.name]`. Reuse an existing name to change what that button does. Chinese uses `labelZh` when supplied. Otherwise the button uses `label` or its action's default name.

## Available actions

| Action | Opens |
| --- | --- |
| `local`, `remote` | Local or remote workspace |
| `presets`, `packs`, `updates`, `downloads` | Presets, add-on packs, updates or missing downloads |
| `config`, `notice`, `diagnostics` | Instance configuration, notice or diagnostics |
| `folder`, `mods` | Game directory or mods folder |
| `wiki` | The current instance's `[modpack]` → `modpackUrl` in `config.dc`. Hidden if the link is missing or invalid. |
| `page` | A local HTML page specified by `entry` |

## Create an interactive page

Start with [index.html](desktop/index.html), [guide.css](desktop/guide.css) and [guide.js](desktop/guide.js) to build checklists, tabs, illustrated guides or tutorials. Different buttons can open different pages. The page receives the interface language as a `lang` query parameter (`zh-CN` or `en-US`).

Keep pages, stylesheets, scripts, images and fonts under `desktop/`. Use relative paths, an `.html` entry file and a maximum of 8 MiB per resource. Include all content locally so the page works offline. Switch away and back to preview edits. If the default layout appears, check button names, list lengths and entry paths.

## Distribute a plugin with your modpack

Copy [journal](desktop/plugins/journal) into `config/dlc_manager/desktop/plugins/`, reselect the modpack and open **More actions → Journey checklist**. Check an item, close the page and reopen it to see your progress. Select **Open presets** to go to the preset list. Players can turn individual plugins on or off under **Plugins** for the corresponding modpack in the **Modpack library**.

Give each plugin a folder containing its [plugin.dc](desktop/plugins/journal/plugin.dc), [page](desktop/plugins/journal/index.html), [stylesheet](desktop/plugins/journal/journal.css) and [script](desktop/plugins/journal/journal.js). The plugin ID must match the folder name. Use 1–48 lowercase English letters, digits, hyphens or underscores, starting with a letter or digit. Use paths relative to the plugin folder and keep each resource within 8 MiB.

```dc
[plugin]
id = "journal"
api = 1
name = "Journey checklist"
nameZh = "出发清单"
version = "1.0"
capabilities = ["context", "storage", "navigate"]

[contribute]
shortcuts = ["journal"]

[controls.journal]
label = "Journey checklist"
labelZh = "出发清单"
action = "page"
entry = "index.html"
```

The manager applies `desktop/extension.dc` first, then loads up to 32 plugins. Plugins run in ascending `priority` order (−100 to 100, default 0), with ties sorted by plugin ID. A list in `[home]` replaces that group of buttons. A list in `[contribute]` appends to it. The example adds one item to the existing menu. Each group must still fit within the limits above after combining plugins.

## Use the page API

In the plugin HTML, include `<script defer src="dlc.js"></script>` before your own script. The manager supplies `dlc.js`; you don't need to bundle it. All methods return promises. Declare just the permissions your page needs in `capabilities`.

| Permission | Method | Purpose |
| --- | --- | --- |
| `context` | `await dlc.context()` | Read the plugin ID, modpack name, Minecraft version, theme and language (`id`, `packName`, `version`, `theme`, `language`) |
| `storage` | `await dlc.get("completed")` | Read a string saved for this plugin in the current modpack, or `null` if unset |
| `storage` | `await dlc.set("completed", "preset")` | Save a string separately for each modpack |
| `navigate` | `await dlc.open("presets")` | Request navigation after a player clicks a button |

Use 1–64 English letters, digits, hyphens or underscores for keys and up to 4,096 characters per value. Each plugin can store up to 128 entries per modpack, with a total limit of 64 KiB.

A plugin page can request navigation once each time it opens. Call `dlc.open` directly in the click handler. Supported destinations are `local`, `remote`, `presets`, `packs`, `updates`, `downloads`, `notice` and `config`. Show a helpful message if a permission is missing or a request fails.
