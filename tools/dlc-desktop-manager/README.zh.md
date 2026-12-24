# DLC Desktop Manager

[English](README.md)

基于 **Kotlin**、**Compose Desktop** 与 **Nucleus WebView**（系统 WebView2 / WKWebView / WebKit2GTK）构建的独立桌面端 DLC 管理器。原生文件对话框通过操作系统内置子进程实现（macOS 使用 `osascript` AppleScriptObjC、Windows 使用 PowerShell、Linux 使用 `zenity`/`kdialog`），不再依赖 FileKit 或 JNA。该模块将外部管理器从 Java + JavaFX 迁移至地道 Kotlin 写法，通过复用操作系统内置 Web 引擎、移除桌面端反射/JNA 以及移除内置字体（改用系统原生字体）来尽可能减小分发体积。

## 功能

- **启动器首页**：左栏和整合包库共用已保存的 MC 目录。点击「管理 DLC」直接进入当前实例，远程同步也使用当前目录。首页只读显示整合包图标、版本、百科、活动、公告和更新。首页和管理页共用同一个 Compose 窗口及单实例锁，只有 DC Editor 使用系统 WebView。
- **作者工具入口**：左上角默认仅显示 DLC 管理器图标。在左下角「管理器设置 → 作者工具」中启用快捷入口后，可选择「仅图标」或「图标＋文字」。点击按钮直接进入当前窗口的作者工具，返回时保留整合包选择。关闭入口后仍可通过右下角「更多操作 → 整合包作者工具」进入。两个选项保存在启动器配置中，切换整合包不影响选择。
- **切换界面**：右上角双向箭头在启动器与原版外置管理器之间切换，返回所选界面的首页。两套界面共用整合包选择，重启后沿用上次界面。原版首页提供本地管理器、远程管理器和整合包作者工具，未绑定整合包时可在本地管理器中选择游戏目录。
- **外观与下载**：在「管理器设置 → 通用与外观」中分别设置两套界面的明暗模式。启动器还可设置主题样式和整合包背景。两套界面共用局域网 HTTP 代理，限于 CurseForge、Modrinth 及支持的下载镜像，启用后代理故障不会回退直连。保存地址示例：`192.168.1.10:7890`。代理和语言使用桌面端偏好设置，首次运行时可读取旧版代理。
- **兼容配置**：Windows 默认复用 `%LOCALAPPDATA%\NovaGate\launcher.local.json` 中的实例、当前选择和外观，也可用 `--config <文件>` 或 `LAUNCHER_CONFIG` 指定配置。移除列表项只更新启动器配置，不会删除整合包目录。

- **本地工作区**（5 个标签页）：浏览、搜索、分组、启用/禁用本地 DLC，下载缺失的远程内容，应用预设，管理 DLC 整合包，检查/应用/回滚更新，查看公告以及编辑实例配置。支持拖拽目录打开实例。
- **远程 / 服务端工作区**（8 个标签页）：连接 DLC Manager 服务端，管理远程 DLC、下载、预设、DLC 整合包、更新、远程文件（搜索、多选、上传/下载/删除）以及支持回滚的双向配置/文件同步。支持查看服务端公告与编辑服务端配置。
- **整合包作者工具**：通过 Nucleus WebView 在系统 WebView 中内嵌 DC Editor，由仅绑定 `127.0.0.1:0` 的回环 HTTP 服务（`DcEditorHostServer`）提供，受随机 256 位 `X-Dlc-Host-Token` 与严格 `Host` 头校验保护。支持原生文件打开/保存/压缩包导出、语言同步以及内置/回退模组查询。
- **界面语言**：支持简体中文与英文，并与内嵌编辑器及服务端连接同步。

## 从源码运行

环境要求：**JDK 17 LTS**（最低支持版本，因 Nucleus 3.0.9、`dclanguage:0.2.0` 与 `dlc_fileops_helper` 均编译为 Java 17 字节码；打包优先选择标准 OpenJDK，如 Eclipse Temurin 或 Azul Zulu，并自动避开 GraalVM，也可通过 `-PdesktopJavaHome` 或环境变量 `DLC_DESKTOP_JAVA_HOME` 手动指定），**Node.js 22+**（首次构建前需在 `tools/dc-editor` 目录执行 `npm ci`）。

```sh
./gradlew --project-dir tools/dlc-desktop-manager run
```

在 macOS 上，构建脚本会自动附加 Nucleus Tao 所需的 `-XstartOnFirstThread` 参数。

项目已提供共享 IntelliJ IDEA 运行配置：`.run/DesktopDev/`（`Desktop Manager Run`、`Desktop Manager Run Release`、`Desktop Manager Build`、`Desktop Manager Test`）与 `.run/DesktopDist/`（`Desktop Manager App Release`、`Desktop Manager Run App Release`、`Desktop Manager Installer Release`）。

## 构建分发包与安装包

生成不打包安装器的本地应用目录（使用 `createReleaseDistributable` 可启用 ProGuard 裁剪与优化，规则位于 `proguard-rules.pro`，默认关闭混淆）：

```sh
./gradlew --project-dir tools/dlc-desktop-manager createDistributable
./gradlew --project-dir tools/dlc-desktop-manager createReleaseDistributable
```

使用 Compose Desktop 的 `jpackage` 集成构建当前系统对应的安装包（使用 `packageRelease*` 任务构建经 ProGuard 裁剪的发布版安装包）：

