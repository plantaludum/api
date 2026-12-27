# Changelog

This file stops at 0.21.0. From 0.22.0 on, the SDK and the API share one version, and their
changes are in the [changelog of the repository](../CHANGELOG.md).

Changes of the Plantaludum API Kotlin SDK, the latest version first.

## Version 0.21.0 — edit and delete a quiz

0.21.0 is **additive**: a 0.20.0 client keeps working against the 0.21.0 API.

- New `QuizzesApi.updateQuiz(id, updateQuizDtoIn)` (`PUT /api/v1/quizzes/{id}`), which answers
  `200` with the edited `QuizDtoOut`. The new `UpdateQuizDtoIn` has the fields of `CreateQuizDtoIn`
  and the same rules: `400` for an empty name, an unknown visibility, or fewer than 4 or more than
  10 species.
- The body replaces the whole list of species. Send the `observationIds` of the species that stay,
  otherwise their pinned observations are removed.
- The id, the author, the type, the language and the creation time never change.
- New `QuizzesApi.deleteQuiz(id)` (`DELETE /api/v1/quizzes/{id}`), which answers `204` without a
  body. The deletion is final. It removes the likes and the progressions on the quiz and keeps the
  recorded games, which are then listed without the name of the quiz.
- Both need the `USER` role: `401` without a token, `403 FORBIDDEN` on a readable quiz of someone
  else, an official quiz included, and `404 QUIZ_NOT_FOUND` on an unknown quiz or one the caller
  cannot read. `500` when the friends of the caller cannot be resolved.
- A game that started before the species of its quiz changed is accepted by `recordQuizGame` even
  if a mistake is about a species removed since.

## Version 0.20.0 — photo sources

0.20.0 is **additive**: a 0.19.0 client keeps working against the 0.20.0 API.

- New `ObservationsApi.getPhotoSources(page, size)` (`GET /api/v1/observations/photo-sources`),
  which answers a `PhotoSourcePageDtoOut`: the GBIF datasets that at least one stored displayable
  photo comes from, so that they can be cited.
- A `PhotoSourceDtoOut` always carries `datasetKey` and `url`. `title`, `publisher`, `doi`,
  `licenseType` and `citation` are missing while the dataset has not been read from GBIF, and each
  one is missing when GBIF does not give it. `licenseType` is `CC0`, `CC_BY`, `CC_BY_NC`,
  `CC_BY_SA` or `CC_BY_NC_SA`, and missing for any other licence. `url` is `https://doi.org/`
  followed by the DOI, or the page of the dataset on GBIF without a DOI.
- Paginated: `page` from 0, `size` 20 by default and 100 at most. A value out of range is brought
  back into range, so no value answers `400`, and a page after the last one is empty. Order: title
  without regard to case, then dataset key, the sources without a title last.
- Public: no token is needed, and the content is the same with one. An invalid or expired token
  answers `401`.
- Limited to 30 requests per minute per client address, counted apart from the random photos:
  `429 TOO_MANY_REQUESTS` with a `Retry-After` header in seconds.
- The list follows the stored photos with a delay of up to one hour. The route never calls GBIF.
## Version 0.19.0 — language of a quiz

0.19.0 is **additive**: a 0.18.0 client keeps working against the 0.19.0 API.

- New nullable `language` on `QuizDtoOut` and `QuizDetailDtoOut`: the ISO 639-3 code of the
  language of the name of the quiz, or null when it is not known. It is returned by the creation,
  the basic read, the detail, the search and the feed, and it never changes after the creation.
- `QuizzesApi.createQuiz` takes a new optional `acceptLanguage` argument, sent as the
  `Accept-Language` header. The first language of the header becomes the language of the quiz,
  region and script ignored. Without a usable header the quiz has no language. The header never
  causes a `400`, and a `language` field in the body is ignored.
- `FeedApi.getFeed` keeps its signature, and its order changes: first the quizzes whose language
  is one of the languages of `Accept-Language`, then the quizzes in English, then every other
  quiz, a quiz without a language included. Each rank is ordered newest first, then by id. No
  quiz is left out because of its language. Without a usable header, the quizzes in English come
  first. A client must show the items in the order received and must not sort them by date.
- The order of `QuizzesApi.searchQuizzes` does not depend on the header.

## Version 0.18.0 — feedback

0.18.0 is **additive**: a 0.17.0 client keeps working against the 0.18.0 API.

- New `FeedbackApi.submitFeedback(SubmitFeedbackDtoIn)` (`POST /api/v1/feedback`), exposed as
  `PlantaludumClient.feedback`. It answers `202` without a body once the feedback is stored; the
  feedback is forwarded to the issue tracker of the project later, and cannot be read back.
