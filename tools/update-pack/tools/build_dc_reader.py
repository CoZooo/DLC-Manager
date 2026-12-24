import os
import shutil
import subprocess
from pathlib import Path

from dc_reader import _library


def build() -> Path:
    graal = os.environ.get("GRAALVM_HOME")
    if graal:
        tools = Path(graal).resolve() / "bin"
    else:
        command = shutil.which("native-image")
        if not command:
            raise SystemExit("Set GRAALVM_HOME or add GraalVM native-image to PATH.")
        tools = Path(command).parent
    windows = os.name == "nt"
    javac = tools / ("javac.exe" if windows else "javac")
    native = tools / ("native-image.cmd" if windows else "native-image")
    source = Path(__file__).resolve().with_name("DcReader.java")
    output = source.parents[3] / "build/update-pack"
    classes = output / "classes"
    classes.mkdir(exist_ok=True, parents=True)
    library = _library()
    subprocess.run(
        [javac, "--release", "17", "-encoding", "UTF-8", "-cp", library, "-d", classes, source],
        check=True,
    )
    classpath = os.pathsep.join((str(classes), str(library)))
    subprocess.run(
        [native, "-Os", "-march=compatibility", "--no-fallback", "-cp", classpath, "-o", "dc-reader", "DcReader"],
        cwd=output, check=True,
    )
    return output / ("dc-reader.exe" if windows else "dc-reader")


if __name__ == "__main__":
    print(build())