```sh
./gradlew --project-dir tools/dlc-desktop-manager packageDmg          # macOS DMG
./gradlew --project-dir tools/dlc-desktop-manager packageReleaseDmg   # macOS DMG（ProGuard）
./gradlew --project-dir tools/dlc-desktop-manager packageReleasePkg   # macOS PKG（ProGuard）
./gradlew --project-dir tools/dlc-desktop-manager packageReleaseExe   # Windows EXE（ProGuard）
./gradlew --project-dir tools/dlc-desktop-manager packageReleaseMsi   # Windows MSI（ProGuard）
./gradlew --project-dir tools/dlc-desktop-manager packageReleaseDeb   # Linux DEB（ProGuard）
./gradlew --project-dir tools/dlc-desktop-manager packageReleaseRpm   # Linux RPM（ProGuard）
```

产物输出在 `build/dlc-desktop-manager/compose/binaries/main/`（ProGuard 发布版位于 `main-release/`）下。

### 各平台运行时依赖

- **macOS**：使用系统 `WKWebView`（无需额外安装运行时）。注意 Nucleus Tao 需要 `-XstartOnFirstThread` 且不初始化 AWT/Swing UI。
- **Windows**：使用系统 **Microsoft Edge WebView2 Runtime**（Windows 11 及较新 Windows 10 已预装）。
- **Linux**：需要宿主系统安装 WebKit2GTK 与 GTK 3（Debian/Ubuntu：`libwebkit2gtk-4.1-0` 或 `libwebkit2gtk-4.0-37`，以及 `libgtk-3-0`）。

### 最小化体积策略

- 编译与打包使用标准 **OpenJDK 17 LTS**（优先选择 Temurin 或 Azul Zulu 而非 GraalVM，避免打入 `libjvmcicompiler`），并启用 `jlink` ZIP 压缩（JDK 17 使用 `--compress=2`，JDK 21+ 使用 `--compress=zip-9`）及 JRE 字体裁剪。
- 内置 `jlink` 运行时仅包含 `java.base`、`java.desktop`、`java.datatransfer`、`java.logging`、`java.net.http`、`java.prefs`、`jdk.httpserver`、`jdk.crypto.ec` 和 `jdk.unsupported`。
- 排除了未使用的 Material 2（`org.jetbrains.compose.material:material`）与未使用的 `nucleus.spellcheck`，在非 Windows 平台排除 `nucleus.angle-natives`，在非 macOS 平台排除 `nucleus.menu-macos` / `nucleus.sf-symbols`，彻底移除了 FileKit 与 JNA（改用操作系统子进程原生文件对话框），并在打包时通过 `stripNonTargetNatives` 自动剔除 Nucleus JAR 中非目标系统/架构的原生库。
- 桌面端代码不再使用 `Gson()` 反射，改用无反射的 `kotlinx.serialization.json` 编解码；发布版打包（`createReleaseDistributable` / `packageRelease*`）通过 [`proguard-rules.pro`](proguard-rules.pro) 开启 ProGuard 字节码裁剪与优化（关闭混淆以保留清晰堆栈），仅保留 Nucleus JNI/ServiceLoader、协程、`kotlinx.serialization` 与共享 `sync` 模型入口。
- 桌面端资源不再内置 TTF 字体（`NotoSansSC-Regular.ttf`、`NotoSansSC-SemiBold.ttf` 与 `JetbrainsMono-Regular.ttf`），并从内嵌的 `author-tools/dc-editor` 资源副本中排除（减少约 20 MB 原始体积 / 约 12 MB 安装包体积）；Compose Desktop 界面使用 `FontFamily.Default` / `FontFamily.Monospace`，内嵌 DC Editor 通过 CSS 回退至操作系统原生字体。

## 内嵌编辑器模组查询

作者工具的模组查询优先使用共享的 Modrinth 与 CurseForge 客户端。构建时 `generateModLookup` 会读取本目录下被 Git 忽略的 `mod-lookup.properties`（参考 [mod-lookup.properties.example](mod-lookup.properties.example)）；若不存在则回退到 `../dlc-javafx-manager/mod-lookup.properties` 或环境变量。

`MOD_INDEX_URL` 用于配置外部中文词典，`MOD_SEARCH_API_BASE` 用于配置回退搜索接口（仅允许 `HTTPS`，或 `localhost`/`127.0.0.1`/`[::1]` 上的 `HTTP`）。`MOD_SEARCH_AUTH_MODE` 支持 `x-api-key`、`bearer`、`custom-header` 和 `query`。全部六项配置会通过 AES-256-GCM 加密写入生成的 Kotlin 文件（`ModLookupData.kt`），不会以明文形式打包。

## macOS 签名与公证

使用 [`packaging/macos/release.py`](packaging/macos/release.py) 对 JAR 中内嵌的原生动态库（Skiko / Nucleus 的 `.dylib`/`.jnilib`，`--module-path` 为可选参数）进行签名，并对 macOS `.dmg` 或 `.pkg` 执行公证与票据装订：

```sh
python3 tools/dlc-desktop-manager/packaging/macos/release.py package \
  --identity "Your Name (TEAMID)" \
  --work-dir build/dlc-desktop-manager/signing \
  -- jpackage ... --input <app-dir> --mac-sign

python3 tools/dlc-desktop-manager/packaging/macos/release.py notarize \
  --profile <notarytool-profile> \
  --output-dir output/notarized \
  --log-dir build/dlc-desktop-manager/notarization \
  <artifact.dmg>
```

## 验证

```sh
./gradlew --project-dir tools/dlc-desktop-manager check test --console=plain
./gradlew desktopManagerTest --console=plain
```

GUI 渲染、原生文件对话框、拖拽与实时 WebView 交互需要在目标操作系统上进行手动验收测试。

[返回 DLC Manager](../../README.zh.md)

本软件的使用、修改和再分发受 [PolyForm Shield License 1.0.0](../../LICENSE) 约束。
