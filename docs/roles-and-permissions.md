# Roles and permissions

How a Keycloak role ends up authorizing (or rejecting) a request in this
app, and how to add a new one. This project is a Keycloak-backed OAuth2
resource server — this is *not* the ACL/`SecuredResource` system described
in `docs/modulith.md`'s reference project (that project authenticates with
plain username/password, not Keycloak, and doesn't apply here).

## How a role flows end-to-end

1. A Keycloak realm role is assigned to a user (in the Keycloak admin
   console, out of band from this codebase).
2. Keycloak issues a JWT whose **`roles` claim is a flat list of role
   names** — e.g. `"roles": ["ADMIN"]`. This is *not* Keycloak's default
   nested `realm_access.roles` shape; this app's Keycloak client/mapper is
   configured to emit a flat `roles` claim instead, so `KeycloackJwtAuthenticationConverter`
   reads it directly.
3. Spring Security decodes the raw bearer token into a `Jwt` (via the
   configured `JwtDecoder` — in production, resolved against the configured
   Keycloak issuer; in tests, `FakeJwtDecoder` — see
   `server/src/test/kotlin/org/plantaludum/base/test/BaseWebTest.kt`).
4. `KeycloackJwtAuthenticationConverter`
   (`user/adapter/in/keycloak/KeycloackJwtAuthenticationConverter.kt`) maps
   each string in the `roles` claim to a
   [`Role`](../user-api/src/main/kotlin/org/plantaludum/base/user/application/port/in/Role.kt)
   via `Role.valueOf(...)`, silently dropping any claim value that isn't a
   known `Role` name. Each resolved `Role` becomes a
   `SimpleGrantedAuthority(role.authority)` (`"ROLE_<name>"`, the form
   Spring Security's `hasRole(...)` expects) on the request's
   `JwtAuthenticationToken`.
5. Spring Security evaluates those authorities against whatever
   authorization rule protects the endpoint — see below.

**Dev realm setup.** The realm file `dev/keycloak/plantaludum-realm.json`, loaded by an empty dev
Keycloak, already has the role, the composite and the mapper described here
([keycloak-realm.md](keycloak-realm.md)). A realm created by hand has neither the `USER` role nor the
flat `roles` claim: its tokens then carry only `realm_access.roles`, the converter
grants no authority, and every `HasRole.USER` endpoint answers `403` to a valid
token. `dev/keycloak-dev-setup.sh` fixes the dev realm idempotently: it creates the
realm role `USER`, adds it to `default-roles-plantaludum` (existing and new users),
and adds the mapper "flat realm roles" (claim `roles`, multivalued, access token)
to the `roles` client scope. With `DEV_ACCOUNTS=1` it also creates the test users
`dev-user-a`/`dev-user-b` and the password-grant client `plantaludum-dev-cli`, and
checks that a fresh token carries `USER`. Any other environment needs the same
role, default-role composite and mapper.

`Role` (`user-api`) is the single source of truth for valid role names —
they must match the Keycloak realm role names exactly, since step 4 does an
exact-name lookup.

## Public routes

Every `/api/**` route needs a valid token, except the routes that
`SecurityConfig` lists one by one with `permitAll`:

| Route | Section |
|---|---|
| `GET /api/v1/quizzes/search` | [Quiz favorites (likes)](#quiz-favorites-likes), [Creating a quiz](#creating-a-quiz) |
| `GET /api/v1/quizzes/{id}/detail` | [Quiz detail and single-quiz reads](#quiz-detail-and-single-quiz-reads) |
| `POST /api/v1/quizzes/{id}/game-photos` | [Photos of a game](#photos-of-a-game) |
| `GET /api/v1/feed` | [Feed](#feed) |
| `GET /api/v1/observations/random-images` | [Random photos](#random-photos) |
| `GET /api/v1/observations/photo-sources` | [Photo sources](#photo-sources) |
| `GET /api/v1/observations/taxa/{taxonId}/photos` | [Photos of a taxon](#photos-of-a-taxon) |
| `GET /api/v1/taxons/{id}` | [Reading a taxon](#reading-a-taxon) |
| `GET /api/v1/taxons/{id}/vernacular-names` | [Reading a taxon](#reading-a-taxon) |
| `GET /api/v1/taxons/{id}/description` | [Species descriptions](#species-descriptions) |
| `GET /api/v1/description-schema` | [Species descriptions](#species-descriptions) |
| `GET /api/v1/user-profiles/{id}` | [Profiles](#profiles) |
| `GET /api/v1/user-profiles/{id}/avatar` | [Profiles](#profiles) |
| `GET /api/v1/quiz-statistics/{userId}` | [Recording and reading games](#recording-and-reading-games) |
| `POST /api/v1/feedback` | [Feedback](#feedback) |
| `GET /api/v1/status` | [Status](#status) |

`GET /api/v1/user-profiles/me` and `GET /api/v1/quiz-statistics` are not public:
the first has a rule of its own before the public `/user-profiles/*` rule, and
the second has no user id segment, so the public pattern does not match it.
`GET /api/v1/user-profiles/me/avatar` is matched by the public avatar rule and
answers `404`, because `me` is not a valid account id.
`GET /api/v1/taxons/search` is not public either: the public `/taxons/*` rule matches
its path, so it has an `authenticated()` rule of its own before that one.
`/api/test/**` is also open: no controller of the application serves it, only
a probe that exists in the test sources.

A public route does not accept a bad token: a request with an expired or invalid
bearer token answers `401`.

## Protecting an endpoint

Three layers:

- **Any authenticated user**: the default. `SecurityConfig`
  (`server/.../config/SecurityConfig.kt`) already gates all of `/api/**` to
  `.authenticated()` — no annotation needed on the endpoint itself.
- **Public**: a `permitAll` line in `SecurityConfig`, before the `/api/**` rule, for one
  method on one path. The public routes are:
  - `GET /api/v1/status`
  - `GET /api/v1/feed`
  - `GET /api/v1/quizzes/search`
  - `GET /api/v1/quizzes/{id}/detail`
  - `POST /api/v1/quizzes/{id}/game-photos`
  - `GET /api/v1/observations/random-images`
  - `GET /api/v1/observations/photo-sources`
  - `GET /api/v1/observations/taxa/{taxonId}/photos`
  - `GET /api/v1/taxons/{id}`
  - `GET /api/v1/taxons/{id}/vernacular-names`
  - `GET /api/v1/taxons/{id}/description`
  - `GET /api/v1/description-schema`

  A token sent to a public route is still checked: an invalid one answers `401`.
  When the pattern of a public rule also matches a path that must stay closed, that path gets
  an `authenticated()` rule placed before it: `GET /api/v1/taxons/search` before
  `GET /api/v1/taxons/*`, as `GET /api/v1/user-profiles/me` before
  `GET /api/v1/user-profiles/*`.
- **A specific role**: add a method-level check. Two equivalent ways to
  write it, depending on where the code lives:
  - **Inside `user` itself**: use the convenience annotations in
    `user/adapter/in/web/security/Annotations.kt` —
    `@AdminOnly`, `@UserOnly`, `@CanModerate`. Example:
    ```kotlin
    @AdminOnly
    @DeleteMapping("/api/user/{id}")
    fun deleteUser(@PathVariable id: String) { ... }
    ```
  - **From any other module** (e.g. `observation`): the annotations above can't be
    used directly — `user`'s implementation module can't be depended on
    across module boundaries, only `user-api`. Depend on `user-api` and use
    [`HasRole`](../user-api/src/main/kotlin/org/plantaludum/base/user/application/port/in/HasRole.kt)'s
    raw SpEL constants with `@PreAuthorize` directly:
    ```kotlin
    @PostMapping(V1ObservationPaths.INGEST_OBSERVATIONS)
    @PreAuthorize(HasRole.ADMIN)
    suspend fun ingest(@PathVariable taxonId: String, ...): ResponseEntity<*> { ... }
    ```
    (see `observation/adapter/in/web/api/v1/ObservationController.kt` for the real
    usage). `HasRole` has no Spring dependency itself — it's plain string
    constants — so it can live in `user-api` even though `user-api`'s
    ArchUnit rules ban Spring dependencies entirely; only the `@AdminOnly`-style
    annotations (which do need `@PreAuthorize`, a Spring type) had to stay
    in `user`.

## Getting the current user in a controller

```kotlin
fun getUserInfo(@CurrentUser user: AuthenticatedUser) = user
```

`@CurrentUser` (`common/security/auth/CurrentUser.kt`) is a thin wrapper
around Spring Security's `@AuthenticationPrincipal`; the principal is
already the `AuthenticatedUser` built in step 4 above.

## Profiles

| Endpoint | Access | Notes |
|---|---|---|
| `GET /api/v1/user-profiles/me` | any authenticated caller, whatever their roles | `200` with `id`, `username`, `memberSince` and `avatarUrl`; a single object, no pagination; `401` without a valid token; `500 USER_PROFILE_LOOKUP_FAILED` when the profile cannot be read |
| `GET /api/v1/user-profiles/{id}` | public: anonymous and authenticated callers, whatever their roles | `200` with `id`, `username`, `memberSince` and `avatarUrl` of the account, and nothing else; a single object, no pagination; the same content for every caller; `404 USER_PROFILE_NOT_FOUND` for an id that no account has, a deleted account or an id that is not a valid account id; `401` with an invalid token; `500 USER_PROFILE_LOOKUP_FAILED` when the profile cannot be read |
| `GET /api/v1/user-profiles/{id}/avatar` | public: anonymous and authenticated callers, whatever their roles | `200` with the avatar of the account as an SVG image (`image/svg+xml`); a single image, no pagination, no ordering; the same image for every caller; optional `v`, which only decides the caching: `Cache-Control: public, max-age=31536000, immutable` when `v` is the current revision, `no-cache` otherwise; `404 USER_PROFILE_NOT_FOUND` for an id that no account has, a deleted account or an id that is not a valid account id; `401` with an invalid token; `500 USER_AVATAR_GENERATION_FAILED` when the account has no avatar and none can be generated; `500 USER_PROFILE_LOOKUP_FAILED` when the profile or the avatar cannot be read |

`/me` is always the profile of the token subject. `/{id}` is the public profile
of any account: the username and the member-since date of an account are
readable by anyone who holds its id. No endpoint returns the email, the given
name, the family name or the roles of another user.

`memberSince` is an instant in UTC: the registration date of the account in
Keycloak when it is known, otherwise the time the API first recorded the
account. It is `null` only when no profile is stored for the caller, which
happens when the recording of the token failed. The answer then carries the
username of the token.
On `/{id}` it is never `null`, because the answer is built from a stored
profile.

`avatarUrl` is the path of the avatar image of the account, relative to the root
of the API: `/api/v1/user-profiles/{id}/avatar?v={revision}`. The revision
changes whenever the image does, and only then. An account without an avatar
gets one generated by the first read of its profile or of its image, and the
image is then kept. `avatarUrl` is `null` when the account has no avatar and
none could be generated, which includes an API that runs with avatar generation
switched off, and when no profile is stored for the caller. A missing avatar
never fails the read of a profile. See
[Avatar generator](avatar-generator.md).

## Quiz favorites (likes)

The server says "like", the product says "favorite": a favorite of a signed-in
user is a server-side like. The equivalence is defined once in
the `quiz-favorites` spec of the OpenSpec store; this section only lists the rules.

| Endpoint | Access | Notes |
|---|---|---|
| `POST /api/v1/quiz-likes` | role `USER` | `201` created, `409 QUIZ_ALREADY_LIKED`, `404 QUIZ_NOT_FOUND` |
| `DELETE /api/v1/quiz-likes/{quizId}` | role `USER` | `204` removed, `404 QUIZ_LIKE_NOT_FOUND` |
| `GET /api/v1/quiz-likes` | role `USER` | raw list of the caller's likes, not paginated, order not guaranteed |
| `GET /api/v1/quizzes/search?liked=true` | public route, but `liked` needs a token | `401` without a token |

`UserQuizLikeController` carries `@PreAuthorize(HasRole.USER)`; an anonymous
call gets `401` from the `.authenticated()` rule of `SecurityConfig`. There is
no anonymous favorite on the server: the mobile app keeps those locally.

**A like is bounded by visibility.** A user can like a quiz only if the search
would show it to them: a `GLOBAL` quiz, one of their own quizzes (any
visibility), or a `FRIEND` quiz of an accepted friend. Everything else,
including an `UNLISTED` quiz of another user and a `SYSTEM_GENERATED` quiz,
answers `404 QUIZ_NOT_FOUND` with the same message as an unknown id, so the
existence of the quiz is not revealed. Order of the checks: unknown id (`404`),
then already liked (`409`, even if the quiz is no longer visible), then
visibility (`404`). Removing a like is always allowed.

**The liked search.** `GET /api/v1/quizzes/search` stays `permitAll`, but
`liked=true` and `sort=LIKED_AT` require an authenticated caller: `401` with
`WWW-Authenticate: Bearer` otherwise. `sort=LIKED_AT` without `liked=true` is a
`400`. The identity check comes first, so an anonymous `sort=LIKED_AT` gets
`401`, not `400`. The `liked` predicate is ANDed with the visibility group, so
a liked quiz that is no longer visible is not listed.

No schema change backs these rules: `quiz_like` and its unique key
`(user_id, quiz_id)` already existed, so `docs/liquibase-notes.md` is
unchanged.

## Quiz detail and single-quiz reads

Two endpoints read one quiz. Both apply the same read rule
(`Quiz.isReadableBy`, module `quiz`) and answer `404 QUIZ_NOT_FOUND` with the
same body as an unknown id when the caller may not read the quiz, so the
existence of a quiz is never revealed. They never answer `403`.

| Endpoint | Access | Notes |
|---|---|---|
| `GET /api/v1/quizzes/{id}/detail` | **public** (`permitAll` in `SecurityConfig`) | quiz, author name, per species names and up to three observations; `404` unknown or not readable; `500` when friends cannot be resolved |
| `GET /api/v1/quizzes/{id}` | authenticated (`/api/**` rule) | raw `QuizDtoOut`; same read rule as the detail; `401` without a token |

**Read rule.** Anyone reads a `GLOBAL` quiz and an official (editorial) quiz.
A signed-in caller also reads their own quizzes (any visibility), the `FRIEND`
quizzes of an accepted friend, and a `SYSTEM_GENERATED` quiz assigned to them.
An `UNLISTED` or `PRIVATE` quiz of another user is not readable. Friends are
resolved only for a `FRIEND` quiz of another author; a failed lookup fails the
request (`500`) instead of answering "not found" or widening access.

**Difference with the like rule.** Liking uses `Quiz.isVisibleTo`: a
`SYSTEM_GENERATED` quiz can be read by its recipient but never liked. The two
rules are separate functions on purpose.

The detail exposes no author or recipient id, only `authorName`. Its read-through
can write the observation cache from a public request; GBIF is only asked about
registered taxa and is paced for the whole process (see `docs/enrichment.md`).

## Creating a quiz

| Endpoint | Access | Notes |
|---|---|---|
| `POST /api/v1/quizzes` | role `USER` | `201 QuizDtoOut`; `400` invalid payload (including fewer than 4 or more than 10 species); `401` without a token; `403` without the `USER` role |
| `GET /api/v1/quizzes/search?author=<caller>` | public route | "my quizzes": every quiz of the caller, any visibility; other callers see only what the search already shows them |

`QuizController.create` carries `@PreAuthorize(HasRole.USER)`. An anonymous call
gets `401` from the `.authenticated()` rule of `SecurityConfig`; a token without
the `USER` role gets `403`.

**The author comes from the token.** The body has no author and no type: a user
always creates a `USER_REGISTERED` quiz owned by the token subject.
`SYSTEM_GENERATED` quizzes are never created through this endpoint. Unknown body
fields are ignored, so an `author` field in the body has no effect.

**The language comes from the header.** The language of the quiz is the first language of
the optional `Accept-Language` header of the request, as an ISO 639-3 code, region and
script ignored (`fr-BE` gives `fra`; `de, fr;q=0.8` gives `deu`). A missing, blank or
unreadable header, or one that names no known language, gives a quiz without a language
and never a `400`. A `language` field in the body is ignored. The language is returned as
`language` by the creation, the basic read, the detail, the search and the feed, and it
does not change afterwards. The language of a `GLOBAL` quiz is public.

**Validation.** The request answers `400` when the name is
empty, the visibility is not one of `GLOBAL`, `UNLISTED`, `FRIEND`, `PRIVATE`, or
the quiz has fewer than 4 species (`MIN_SPECIES`) or more than 10 (`MAX_SPECIES`). The checks run in that order and
stop at the first failure, so the body carries one reason only. The OpenAPI contract
announces the bounds as `minItems: 4` and `maxItems: 10` on `species`. The cap also
applies when a quiz is read back, so no stored quiz may exceed it. What is **not**
checked:

- a name made of spaces only is accepted (only the empty name is rejected);
- the name has no maximum length and does not have to be unique;
- `taxonId` values (Catalogue of Life ids, `String`) are not checked against the
  `taxon` table, and `observationIds` are not checked against observations.

**Visibility.** A `GLOBAL` quiz is visible to everyone (feed, search, detail). A
`PRIVATE` quiz is visible to its author only: another caller does not find it in
the search and gets `404` on the detail. `FRIEND` and `UNLISTED` follow the read
rule above. The mobile app offers `GLOBAL` and `PRIVATE` only, with `PRIVATE` as
the default.

**My quizzes.** The author filter of the search is ANDed with the visibility group,
which includes `author = caller`. So `search?author=<caller>` returns all the
caller's quizzes, and the same request from another user returns only the `GLOBAL`
ones. This is the contract for the future "Created" tab of the profile.

## Editing and deleting a quiz

| Endpoint | Access | Notes |
|---|---|---|
| `PUT /api/v1/quizzes/{id}` | role `USER`, author of the quiz | `200 QuizDtoOut`; `400` invalid payload; `401` without a token; `403` without the role or on a readable quiz of someone else; `404 QUIZ_NOT_FOUND` unknown or not readable; `500` when friends cannot be resolved |
| `DELETE /api/v1/quizzes/{id}` | role `USER`, author of the quiz | `204` without a body; the same `401`, `403`, `404` and `500` |

**Only the author.** `Quiz.isOwnedBy` accepts the author of a `USER_REGISTERED` quiz only.
An official quiz answers `403` to everyone, its editor included, and so does a
`SYSTEM_GENERATED` quiz to its recipient.

**Order of the checks.** The read rule of the detail comes first, so a quiz the caller may
not read answers `404` with the body of an unknown id and its existence is not revealed.
A readable quiz of someone else then answers `403 FORBIDDEN`. The body is validated last,
with the rules of the creation.

**What an edit cannot change.** The id, the author, the type, the language and the creation
time. These fields are ignored in the body, and so is the `Accept-Language` header.

## Photos of a game

| Endpoint | Access | Notes |
|---|---|---|
| `POST /api/v1/quizzes/{id}/game-photos` | **public** (`permitAll` in `SecurityConfig`, for `POST` on this exact path) | `200` one entry per species of the quiz; `400 INVALID_GAME_PHOTOS_REQUEST` when `photosPerSpecies` is outside 1 to 6 or one species has more than 500 seen ids; `404` unknown or not readable; `401` with an invalid token; `500` when friends cannot be resolved |

The read rule and the `404` are those of the quiz detail (it goes through the
same `GetQuizUseCase`): a guest reads `GLOBAL` and official quizzes, and a quiz
the caller may not read answers like an unknown id. The limits of the request
are checked before the quiz is read.

It is a `POST` only because the ids of the photos already seen (up to 500 per
species) do not fit in a URL. It writes nothing: the photos seen are kept by the
client and sent at each request, never stored on the server. It reads the stored
photos only and never asks GBIF, so, unlike the detail, a public request cannot
write the observation cache. A species outside the quiz and an unknown photo id
in `seen` are ignored. Only photos under a licence that allows display are
served, including among the seen ones.

## Recording and reading games

| Endpoint | Access | Notes |
|---|---|---|
| `POST /api/v1/quiz-games` | role `USER` | `201` recorded; `200` the same user already recorded this id (the game first recorded is returned); `400 INVALID_GAME`, `INVALID_GAME_ERRORS` or `UNKNOWN_QUIZ_SPECIES`; `404 QUIZ_NOT_FOUND`; `409 GAME_ID_CONFLICT`; `401` without a token, `403` without the `USER` role |
| `GET /api/v1/quiz-games?quizId=&status=&page=&size=` | role `USER` | the caller's games only, completed and abandoned, the latest end time first then by id; `status` (`COMPLETED` or `ABANDONED`) restricts the page and its totals to one status and combines with `quizId`; `size` 20 by default, 100 at most; `400` for any other `status`; `500` when friends cannot be resolved; `401` without a token, `403` without the `USER` role |
| `GET /api/v1/quiz-progression?quizId=` | role `USER` | the caller's progression: one entry per quiz with a completed game |
| `GET /api/v1/quiz-statistics?timeZone=` | role `USER` | the caller's statistics only: `completedGameCount` and the seven days of the current week, from Monday to Sunday; a single object, no pagination; `400 INVALID_TIME_ZONE` for an unknown `timeZone`; `401` without a token, `403` without the `USER` role; `500 QUIZ_STATISTICS_LOOKUP_FAILED` when the games cannot be read |
| `GET /api/v1/quiz-statistics/{userId}?timeZone=` | public: anonymous and authenticated callers, whatever their roles | the statistics of any user who has a recorded profile, with the content and the week rules of the caller's statistics; no game, no quiz and no mistake; a single object, no pagination; the same content for every caller; `400 INVALID_TIME_ZONE` for an unknown `timeZone`; `404 USER_PROFILE_NOT_FOUND` for an id that no account has, a deleted account or an id that is not a valid account id; `401` with an invalid token; `500` when the profile (`USER_PROFILE_LOOKUP_FAILED`) or the games (`QUIZ_STATISTICS_LOOKUP_FAILED`) cannot be read |

On the `USER` routes the user is always the token subject; no body or parameter
names another user. The only play records readable for another user are their
public statistics, on a path of its own: the game history and the progression of
a user stay private.

**Recording.** The checks run in this order: the quiz exists (`404`), the
content is valid (`400`), then the id. The quiz read rule is not applied: a game
on any existing quiz is accepted. An id already recorded by another user answers
`409` with a message that names only the id sent, so nothing of the other game
is revealed.

**History.** Each game carries `quizName` and `quizPhoto` only when the caller
may read the quiz (`Quiz.isReadableBy`, the rule of the quiz detail). A game on
a quiz that was deleted or that the caller may no longer read is still listed,
with both fields `null`. Friends are resolved at most once per page, and only
when the page holds a `FRIEND` quiz of another author; a failed lookup fails
the request instead of hiding or showing a name. The photo comes from the
observation cache only (never GBIF) and is `null` when the cache has none.

**Statistics.** Only completed games count, on any quiz and at any time. The
week is the one that contains the time of the request on the server clock, in
the zone of `timeZone`: an IANA identifier such as `Europe/Paris`, or a fixed
offset such as `+02:00`. Without the parameter the zone is UTC. Each day carries
its calendar date and the number of completed games whose end time falls on
that date in the zone. The quiz read rule is not applied: the answer names no
quiz.

## Random photos

| Endpoint | Access | Notes |
|---|---|---|
| `GET /api/v1/observations/random-images?limit=` | **public** (`permitAll` in `SecurityConfig`, for `GET` on this exact path), rate limited per client address | `200 List<MediaDtoOut>`: at most `limit` (1 to 20, 8 by default) displayable photos of distinct species; `400 VALIDATION_ERROR` for a `limit` outside 1 to 20; `429 TOO_MANY_REQUESTS` with `Retry-After` over the rate limit |

The route needs no token. A token, when sent, is checked like on any route, so an invalid one answers `401`. There is
no pagination and no stable order: each call draws again, and the list is shorter, or
empty, when fewer species have a displayable photo. The route reads the stored photos only:
it never asks GBIF and never queues a fetch, so a public caller cannot spend the GBIF quota.
The draw comes from a pool of candidates that each server instance rebuilds at most once an
hour.

**Rate limit.** A `ClientAddressRateLimitFilter` accepts 30 requests per minute per client
address (`plantaludum.rate-limit.random-images.requests` and `.period`), with or without a
token: it runs before Spring Security. Over the limit, it answers `429` with `Retry-After`
(seconds) and the usual error body with the code `TOO_MANY_REQUESTS`. This limit counts the
requests of this route only. The buckets live in the memory of each server instance, so
several instances each apply their own limit. The client address is `request.remoteAddr`:
behind a reverse proxy, set `server.forward-headers-strategy`, or every client shares the
address of the proxy.

## Photo sources

| Endpoint | Access | Notes |
|---|---|---|
| `GET /api/v1/observations/photo-sources?page=&size=` | **public** (`permitAll` in `SecurityConfig`, for `GET` on this exact path), rate limited per client address | `200 PhotoSourcePageDtoOut`: one page of the GBIF datasets that at least one stored displayable photo comes from; `429 TOO_MANY_REQUESTS` with `Retry-After` over the rate limit. No `400`: `page` and `size` are brought back into range |

The route needs no token, and answers the same content with one. A token, when sent, is
checked like on any route, so an invalid one answers `401`. Under `/api/v1/observations/`,
the public paths are this one, the random photos and the
[photos of a taxon](#photos-of-a-taxon).

**Content.** Each source carries `datasetKey` and `url`, and, once the dataset has been read
from GBIF, `title`, `publisher`, `doi`, `licenseType` and `citation`. A field that GBIF does
not give is left out of the JSON. `licenseType` uses the codes of a photo licence (`CC0`,
`CC_BY`, `CC_BY_NC`, `CC_BY_SA`, `CC_BY_NC_SA`) and is left out for any other licence. `url`
is `https://doi.org/<doi>`, or `https://www.gbif.org/dataset/<datasetKey>` without a DOI. A
dataset is listed only while one of its stored photos is displayable; the list follows the
stored photos with a delay of up to one hour.

**Pagination and order.** `page` starts at 0 and `size` is 20 by default, 100 at most. A
negative `page` is read as 0 and a `size` outside 1 to 100 is brought back into this range.
The answer carries `items`, `page`, `size`, `totalElements` and `totalPages`; a page after
the last one has no item and the real total. Sources are ordered by title without regard to
case, then by dataset key, with the sources without a title last.

The route reads the dataset table only: it never asks GBIF, so a public caller cannot spend
the GBIF quota and the route answers while GBIF is down.

**Rate limit.** A second `ClientAddressRateLimitFilter` accepts 30 requests per minute per
client address (`plantaludum.rate-limit.photo-sources.requests` and `.period`), with or
without a token, with the same `429` answer and the same limits as the one of the random
photos. Its buckets are its own: a client over this limit is still served the random photos,
and the reverse.

## Photos of a taxon

| Endpoint | Access | Notes |
|---|---|---|
| `GET /api/v1/observations/taxa/{taxonId}/photos?page=&size=` | **public** (`permitAll` in `SecurityConfig`, for `GET` on this path), rate limited per client address | `200 TaxonPhotoPageDtoOut`: one page of the stored observations of the taxon that have a displayable photo, possibly empty; `401` for a token that is invalid or expired; `429 TOO_MANY_REQUESTS` with `Retry-After` over the rate limit. No `400` and no `404`: `page` and `size` are brought back into range, and an id that no taxon has answers an empty page |

The route needs no token and answers the same content with one, whatever the roles: a
photo and its credit hold nothing about the caller. A token, when sent, is checked like on
any route, so an invalid or expired one answers `401`. The other routes under
`/api/v1/observations/taxa/` keep their rules: `GET .../{taxonId}/images` and
`GET .../previews` need a token, `POST .../{taxonId}/ingest` needs the `ADMIN` role.

**Content.** Each item is one observation, a `SpeciesObservationDtoOut`: its `id`, one
`image` (`url`, `attributionText`, `licenseType`, `rightsHolder`), its `eventDate`, and
`eventTime`, `countryCode`, `locality` and `institutionCode`, each `null` when unknown. An
observation with several displayable photos gives one item, with its displayable image of
lowest id. A photo that may not be redisplayed is never served, and an observation that has
only such photos is not listed. The observations of a lower taxon, such as a variety, count
for their species. Coordinates and the address of the source page are not served.

**Pagination and order.** `page` starts at 0 and `size` is 20 by default, 100 at most. A
negative `page` is read as 0 and a `size` outside 1 to 100 is brought back into this range.
The answer carries `items`, `page`, `size`, `totalElements`, `totalPages` and `pending`; a
page after the last one has no item and the real total. Items are ordered by observation
date, the most recent first, then by observation id, the highest first, so two reads of
unchanged data give the same order.

**GBIF.** The route serves stored photos only and never calls GBIF during a request. A read
of the first page of a species of the taxonomic reference that has fewer than 20 listed
observations queues a background fetch, under the guards described in
[enrichment.md](enrichment.md#photos-of-a-taxon): once per species per 30 days (1 hour
after a failure), one GBIF call at a time, a bounded queue and a pause after failures in a
row. A species that has at least one photo is answered at once. A species that has none
makes the read wait for the fetch for at most 4 seconds, then answers with what is stored.
`pending` is `true` when a fetch of the taxon is waiting or running when the route answers:
a later read returns the photos stored in the meantime. An id that is not a registered
species, a page other than the first and a species fetched recently queue nothing. A fetch
that fails or finds nothing gives an empty page, never an error. An operator turns the
fetch off with `observation.enrichment.photos.enabled: false`; the route then serves the
stored photos only.

**Rate limit.** A `ClientAddressRateLimitFilter` of its own accepts 60 requests per minute
per client address (`plantaludum.rate-limit.taxon-photos.requests` and `.period`), with or
without a token, with the same `429` answer as the random photos. The allowance is one for
all taxa. Every request counts, whatever its answer. Its buckets are its own: a client over
this limit is still served by every other route.

## Searching taxa

| Endpoint | Access | Notes |
|---|---|---|
| `GET /api/v1/taxons/search?q=&page=&size=&excludeTaxonIds=&includePreview=` | authenticated, no specific role | `200 TaxonSearchPageDtoOut`; `400` invalid search; `401` without a token |
| `GET /api/v1/observations/taxa/previews?taxonIds=` | authenticated, no specific role | `200 List<TaxonPreviewDtoOut>`; `400` no id or more than 20; `401` without a token |

No route adds or changes a taxon: the referential is written by `./ingest coldp` only, and
`POST /api/v1/taxons` answers `404`.

Neither route has a `@PreAuthorize` or a `permitAll` line: `SecurityConfig` answers
`401` to an anonymous call. The previews read is closed by the `/api/**`
`.authenticated()` rule. The search has an `authenticated()` rule of its own, placed
before the public rule of the [taxon read](#reading-a-taxon), whose pattern
`/api/v1/taxons/*` matches its path too. The search reads the caller, so it must stay
closed. The mobile app calls them from the quiz creation form only, where the user is
signed in.

**Matching.** `q` matches **species only** (`rank = 'species'`) of the Catalogue of
Life referential, by the canonical scientific name, the vernacular names in the
requested languages and the English names. `und` names are never searched. All the
words of the term must be in the same name, either:

- as word beginnings (PostgreSQL full-text search, `simple` configuration), or
- as fragments anywhere in the name, as soon as one word has at least 3 characters
  (`quelicot` finds *Coquelicot*). With only 1 or 2 character words, only word
  beginnings match.

Case and accents are ignored, and punctuation only separates words, so `%` and `_`
have no special meaning. There is no typo tolerance.

**Order.** Exact name, then name beginning with the term, then word beginnings, then
fragments; within a rank the shortest matching name first, then the lower-cased
canonical name and the id. A term without a match, or without any word, answers `200`
with an empty page, never `404`.

**Errors.** `400 VALIDATION_ERROR` when `q` has fewer than 2 characters after
trimming, or when `excludeTaxonIds` holds more than 10 ids (10 is accepted, 11 is
refused), or when an `excludeTaxonIds` value is not a taxon id (1 to 32 characters
among `0-9`, `A-Z` and `-`). A missing `q` is refused by Spring before the
controller: the status is `400`, but the body is Spring's default error body, not
`ApplicationError`.

**Exclusion.** `excludeTaxonIds` (repeated parameter) removes taxa before pagination,
so `totalElements` counts what remains. Unknown ids are ignored. The bound of 10
mirrors the quiz species cap, because the client excludes the species of its draft.

**Image.** Each result carries `previewStatus` and at most one image (`previewMedia`),
the first image a quiz detail shows for the taxon. The search never waits for GBIF:

| `previewStatus` | Meaning |
|---|---|
| `READY` | `previewMedia` is set, from the observation cache |
| `PENDING` | a background fill is queued; ask the previews read in a few seconds |
| `UNAVAILABLE` | recent attempt, fill refused or off, `includePreview=false`, or the preview lookup failed |

`includePreview=false` reads no image and queues nothing. The fills are described in
`docs/enrichment.md`.

**Previews read.** `taxonIds` is repeated. Values are trimmed, blank and repeated ones
are dropped, and what remains must hold 1 to 20 ids (`400` otherwise). The answer has
one entry per id, in the order of first appearance. An unknown id is `UNAVAILABLE`.
This read never calls GBIF and never queues a fill.

**Scale.** The search reads precomputed accent-folded names and word vectors
(`taxon-7`, `taxon-8`, `taxon-9`). `dev/bench-taxon-search.sh` measures it. On
494,095 taxa (406,467 species) and 586,923 vernacular names: worst p95 236 ms over
80 cases (`co`, about 23,800 matches), under 60 ms once a word has 3 characters
(2026-12-14).

## Reading a taxon

| Endpoint | Access | Notes |
|---|---|---|
| `GET /api/v1/taxons/{id}` | **public** (`permitAll` in `SecurityConfig`, for `GET` on this path), rate limited per client address | `200 TaxonDtoOut`; `404 TAXON_NOT_FOUND` when no taxon of the referential has this id, or when the id cannot be a taxon id; `429 TOO_MANY_REQUESTS` with `Retry-After` over the rate limit |
| `GET /api/v1/taxons/{id}/vernacular-names` | **public** (`permitAll` in `SecurityConfig`, for `GET` on this path), rate limited per client address | `200 TaxonVernacularNamesDtoOut`, with empty `groups` when the taxon has no name; `404 TAXON_NOT_FOUND` when no taxon of the referential has this id, or when the id cannot be a taxon id; `429 TOO_MANY_REQUESTS` with `Retry-After` over the rate limit |

Both routes need no token and answer the same content with one, whatever the roles: a
taxon and its names hold nothing about a person. A token, when sent, is checked like on
any route, so an invalid or expired one answers `401`. The taxon can be of any rank.

**Content of a taxon.** `id`, `scientificName` (the full name, with its authorship when known),
`canonicalName` (the name without its authorship, `null` when it is not known),
`classification` (kingdom, phylum, class, order, family and genus, each `null` when
unknown) and `vernacularName`, chosen as the
[language of vernacular names](#language-of-vernacular-names) says and `null` when no
name is available for the reader. The read is not paginated.

**Vernacular names of a taxon.** `taxonId` and `groups`, one group per language that has
a name. A group holds its `language` and its `names`, each with its `name` and whether it
is `preferred`. Every name kept for the taxon is served, in every language, except the
names kept without a language (`und`). The read is not paginated: the whole list is in
one response.

- `language` is the two-letter ISO 639-1 code when the language has one (`fr`, `en`,
  `de`), else the stored three-letter ISO 639-3 code (`nrf`).
- Order of the groups: the languages requested with `Accept-Language`, in the order of
  the request, then English when it was not requested, then the other languages by the
  served language code. The header is read as for the
  [language of vernacular names](#language-of-vernacular-names): at most 3 languages
  besides English, same equivalences. It changes the order only: no language is left out.
- Order in a group: the preferred name, then the other names in alphabetical order, an
  accented letter sorting with its base letter.
- The response carries `Vary: Accept-Language`, and the header never causes a `400`.

**Rate limit.** Each route has its own `ClientAddressRateLimitFilter`, per client address,
with or without a token, with the same `429` answer as the random photos:

- taxon read: 60 requests per minute (`plantaludum.rate-limit.taxon-read.requests` and
  `.period`);
- vernacular names: 60 requests per minute
  (`plantaludum.rate-limit.taxon-vernacular-names.requests` and `.period`).

Each allowance is one for all taxa. Every request counts, whatever its answer: a `404`
uses the allowance too. The buckets of each route are its own: a client over one limit is
still served by the other route, by the description of a taxon and by every other route.
`GET /api/v1/taxons/search` is not counted as a taxon read, although its path has the
shape of one: the path pattern of the filter leaves the literal `search` out.

## Feed

| Endpoint | Access | Notes |
|---|---|---|
| `GET /api/v1/feed` | **public** | `200 FeedPageDtoOut`; `401` with an invalid token. Offset pagination with `page` (from 0) and `size` (default 20, clamped to 100); a page past the last one is an empty `200` |

The feed lists the quizzes the caller may list in the search: `GLOBAL` quizzes for
anyone, plus the caller's own quizzes and the `FRIEND` quizzes of an accepted friend.

**Default order.** The feed has one order and no sort parameter:

1. the language rank, read from the optional `Accept-Language` header:
   first the quizzes whose language is one of the requested languages, then the quizzes
   in English, then every other quiz, a quiz without a language included;
2. the creation date, newest first;
3. the quiz id, ascending.

The quizzes of one rank are not ordered by their language, and no quiz is left out
because of its language. The requested languages are read as for the vernacular names
below: same codes, same equivalences, at most 3 languages besides English, region and
script ignored. English is in the first rank only when the header names it. A missing,
blank or unreadable header requests no language: the quizzes in English come first, then
every other quiz. The header never causes a `400`, and the response carries
`Vary: Accept-Language`.

The order of `GET /api/v1/quizzes/search` does not depend on the header or on the
language of a quiz.

## Species descriptions

| Endpoint | Access | Notes |
|---|---|---|
| `GET /api/v1/taxons/{id}/description?verification=` | **public** (`permitAll` in `SecurityConfig`, for `GET` on this path), rate limited per client address | `200 TaxonDescriptionDtoOut`, with empty `sections` when the taxon has no value; `400 INVALID_VERIFICATION_FILTER` when `verification` is not `all`, `verified` or `unverified`; `404 TAXON_NOT_FOUND` when no taxon of the referential has this id; `429 TOO_MANY_REQUESTS` with `Retry-After` over the rate limit |
| `GET /api/v1/description-schema` | **public** (`permitAll` in `SecurityConfig`, for `GET` on this exact path), rate limited per client address | `200 DescriptionSchemaDtoOut` with an `ETag`; `304` without a body when `If-None-Match` holds the current `ETag`; `404 DESCRIPTION_SCHEMA_NOT_FOUND` while no schema is loaded; `429 TOO_MANY_REQUESTS` with `Retry-After` over the rate limit |

Both routes need no token and answer the same content with one, whatever the roles: a
description holds nothing about a person, since the contributors of the source are never
imported. A token, when sent, is checked like on any route, so an invalid one answers `401`.
Under `/api/v1/taxons/`, the public paths are the description of a taxon, the
[read of a taxon](#reading-a-taxon) and the read of its vernacular names.
`GET /api/v1/taxons/search` needs a token.

**Rate limit.** Each route has its own `ClientAddressRateLimitFilter`, per client address, with
or without a token, with the same `429` answer as the random photos:

- descriptions: 60 requests per minute (`plantaludum.rate-limit.taxon-description.requests`
  and `.period`). The allowance is one for all taxa, so a client cannot read the whole base at
  full speed by changing taxon;
- schema: 10 requests per minute (`plantaludum.rate-limit.description-schema.requests` and
  `.period`). The schema is a large response that a client reads once per version.

Every request counts, whatever its answer: a `400`, a `404` and a `304` use the allowance too.
The buckets of the two routes are their own: a client over one limit is still served by the
other route and by every other route.

**Description of a taxon.** The taxon can be of any rank. The answer is a tree: the nodes of
the description schema that lead to a value, in the order of the schema, and the items of a
list in the order of their index. Each value carries its sources and its verification state.
It is not paginated.

- `verification` defaults to `all`. `verified` and `unverified` keep the values in that state
  and the nodes that lead to them. `filledCount` and `verifiedCount` always count the whole
  description, whatever the filter.
- The filter is checked before the taxon: a wrong filter on an unknown taxon answers `400`.
- Only the values that the current schema defines are served and counted. Photos are never
  served. While no schema is loaded, every taxon of the referential answers `200` with empty
  `sections`.
- An id that cannot be a taxon id answers `404 TAXON_NOT_FOUND` too.
- A taxon name value holds `name` and `taxonId`: the id of the accepted taxon of the
  referential whose canonical name is exactly this name, or `null` when no taxon or several
  taxa have it. When the referential cannot be read for these names, every `taxonId` is
  `null` and the description is still served.

**Description schema.** The answer is the current schema as a tree, with its version (the
commit of the scheme it was loaded from), its labels, help texts and input hints. It is large
and changes only when a schema is loaded or a text changes: a client keeps the `ETag` and
sends it in `If-None-Match`. The `ETag` depends on the requested languages, so a client that
changes language gets a `200`.

**Language.** Both routes read the optional `Accept-Language` header and answer
`Vary: Accept-Language`, with the same parsing as the
[vernacular names](#language-of-vernacular-names). A text is served in the first requested
language that has it, else in English, else in French, the language of the source. A value
written by a contributor (a free text) is served as stored.

Nothing is written through the API: the schema and the descriptions are loaded by an operator
with `./ingest botascopia` ([ingestion.md](ingestion.md#species-descriptions)).

## Language of vernacular names

`GET /api/v1/taxons/search`, `GET /api/v1/taxons/{id}`, `GET /api/v1/feed`,
`GET /api/v1/quizzes/search` and `GET /api/v1/quizzes/{id}/detail` read the optional
`Accept-Language` header and answer `Vary: Accept-Language`. It never causes a `400`.

- A name is served in the first requested language that has one, else in English,
  else it is `null`. English keeps its rank when the header asks for it.
- At most 3 languages besides English are used. Region and script are ignored.
- Within a language, the preferred name, else the first in alphabetical order.
- Codes are matched to the stored ISO 639-3 codes, with equivalences for Norwegian
  (`nb`, `nn`, `no`), Chinese (`zh`, `cmn`, `yue`) and Malay (`ms`, `zsm`).

`GET /api/v1/taxons/{id}/vernacular-names` reads the same header, with the same parsing,
to order its answer and not to choose one name: see
[Reading a taxon](#reading-a-taxon).

## Usage statistics consent

| Endpoint | Access | Behaviour |
|---|---|---|
| `GET /api/v1/usage-statistics-consent` | authenticated, no specific role | `200 UsageStatisticsConsentDtoOut`: `status` `ACCEPTED`, `REFUSED` or `NOT_ANSWERED`, and `answeredAt`, absent for `NOT_ANSWERED`; an account that never answered gets `200 NOT_ANSWERED`, never `404`; `401` with `WWW-Authenticate: Bearer` without a valid token |
| `PUT /api/v1/usage-statistics-consent` | authenticated, no specific role | body `{"accepted": <boolean>}`; `200` with the stored answer and the time set by the server; idempotent, the same answer again only moves the time; `400 VALIDATION_ERROR` when `accepted` is missing or is not a JSON boolean, `400` when the body is missing or is not valid JSON, and the stored answer is then unchanged; `401` with `WWW-Authenticate: Bearer` without a valid token |

Both concern the account of the token only: no parameter names another account. The resource is
single, so it has no pagination and no order.

The controller carries `@PreAuthorize("isAuthenticated()")` and not `HasRole.USER`: an account
whose token has no role must still be able to read and record its answer. A token without the
`USER` role therefore gets `200` here, where the other endpoints of the module answer `403`.

## Status

| Endpoint | Access | Behaviour |
|---|---|---|
| `GET /api/v1/status` | **public** (`permitAll` in `SecurityConfig`, for `GET` on this exact path) | `204` without a body; `503` when the database does not answer; `401` with an invalid token |

The route says that the API process answers requests and that the database answers a minimal
read. It answers `503` (`SERVICE_UNAVAILABLE`) when the database cannot be reached or does not
answer within 2 seconds, and reuses the result of the read for at most 2 seconds. It takes no
parameter, has no pagination and no order, and calls no other service: it answers `204` while
the authentication server is down. It needs no token. A token, when sent, is checked
like on any route, so an expired or malformed one answers `401`. Only `GET` is public: another
method on the path falls under the `/api/**` rule. The route is not rate limited: the reused result bounds its cost.

## Feedback

| Endpoint | Access | Behaviour |
|---|---|---|
| `POST /api/v1/feedback` | **public** (`permitAll` in `SecurityConfig`, for `POST` on this exact path): open to anonymous callers and to every authenticated caller, whatever its roles | body `SubmitFeedbackDtoIn`, every field required; `202` without a body once the feedback is stored; `400 VALIDATION_ERROR` naming every refused field when a field is missing or outside the allowed values, `400` when the body is missing or is not a JSON object, and nothing is then stored; `401` with an invalid or expired token; `429 TOO_MANY_REQUESTS` with `Retry-After` over the limit |

The route only writes: no route reads a feedback back, and the answer is the same for every
caller. It has no pagination and no order. It is not idempotent: the same body sent twice is two
feedbacks.

A token changes two things only. The rate limit is counted per account instead of per client
address, and the email of the token is kept with the feedback when `contactAllowed` is true. The
account id, the username and the roles are never kept. `contactAllowed: true` without a token is
handled as `false`, not refused.

`FeedbackRateLimitFilter` (`server/ratelimit`) allows 5 requests per hour
(`plantaludum.rate-limit.feedback`), per account for a caller with a valid token and per client
address otherwise. It runs inside the security chain, after the bearer token is authenticated,
which is how it knows the account. A request counts whether its content is accepted or refused.
A request with an invalid token is answered `401` before the filter and does not count. As for
the [random photos](#random-photos), the buckets are per server instance, and behind a reverse
proxy every anonymous caller shares the address of the proxy unless
`server.forward-headers-strategy` is set.

## Adding a new role

1. Add the name to the `Role` enum in `user-api`.
2. Create/assign the matching realm role in Keycloak — the name must match
   exactly (case-sensitive).
3. Optionally add a `HasRole` constant and/or a convenience annotation in
   `user/adapter/in/web/security/Annotations.kt` if the role will be
   checked in more than one place.

## What `user` stores

Keycloak is the source of truth for identity: the module translates an
already-verified JWT into the domain/DTO shapes the rest of the app needs, and
gates endpoints by role. It never stores credentials or roles. It owns two kinds
of local data:

- friendships and blocks (the `user-relationships` spec);
- a copy of the Keycloak usernames, so that quizzes can be searched and shown by
  author, with the registration date of each account (the `user-profiles` spec
  and `keycloak-profile-sync.md`);
- the answer of each account to the usage statistics consent (the
  `usage-analytics` spec).
