# Development requirements

## Development workflow

- Prefer direct file reads and patch-based edits. Use IntelliJ IDEA for code navigation or other file operations when helpful.
- Prefer IntelliJ IDEA and its project run configurations for inspections, builds, tests, running and debugging. Use standalone tools for these tasks only when IDEA or the relevant integration is unavailable or cannot perform the task.
- Only write code comments in Chinese. Use natural, concise language and comment sparingly, only when a non-obvious reason, constraint or trade-off needs explanation. Avoid formulaic or AI-like phrasing, restating the code and comments that add no useful information.

## Main project

- Maintain the main implementation in `src/main/kotlin` and support every node in `versions/`.
- Write new shared tests in `src/test/kotlin` with `kotlin.test` and JUnit 5. Tests in the Bootstrap packages also run in the Bootstrap build.
- Edit the shared sources rather than generated StoneCutter copies. The active node uses original test sources; other nodes use generated test sources. Never include both copies of the same test in one compilation.
- Follow `.editorconfig` and the surrounding code style. Keep English and Chinese interface resources synchronized.

## User-facing content

Every piece of user-facing content, across all features, surfaces and languages, must have a clear purpose for the user. Before including it, identify what it helps the user accomplish, what necessary outcome it clarifies, what decision it informs, or what problem it helps resolve. If none applies, omit or remove it. Do not rephrase or relocate it. When action is needed, explain the impact and what to do next. Review all user-facing changes against this rule before delivery.

## DC language

- Across the entire project, use the DC language library to read and write project-owned configuration and structured persistent data as native `.dc` documents. Use another format only when an external contract or tool requires it. Renaming another format or embedding it as an opaque payload in DC does not satisfy this rule.
- For lists that can grow with the number of instances or resources, use a named DC section with one double-quoted entry per line. Keep the original section names. Use the DC library's entry APIs for quoting, escaping and writing; do not assemble DC text in consumers.
- Keep ignoring and cleaning invalid entries separate. Ignoring is read-only; never rewrite a file on an ignore path. Opt into cleanup explicitly for `[shown]` in `first-run.dc` and `[skipped]` in `remote-skip.dc`. Accept only double-quoted entries there. Remove only invalid entries, preserve valid data, comments and unrelated sections, and save atomically.
- Define generic grammar in `tools/dclanguage/mps/solutions/definition/models/dc.mps`, then regenerate syntax metadata. Do not put application fields in the language library.
- Maintain DLC Manager fields in `src/main/resources/META-INF/dlc-manager/dlc-definition.json` and register them through the DC category/field APIs. Editor integrations receive the complete application definition separately from syntax metadata.
- Keep parsing, validation, completion, and formatting rules consistent across the runtime library and its editor integrations. Do not maintain separate grammar or field tables in consumers.
- The main project, Bootstrap, and Desktop Manager resolve the `com.cozooo:dclanguage` library from Maven Central. Update consumer coordinates together when changing the library version.
- FileOps Helper uses `com.cozooo.dlc_manager:dlc_fileops_helper`; its version is set in root `gradle.properties`.

## Configuration and file operations

- Publish new projects and baselines only when complete. On failure or cancellation, clean up only the temporary state created by that attempt. Preserve existing projects and user files.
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