- Public: no token is needed, and a caller with a valid token is accepted whatever its roles. An
  invalid or expired token answers `401`. With a token and `contactAllowed = true`, the email of
  the token is kept with the feedback; the account is never kept. Without a token, `true` is
  handled as `false`.
- Every field of `SubmitFeedbackDtoIn` is required. `type`, `platform` and `environment` are
  enums; `message` is 10 to 2000 characters and every other text 1 to 100, once trimmed.
  `400 VALIDATION_ERROR` names every refused field.
- Limited to 5 requests per hour, per account with a token and per client address otherwise:
  `429 TOO_MANY_REQUESTS` with a `Retry-After` header in seconds. A refused request counts.
- Not idempotent: the same body sent twice is two feedbacks. No pagination and no order.

## Version 0.17.0 — avatar of an account

0.17.0 is **additive**: a 0.16.0 client keeps working against the 0.17.0 API.

- `OwnUserProfileDtoOut` and `UserProfileDtoOut` gain `avatarUrl`, optional: the path of the avatar
  image of the account, **relative to the root of the API**
  (`/api/v1/user-profiles/{id}/avatar?v={revision}`). Prefix it with the base URL of the API to
  load the image. The revision changes whenever the image does, and only then, so an address
  already read always gives the same image. `avatarUrl` is null when the account has no avatar and
  none could be generated, and, on the own profile, when no profile is stored for the caller. A
  missing avatar never fails `getOwnUserProfile` or `getUserProfile`.
- New `UserProfilesApi.getUserAvatar(id, v)` (`GET /api/v1/user-profiles/{id}/avatar`), public:
  the avatar of the account as an SVG document (`image/svg+xml`), generated as a `String`, the
  same for an anonymous caller and for an authenticated one. No pagination. `v` is optional and
  only decides the caching: with the current revision, as in `avatarUrl`, the response carries
  `Cache-Control: public, max-age=31536000, immutable`; without `v` or with another value it
  carries the current image and `Cache-Control: no-cache`. `404 USER_PROFILE_NOT_FOUND` for an id
  that no account has, a deleted account or an id that is not a valid account id; `401` with an
  invalid token; `500 USER_AVATAR_GENERATION_FAILED` when the account has no avatar and none can
  be generated; `500 USER_PROFILE_LOOKUP_FAILED` when the profile or the avatar cannot be read.
- An image loader can fetch `avatarUrl` directly, without this operation and without a token.

0.17.0 is **not published, no tag, no GitHub release** (same decision as 0.16.0):
`build.gradle.kts` keeps the published `0.5.0` coordinates and the consumer builds this
source through `includeBuild("../api/sdk")`.

## Version 0.16.0 — status of the API

0.16.0 is **additive**: a 0.15.0 client keeps working against the 0.16.0 API.

- New `StatusApi.getStatus()` (`GET /api/v1/status`): answers `204` without a body when
  the API handles requests and its database answers, and `503` with the error body
  (`SERVICE_UNAVAILABLE`) when the database cannot be reached or does not answer within
  2 seconds. It calls no other service, so it says nothing about the authentication server.
- Public: no token is needed. A token that is sent is checked like on any route, so an invalid
  one answers `401`. No parameter, no pagination and no order.
- The `PlantaludumClient` facade does not expose `StatusApi` yet: build it over the HTTP client
  of the facade, `StatusApi(baseUrl, client.httpClient)`.

0.16.0 is **not published, no tag, no GitHub release** (same decision as 0.15.0):
`build.gradle.kts` keeps the published `0.5.0` coordinates and the consumer builds this
source through `includeBuild("../api/sdk")`.

## Version 0.15.0 — public profile of a user

0.15.0 is **additive**: a 0.14.0 client keeps working against the 0.15.0 API.

- New `UserProfilesApi.getUserProfile(id)` (`GET /api/v1/user-profiles/{id}`), public: the same
  answer for an anonymous caller and for an authenticated one, whatever their roles.
  `UserProfileDtoOut` carries `id`, `username` and `memberSince`, and nothing else. `memberSince`
  is an instant in UTC, generated as a `String`; the API always sets it on this operation, and the
  type keeps it nullable like `OwnUserProfileDtoOut`. No pagination. `404 USER_PROFILE_NOT_FOUND`
  for an id that no account has, a deleted account or an id that is not a valid account id; `401`
  with an invalid token; `500 USER_PROFILE_LOOKUP_FAILED` when the profile cannot be read.
