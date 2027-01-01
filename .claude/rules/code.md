# Kotlin Code Guidelines

ktfmt (KotlinLang style) and detekt enforce layout, naming and most idioms. Fix what they flag; this
file covers what they can't. CI is generated from `dx/ci-templates/kotlin-lib.yaml`.

## Layout

- One plain Kotlin/JVM library, one Gradle project at the repo root: sources in `src/main/kotlin/`,
  tests in `src/test/kotlin/**/*Test.kt`, runnable examples in `examples/<name>/Main.kt`.
- The library uses `explicitApi()`: every public declaration states its visibility, and carries
  KDoc, since Dokka fails on an undocumented one.
- One version catalog, `gradle/libs.versions.toml`, holds every dependency and plugin version. Build
  scripts reference `libs.*` and never write a version inline.
- `gradle.lockfile` locks the runtime classpath that ships. Rewrite it with the dependency change.

## Kotlin

- Errors are a `sealed` hierarchy thrown across the public API; `Result` stays internal. Messages
  are lowercase with no trailing punctuation.
- Prefer immutable `data class`es and `val`. Model a closed set of states with a `sealed interface`
  and an exhaustive `when`, never with nullable flags.
- Coroutines: structured concurrency only. Take a `CoroutineScope` or `CoroutineDispatcher` from the
  caller; never `GlobalScope`, never `runBlocking` outside tests and examples.
- Keep the public surface small: `internal` by default, `public` only for what a consumer calls.

## Generated and synced files

- Where `scripts/generate` exists, `generated/` is the client it writes from `openapi.json`: rerun
  the script after a spec change, never edit the output by hand, and leave it outside the lint,
  coverage and error rules here.
- `.github/workflows/` is generated from `dx/ci-templates/`; change the template and run the dx
  sync, never edit it here.

Required checks: `CI Required`, `PR Title`, `Decision Citations`.

## Releases

`version` in `gradle.properties` is the version source, bumped with `dx tool version-bump`. A
release runs the tests and creates the GitHub Release. It publishes to Maven Central only while
`PUBLISH_TO_MAVEN_CENTRAL` in dx's `ci-templates/release-kotlin-lib.yaml` is `"true"`.

## When code changes

A behavior change carries tests covering its new lines, and a public API change updates its KDoc.
Update the README and docs text the change makes wrong.

## Generated files

dx writes `AGENTS.md`, `CLAUDE.md`, `.claude/`, `.github/actions/refresh-pr/`,
`.github/actions/report-scan-failure/`, `.github/images/`, and the workflows `audit.yaml`,
`ci.yaml`, `pr-citations.yaml`, `refresh-pr.yaml`, `release.yaml`, `sync-branches.yaml` and
`tag-on-release.yaml`: change the template in `qualithm/dx` and sync, never the copy here.
`src/main/kotlin/com/qualithm/platform/generated/` is written by this repo's own generator: change
its input and run it again.
