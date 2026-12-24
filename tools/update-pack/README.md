# Generating modpack updates

Use Python 3.10+, Git, and either a native DC reader or a JDK 17+ on `PATH`. Run from the modpack repository root:

```sh
python3 tools/update-pack/tools/generate_update_pack.py \
  --from-ref v1.0.0 --to-ref v1.1.0 --platform client \
  --version 1.0.0 --version-new 1.1.0
```

Keep the files under `tools/update-pack/tools/` together when copying this tool to a modpack. For GitHub Actions, copy the workflow templates in `workflows/` to `.github/workflows/`. The templates set up Java. The automatic workflow reads the root `version` field of `config/dlc_manager/version.dc` and accepts the older `base` field.

The generated archive includes changes to `config/dlc_manager/desktop/` alongside the modpack's files. The update tools and local desktop settings are excluded. Inspect the generated `update.dc` and archive in `work/` and `out/` before distribution.

## Run without an installed JDK

On a build machine with GraalVM 25 Native Image and its platform build tools, set `GRAALVM_HOME` or add `native-image` to `PATH`. Run:

```sh
python3 -B tools/update-pack/tools/build_dc_reader.py
```

Copy `build/update-pack/dc-reader` (`dc-reader.exe` on Windows) to a trusted location on a machine with the same operating system and processor architecture. Set `DLC_DC_READER` to the executable's absolute path before generating updates:

```sh
export DLC_DC_READER=/opt/dlc-tools/dc-reader
python3 -B -m unittest discover -s tools/update-pack/tools
```

The native reader works offline without Java or a separate JAR. An invalid path produces an error. If `DLC_DC_READER` is unset, the tool starts the Java reader.

Both the native build and the Java reader use the DC language library from Maven Central. They check its SHA-256 and reuse a matching local Maven or Gradle artifact when available. For offline builds or offline Java runs, put the matching JAR in `~/.cache/dlc-manager/update-pack/`. See `tools/dc_reader.py` for the version and checksum.