- New `QuizStatisticsApi.getUserQuizStatistics(userId, timeZone)`
  (`GET /api/v1/quiz-statistics/{userId}`), public: the `UserQuizStatisticsDtoOut` of any user who
  has a profile, with the same content and the same `timeZone` rule as `getQuizStatistics`. No
  pagination. `400 INVALID_TIME_ZONE` for an unknown time zone; `404 USER_PROFILE_NOT_FOUND` for a
  user without a profile, including a deleted account; `401` with an invalid token; `500` when the
  profile or the games cannot be read.
- `QuizDetailDtoOut` gains `authorId`, optional: the id of the author of a `USER_REGISTERED` quiz,
  set even when `authorName` is null, and always null for `EDITORIAL` and `SYSTEM_GENERATED`
  quizzes. It is the same id as `QuizDtoOut.author` of the feed and of the search.
- `getOwnUserProfile` and `getQuizStatistics` are unchanged and still need a token.

0.15.0 is **not published, no tag, no GitHub release** (same decision as 0.14.0):
`build.gradle.kts` keeps the published `0.5.0` coordinates and the consumer builds this
source through `includeBuild("../api/sdk")`.

## Version 0.14.0 — usage statistics consent

0.14.0 is **additive**: a 0.13.0 client keeps working against the 0.14.0 API.

- New `UsageStatisticsConsentApi.getUsageStatisticsConsent()`
  (`GET /api/v1/usage-statistics-consent`): the answer of the account of the token, as
  `UsageStatisticsConsentDtoOut` (`status` `ACCEPTED`, `REFUSED` or `NOT_ANSWERED`, and
  `answeredAt`). An account that never answered gets `200` with `NOT_ANSWERED` and a `null`
  `answeredAt`, never `404`.
- New `UsageStatisticsConsentApi.recordUsageStatisticsConsent(RecordUsageStatisticsConsentDtoIn)`
  (`PUT /api/v1/usage-statistics-consent`): replaces the answer and returns the stored one, with
  the time set by the server. Idempotent. `400` when `accepted` is not a JSON boolean.
- Both need a token and no role: `401` without a valid token. No pagination and no order.
- `answeredAt` is an instant in UTC, generated as a `String`.
- The generator gives `UsageStatisticsConsentDtoOut.status` a default value
  (`UNKNOWN_DEFAULT_OPEN_API`) for a status that this version does not know.

0.14.0 is **not published, no tag, no GitHub release** (same decision as 0.13.0):
`build.gradle.kts` keeps the published `0.5.0` coordinates and the consumer builds this
source through `includeBuild("../api/sdk")`.

## Version 0.13.0 — status filter of the game history

0.13.0 is **additive**: a 0.12.0 client keeps working against the 0.13.0 API.

- `QuizGamesApi.getQuizGameHistory` (`GET /api/v1/quiz-games`) gains the optional `status`
  parameter, typed `QuizGamesApi.StatusGetQuizGameHistory` (`COMPLETED`, `ABANDONED`). When set,
  the page, `totalElements` and `totalPages` count only the games that ended in this status; it
  combines with `quizId`. Without it, the answer is unchanged: completed and abandoned games.
  `400` for any other value.
- No model changes.

0.13.0 is **not published, no tag, no GitHub release** (same decision as 0.12.0):
`build.gradle.kts` keeps the published `0.5.0` coordinates and the consumer builds this
source through `includeBuild("../api/sdk")`.

## Version 0.12.0 — own profile and play statistics

0.12.0 is **additive**: a 0.11.0 client keeps working against the 0.12.0 API.

- New `UserProfilesApi.getOwnUserProfile()` (`GET /api/v1/user-profiles/me`), for any
  authenticated caller whatever their roles: `OwnUserProfileDtoOut` with `id`, `username` and
  `memberSince`. `memberSince` is an instant in UTC, the registration date of the account when it
  is known and otherwise the time of the first authenticated request of the user. It is `null`
  when no profile is stored for the user. No pagination. `401` without a valid token.
- New `QuizStatisticsApi.getQuizStatistics(timeZone)` (`GET /api/v1/quiz-statistics`), role
  `USER`: `UserQuizStatisticsDtoOut` with `completedGameCount` and `week`, the seven
  `UserQuizStatisticsDayDtoOut` (`date`, `completedGameCount`) from Monday to Sunday of the week
  that contains the time of the request. `timeZone` is an optional IANA identifier such as
  `Europe/Paris`; the week is computed in UTC without it. Abandoned games never count. No
  pagination. `400 INVALID_TIME_ZONE` for an unknown time zone, `401` without a token, `403`
  without the `USER` role.
- No existing operation or model changes.

0.12.0 is **not published, no tag, no GitHub release** (same decision as 0.11.0):
`build.gradle.kts` keeps the published `0.5.0` coordinates and the consumer builds this
source through `includeBuild("../api/sdk")`.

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
