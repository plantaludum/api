# Plantaludum API Kotlin SDK

A **Kotlin Multiplatform** client SDK for the Plantaludum REST API, generated from
the API's [OpenAPI specification](http://localhost:8080/v3/api-docs) with
[OpenAPI Generator](https://openapi-generator.tech/).

- **Kotlin Multiplatform** — one shared code base usable from the mobile app
  (iOS native, Android) **and** a JVM backend.
- **Targets:** `jvm`, `iosArm64`, `iosSimulatorArm64`, `iosX64`. Android apps
  consume the **JVM** artifact (the Ktor OkHttp engine runs on Android).
- **Ktor client** for HTTP (OkHttp on JVM/Android, Darwin on iOS) and
  **kotlinx.serialization** for JSON.
- **Coroutine-based** — every endpoint is a `suspend` function returning a Ktor
  `HttpResponse<T>`; call `.body()` to get the deserialized payload.
- **Bearer auth built in** — supply a token provider and the client attaches the
  Keycloak-issued `Authorization` header automatically.

Coordinates: `org.plantaludum:plantaludum-api-kotlin-sdk:0.5.0`
(published to the [`plantaludum/api`](https://github.com/plantaludum/api) GitHub
Packages registry).

Everything related to the SDK lives in this `sdk/` directory — it is a standalone
Gradle build nested inside the (Maven-based) `api` repository and does not interact
with the application's `pom.xml`.

## Version 0.11.0 — random photos

0.11.0 is **additive**: a 0.10.0 client keeps working against the 0.11.0 API.

- New `ObservationsApi.getRandomImages(limit)` (`GET /api/v1/observations/random-images`),
  public: at most `limit` (1 to 20, 8 by default) displayable photos of distinct species, as
  `List<MediaDtoOut>`, each with its credit and licence. No pagination and no stable order.
  `400 VALIDATION_ERROR` for a `limit` outside 1 to 20.
- The route is rate limited per client address: `429 TOO_MANY_REQUESTS` with a `Retry-After`
  header in seconds.
- `MediaDtoOut` is unchanged.

0.11.0 is **not published, no tag, no GitHub release** (same decision as 0.10.0):
`build.gradle.kts` keeps the published `0.5.0` coordinates and the consumer builds this
source through `includeBuild("../api/sdk")`.

## Version 0.10.0 — breaking (games, progression, photos of a game)

0.10.0 is **not source compatible** for the games and the progression. Deploy it with the
API that carries the `quiz-10-games-without-score` migration: the previous SDK cannot
record or read a game on that API.

- A game has **no score**. `RecordUserQuizGameDtoIn` and `UserQuizGameDtoOut` lose `score`
  and gain `settings` (`GameSettingsDto`: `level`, `plantCount`, `photosPerQuestion`,
  `names`, `timeLimitSeconds`), `questionCount` and `rightAnswerCount`.
  `UserQuizProgressionDtoOut` loses `bestScore`.
- `RecordUserQuizGameDtoIn.id` is required: the client chooses the id of the game (a UUID).
  `QuizGamesApi.recordQuizGame` answers `201` for a new game and `200` with the game first
  recorded when the same user sends the id again, so a retry is safe. `409 GAME_ID_CONFLICT`
  means that the id belongs to another user.
- A mistake carries a `reason` (`WRONG_ANSWER`, `SKIPPED`, `TIME_UP`); `answeredTaxonId` is
  set for `WRONG_ANSWER` only.
- `startedAt`, `finishedAt` and `lastPlayedAt` are instants in UTC (`2026-07-06T20:00:00Z`).
  A time without an offset is refused.
- `QuizGamesApi.getQuizGameHistory(quizId, page, size)` is paginated and returns
  `UserQuizGameHistoryPageDtoOut` instead of a list. Each `UserQuizGameHistoryItemDtoOut`
  carries `quizName` and `quizPhoto`, both `null` when the user can no longer read the quiz.
- New `QuizzesApi.getQuizGamePhotos(id, QuizGamePhotosDtoIn)`
  (`POST /api/v1/quizzes/{id}/game-photos`), public: random photos for one game, 1 to 6 per
  species, those listed in `seen` last. `SeenPhotosDtoIn.photoIds` are observation ids, from
  the oldest seen to the latest, 500 at most per species. `seen` is optional for the API but
  generated as required: pass an empty list.
- The generator gives the enums of `GameSettingsDto` a default value
  (`UNKNOWN_DEFAULT_OPEN_API`), which the API refuses: always set `level` and `names`.

0.10.0 is **not published, no tag, no GitHub release** (the app is not deployed):
`build.gradle.kts` keeps the published `0.5.0` coordinates and the mobile app builds this
source through `includeBuild("../api/sdk")`.

## Version 0.9.0 — 009 (species search)

0.9.0 is **source compatible** for calls with named or defaulted arguments: every new
parameter is optional and comes last. The API behaviour changes: without
`Accept-Language`, vernacular names are English instead of French.

- `TaxaApi.searchTaxons(q, page, size, excludeTaxonIds, includePreview, acceptLanguage)`:
  matches words and fragments in the requested languages and in English, sorted by match
  quality. Each item carries `previewStatus` (`READY`, `PENDING`, `UNAVAILABLE`).
- New `ObservationsApi.getTaxaPreviews(taxonIds)`
  (`GET /api/v1/observations/taxa/previews`, 1 to 20 distinct ids), authenticated: the
  follow-up of the `PENDING` items.
- `TaxaApi.getTaxon`, `FeedApi.getFeed`, `QuizzesApi.searchQuizzes` and
  `QuizzesApi.getQuizDetail` accept an optional `acceptLanguage`.
- The availability values are generated as one enum per model
  (`TaxonSearchDtoOut.PreviewStatus`, `TaxonPreviewDtoOut.PreviewStatus`,
  `QuizDetailSpeciesDtoOut.ObservationsStatus`), with the same three values.

0.9.0 is **not published, no tag, no GitHub release** (the app is not deployed):
`build.gradle.kts` keeps the published `0.5.0` coordinates and the mobile app builds this
source through `includeBuild("../api/sdk")`.

## Version 0.8.0 — breaking

Taxa are now identified by their Catalogue of Life id (alphanumeric, e.g. `3W7ZK`)
instead of a GBIF backbone key:

- Every taxon id is a `String`: `TaxonDtoIn/TaxonDtoOut.id` and `parentId`,
  `QuizSpeciesDtoIn/QuizSpeciesDtoOut.taxonId`, `QuizDetailSpeciesDtoOut.taxonId`,
  `QuizTaxonDtoOut.id`, `RegisterTaxonResponse.id`,
  `UserQuizGameErrorDtoIn/UserQuizGameErrorDtoOut.correctTaxonId`/`answeredTaxonId`,
  `IngestObservationsDtoOut.taxonId`, the `excludeTaxonIds` items of
  `TaxaApi.searchTaxons`, the `taxonId` filter of `QuizzesApi.searchQuizzes` and
  the `{taxonId}` path parameters. Observation ids stay `Long`.
- Removed: `GbifReferenceDtoIn`, `GbifReferenceDtoOut`, `TaxonRefDtoIn`,
  `MediaDtoOut.title`, `SpeciesImageDtoOut.creator` (the credit is
  `rightsHolder`, which falls back on the creator).
- `TaxonDtoIn` takes `rank` (default `species`), an optional `parentId` and an
  optional `ClassificationDtoIn` instead of a GBIF reference.
- `TaxaApi.searchTaxons` keeps its shape but returns species only.

0.8.0 is not released: the mobile app builds it from source through
`includeBuild` (its catalog asks for `0.8.0`, which the included build
substitutes), while `build.gradle.kts` keeps the published `0.5.0` coordinates.

## Version 0.7.0 (008-creer-quiz-selection-especes)

0.7.0 adds one operation and one constraint:

- New `TaxaApi.searchTaxons(q, page, size, excludeTaxonIds)`
  (`GET /api/v1/taxons/search`), authenticated: registered taxa whose canonical or
  French name contains `q` (at least 2 characters), ignoring case and accents, as a
  `TaxonSearchPageDtoOut` of `TaxonSearchDtoOut` (both scientific names, the French
  name, the classification and an optional cached `previewMedia`). `excludeTaxonIds`
  (at most 10) removes taxa before pagination.
- `CreateQuizDtoIn.species` now announces `minItems: 4` and `maxItems: 10`. The API
  refuses more than 10 species with a `400`. The 4-species minimum already existed;
  the maximum is new, so a 0.6.0 client that sends more than 10 species gets a `400`.

Publishing: **not published, no tag, no GitHub release** (the app is not deployed,
same decision as 0.5.0 and 0.6.0). `sdk/build.gradle.kts` still carries `0.5.0`; the
mobile app declares `0.7.0` in `gradle/libs.versions.toml` and builds this source
through `includeBuild("../api/sdk")`, which substitutes the local build whatever the
declared version. Deploy the 008 API before shipping an app built on 0.7.0: an older
API has no search endpoint.

## Version 0.6.0 — additive (occurrence detail)

0.6.0 is **additive**: a 0.5.0 client keeps working against the 0.6.0 API. No
existing model changes.

- New `QuizzesApi.getQuizDetail(id)` (`GET /api/v1/quizzes/{id}/detail`), public:
  the quiz, its author name, and per species its names, an `observationsStatus`
  and up to three observations (`QuizDetailDtoOut`, `QuizDetailSpeciesDtoOut`,
  `SpeciesObservationDtoOut`, `SpeciesImageDtoOut`). Each observation carries one
  reusable image with its credit, `eventDate`, an optional local `eventTime`
  (`HH:mm:ss`), `countryCode` (localise the name on the client), `locality` (source
  language) and `institutionCode`. No source URL, no author or recipient id.
- `observationsStatus` is `READY`, `PENDING` (images are being fetched from GBIF:
  call again a few seconds later) or `UNAVAILABLE`. An unknown future value decodes
  as `UNKNOWN_DEFAULT_OPEN_API`; treat it as `UNAVAILABLE`.
- `404` for an unknown quiz **or** a quiz the caller may not read (same body).
  `getQuiz` (authenticated) follows the same visibility rule since 0.6.0.

Publishing: **not published, deferred until the app ships** (same decision as
0.5.0). `sdk/build.gradle.kts` still carries `0.5.0`; the mobile app declares
`0.6.0` and builds this source through `includeBuild("../api/sdk")`. When
publishing, tag 0.5.0 by hand first (see below), then `scripts/release.sh minor`
produces `0.6.0`. Deploy the matching API (with its `observation-3`/`observation-4`
migration) before shipping an app built on 0.6.0: an older API has no detail
endpoint.

## Version 0.5.0 — additive (favorites)

0.5.0 is **additive**: a 0.4.0 client keeps working against the 0.5.0 API, because
it never sends the new values.

- `GET /api/v1/quizzes/search` gains an optional `liked` boolean (default
  `false`): only the quizzes the caller has liked, still bounded by visibility.
  It requires an authenticated caller (`401` otherwise).
- `SortSearchQuizzes` gains **`LIKED_AT`** (when the caller liked the quiz). It is
  only accepted with `liked=true` (`400` otherwise; an anonymous caller gets `401`
  first) and is the default order of a `liked=true` search, even with `name`.
  Ties: `created_at` in the same direction, then `id` ascending.
- `POST /api/v1/quiz-likes` documents `404` for a quiz the caller cannot see; the
  raw `GET /api/v1/quiz-likes` list is documented as unordered. No response model
  changes.

Server vocabulary stays "like" (`QuizLikesApi`); the product calls it "favorite".
The equivalence is defined once in the `quiz-favorites` spec of the OpenSpec store.

Publishing: `sdk/build.gradle.kts` still carries `0.4.0`; `scripts/release.sh
minor` bumps it to `0.5.0` and tags `sdk-v0.5.0`. Run it from `main` after the API
merge. **Deferred (2026-12-09):** not published while the app is not in production; the mobile app builds 0.5.0 through `includeBuild("../api/sdk")`. `build.gradle.kts` already carries `0.5.0`, so tag `sdk-v0.5.0` by hand when publishing (running `release.sh minor` again would produce 0.6.0). Deploy the API before shipping an app built on 0.5.0: an older API ignores
`liked` and rejects `LIKED_AT`.

## Version 0.4.0 — additive (author search)

0.4.0 is **additive**: a 0.3.0 client keeps working against the 0.4.0 API.

- `GET /api/v1/quizzes/search` and `GET /api/v1/feed` gain an optional
  `includeAuthor` boolean (default `false`).
- `QuizDtoOut` gains a nullable `authorName` (the author's Keycloak username),
  filled only when `includeAuthor=true` and the quiz is a community
  (`USER_REGISTERED`) quiz whose author is known; it is `null` otherwise
  (official and system quizzes have no name). Unknown JSON keys are ignored by
  0.3.0 clients.
- The `name` search parameter now also matches the author's username (title OR
  author); its signature is unchanged.

Publishing: `sdk/build.gradle.kts` already carries `0.4.0`. **Do not run
`scripts/release.sh minor`** for this release — it reads the current version and
would bump it to 0.5.0. Tag the regeneration commit `sdk-v0.4.0` by hand and
create the GitHub release from that tag.

## Version 0.3.0 — coordinated upgrade (filters and sorting)

0.3.0 follows the API change and is **not wire-compatible with 0.2.0
clients** in one direction:

- `QuizType` gains **`EDITORIAL`** (official Plantaludum quizzes, always `GLOBAL`).
  A 0.2.0 client fails to deserialize any page containing such a quiz, because
  `QuizDtoOut.type` is a required enum without a fallback value.
- `QuizSortField` gains **`POPULARITY`** and **`PLANT_COUNT`**, and the `sort`
  query parameter no longer has a default (`CREATED_AT`): omitting it keeps
  relevance for a `name` search, and `CREATED_AT DESC` otherwise.

Upgrade the API and this SDK together (and the consuming app in the same release).
The artifact is published by `sdk/scripts/release.sh minor` from `main` after the
API merge, which tags `sdk-v0.3.0` and triggers the publish workflow.

## Consuming the SDK

The package is hosted on **GitHub Packages**, which requires authentication even
for public packages. Create a GitHub **Personal Access Token (classic)** with the
`read:packages` scope and expose it to your build (never commit it):

```properties
# ~/.gradle/gradle.properties  (user-wide, outside any repo)
gpr.user=your-github-username
gpr.key=ghp_xxxxxxxxxxxxxxxxxxxx
```

### Kotlin Multiplatform app (Android + iOS shared module)

The SDK is declared **once, in `commonMain`** — there is nothing to add to
`androidMain` or `iosMain`. Gradle module metadata resolves the right variant per
target automatically (Android consumes the `jvm` variant, iOS the native ones),
and the platform HTTP engines are bundled by the SDK.

**1. Declare the repository** in `settings.gradle.kts`:

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven {
            url = uri("https://maven.pkg.github.com/plantaludum/api")
            credentials {
                username =
                    providers.gradleProperty("gpr.user").orNull ?: System.getenv("GITHUB_ACTOR")
                password =
                    providers.gradleProperty("gpr.key").orNull ?: System.getenv("GITHUB_TOKEN")
            }
        }
    }
}
```

**2. Add the version + library to your version catalog**:

```toml
# gradle/libs.versions.toml
[versions]
plantaludum-sdk = "0.5.0"

