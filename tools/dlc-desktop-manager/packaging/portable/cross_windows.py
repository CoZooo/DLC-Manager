import hashlib
import os
import re
import shutil
import struct
import subprocess
import tempfile
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile

import build


def x64_image(content):
    if content[:2] != b"MZ":
        raise ValueError("Not a Windows executable")
    start = struct.unpack_from("<I", content, 60)[0]
    if content[start:start + 6] != b"PE\0\0\x64\x86":
        raise ValueError("Expected a Windows x64 image")


def artifact(cache, group, name, version):
    directory = cache / group / name / version
    candidates = [p for p in directory.glob("*/*.jar") if not p.name.endswith(("-sources.jar", "-javadoc.jar"))]
    if len(candidates) != 1:
        raise RuntimeError(f"Resolve the official {group}:{name}:{version} artifact before packaging")
    jar = candidates[0]
    if hashlib.sha1(jar.read_bytes()).hexdigest().lstrip("0") != jar.parent.name.lstrip("0"):
        raise ValueError(f"Invalid cached artifact: {jar}")
    return jar


def merge(inputs, cache, output):
    windows = "nucleus/native/win32-x64/"
    modules = ["window-core", "window-runtime", "webview-jvm", "darkmode-detector", "energy-manager", "fs-watcher"]
    nucleus = re.match(r"nucleus.window-runtime-([\d.]+)-", next(inputs.glob("nucleus.window-runtime-*.jar")).name)[1]
    skiko = re.match(r"skiko-awt-runtime-all-([\d.]+)-", next(inputs.glob("skiko-awt-runtime-all-*.jar")).name)[1]
    files = [artifact(cache, "dev.nucleusframework", "nucleus." + m, nucleus) for m in modules]
    runtime = cache / "dev.nucleusframework/nucleus.window-runtime" / nucleus
    pom = next(runtime.glob("*/*.pom")).read_text()
    angle = re.search(r"<artifactId>nucleus.angle-natives</artifactId>\s*<version>([^<]+)</version>", pom)[1]
    files.append(artifact(cache, "dev.nucleusframework", "nucleus.angle-natives", angle))
    with ZipFile(output, "w", compression=ZIP_DEFLATED, compresslevel=7) as out:
        out.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\r\n"
                     "Main-Class: com.cozooo.dlc_manager.app.MainKt\r\n"
                     "Multi-Release: true\r\nEnable-Native-Access: ALL-UNNAMED\r\n\r\n")
        for source in sorted(inputs.glob("*.jar")):
            if source.name.startswith(("nucleus.menu-macos-", "nucleus.sf-symbols-", "skiko-awt-runtime-all-")):
                continue
            with ZipFile(source) as jar:
                for name in jar.namelist():
                    if name.endswith(("/", ".kotlin_module", ".SF", ".DSA", ".RSA", ".EC")) or name in out.NameToInfo:
                        continue
                    if name.startswith(("META-INF/native-image/", "META-INF/proguard/", "META-INF/nucleus/native-libraries/",
                                        "nucleus/native/")) or name.endswith("module-info.class"):
                        continue
                    out.writestr(name, jar.read(name))
        for source in files:
            with ZipFile(source) as jar:
                for name in jar.namelist():
                    if name.startswith(windows) and name.endswith(".dll"):
                        data = jar.read(name)
                        x64_image(data)
                        out.writestr(name, data)
                    if name.startswith("META-INF/nucleus/native-libraries/") and not name.endswith("/"):
                        paths = [p for p in jar.read(name).decode().splitlines() if p.startswith(windows)]
                        if paths:
                            out.writestr(name, "".join(p + "\n" for p in paths))
                    if name in ("META-INF/LICENSE.angle", "META-INF/nucleus/angle-build-win32-x64.json"):
                        out.writestr(name, jar.read(name))
        with ZipFile(artifact(cache, "org.jetbrains.skiko", "skiko-awt-runtime-all", skiko)) as jar:
            dll = "skiko-windows-x64.dll"
            data = jar.read(dll)
            x64_image(data)
            if hashlib.sha256(data).hexdigest() != jar.read(dll + ".sha256").decode().strip():
                raise ValueError("Skiko checksum mismatch")
            for name in (dll, dll + ".sha256", "icudtl.dat"):
                out.writestr(name, jar.read(name))
    with ZipFile(output) as jar:
        for name in jar.namelist():
            if name.endswith((".dylib", ".so", ".jnilib", ".exe")):
                raise ValueError(f"Unexpected native file {name}")
            if name.endswith(".dll"):
                if not name.startswith(windows) and name != "skiko-windows-x64.dll":
                    raise ValueError(f"Unexpected Windows native file {name}")
                x64_image(jar.read(name))
                print(name)
            if name.startswith("META-INF/nucleus/native-libraries/"):
                for library in jar.read(name).decode().splitlines():
                    jar.getinfo(library)
        for name in ("com/cozooo/dlc_manager/app/MainKt.class", "author-tools/dc-editor/index.html", "icudtl.dat",
                     "META-INF/services/kotlinx.coroutines.internal.MainDispatcherFactory",
                     "dev/nucleusframework/webview/web/windows/WindowsWebView2NativeWebView.class",
                     windows + "nucleus_tao.dll", windows + "libEGL.dll", windows + "libGLESv2.dll",
                     windows + "nucleus_webview.dll", windows + "WebView2Loader.dll"):
            jar.getinfo(name)


def main():
    root = Path(__file__).resolve().parents[4] / "build/dlc-desktop-manager"
    inputs = root / "compose/tmp/main-release/proguard"
    cache = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle")) / "caches/modules-2/files-2.1"
    version = next(inputs.glob("dlc-desktop-manager-*.jar")).stem.removeprefix("dlc-desktop-manager-")
    stem = f"dlc-desktop-manager-{version}-windows-x64"
    target = root / "portable-windows"
    with tempfile.TemporaryDirectory(prefix="dlc-windows-") as staging:
        work = Path(staging)
        jar = work / (stem + ".jar")
        merge(inputs, cache, jar)
        build.check_jar(jar, "windows", "x64")
        subprocess.run(["java", "-jar", jar, "--self-test"], check=True)
        build.build_windows(jar, "x64", version, work, stem, work)
        exe = work / (stem + ".exe")
        binary = exe.read_bytes()
        x64_image(binary)
        pe = struct.unpack_from("<I", binary, 60)[0]
        sections = struct.unpack_from("<H", binary, pe + 6)[0]
        first = pe + 24 + struct.unpack_from("<H", binary, pe + 20)[0]
        for index in range(sections):
            section = first + 40 * index
            if binary[section:section + 8] == b".rsrc\0\0\0":
                size, offset = struct.unpack_from("<II", binary, section + 16)
                if binary[offset:offset + size].count(jar.read_bytes()) == 1:
                    break
        else:
            raise ValueError("Embedded desktop JAR was not found in PE resources")
        target.mkdir(exist_ok=True)
        for file in (jar, exe):
            shutil.copyfile(file, target / file.name)
            print(target / file.name, file.stat().st_size)


if __name__ == "__main__":
    main()
