[English](README.md) · [返回桌面管理器](../README.zh.md)

# 自定义整合包首页

把 [desktop](desktop) 文件夹复制到游戏目录的 `config/dlc_manager/` 下，重新选择实例。点击 **探索手册** 可以翻阅本地页面；点击 **选择预设** 会直接进入预设列表。发布整合包时连同文件夹一起分发即可。

## 安排首页

编辑 `desktop/extension.dc`。以下示例把手册放在百科前面，将第一个主按钮改为预设入口，并精简更多操作菜单。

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
labelZh = "选择预设"
```

| 字段 | 效果 |
| --- | --- |
| `title` | 自定义首页标题，默认显示实例名称 |
| `header` | 标题下方的按钮，最多 2 个 |
| `actions` | 底部主按钮，最多 2 个，首个按钮突出显示 |
| `shortcuts` | 更多操作菜单，最多 12 项 |
| `showOverview`、`showVersion` | 是否显示概览、Minecraft 版本 |
| `showLinks`、`showDirectory` | 是否显示右侧链接、底部目录入口和路径 |

按钮按列表顺序显示。省略一项沿用默认值，填 `[]` 可隐藏整组按钮。要添加按钮，把自定义名称放入列表，再用 `[controls.名称]` 指定动作和文字。使用已有名称可更改原按钮的行为。中文优先显示 `labelZh`，其他情况显示 `label` 或动作的默认名称。

## 可选动作

| 动作 | 打开内容 |
| --- | --- |
| `local`、`remote` | 本地、远程工作区 |
| `presets`、`packs`、`updates`、`downloads` | 预设、拓展包、更新、补全下载 |
| `config`、`notice`、`diagnostics` | 实例配置、公告、诊断 |
| `folder`、`mods` | 游戏目录、模组目录 |
| `wiki` | 当前实例 `config.dc` 中 `[modpack]` 的 `modpackUrl`；未设置有效链接时隐藏 |
| `page` | `entry` 指向的本地 HTML 页面 |

## 制作交互页面

从 [index.html](desktop/index.html)、[guide.css](desktop/guide.css) 和 [guide.js](desktop/guide.js) 开始，可以制作任务清单、选项卡、图鉴或新手教程。不同按钮可打开不同的页面。页面可以从地址参数 `lang` 读取界面语言（`zh-CN` 或 `en-US`）。

把页面、样式、脚本、图片和字体放在 `desktop/` 内，用相对路径引用。入口文件使用 `.html`，单个资源最大 8 MiB。请把需要的内容随包提供，页面不依赖外部网站。修改后重新选择实例预览；若首页恢复默认布局，检查按钮名称、列表长度与入口文件路径。

## 随整合包分发插件

复制 [journal](desktop/plugins/journal) 到 `config/dlc_manager/desktop/plugins/`，重新选择整合包，在 **更多操作 → 出发清单** 中勾选准备事项。关闭页面再打开，已完成的事项会保留。点击 **打开预设** 可以前往预设列表。玩家可以在 **整合包库** 的对应实例中打开 **插件**，单独启用或停用插件。

每个插件使用独立文件夹，将 [plugin.dc](desktop/plugins/journal/plugin.dc)、[页面](desktop/plugins/journal/index.html)、[样式](desktop/plugins/journal/journal.css) 和 [脚本](desktop/plugins/journal/journal.js) 放在一起。插件 ID 必须与目录名相同，使用 1 至 48 个小写英文字母、数字、短横线或下划线，首字符为字母或数字。页面和资源路径相对于插件目录，单个资源最大 8 MiB。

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

管理器先应用 `desktop/extension.dc`，再加载最多 32 个插件。`priority` 从低到高生效（−100 到 100，默认 0），相同优先级按插件 ID 排序。`[home]` 中的列表会替换该组按钮，`[contribute]` 则在末尾追加。上例在原有快捷菜单后加一项。合并后的数量也要满足首页各区域的上限。

## 使用页面接口

在插件 HTML 中先引入 `<script defer src="dlc.js"></script>`，再引入自己的脚本。管理器提供 `dlc.js`，无需随包复制。所有方法都返回 Promise，按需在 `capabilities` 中声明权限。

| 权限 | 方法 | 用途 |
| --- | --- | --- |
| `context` | `await dlc.context()` | 读取插件 ID、整合包名称、Minecraft 版本、主题和语言（`id`、`packName`、`version`、`theme`、`language`） |
| `storage` | `await dlc.get("completed")` | 读取当前实例中本插件保存的字符串；未保存时为 `null` |
| `storage` | `await dlc.set("completed", "preset")` | 保存字符串；不同整合包各自记录进度 |
| `navigate` | `await dlc.open("presets")` | 在玩家点击后请求打开管理器页面 |

键名使用 1 至 64 个英文字母、数字、短横线或下划线，单个值最多 4096 个字符。每个插件在一个实例中最多保存 128 项，合计不超过 64 KiB。

每次打开插件页面可以请求一次跳转。请在点击事件中直接调用 `dlc.open`，支持 `local`、`remote`、`presets`、`packs`、`updates`、`downloads`、`notice` 和 `config`。若权限不足或请求失败，请在页面上给出提示。
