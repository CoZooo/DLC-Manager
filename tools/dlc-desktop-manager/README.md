# DLC Desktop Manager

[简体中文](README.zh.md)

Manage DLC in a standalone desktop application built with **Kotlin**, **Compose Desktop**, and **Nucleus WebView** (system WebView2 / WKWebView / WebKit2GTK). Native file dialogs run through OS-native subprocesses (`osascript` on macOS, PowerShell on Windows, `zenity`/`kdialog` on Linux) without FileKit or JNA. This module migrates the standalone External Manager away from Java + JavaFX to idiomatic Kotlin while keeping distribution size minimal by reusing the operating system web engine, avoiding desktop-code reflection/JNA, and omitting bundled fonts in favor of native OS system fonts.

## Features

- **Launcher**: Switch saved MC folders from the sidebar or library. Manage DLC opens the selected instance directly, and remote sync uses the same directory. The launcher previews pack icons, version, wiki, events, notices and updates without initializing the instance. One Compose window and instance lock serve the launcher and workspaces. Only DC Editor uses the system WebView.
- **Author Tools shortcut**: The top-left logo is a static image by default. In **Manager Settings > Author Tools**, enable the shortcut and choose **Icon only** or **Icon + text**. The button opens the editor in the same window. Back returns to the selected pack. **More actions > Modpack Author Tools** remains available when the shortcut is off. Both preferences are stored in the launcher configuration and apply across packs.
- **Switch layouts**: The top-right double arrow takes you to the other home screen: launcher or original manager. Both share the selected modpack. The last layout is restored on startup. The original manager offers local, remote and author workspaces. You can choose a game directory inside the local workspace if no modpack is selected.
- **Appearance and downloads**: Choose light or dark mode independently for each layout under **Manager Settings > General & appearance**. The launcher also offers theme styles and backgrounds. Both layouts share a LAN HTTP proxy, e.g. `192.168.1.10:7890`. Proxy routing covers CurseForge, Modrinth and supported mirrors, with no direct fallback on failure. Desktop preferences store language and proxy settings. The proxy can be imported from the legacy configuration on first use.
- **Compatibility**: Reuses saved packs, selection and appearance from `%LOCALAPPDATA%\NovaGate\launcher.local.json` on Windows. Override with `--config <file>` or `LAUNCHER_CONFIG`. Removing a library entry does not delete the pack directory.

- **Local workspace** (5 tabs): Browse, search, group, enable/disable local DLC, download missing remote content, apply presets, manage DLC Packs, check/apply/rollback updates, view announcements, and edit instance settings. Supports drag-and-drop directory opening.
- **Remote / Server workspace** (8 tabs): Connect to a DLC Manager server, manage remote DLC, downloads, presets, DLC Packs, updates, remote files (search, multi-select, upload/download/delete), and bidirectional Config/Files sync with rollback. View server notices and edit server configuration.
- **Modpack Author Tools**: Embedded DC Editor rendered inside the system WebView via Nucleus WebView over a loopback HTTP host (`127.0.0.1:0`) secured by a random 256-bit `X-Dlc-Host-Token` and strict `Host` validation. Supports native file open/save/archive export, locale synchronization, and built-in/fallback mod lookup.
- **Interface languages**: English and Simplified Chinese, synchronized with the editor and server connections.

## Run from source

Requirements: **JDK 17 LTS** (minimum supported version because Nucleus 3.0.9, `dclanguage:0.2.0`, and `dlc_fileops_helper` compile to Java 17 bytecode; packaging prefers standard OpenJDK such as Eclipse Temurin or Azul Zulu and avoids GraalVM automatically, overridable with `-PdesktopJavaHome` or `DLC_DESKTOP_JAVA_HOME`), **Node.js 22+** (run `npm ci` in `tools/dc-editor` before the first build).

```sh
./gradlew --project-dir tools/dlc-desktop-manager run
```

On macOS, the build automatically passes `-XstartOnFirstThread` as required by Nucleus Tao.

Shared IntelliJ IDEA run configurations are provided under `.run/DesktopDev/` (`Desktop Manager Run`, `Desktop Manager Run Release`, `Desktop Manager Build`, `Desktop Manager Test`) and `.run/DesktopDist/` (`Desktop Manager App Release`, `Desktop Manager Run App Release`, `Desktop Manager Installer Release`).

## Build distributables and installers

Create a local app bundle without packaging an installer (or use `createReleaseDistributable` to enable ProGuard shrinking and optimization with `proguard-rules.pro`, obfuscation disabled):

```sh
./gradlew --project-dir tools/dlc-desktop-manager createDistributable
./gradlew --project-dir tools/dlc-desktop-manager createReleaseDistributable
```

Build native installers for the current operating system using Compose Desktop's `jpackage` integration (use `packageRelease*` tasks for ProGuard-shrunk release installers):

