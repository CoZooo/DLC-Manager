import argparse
import hashlib
import platform
import plistlib
import re
import shutil
import struct
import subprocess
import tempfile
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
ICONS = HERE.parent / "icons"
NAME = "DLC Manager"


def run(*args, cwd=None):
    subprocess.run(args, check=True, cwd=cwd)


def check_jar(jar, target, arch):
    platform_id = {"mac": "darwin", "windows": "win32"}[target]
    prefix = f"nucleus/native/{platform_id}-{arch}/"
    with zipfile.ZipFile(jar) as archive:
        names = archive.namelist()
        if not any(n.startswith(prefix) and not n.endswith("/") for n in names):
            raise ValueError(f"Expected {target} {arch} desktop JAR, missing {prefix}")
        if b"Main-Class: com.cozooo.dlc_manager.app.MainKt" not in archive.read("META-INF/MANIFEST.MF"):
            raise ValueError(f"{jar} is not a runnable DLC Desktop Manager JAR")
        if corrupt := archive.testzip():
            raise ValueError(f"Corrupted entry: {corrupt}")


def verify_disk(image, app, mount):
    mount.mkdir()
    run("hdiutil", "attach", "-quiet", "-readonly", "-nobrowse", "-mountpoint", mount, image)
    try:
        bundled = mount / app.name
        for path in app.rglob("*"):
            if path.is_file() and path.read_bytes() != (bundled / path.relative_to(app)).read_bytes():
                raise ValueError(f"DMG differs from application: {path.name}")
        run("codesign", "--verify", "--deep", "--strict", bundled)
        run(bundled / "Contents/MacOS/dlc-manager", "--self-test")
    finally:
        run("hdiutil", "detach", "-quiet", mount)


def build_mac(jar, arch, version, output, stem, work):
    cpu = {"aarch64": "arm64", "x64": "x86_64"}[arch]
    src = work / "disk"
    app = src / f"{NAME}.app"
    binary = app / "Contents/MacOS/dlc-manager"
    resources = app / "Contents/Resources"
    binary.parent.mkdir(parents=True)
    resources.mkdir()
    shutil.copyfile(ICONS / "icon.icns", resources / "icon.icns")
    shutil.copyfile(jar, resources / "desktop.jar")
    info = {
        "CFBundleName": NAME, "CFBundleDisplayName": NAME, "CFBundleExecutable": binary.name,
        "CFBundleIconFile": "icon.icns", "CFBundleIdentifier": "com.cozooo.dlcmanager",
        "CFBundlePackageType": "APPL", "CFBundleDevelopmentRegion": "en",
        "CFBundleShortVersionString": version, "CFBundleVersion": re.match(r"\d+\.\d+\.\d+", version)[0],
        "LSMinimumSystemVersion": "12.0", "NSHighResolutionCapable": True,
    }
    (app / "Contents/Info.plist").write_bytes(plistlib.dumps(info))
    run("xcrun", "clang", "-fobjc-arc", "-Oz", "-arch", cpu, "-mmacosx-version-min=12.0",
        "-framework", "AppKit", "-framework", "Foundation", "-Wl,-dead_strip",
        HERE / "launcher.m", "-o", binary)
    run("xcrun", "strip", "-x", binary)
    run("codesign", "--force", "--sign", "-", app)
    run("codesign", "--verify", "--deep", "--strict", app)
    run(binary, "--self-test")
    (src / "Applications").symlink_to("/Applications")
    image = work / f"{stem}.dmg"
    run("hdiutil", "create", "-quiet", "-srcfolder", src, "-volname", NAME, "-format", "UDZO",
        "-imagekey", "zlib-level=9", image)
    run("hdiutil", "verify", "-quiet", image)
    verify_disk(image, app, work / "mount")
    destination = output / "app" / app.name
    destination.parent.mkdir(exist_ok=True)
    if destination.exists():
        previous = destination / "Contents/Info.plist"
        if destination.is_symlink() or any(p.is_symlink() for p in destination.rglob("*")) or not previous.is_file() or (
            plistlib.loads(previous.read_bytes()).get("CFBundleIdentifier") != info["CFBundleIdentifier"]
        ):
            raise ValueError(f"Unexpected application at {destination}")
        for path in app.rglob("*"):
            if path.is_file():
                target = destination / path.relative_to(app)
                target.parent.mkdir(parents=True, exist_ok=True)
                path.replace(target)
        run("codesign", "--verify", "--deep", "--strict", destination)
    else:
        app.rename(destination)
    image.replace(output / image.name)
    print(destination)
    print(output / image.name)


