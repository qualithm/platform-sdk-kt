# Platform SDK Kt

[![CI](https://github.com/qualithm/platform-sdk-kt/actions/workflows/ci.yaml/badge.svg)](https://github.com/qualithm/platform-sdk-kt/actions/workflows/ci.yaml)
[![codecov](https://codecov.io/gh/qualithm/platform-sdk-kt/graph/badge.svg)](https://codecov.io/gh/qualithm/platform-sdk-kt)
[![Release](https://img.shields.io/github/v/release/qualithm/platform-sdk-kt)](https://github.com/qualithm/platform-sdk-kt/releases)

Kotlin client for the Qualithm Platform API, generated from its OpenAPI spec. Every operation and
type comes from the spec the API serves, so the client changes when the API does.

<!-- hub:about:start -->

[Qualithm](https://qualithm.com) connects what you build, secures it and keeps it running, from
prototype to production. To build with it, start from the [docs](https://docs.qualithm.com).

<!-- hub:about:end -->

<!-- hub:claims:start -->

<!-- hub:claims:end -->

## Features

- **Every management operation** — one typed method per operation, grouped by resource
  (`DevicesApi`, `AutomationsApi`, …), with the spec's names
- **One error type** — every failure is a `PlatformError` carrying the API's stable `code`
- **Configured from the environment** — `QUALITHM_API_TOKEN` and `QUALITHM_API_URL`
- **JVM and Android** — OkHttp for transport, Moshi for JSON

## Installation

Build the library into your local Maven repository. You need Git and JDK 21:

```bash
git clone --branch 4.20.0 --depth 1 https://github.com/qualithm/platform-sdk-kt.git
cd platform-sdk-kt
./gradlew publishToMavenLocal
```

Let your project read it from there, in `settings.gradle.kts`:

```kotlin
dependencyResolutionManagement {
    repositories {
        mavenLocal { content { includeGroup("com.qualithm") } }
        mavenCentral()
    }
}
```

Then add it in `build.gradle.kts`:

```kotlin
dependencies {
    implementation("com.qualithm:platform:4.20.0")
}
```

For another version, use its tag from the
[releases](https://github.com/qualithm/platform-sdk-kt/releases) in both places.

Releases after 4.20.0 also carry the built files, so you can skip the build. Download
`platform-<version>.jar` into your project's `libs/` directory, and add it with the libraries it
needs, since a downloaded jar doesn't bring them:

```kotlin
dependencies {
    implementation(files("libs/platform-<version>.jar"))
    implementation("com.squareup.okhttp3:okhttp:5.5.0")
    implementation("com.squareup.moshi:moshi-kotlin:1.15.2")
    implementation("com.squareup.moshi:moshi-adapters:1.15.2")
    implementation("org.jetbrains.kotlin:kotlin-reflect:2.4.21")
}
```

`platform-<version>.pom` lists that release's exact versions, and `SHA256SUMS` its checksums.

New versions aren't published to Maven Central for now, but the ones already there still work.

## Quick Start

Create an API token in the Qualithm app, on the team page under **API tokens**, then:

```kotlin
import com.qualithm.platform.PlatformClient
import com.qualithm.platform.generated.apis.DevicesApi
import com.qualithm.platform.generated.apis.TeamsApi

val platform = PlatformClient(token = "<your-api-token>")

// An API token belongs to one team, so its team list has exactly that team.
val teamId = platform.call { api(::TeamsApi).listTeams() }.data.items.first().id

val page = platform.call { api(::DevicesApi).listDevices(teamId) }

for (device in page.data.items) {
    println(device.name)
}
```

## Usage

### Configure the client

`PlatformClient` reads `QUALITHM_API_TOKEN` and `QUALITHM_API_URL` when you don't pass `token` or
`baseUrl`. The base URL defaults to the production API, `https://api.qualithm.com`.

```kotlin
val platform = PlatformClient(baseUrl = "https://api.qualithm.com")
```

Pass `httpClient` to send requests through your own `OkHttpClient`. The client adds the token to a
copy of it.

### Call an operation

`api(::SomeApi)` returns that resource group, bound to your token. Run calls inside
`platform.call { … }`, which turns every failure into a `PlatformError`. Method names match the
spec's `operationId`s. Every response is the API's envelope, so the result is in `data`. Operations
on a team's resources take its `teamId`:

```kotlin
import com.qualithm.platform.generated.apis.AutomationsApi

val automations = platform.call { api(::AutomationsApi).listAutomations(teamId, limit = 50) }
```

Calls block the calling thread. On Android, make them off the main thread.

### Page through a list

A list returns `items` and a `nextCursor`. Pass the cursor back to read the next page. A `null`
cursor means you have every item:

```kotlin
import com.qualithm.platform.generated.apis.AutomationsApi
import com.qualithm.platform.generated.models.Automation

val automations = mutableListOf<Automation>()
var cursor: String? = null
do {
    val page =
        platform.call { api(::AutomationsApi).listAutomations(teamId, limit = 50, cursor = cursor) }
    automations += page.data.items
    cursor = page.data.nextCursor
} while (cursor != null)
```

### Read the event stream

The team's live events arrive as Server-Sent Events, so read them with `streamEvents`, not the
generated `EventsApi.streamEvents`. Each event is a `TeamEvent` that wraps its generated model.
Reading blocks until the next event arrives, and `close()`, or leaving `use`, ends the stream:

```kotlin
import com.qualithm.platform.TeamEvent

platform.streamEvents(teamId).use { events ->
    for (event in events) {
        when (event) {
            is TeamEvent.DeviceState -> println("${event.data.deviceId} online: ${event.data.online}")
            is TeamEvent.AutomationRun -> println("${event.data.automationId}: ${event.data.status}")
            is TeamEvent.Gap -> Unit // events were missed: re-read the state you show
            else -> Unit
        }
    }
}
```

The stream doesn't reconnect. It ends after `sse:close`: open a new one, unless an `sse:error` came
first. A stream that drops before `sse:close`, or goes silent for 45 seconds, fails with a
`PlatformError.Transport`: reconnect then too. A stream ignores your client's call timeout. A shared
dashboard's stream reads the same way, with its share link's token:
`platform.streamSharedDashboardEvents(shareToken)`.

### Error Handling

`platform.call` throws only `PlatformError`. Branch on `code`, never on `message`. A code this
version doesn't know yet reads as `PlatformErrorCode.UNKNOWN`, and a request that got no response is
a `PlatformError.Transport` with `status` `0`:

```kotlin
import com.qualithm.platform.PlatformError
import com.qualithm.platform.PlatformErrorCode

try {
    platform.call { api(::DevicesApi).getDevice(teamId, deviceId) }
} catch (error: PlatformError) {
    if (error.code == PlatformErrorCode.NOT_FOUND) {
        // the device doesn't exist, or isn't in this team
    }
    throw error
}
```

## API Reference

The operations and types are generated from the platform's OpenAPI spec, committed as
[`openapi.json`](openapi.json). Your editor shows their docs from the sources jar. Build the HTML
reference with Dokka, into `build/dokka/html/`:

```bash
./gradlew dokkaGenerate
```

## Examples

See [`examples/`](examples/README.md):

| Example                                       | Description                                                        |
| --------------------------------------------- | ------------------------------------------------------------------ |
| [`listdevices`](examples/listdevices/Main.kt) | List the devices in the token's team, and report a `PlatformError` |

```bash
QUALITHM_API_TOKEN=<your-api-token> ./gradlew runExample -Pexample=listdevices
```

## Development

### Prerequisites

- JDK 21, on `JAVA_HOME`
- [Docker](https://www.docker.com/), to regenerate the client

Gradle comes from the wrapper (`./gradlew`).

### Regenerating

`src/main/kotlin/com/qualithm/platform/generated/` comes from `openapi.json` and the generator
pinned in `scripts/generate`. Never edit it by hand: CI regenerates it and fails on any difference.
Whenever its API changes, the platform opens a pull request here with the new spec and the
regenerated code. To regenerate by hand:

```bash
scripts/generate
```

The hand-written layer is `PlatformClient.kt`, `PlatformError.kt` and the event stream reader in
`com.qualithm.platform`.

The generated directory compiles as its own Gradle source set, `generated`, whose classes and
sources ship in the one jar. That source set compiles without `allWarningsAsErrors`, and ktfmt,
detekt and the Kover gate exclude it in `build.gradle.kts`. Dokka documents it without requiring
KDoc on every declaration.

### Building

```bash
./gradlew assemble
```

### Testing

```bash
./gradlew test koverXmlReport
```

### Linting & Formatting

```bash
./gradlew ktfmtCheck detekt
./gradlew ktfmtFormat
```

### Checks

`.claude/rules/checks.md` lists the commands CI runs; `.githooks/pre-commit` runs them.

### Releasing

A new `version` in `gradle.properties` that reaches `main` is tagged, tested and released on GitHub
with its jar, sources, POM and checksums. The platform's pull request raises it when the API has
changed. To ship a fix to the hand-written layer, raise it in the fix's own pull request.

Releases aren't published to Maven Central for now. `PUBLISH_TO_MAVEN_CENTRAL` in
[`release.yaml`](.github/workflows/release.yaml) turns that back on. The file is generated, so
change it in dx. While it is on, Maven Central allows an organization 7 releases and 80 MB in a
calendar month, across every package it publishes.

### Dependencies

Versions live in `gradle/libs.versions.toml`. After changing one, rewrite the lockfile and commit
it:

```bash
./gradlew dependencies --configuration runtimeClasspath --write-locks
```

## Supported Platforms

Any JVM 17 or later, and Android. Built and tested with JDK 21, Gradle 9.8 and Kotlin 2.4.

## Support

<!-- hub:support:start -->

For help, email [support@qualithm.com](mailto:support@qualithm.com). Report a vulnerability
privately, with
[the report form](https://github.com/qualithm/platform-sdk-kt/security/advisories/new).

<!-- hub:support:end -->

## License

Apache-2.0

<!-- hub:licence:start -->

The licence covers this SDK's code. Using Qualithm itself is covered by the
[Terms of Service](https://qualithm.com/legal/terms) and the
[Privacy Policy](https://qualithm.com/legal/privacy).

<!-- hub:licence:end -->
