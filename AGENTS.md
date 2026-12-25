# Development requirements

## Main project

- Maintain the main implementation in `src/main/kotlin` and support every node in `versions/`.
- Write new shared tests in `src/test/kotlin` with `kotlin.test` and JUnit 5. Tests in the Bootstrap packages also run in the Bootstrap build.
- Edit the shared sources rather than generated StoneCutter copies. The active node uses original test sources; other nodes use generated test sources. Never include both copies of the same test in one compilation.
- Follow `.editorconfig` and the surrounding code style. Keep English and Chinese interface resources synchronized.

## DC language

- Define generic grammar in `tools/dclanguage/mps/solutions/definition/models/dc.mps`, then regenerate syntax metadata. Do not put application fields in the language library.
- Maintain DLC Manager fields in `src/main/resources/META-INF/dlc-manager/dlc-definition.json` and register them through the DC category/field APIs. Editor integrations receive the complete application definition separately from syntax metadata.
- Keep parsing, validation, completion, and formatting rules consistent across the runtime library and its editor integrations. Do not maintain separate grammar or field tables in consumers.
- The main project, Bootstrap, and Desktop Manager resolve the `com.cozooo:dclanguage` library from Maven Central. Update consumer coordinates together when changing the library version.
- FileOps Helper uses `com.cozooo.dlc_manager:dlc_fileops_helper`; its version is set in root `gradle.properties`.

## Configuration and file operations

- Preserve compatibility with existing `.dc` configurations, legacy presets, and dependency identifiers.
- Preserve comments, unknown fields, and unaffected formatting when editing configuration files.
- Retain validation, backups, recovery, and atomic-save behavior when changing installation, update, migration, or deletion logic.

## Verification

For changes without source modifications:

```sh
./gradlew check --parallel
```

For a quick check of the active node, use `./gradlew testActive`. For main-project source changes, test all affected nodes and the Desktop consumer:

```sh
./gradlew check test desktopManagerTest --parallel
```

Use the relevant module's checks for independent tools. Verify archive contents when packaging changes. GUI behavior requires manual acceptance.

## Pull requests

AI-assisted contributions are allowed. Every PR description must include the following sections in this order. Use `None` under Optional Notes when there is nothing to add.

```markdown
## Summary
Briefly summarize the contribution.

## New Feature/Issue Solved
Describe the feature or problem addressed, with related issue links when available.

## What Changed
List the main changes.

## Validation
List the checks performed and their results. State which checks were not run.

## Optional Notes
Additional context, or None.
```