[libraries]
plantaludum-sdk = { module = "org.plantaludum:plantaludum-api-kotlin-sdk", version.ref = "plantaludum-sdk" }
```

**3. Reference it from `commonMain`** in your shared module's `build.gradle.kts`:

```kotlin
kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(libs.plantaludum.sdk)
        }
    }
}
```

> If your Android Gradle setup reports `no matching variant … required
> androidJvm, found jvm`, add the JVM artifact explicitly in
> `androidMain.dependencies { implementation("org.plantaludum:plantaludum-api-kotlin-sdk-jvm:0.5.0") }`
> and keep the native variant in `iosMain.dependencies { implementation("org.plantaludum:plantaludum-api-kotlin-sdk:0.5.0") }`.

### Plain JVM (Gradle)

```kotlin
repositories {
    mavenCentral()
    maven {
        url = uri("https://maven.pkg.github.com/plantaludum/api")
        credentials {
            username = providers.gradleProperty("gpr.user").orNull ?: System.getenv("GITHUB_ACTOR")
            password = providers.gradleProperty("gpr.key").orNull ?: System.getenv("GITHUB_TOKEN")
        }
    }
}

dependencies {
    implementation("org.plantaludum:plantaludum-api-kotlin-sdk:0.5.0")
}
```

### Maven (JVM only)

Maven does not read Gradle module metadata, so depend on the **`-jvm`** artifact:

```xml
<dependency>
    <groupId>org.plantaludum</groupId>
    <artifactId>plantaludum-api-kotlin-sdk-jvm</artifactId>
    <version>0.5.0</version>
