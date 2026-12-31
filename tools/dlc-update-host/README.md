# Hosting modpack updates

[简体中文](README.zh.md)

The publisher scans the ZIPs once and writes `releases.dc` with `com.cozooo:dclanguage:0.2.1`. Only the Rust executable and static files are needed on the host, including on Android. The host needs no Java, Python or Git installation.

## Prepare the tools

From the extracted kit, set these paths in PowerShell. The publisher and verifier require Java 17 or later.

```powershell
$index = ".\dlc-update-index\bin\dlc-update-index.bat"
$hostExe = ".\windows-x64\dlc-update-host.exe"
$android = ".\android-arm64\dlc-update-host"
```

Alternatively, build from the repository root with the JDK required by Gradle, a Java 17 toolchain and Rust with 2024 edition support:

```powershell
.\gradlew.bat -p tools/dlc-update-index check installDist
cargo build --release --locked --manifest-path tools/dlc-update-host/Cargo.toml
$index = ".\tools\dlc-update-index\build\install\dlc-update-index\bin\dlc-update-index.bat"
$hostExe = ".\tools\dlc-update-host\target\release\dlc-update-host.exe"
```

## Publish and serve

Create `site/updates/` and add the update ZIPs exported by DLC Manager. Each ZIP must contain exactly one `update.dc` at its root. Under `[version]`, specify `version`, `version_new` and `platform` (`client`, `server` or the default `universal`). Include `dlc` and `dlc_new` together for DLC changes. A DLC-only update may omit `version_new`. Package release notes are optional.

Generate the index, then start the read-only host. Place only public files under `site`.

```powershell
& $index .\site
& $hostExe --root .\site --bind 127.0.0.1:18081
```

The publisher recursively scans `updates/` using metadata inside each ZIP. The index has `format = 1` and one `[releases.rN]` section per package with versions, platform, `file`, byte `size` and `sha256`. Use raw UTF-8 filenames relative to the index directory, with forward slashes. Spaces are fine. Absolute URLs, encoded paths, dot-prefixed components, parent paths and symlinks are rejected. The index is limited to 2 MiB and 4096 packages. Each platform and version transition must be unique.

Give new packages distinct names. Upload the ZIPs first and atomically replace `releases.dc` last. Failed generation preserves the previous index. Keep old files available for clients finishing a download. The host needs no restart.

## Configure DLC Manager

The default bind address is local only. For LAN use, bind to `0.0.0.0:18081` and set a reachable address in `config/dlc_manager/config.dc`:

```dc
[modpack]
updateManifestUrl = "http://192.168.1.10:18081/releases.dc"
```

Supply direct HTTP or HTTPS URLs separated by commas. An empty value disables remote checks. `modpackUrl` opens the homepage only. Legacy Git settings and `releases.json` are unused. Each distinct source receives one GET per check; a 304 reuses the parsed index. The client selects reachable updates by platform, channel and installed versions. It validates size, SHA-256 and the embedded versions before import.

For public access, terminate HTTPS at a reverse proxy. Forward `/health` and the site directory, preserve ETag, Range, Content-Range and Content-Length, and avoid redirects and dynamic compression. A hash checks a ZIP against the index; it does not authenticate the publisher.

## Verify HTTP responses

Set `$index` in a second shell and run:

```powershell
& $index verify http://127.0.0.1:18081/releases.dc
```

`verify` downloads **all** indexed packages, one temporary ZIP at a time. It exits with a nonzero status on failure. Normal update checks do not run this audit.

- Check `/health`, index GET and HEAD (200), DC structure, length, ETag and `If-None-Match` (304).
- Check each ZIP's HEAD, cache response (304), unsatisfiable range (416) and byte ranges (206), including exact Content-Range, length and ETag.
- Reassemble the ZIP and check size, SHA-256, platform and versions in `update.dc`. No updates are installed.

## Test on Android ARM64

Skip the build if using the kit. Adjust the Windows NDK path to match your system:

```powershell
rustup target add aarch64-linux-android
$env:CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER = "$env:LOCALAPPDATA\Android\Sdk\ndk\26.1.10909125\toolchains\llvm\prebuilt\windows-x86_64\bin\aarch64-linux-android24-clang.cmd"
cargo build --release --locked --manifest-path tools/dlc-update-host/Cargo.toml --target aarch64-linux-android
$android = ".\tools\dlc-update-host\target\aarch64-linux-android\release\dlc-update-host"
```

Use the serial from `adb devices`, an empty test directory, unused ports and the generated `site` from above:

```powershell
$serial = "DEVICE_SERIAL"
$dir = "/data/local/tmp/dlc-host-test"
adb -s $serial shell mkdir -p $dir
adb -s $serial push $android "$dir/dlc-update-host"
adb -s $serial push .\site "$dir/"
adb -s $serial shell chmod 755 "$dir/dlc-update-host"
adb -s $serial forward tcp:11831 tcp:18081
adb -s $serial shell "$dir/dlc-update-host --root $dir/site --bind 127.0.0.1:18081"
```

Set `$index` and `$serial` in the second shell. Verify, remove the forward, then press Ctrl+C in the first shell to stop the test process:

```powershell
& $index verify http://127.0.0.1:11831/releases.dc
adb -s $serial forward --remove tcp:11831
```