def build_windows(jar, arch, version, output, stem, work):
    data = jar.read_bytes()
    ident = hashlib.sha256(data).hexdigest()
    (work / "payload.h").write_text(f'#define PAYLOAD_ID L"{ident}"\n', encoding="ascii")
    (work / "desktop.jar").write_bytes(data)
    shutil.copyfile(ICONS / "icon.ico", work / "icon.ico")
    (work / "desktop.rc").write_text('1 ICON "icon.ico"\n101 RCDATA "desktop.jar"\n', encoding="ascii")
    exe = work / f"{stem}.exe"
    if shutil.which("cl") and shutil.which("rc"):
        run("rc", "/nologo", "desktop.rc", cwd=work)
        run("cl", "/nologo", "/O1", "/MT", "/utf-8", "/I.", HERE / "launcher.c", "desktop.res",
            f"/Fe{exe.name}", "/link", "/SUBSYSTEM:WINDOWS", "user32.lib", "shell32.lib", "advapi32.lib",
            "ole32.lib", "uuid.lib", cwd=work)
    else:
        prefix = {"x64": "x86_64", "aarch64": "aarch64"}[arch] + "-w64-mingw32-"
        if not shutil.which(prefix + "gcc"):
            prefix = ""
        run(prefix + "windres", "desktop.rc", "-O", "coff", "-o", "desktop.o", cwd=work)
        run(prefix + "gcc", "-std=c11", "-Os", "-s", "-static", "-mwindows", "-municode",
            "-I.", HERE / "launcher.c", "desktop.o", "-lshell32", "-ladvapi32", "-lole32", "-luuid",
            "-o", exe.name, cwd=work)
    binary = exe.read_bytes()
    offset = struct.unpack_from("<I", binary, 60)[0]
    if struct.unpack_from("<H", binary, offset + 4)[0] != {"x64": 0x8664, "aarch64": 0xAA64}[arch]:
        raise ValueError(f"Choose a compiler targeting Windows {arch}")
    if binary.count(data) != 1:
        raise ValueError("Desktop JAR missing from Windows launcher")
    if platform.system() == "Windows":
        run(exe, "--self-test")
    exe.replace(output / exe.name)
    print(output / exe.name)


def main():
    args = argparse.ArgumentParser()
    args.add_argument("--jar", required=True, type=Path)
    args.add_argument("--output", required=True, type=Path)
    args.add_argument("--platform", choices=["mac", "windows"])
    args.add_argument("--arch", choices=["x64", "aarch64"])
    args.add_argument("--version")
    inputs = args.parse_args()
    jar = inputs.jar.resolve(strict=True)
    match = re.fullmatch(r"dlc-desktop-manager-(.+)-(mac|windows)-(x64|aarch64)\.jar", jar.name)
    target = inputs.platform or (match and match[2])
    arch = inputs.arch or (match and match[3])
    version = inputs.version or (match and match[1])
    if not (target and arch and version and re.fullmatch(r"\d+\.\d+\.\d+[\w.+-]*", version)):
        args.error("Use the macOS or Windows packagePortableJar artifact, or provide --platform --arch --version")
    check_jar(jar, target, arch)
    out = inputs.output.resolve()
    out.mkdir(parents=True, exist_ok=True)
    stem = f"dlc-desktop-manager-{version}-{target}-{arch}"
    builder = build_mac if target == "mac" else build_windows
    with tempfile.TemporaryDirectory(prefix="desktop-", dir=out) as work:
        builder(jar, arch, version, out, stem, Path(work))


if __name__ == "__main__":
    main()