</dependency>
```

## Local development without publishing

When you add a route to the API you usually want to try the regenerated SDK in a
consuming project **without** cutting a GitHub Packages release. There are two ways
to do that; pick based on how tightly you are iterating.

### Option A — Maven Local (`publishToMavenLocal`)

Install the SDK into your machine's `~/.m2` repository and resolve it from there.
Good for an occasional local snapshot.

**1. Publish locally** (from `sdk/`):

```bash
./scripts/generate.sh          # regenerate from the running API (optional)
./gradlew publishToMavenLocal
```

**2. Add `mavenLocal()` to the consumer**, *above* the GitHub Packages repository
so it wins, and depend on the version currently in `sdk/build.gradle.kts`:

```kotlin
// settings.gradle.kts (consumer)
dependencyResolutionManagement {
    repositories {
        mavenLocal()        // <-- resolves the locally published SDK first
        google()
        mavenCentral()
        // …GitHub Packages repo as a fallback…
    }
}
```

> Tip: to make local builds unmistakable and avoid clashing with a real release,
> override the version when publishing — `./gradlew publishToMavenLocal -PreleaseVersion=0.5.0-LOCAL`
> — and point the consumer at `0.5.0-LOCAL`. Re-run after each regeneration; the
> consumer picks up the new jar on its next build.

### Option B — Gradle composite build (`includeBuild`) — recommended while iterating

A [composite build](https://docs.gradle.org/current/userguide/composite_builds.html)
wires the SDK's Gradle build straight into the consumer. Gradle **substitutes** the
`org.plantaludum:plantaludum-api-kotlin-sdk` dependency with the local `sdk/` project
automatically — no publishing at all, and changes are picked up on the next build.

In the consuming project (e.g. the `mobile` app), point `includeBuild` at the SDK
directory:

```kotlin
// settings.gradle.kts (consumer)
includeBuild("../api/sdk")   // adjust the relative path to wherever `api/` lives
```

Keep declaring the dependency exactly as in production:

```kotlin
commonMain.dependencies {
    implementation("org.plantaludum:plantaludum-api-kotlin-sdk:0.5.0")
    // or implementation(libs.plantaludum.sdk)
}
```

Gradle matches it to the included build by its `group` + artifact name and ignores
the version, so the local sources are used. The GitHub Packages repository and
credentials are **not** needed while the composite build is active.

Typical add-a-route loop, entirely local:

```bash
# 1. edit a controller in server/ and (re)start the API on :8080
# 2. regenerate the SDK sources from the live spec
cd api/sdk && ./scripts/generate.sh
# 3. just rebuild the consumer — includeBuild recompiles the SDK on the fly
cd ../../mobile && ./gradlew assemble
```

Remove the `includeBuild` line (or comment it out) to go back to the published
artifact. Only run `./scripts/release.sh` once the new routes are stable and you
want them available to everyone via GitHub Packages.

## Usage

The entry point is `PlantaludumClient`, which wires every API group to a single
shared Ktor `HttpClient`:

```kotlin
import org.plantaludum.api.sdk.PlantaludumClient

