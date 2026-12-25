from __future__ import annotations

import atexit
import base64
import hashlib
import json
import os
import re
import subprocess
import urllib.request
from functools import cache
from pathlib import Path

VERSION = "0.2.0"
SHA256 = "b2d4784d6c2f1c2c8a8f5b68e951a7565fceed2a19a1fe77a0955e75c32e9218"


def _library() -> Path:
    name = f"dclanguage-{VERSION}.jar"
    artifact = f"com/cozooo/dclanguage/{VERSION}/{name}"
    home = Path.home()
    gradle = Path(os.environ.get("GRADLE_USER_HOME", home / ".gradle"))
    module = gradle / "caches/modules-2/files-2.1/com.cozooo/dclanguage" / VERSION
    target = home / ".cache/dlc-manager/update-pack" / name
    for path in [target, home / ".m2/repository" / artifact, *module.glob(f"*/{name}")]:
        if path.is_file() and hashlib.sha256(path.read_bytes()).hexdigest() == SHA256:
            return path
    with urllib.request.urlopen(f"https://repo.maven.apache.org/maven2/{artifact}", timeout=30) as response:
        data = response.read()
    if hashlib.sha256(data).hexdigest() != SHA256:
        raise RuntimeError(f"Invalid SHA-256 for {name}")
    target.parent.mkdir(parents=True, exist_ok=True)
    staging = target.with_suffix(f".{os.getpid()}.tmp")
    staging.write_bytes(data)
    staging.replace(target)
    return target


def _command() -> list[str]:
    configured = os.environ.get("DLC_DC_READER")
    if configured is None:
        return ["java", "-cp", str(_library()), str(Path(__file__).with_name("DcReader.java"))]
    path = Path(configured)
    if not path.is_absolute() or not path.is_file() or not os.access(path, os.X_OK):
        raise RuntimeError("DLC_DC_READER must be an absolute path to an executable DC reader.")
    if os.name == "nt" and path.suffix.lower() != ".exe":
        raise RuntimeError("DLC_DC_READER must point to a Windows executable (.exe).")
    return [str(path)]


@cache
def _reader() -> subprocess.Popen:
    process = subprocess.Popen(
        _command(),
        stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, encoding="utf-8",
    )

    @atexit.register
    def close():
        process.communicate()

    return process


def read_dc(text: str, path: str, *, schema: dict | None = None, profile: str | None = None) -> dict:
    if (schema is None) != (profile is None) or (profile is not None and not profile.strip()):
        raise ValueError("Specify both the DC schema and a profile name.")
    fields = [text]
    if schema is not None:
        fields.extend([json.dumps(schema, ensure_ascii=False), profile])
    process = _reader()
    try:
        process.stdin.write("\t".join(base64.b64encode(field.encode()).decode("ascii") for field in fields) + "\n")
        process.stdin.flush()
    except BrokenPipeError as e:
        raise RuntimeError("DC reader exited unexpectedly.") from e
    response = process.stdout.readline()
    if not response:
        raise RuntimeError("DC reader exited. Check DLC_DC_READER or the installed JDK.")
    document = json.loads(response)
    if isinstance(document, str):
        raise ValueError(f"{path}: {document}")
    if not isinstance(document, dict):
        raise RuntimeError("Invalid response from DC reader.")
    return document


def read_version(text: str, path: str) -> str | None:
    fields = {key.lower(): value for key, value in read_dc(text, path).items()}
    for key in ("version", "base"):
        value = fields.get(key)
        if isinstance(value, str) and value.strip():
            version = value.strip()
            if not re.fullmatch(r"[\w][\w.+-]*", version):
                raise ValueError(f"{path}: invalid release version")
            return version
    return None
