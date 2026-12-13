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

**Dev realm setup.** A fresh Keycloak realm has neither the `USER` role nor the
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

## Protecting an endpoint

Two layers, from broad to specific:

- **Any authenticated user**: the default. `SecurityConfig`
  (`server/.../config/SecurityConfig.kt`) already gates all of `/api/**` to
  `.authenticated()` — no annotation needed on the endpoint itself.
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
  - **From any other module** (e.g. `taxon`): the annotations above can't be
    used directly — `user`'s implementation module can't be depended on
    across module boundaries, only `user-api`. Depend on `user-api` and use
    [`HasRole`](../user-api/src/main/kotlin/org/plantaludum/base/user/application/port/in/HasRole.kt)'s
    raw SpEL constants with `@PreAuthorize` directly:
    ```kotlin
    @PreAuthorize(HasRole.ADMIN)
    @PostMapping(V1TaxonPaths.REGISTER_TAXON)
    suspend fun register(@RequestBody dto: TaxonDtoIn): ResponseEntity<*> { ... }
    ```
    (see `taxon/adapter/in/web/api/v1/TaxonController.kt` for the real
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

## Quiz favorites (likes)

The server says "like", the product says "favorite": a favorite of a signed-in
user is a server-side like. The equivalence is defined once in
`specs/EXP-05-quiz-favoris/spec.md` (FR-002); this section only lists the rules.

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
| `GET /api/v1/quizzes/{id}` | authenticated (`/api/**` rule) | raw `QuizDtoOut`; same read rule since EXP-04; `401` without a token |

**Read rule.** Anyone reads a `GLOBAL` quiz and an official (editorial) quiz.
A signed-in caller also reads their own quizzes (any visibility), the `FRIEND`
quizzes of an accepted friend, and a `SYSTEM_GENERATED` quiz assigned to them.
An `UNLISTED` or `PRIVATE` quiz of another user is not readable. Friends are
resolved only for a `FRIEND` quiz of another author; a failed lookup fails the
request (`500`) instead of answering "not found" or widening access.

**Difference with the like rule.** Liking uses `Quiz.isVisibleTo`: a
`SYSTEM_GENERATED` quiz can be read by its recipient but never liked. The two
rules are separate functions on purpose (EXP-04 C-A5).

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

**Validation.** The request answers `400` when the name is
empty, the visibility is not one of `GLOBAL`, `UNLISTED`, `FRIEND`, `PRIVATE`, or
the quiz has fewer than 4 species (`MIN_SPECIES`) or more than 10 (`MAX_SPECIES`,
added by `specs/008-creer-quiz-selection-especes`). The checks run in that order and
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
ones. This is the contract for the future "Created" tab of the profile
(`specs/007-creer-quiz`, FR-004).

## Searching taxa

| Endpoint | Access | Notes |
|---|---|---|
| `GET /api/v1/taxons/search?q=&page=&size=&excludeTaxonIds=` | authenticated, no specific role | `200 TaxonSearchPageDtoOut`; `400` invalid search; `401` without a token |

The route has no `@PreAuthorize` and no `permitAll` line: the `/api/**`
`.authenticated()` rule of `SecurityConfig` answers `401` to an anonymous call. The
mobile app calls it from the quiz creation form only, where the user is signed in.

**Matching.** `q` matches taxa of the Catalogue of Life referential only (no GBIF
call), and since REF-01 **species only** (`rank = 'species'`): the canonical
scientific name, or any French vernacular name (`language = 'fra'`), as a substring,
ignoring case and accents. Ids are Catalogue of Life ids (`String`, e.g. `3W7ZK`). `%` and `_` in `q` match literally. Results are sorted by
lower-cased canonical name, then id. A term without a match answers `200` with an
empty page, never `404`.

**Errors.** `400 VALIDATION_ERROR` when `q` has fewer than 2 characters after
trimming, or when `excludeTaxonIds` holds more than 10 ids (10 is accepted, 11 is
refused), or when an `excludeTaxonIds` value is not a taxon id (1 to 32 characters
among `0-9`, `A-Z` and `-`). A missing `q` is refused by Spring before the
controller: the status is `400`, but the body is Spring's default error body, not
`ApplicationError`.

**Exclusion.** `excludeTaxonIds` (repeated parameter) removes taxa before pagination,
so `totalElements` counts what remains. Unknown ids are ignored. The bound of 10
mirrors the quiz species cap, because the client excludes the species of its draft.

**Image.** Each result carries at most one image (`previewMedia`), read from the
observation cache only through `observation-api` (`getCachedImagesForTaxa`): the first
image a quiz detail shows for the taxon. The search never fetches from GBIF and never
writes the cache; a taxon whose cache is cold has `previewMedia: null`, and a failing
image lookup also gives `null` instead of an error. Warming the cache stays the job of
`./enrich` and the admin ingestion endpoint.

**Scale.** The search reads precomputed accent-folded names (`taxon-7-search`)
served by trigram indexes. Measured on a referential of 709,792 taxa (406,467
species): p95 52 ms for `pa`, 121 ms for `er`, under 1 ms for a term of 3
characters or more (`specs/REF-01-…/tasks.md`, T487).

## Adding a new role

1. Add the name to the `Role` enum in `user-api`.
2. Create/assign the matching realm role in Keycloak — the name must match
   exactly (case-sensitive).
3. Optionally add a `HasRole` constant and/or a convenience annotation in
   `user/adapter/in/web/security/Annotations.kt` if the role will be
   checked in more than one place.

## Why `user` has no workflows or persistence

Keycloak is the source of truth for identity — there's nothing for `user`
to persist or orchestrate locally. The module exists purely to translate an
already-verified JWT into the domain/DTO shapes the rest of the app needs,
and to gate endpoints by role. `user/config/UserModuleConfig.kt` documents
this in its own KDoc, and `user/arch/DependencyRuleTests.kt` only declares
the layers that actually exist (`domain`, `adapter.in.web`,
`adapter.in.keycloak`, `application.port.in`, `config`) — no
`application.workflows`, `application/port/out`, or `adapter/out/*`.