val api = PlantaludumClient(
    baseUrl = "https://api.plantaludum.org",      // defaults to http://localhost:8080
    tokenProvider = { tokenStore.accessToken() },  // optional Keycloak bearer token
)

// Authenticated user info
val me = api.users.getUserInfo().body()
println("${me.username} — roles: ${me.roles}")

api.close() // release the HttpClient (or keep one instance for the app's lifetime)
```

Each endpoint returns a Ktor `HttpResponse<T>`; call `.body()` for the payload.

### Authentication

The Plantaludum API is protected by Keycloak-issued **bearer tokens**. Pass a
`tokenProvider: suspend () -> String?` and the client installs Ktor's Bearer auth,
invoking the provider to obtain (and, on a `401`, refresh) the token:

```kotlin
val api = PlantaludumClient(tokenProvider = { keycloak.currentAccessToken() })
```

When `tokenProvider` is `null`, no `Authorization` header is attached. For any
other scheme, use the `configure` lambda to customise the shared client directly.

### Customising the HTTP client

```kotlin
val api = PlantaludumClient(
    engine = myEngine,          // override the platform default (e.g. MockEngine in tests)
    configure = {
        install(HttpTimeout) { requestTimeoutMillis = 30_000 }
    },
)
```

## Development

The generated sources (`src/commonMain/kotlin/org/plantaludum/api/sdk/{api,model,infrastructure,auth}`)
and the spec snapshot (`specs/api-docs.json`) are committed, so a plain
`./gradlew build` works without regenerating.

### Regenerating from the API

Requires `curl`, `python3`, and `npx` (Node.js). With the API running on
`localhost:8080`:

```bash
./scripts/generate.sh                  # fetch the live spec, then regenerate
API_DOCS_URL=https://api.plantaludum.org/v3/api-docs ./scripts/generate.sh
SKIP_FETCH=1 ./scripts/generate.sh     # regenerate from the committed snapshot (offline)
```

The script fetches the spec into `specs/api-docs.json`, normalises it
(`scripts/fix_specs.py`), runs OpenAPI Generator (Kotlin / `multiplatform`
library), copies the result into the source tree, and post-processes it
(`scripts/postprocess.py`). Hand-written code (`PlantaludumClient.kt`) is never
touched.

### Drift check (contract ↔ generated sources)

The committed snapshot and the generated sources must stay in sync with each
other. To prove it — no API needed — regenerate from the snapshot and require an
empty diff:

```bash
cd sdk
SKIP_FETCH=1 ./scripts/generate.sh
git diff --exit-code src specs    # exit 0 and no output means "no drift"
```

Run it after any change under `sdk/specs/` or `sdk/src/commonMain/.../model|api`,
and before releasing. A non-zero diff means someone edited a generated file by
hand, or regenerated against a different generator version: fix it by
regenerating from the snapshot (never by editing the output). There is no CI gate
for this; it is a reviewed, documented step.

### Building & testing

```bash
./gradlew build                  # compile all targets + run tests
./gradlew publishToMavenLocal    # install artifacts into ~/.m2 for local testing
```

### Releasing

`scripts/release.sh` bumps the version in `build.gradle.kts`, commits, tags
`sdk-vX.Y.Z`, pushes, and creates a GitHub Release — which triggers the
`.github/workflows/sdk-publish.yml` workflow to publish to GitHub Packages:

```bash
./scripts/release.sh patch   # 0.3.0 -> 0.1.1
./scripts/release.sh minor   # 0.3.0 -> 0.2.0
./scripts/release.sh major   # 0.3.0 -> 1.0.0
```

The `sdk-v` tag prefix keeps SDK releases distinct from any application tags in
the same repository.

## Writing controllers for a great SDK

The SDK is only as good as the OpenAPI document the API emits. The spec is produced
by [SpringDoc](https://springdoc.org/) (`springdoc-openapi-starter-webmvc-ui`) from
the Spring controllers in `server/`, so a few annotation habits on the API side
directly shape the generated method names, KDoc, types and overall developer
experience. Annotations come from `io.swagger.v3.oas.annotations.*`.

### The essentials

| What you write on the API | What it becomes in the SDK |
|---------------------------|----------------------------|
| `@Tag(name = "users")` on the controller | the API **class** name (`UsersApi`) and the `PlantaludumClient` group |
| `@Operation(operationId = "getUserInfo")` | the generated **method** name |
| `@Operation(summary, description)` | the method's **KDoc** |
| `@Parameter(description, example)` | parameter KDoc + example |
| `@Schema(...)` on a DTO / field | the model's KDoc, `required`, examples, format |
| Kotlin **non-null** type | a `required`, non-nullable Kotlin property |
| Kotlin **nullable** type (`String?`) | an optional, nullable Kotlin property |
| `enum class` | a Kotlin `enum` in the model |

### Rules of thumb

1. **Set an explicit `operationId` on every endpoint.** It becomes the SDK method
   name. Without it SpringDoc derives one from the method name and disambiguates
   collisions with `_1`, `_2` suffixes — that is exactly how the current sandbox
   ends up with `carotte2`. A stable, hand-picked `operationId` keeps the SDK API
   readable and prevents method renames when you reorder controllers.

2. **Tag every controller** with a short, stable `@Tag(name = "...")`. The tag is
   slugified into the API class name and the `PlantaludumClient` accessor. Relying
   on the default (`user-controller` → `UserControllerApi`) leaks the Java class
   name into the public SDK surface.

3. **Return precise, typed DTOs — never `String`, `Any`, `Map<String, Any>` or a
   raw `ResponseEntity`.** Free-form shapes generate as opaque `JsonElement` /
   `Map` and erase autocompletion. Wrap even simple results in a small
   `@Schema`-annotated data class.

4. **Model nullability deliberately.** This SDK keeps `required` fields non-null
   (it does not force everything optional). A Kotlin non-null property → `required`
   in the schema → non-null in the SDK; make a field `T?` only when the API can
   genuinely omit it. Precise nullability is the single biggest DX win.

5. **Declare error responses** with `@ApiResponses` / `@ApiResponse` (e.g. `401`,
   `404`) and a `@Content` schema for the error body, so consumers know the
   contract. Document the success type explicitly when it is not obvious.

6. **Prefer enums and value types** over bare strings when the set of values is
   closed (roles, statuses) — they generate as Kotlin enums and catch typos at
   compile time.

7. **Use concrete generic wrappers** for pagination/envelopes (e.g. a
   `Page<T>` data class) rather than inline anonymous objects, so the generator
   produces one reusable model instead of a wrapper per endpoint.

### Example: annotating the sandbox controller

```kotlin
@Tag(name = "carottes", description = "Carrot sandbox endpoints")
@RestController
@RequestMapping("/api/test")
class CarotteController {

    @Operation(
        operationId = "createCarotte",                 // -> api.carottes.createCarotte(...)
        summary = "Create a carotte",
        description = "Registers a carotte with a name and a length.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The created carotte"),
        ApiResponse(responseCode = "400", description = "Invalid length", content = [Content()]),
    )
    @PostMapping("/carotte")
    fun createCarotte(
        @Parameter(description = "Carotte name", example = "Mustermann", required = true)
        @RequestParam("name") name: String,
        @RequestBody body: PostCarotteDto,
    ): CarotteDto = ...                                // typed DTO, not String
}

@Schema(description = "A carotte to create")
data class PostCarotteDto(
    @Schema(description = "Display name", example = "Nantaise")
    val name: String,                                   // non-null -> required
    @Schema(description = "Length in centimetres", example = "18")
    val length: Int,
)
```

### After changing annotations

Regenerate and review the diff so SDK-surface changes are intentional:

```bash
cd api/sdk && ./scripts/generate.sh && git diff --stat
```

Renaming an `operationId` or `@Tag` is a **breaking change** to the SDK API — bump
the minor/major version accordingly when you release.

## License

[Apache License 2.0](LICENSE).