```sh
./gradlew --project-dir tools/dlc-desktop-manager packageDmg          # macOS DMG
./gradlew --project-dir tools/dlc-desktop-manager packageReleaseDmg   # macOS DMG (ProGuard)
./gradlew --project-dir tools/dlc-desktop-manager packageReleasePkg   # macOS PKG (ProGuard)
./gradlew --project-dir tools/dlc-desktop-manager packageReleaseExe   # Windows EXE (ProGuard)
./gradlew --project-dir tools/dlc-desktop-manager packageReleaseMsi   # Windows MSI (ProGuard)
./gradlew --project-dir tools/dlc-desktop-manager packageReleaseDeb   # Linux DEB (ProGuard)
./gradlew --project-dir tools/dlc-desktop-manager packageReleaseRpm   # Linux RPM (ProGuard)
```

Outputs are written under `build/dlc-desktop-manager/compose/binaries/main/` (or `main-release/` for ProGuard release tasks).

### Runtime dependencies by platform

- **macOS**: Uses system `WKWebView` (no extra runtime required). Note that Nucleus Tao requires `-XstartOnFirstThread` and avoids AWT/Swing UI initialization.
- **Windows**: Uses system **Microsoft Edge WebView2 Runtime** (pre-installed on Windows 11 and modern Windows 10).
- **Linux**: Requires WebKit2GTK and GTK 3 installed on the host system (for Debian/Ubuntu: `libwebkit2gtk-4.1-0` or `libwebkit2gtk-4.0-37`, and `libgtk-3-0`).

### Minimal bundle size

- Builds and packages against standard **OpenJDK 17 LTS** (preferring Temurin or Azul Zulu over GraalVM so `libjvmcicompiler` is never bundled), with `jlink` ZIP compression (`--compress=2` on JDK 17, `--compress=zip-9` on JDK 21+) and JRE font stripping enabled.
- The bundled `jlink` runtime includes only `java.base`, `java.desktop`, `java.datatransfer`, `java.logging`, `java.net.http`, `java.prefs`, `jdk.httpserver`, `jdk.crypto.ec`, and `jdk.unsupported`.
- Excludes unused Material 2 (`org.jetbrains.compose.material:material`), excludes unused `nucleus.spellcheck`, excludes Windows-only `nucleus.angle-natives` on macOS/Linux and macOS-only `nucleus.menu-macos` / `nucleus.sf-symbols` on non-macOS hosts, removes FileKit/JNA completely (using OS-native subprocess file dialogs instead), and runs `stripNonTargetNatives` to remove non-target OS/architecture native libraries from Nucleus JARs during packaging.
- Desktop code avoids `Gson()` reflection and uses non-reflective `kotlinx.serialization.json` codecs directly; release packaging (`createReleaseDistributable` / `packageRelease*`) runs ProGuard shrinking and bytecode optimization using [`proguard-rules.pro`](proguard-rules.pro) with obfuscation disabled to keep stack traces readable while retaining only Nucleus JNI/ServiceLoader, Coroutines, `kotlinx.serialization`, and shared `sync` model entry points.
- Bundled TTF fonts (`NotoSansSC-Regular.ttf`, `NotoSansSC-SemiBold.ttf`, and `JetbrainsMono-Regular.ttf`) are omitted from desktop resources and excluded from the embedded `author-tools/dc-editor` copy (~20 MB raw / ~12 MB packaged reduction); Compose Desktop UI uses `FontFamily.Default` / `FontFamily.Monospace`, and the embedded DC Editor falls back to native OS system fonts via CSS.

## Embedded editor mod lookup

The author tools mod lookup service uses the shared Modrinth and CurseForge clients first. At build time, `generateModLookup` reads the Git-ignored `mod-lookup.properties` in this directory (see [mod-lookup.properties.example](mod-lookup.properties.example)); if absent, it falls back to `../dlc-javafx-manager/mod-lookup.properties` or environment variables.

`MOD_INDEX_URL` supplies an external Chinese dictionary. `MOD_SEARCH_API_BASE` configures a fallback search API (`HTTPS`, or `HTTP` on `localhost`/`127.0.0.1`/`[::1]`). `MOD_SEARCH_AUTH_MODE` supports `x-api-key`, `bearer`, `custom-header`, and `query`. All six settings are encrypted with AES-256-GCM into generated Kotlin code (`ModLookupData.kt`) and never packaged as plaintext.

## macOS signing and notarization

Use [`packaging/macos/release.py`](packaging/macos/release.py) to sign embedded native libraries (Skiko / Nucleus `.dylib`/`.jnilib` entries inside JARs; `--module-path` is optional) and notarize/staple macOS `.dmg` or `.pkg` artifacts:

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

## Verification

```sh
./gradlew --project-dir tools/dlc-desktop-manager check test --console=plain
./gradlew desktopManagerTest --console=plain
```

GUI rendering, native file dialogs, drag-and-drop, and live WebView interaction require manual acceptance testing on each target OS.

[Back to DLC Manager](../../README.md)

Use, modification, and redistribution of this software are subject to the [PolyForm Shield License 1.0.0](../../LICENSE).
