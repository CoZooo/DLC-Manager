# 自托管整合包热更新

[English](README.md)

发布时扫描一次更新包，用 `com.cozooo:dclanguage:0.2.1` 生成 `releases.dc`。运行时只需要 Rust 进程和静态文件。安卓端无需安装 Java、Python 或 Git。

## 准备工具

在解压后的工具包目录打开 PowerShell，设置以下路径。发布和验证工具需要 Java 17 或更高版本。

```powershell
$index = ".\dlc-update-index\bin\dlc-update-index.bat"
$hostExe = ".\windows-x64\dlc-update-host.exe"
$android = ".\android-arm64\dlc-update-host"
```

如果从源码构建，请改在仓库根目录运行以下命令，使用 Gradle 所需的 JDK、Java 17 工具链和支持 2024 edition 的 Rust：

```powershell
.\gradlew.bat -p tools/dlc-update-index check installDist
cargo build --release --locked --manifest-path tools/dlc-update-host/Cargo.toml
$index = ".\tools\dlc-update-index\build\install\dlc-update-index\bin\dlc-update-index.bat"
$hostExe = ".\tools\dlc-update-host\target\release\dlc-update-host.exe"
```

## 发布与启动

1. 创建 `site/updates/` 并放入管理器导出的热更新 ZIP。每个 ZIP 根目录必须有且仅有一份 `update.dc`。其 `[version]` 指定 `version`、`version_new` 和 `platform`（`client`、`server` 或默认的 `universal`）。若更新 DLC，请成对填写 `dlc` 和 `dlc_new`。仅更新 DLC 时可省略 `version_new`。可保留包内更新日志。
2. 在同一个窗口生成清单并启动只读服务。只将可以公开下载的文件放入 `site`。

```powershell
& $index .\site
& $hostExe --root .\site --bind 127.0.0.1:18081
```

生成器递归读取 `updates/`，使用包内版本信息，不从文件名猜版本。清单格式为 `format = 1`，每个 `[releases.rN]` 含版本、平台、相对路径 `file`、字节数 `size` 和 `sha256`。路径以清单目录为基准，使用原始 UTF-8 名称和正斜线，可含中文和空格；不使用绝对地址、预编码路径、隐藏目录、父目录或符号链接。清单上限为 2 MiB、4096 个包；同一平台的相同版本迁移不可重复。

每次发布生成新文件名，先上传 ZIP，再原子替换 `releases.dc`。生成失败会保留上次的清单。保留仍在使用的旧 ZIP，方便正在下载的客户端完成更新。无需重启服务。

## 接入管理器

默认仅监听本机。局域网访问改用 `--bind 0.0.0.0:18081`，在 `config/dlc_manager/config.dc` 中填写实际可访问的地址：

```dc
[modpack]
updateManifestUrl = "http://192.168.1.10:18081/releases.dc"
```

可使用 HTTP 或 HTTPS 直链，多个地址用英文逗号分隔。留空关闭远程检查。`modpackUrl` 只用于打开主页，旧的 Git 配置和 `releases.json` 不参与检查。每个不同地址只发一次 GET；收到 304 时复用已解析的清单。客户端按平台、更新通道和当前版本选择可达的更新，校验大小、SHA-256 和包内版本后才导入。

公网部署请在反向代理上启用 HTTPS，直通 `/health` 和站点目录，保留 ETag、Range、Content-Range 和 Content-Length，避免重定向和动态压缩。哈希用于核对包与清单的一致性，不能认证清单发布者。

## 验证 HTTP 响应

在第二个窗口设置同样的 `$index` 路径，再运行：

```powershell
& $index verify http://127.0.0.1:18081/releases.dc
```

`verify` 会下载清单内**全部** ZIP，逐包使用临时文件验证，失败时退出码非零。日常检查更新不会运行此命令。

- 检查 `/health`、清单 GET 和 HEAD 的 200 响应、DC 结构、长度及 ETag，带 `If-None-Match` 再请求应返回 304。
- 校验每个包的 HEAD、304 缓存响应、越界请求 416 和合法分段 206，逐段核对 Content-Range、长度与 ETag。
- 重组 ZIP，核对 SHA-256、大小及包内 `update.dc` 的平台和版本。不会将更新安装到游戏中。

## 安卓 ARM64 试运行

已解压工具包时跳过编译。源码构建示例使用 Windows NDK，按安装位置调整路径：

```powershell
rustup target add aarch64-linux-android
$env:CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER = "$env:LOCALAPPDATA\Android\Sdk\ndk\26.1.10909125\toolchains\llvm\prebuilt\windows-x86_64\bin\aarch64-linux-android24-clang.cmd"
cargo build --release --locked --manifest-path tools/dlc-update-host/Cargo.toml --target aarch64-linux-android
$android = ".\tools\dlc-update-host\target\aarch64-linux-android\release\dlc-update-host"
```

填入 `adb devices` 中的设备序列号，选择空的测试目录和空闲端口，使用前面已生成的 `site`：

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

在第二个窗口设置 `$index` 和 `$serial`，验证完成后解除转发，再在首个窗口按 Ctrl+C 停止测试进程：

```powershell
& $index verify http://127.0.0.1:11831/releases.dc
adb -s $serial forward --remove tcp:11831
```
