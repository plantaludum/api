# Quiz bounded context — Play-records slice (likes + game history + progression)

Date: 2026-07-06

## Context

`quiz` currently owns quiz *authoring*: the sealed `Quiz` aggregate, its
`QuizSpecies`, `QuizVisibility`, and the create/get use-cases. This design adds
the **play-records** part of the Quiz / Learning bounded context: a user's
likes, their finished game sessions (with the species they got wrong), and
their per-quiz progression.

These records were originally drawn inside the User context PUML
(`UserQuizLike`, `UserQuizGame`, `UserQuizGameError`, `UserQuizProgression`).
They are relocated to **`quiz`** because their invariants depend on
quiz-internal knowledge: a game record is only valid if its errors reference
species that actually belong to the quiz, and progression is derived from a
game's score. Enforcing that in `user` would require cross-module `quiz-api`
round-trips; in `quiz` it is a plain local domain check against the `Quiz`
aggregate. `quiz` already references `UserId` by identifier (`Quiz.author`)
and owns `QuizId` + `TaxonId`, so this slice needs **no new module dependency**
and introduces **no new cross-context call**. This also matches the context
map, which labels Quiz / Learning as the *"coeur métier : … progression,
score"*.

This slice extends the existing `quiz` / `quiz-api` Maven modules — same
bounded context, not a new module (`AGENTS.md`: "if the behavior belongs to an
existing bounded context, keep the implementation inside that module"). All new
code mirrors the existing `quiz` authoring slice and the `user` social slice
one-for-one: sealed/immutable domain types built with Arrow `Raise`,
`useCase {}` workflows, `port.out` + a JDBC persistence adapter, a
`ModuleApiRegistry`-backed API contract in `quiz-api`, and web controllers.

Friendships, blocks, and the future favorite-species slice stay in `user`
(`UserFavoriteSpecies` is taxon-keyed, not quiz-keyed, and belongs there).

## Scope

- **Likes:** like a quiz, unlike a quiz, list a user's liked quizzes.
- **Game history:** record one finished game (COMPLETED or ABANDONED) with its
  score, duration, and the list of species answered wrong; list a user's game
  history (optionally filtered by quiz).
- **Progression:** per-`(userId, quizId)` stats (best score, times played,
  last played), updated when a game is COMPLETED; list a user's progression.

Explicitly **not** in scope: live/in-progress game sessions (see Game model
below); server-side score *computation* (the client submits the score); a
dedicated "review my missed species" aggregation endpoint (the raw errors are
stored and returned with game history — the review feature is a later slice);
favorite species; enforcing `QuizVisibility.FRIEND`; pagination.

### Game model — terminal outcome, not a live session

The server records **finished** games only. The client plays the quiz (the
quiz engine draws the questions), then POSTs a single terminal result:

```
POST /api/v1/quiz-games
  { quizId, status: COMPLETED | ABANDONED, score, durationSeconds,
    startedAt, finishedAt,
    errors: [ { correctTaxonId, answeredTaxonId }, … ] }
```

`UserQuizGame` is therefore an **immutable** aggregate, constructed already in
a terminal state. `IN_PROGRESS` from the PUML is dropped — it is never
persisted, so it is made unrepresentable rather than a runtime status. This
keeps the whole slice light and fits the PUML's own note (`UserQuizGame` =
*"Session de jeu terminée"*).

## Domain (`quiz.domain`)

New types live in the existing flat `quiz.domain` package alongside `Quiz`.
Quiz is still small (3 domain files); aggregate sub-packaging
(`domain/authoring`, `domain/gameplay`, …) is the escape hatch to revisit once
the package crosses ~a dozen files, and it costs no ArchUnit change (the rules
match with `..` wildcards). *ponytail: no sub-packaging yet — flat is fine at
this size.*

Follows the `Quiz` sealed + `Fields` / `Data` pattern where a lifecycle
exists, and the `Block` plain-immutable pattern where none does.

- **`QuizLikeId` / `QuizGameId` / `QuizProgressionId`** (VO): minted
  UUID-string ids, mirroring `QuizId` (`generate()` + `of()` validating a
  UUID). Internal to `quiz.domain` (like `FriendshipId` in `user`); DTOs expose
  them as plain `String`.
  - *ponytail:* this is now the **4th+** local copy of the `QuizId` UUID shape
    (after `FriendshipId`/`BlockId`). Extraction to a shared `common` UUID-id
    type is overdue and should be its own follow-up; `QuizId`'s KDoc already
    names this trigger. Do not do it in this slice — it touches `user` too.
- **`QuizLike`**: plain immutable aggregate (`id`, `userId: UserId`,
  `quizId: QuizId`, `likedAt: LocalDateTime`) — no lifecycle. Mirrors `Block`.
- **`GameStatus`** enum: `COMPLETED`, `ABANDONED` (persisted discriminator,
  used in DTOs).
- **`QuizGameError`** (VO): `correctTaxonId: TaxonId`, `answeredTaxonId:
  TaxonId`. Factory raises a `ValidationErrors` if the two are equal (an
  "error" you answered correctly is nonsense). Reuses the `TaxonId` VO already
  used by `QuizSpecies`.
- **`QuizGame`**: immutable aggregate over
  (`id`, `userId`, `quizId`, `status`, `score: Long`,
  `durationSeconds: Long`, `startedAt`, `finishedAt`, `errors: List<QuizGameError>`).
  Factory validates: `score >= 0`, `durationSeconds >= 0`,
  `finishedAt >= startedAt`. **Error/species consistency** (each
  `correctTaxonId` belongs to the quiz; error count `<= species count`) is
  validated in the workflow, where the `Quiz` aggregate is available — not in
  the standalone factory, which has no quiz context.
  - *Not validated:* an upper bound on `score`. The scoring formula is a
    client/quiz-engine concern not yet specified here, so only `score >= 0` is
    enforced; tighten to a species-count-derived ceiling once the formula is
    pinned down.
- **`QuizProgression`**: aggregate (`id`, `userId`, `quizId`,
  `bestScore: Long`, `timesPlayed: Long`, `lastPlayedAt: LocalDateTime`) with a
  domain transition `recordCompletion(score, at): QuizProgression` returning an
  updated copy (`timesPlayed + 1`, `bestScore = max(bestScore, score)`,
  `lastPlayedAt = at`).

**Timestamps:** `LocalDateTime` throughout, consistent with the rest of the
codebase (the PUML's `Instant` on some fields is not followed, same call the
social slice made).

## Application (`quiz.application`)

### Ports out (`application.port.out`)

- Reuse existing **`FindQuizPort`** (`findById`) to load the `Quiz` for game
  validation — no new port for quiz lookup.
- `FindQuizLikePort`: `findByUserAndQuiz(userId, quizId)`,
  `findByUser(userId)`.
- `QuizLikeEventPort`: `handle(event)` — persists like / unlike (delete).
- `FindQuizGamePort`: `findByUser(userId)`, `findByUserAndQuiz(userId, quizId)`.
- `QuizGameEventPort`: `handle(event)` — persists a recorded game (+ its
  errors).
- `FindQuizProgressionPort`: `findByUserAndQuiz(userId, quizId)`,
  `findByUser(userId)`.
- `QuizProgressionEventPort`: `handle(event)` — upsert progression.

### Workflows (`application.workflows`)

Built with the `useCase {}` builder + typed steps/states + `executeProjected`
+ `.toApplicationUseCaseEither(::mapQuizDomainError)`, mirroring
`CreateQuizUseCase` / `GetQuizUseCase`.

1. **RecordQuizGameUseCase** — load the `Quiz` via `FindQuizPort` (absent →
   `QUIZ_NOT_FOUND`); validate each error's `correctTaxonId` is one of the
   quiz's `species.taxonId`s and that error count `<= species.size`
   (`UNKNOWN_QUIZ_SPECIES` / `INVALID_GAME_ERRORS`); build the `QuizGame`
   (factory validates score/duration/timestamps → `INVALID_GAME`); persist it;
   **if `COMPLETED`**, load-or-init `QuizProgression` and apply
   `recordCompletion`, then upsert. **`ABANDONED` games are recorded in history
   but do not touch progression.**
2. **LikeQuizUseCase** — load the `Quiz` (absent → `QUIZ_NOT_FOUND`); existing
   like for `(userId, quizId)` → `QUIZ_ALREADY_LIKED` (`Conflict`); else insert
   a `QuizLike`. Mirrors `BlockUserUseCase`.
3. **UnlikeQuizUseCase** — no like for `(userId, quizId)` → `QUIZ_LIKE_NOT_FOUND`
   (`NotFound`); else delete.
4. **GetLikedQuizzesUseCase** — likes for the user.
5. **GetQuizGameHistoryUseCase** — games for the user, optional `quizId`
   filter; DTO carries the error list.
6. **GetQuizProgressionUseCase** — progression rows for the user, optional
   `quizId` filter.

Domain-error → `ApplicationError` mapping lives in a new
`QuizPlayUseCaseErrorMappings.kt` (mirrors `QuizUseCaseErrorMappings`), mapping
stable codes to `NotFound` / `Conflict` / `Validation`. The existing
`mapQuizDomainError` is left untouched; the record-game use-case composes both
mappers (it can raise `QUIZ_NOT_FOUND`).

## Contracts (`quiz-api`)

Three registered interfaces mirroring `QuizApi`, plus their command / query /
event / DTO / error types (`QuizGameApi.kt` + `QuizGameDtos.kt`,
`QuizLikeApi.kt` + `QuizLikeDtos.kt`, `QuizProgressionApi.kt` +
`QuizProgressionDtos.kt`). Published through the module's own `-api` and
registered via `ModuleApiRegistry`, exactly as `QuizApi` /
`FriendshipApi` / `BlockApi` are — the module's web layer calls the contract,
not the use-case, even though no *other* module consumes these yet (following
the established convention).

- **`QuizLikeApi`**: `likeQuiz`, `unlikeQuiz`, `getLikedQuizzes`.
- **`QuizGameApi`**: `recordQuizGame`, `getQuizGameHistory`.
- **`QuizProgressionApi`**: `getQuizProgression`.

DTOs:

- `RecordQuizGameDtoIn(quizId, status, score, durationSeconds, startedAt,
  finishedAt, errors: List<QuizGameErrorDtoIn>)`,
  `QuizGameErrorDtoIn(correctTaxonId: Long, answeredTaxonId: Long)`.
- `QuizGameDtoOut(id, quizId, status, score, durationSeconds, startedAt,
  finishedAt, errors: List<QuizGameErrorDtoOut>)`,
  `QuizGameErrorDtoOut(correctTaxonId, answeredTaxonId)`.
- `QuizLikeDtoOut(id, quizId, likedAt)`.
- `QuizProgressionDtoOut(quizId, bestScore, timesPlayed, lastPlayedAt)`.

Errors implement the matching `ApplicationError` marker (`NotFound…`,
`Conflict…`, `Validation…`), each with a stable `code`: `QUIZ_ALREADY_LIKED`,
`QUIZ_LIKE_NOT_FOUND`, `INVALID_GAME`, `INVALID_GAME_ERRORS`,
`UNKNOWN_QUIZ_SPECIES` (plus the reused `QUIZ_NOT_FOUND`).

`LocalQuizLikeApi` / `LocalQuizGameApi` / `LocalQuizProgressionApi` in
`adapter.out.module` delegate to `ModuleApiRegistry.require(...)`, exactly like
`LocalQuizApi`.

## Adapters

### Persistence (`adapter.out.persistence`)

- `QuizGameEntity` (`@Table("quiz_game")`): `id` (String pk, assigned UUID →
  explicit `insert()`), `userId`, `quizId`, `status`, `score`,
  `durationSeconds`, `startedAt`, `finishedAt`, and
  `@MappedCollection(idColumn = "game_id")` over `QuizGameErrorEntity`
  (`@Table("quiz_game_error")`, generated `Long` id, `correctTaxonId`,
  `answeredTaxonId`) — a direct mirror of `QuizEntity` → `quiz_species`.
- `QuizLikeEntity` (`@Table("quiz_like")`): `id`, `userId`, `quizId`, `likedAt`.
- `QuizProgressionEntity` (`@Table("quiz_progression")`): `id`, `userId`,
  `quizId`, `bestScore`, `timesPlayed`, `lastPlayedAt`.
- Repositories (`CrudRepository<…, String>`): `QuizGameRepository`
  (`findByUserId`, `findByUserIdAndQuizId`), `QuizLikeRepository`
  (`findByUserIdAndQuizId`, `findByUserId`), `QuizProgressionRepository`
  (`findByUserIdAndQuizId`, `findByUserId`).
- `QuizGamePersistenceAdapter` (impl `FindQuizGamePort` + `QuizGameEventPort`),
  `QuizLikePersistenceAdapter` (impl `FindQuizLikePort` + `QuizLikeEventPort`),
  `QuizProgressionPersistenceAdapter` (impl `FindQuizProgressionPort` +
  `QuizProgressionEventPort`). Mirror `QuizPersistenceAdapter`:
  `withContextIO` + `either {}` + `workflowBoundary`, explicit `insert()` for
  assigned ids, `JdbcAggregateOperations` for delete; progression upsert =
  find-by-pair → `insert()` (new) or `save()` (existing).

### Web (`adapter.in.web.api.v1`)

- `QuizLikeController`, `QuizGameController`, `QuizProgressionController`,
  depending on the three APIs. Acting user via `@CurrentUser user:
  AuthenticatedUser`; `@PreAuthorize(HasRole.USER)` (both already used by
  `QuizController`, from `user-api`). Reuse the
  `ApplicationError.toErrorResponse()` status mapping.
- Paths added to `V1QuizPaths` (or a new `V1QuizPaths`):
  - `POST   /api/v1/quiz-likes`                 (like; body: quizId)
  - `DELETE /api/v1/quiz-likes/{quizId}`        (unlike)
  - `GET    /api/v1/quiz-likes`                 (list liked quizzes)
  - `POST   /api/v1/quiz-games`                 (record a finished game)
  - `GET    /api/v1/quiz-games`                 (history; optional ?quizId)
  - `GET    /api/v1/quiz-progression`           (list; optional ?quizId)
- `QuizWebConfig` already `@ComponentScan`s `quiz.adapter.in.web`; the new
  controllers are picked up automatically.

## Config

- `QuizApiConfig` — extend with `@Bean` `ModuleApiRegistration`s wiring the new
  ports into the use-cases and registering `QuizLikeApi` / `QuizGameApi` /
  `QuizProgressionApi` (mirrors the existing `quizApiRegistration`). `Record
  QuizGameUseCase` also receives `FindQuizPort`.
- `QuizModuleAdapterConfig` — add `@Bean`s `quizLikeApi() = LocalQuizLikeApi()`,
  `quizGameApi() = LocalQuizGameApi()`, `quizProgressionApi() =
  LocalQuizProgressionApi()`.
- `QuizPersistenceConfig` (`adapter.out.config`) — add `@Bean`s for the three
  new persistence adapters. `@EnableJdbcRepositories` already covers the
  package.
- `QuizModuleConfig` `@Import` is unchanged (already imports `QuizApiConfig`).

## Database

Add in a new liquibase migration files 
`quiz/src/main/resources/db/changelog/quiz/db.changelog-quiz-game.yaml` and `quiz/src/main/resources/db/changelog/quiz/db.changelog-quiz-progression.yaml` and `quiz/src/main/resources/db/changelog/quiz/db.changelog-quiz-like.yaml`:

- `quiz_like`: `id VARCHAR(255) PK`, `user_id`/`quiz_id VARCHAR(255) NOT NULL`,
  `liked_at TIMESTAMP NOT NULL`, **unique (`user_id`, `quiz_id`)**.
- `quiz_game`: `id VARCHAR(255) PK`, `user_id`/`quiz_id VARCHAR(255) NOT NULL`,
  `status VARCHAR(20) NOT NULL`, `score BIGINT NOT NULL`,
  `duration_seconds BIGINT NOT NULL`, `started_at`/`finished_at TIMESTAMP NOT
  NULL`.
- `quiz_game_error`: `id BIGINT autoIncrement PK`, `game_id VARCHAR(255) NOT
  NULL`, `correct_taxon_id`/`answered_taxon_id BIGINT NOT NULL`, FK
  `game_id → quiz_game(id)` `onDelete: CASCADE` (mirrors
  `fk_quiz_species_quiz`).
- `quiz_progression`: `id VARCHAR(255) PK`, `user_id`/`quiz_id VARCHAR(255) NOT
  NULL`, `best_score`/`times_played BIGINT NOT NULL`, `last_played_at TIMESTAMP
  NOT NULL`, **unique (`user_id`, `quiz_id`)**.

## Module wiring

`quiz/pom.xml` needs **no new dependency** — `user-api` (`UserId`,
`AuthenticatedUser`, `HasRole`), `taxon-api` (`TaxonId`), and the persistence
stack (via `common`) are all already present. `quiz-api/pom.xml` is unchanged
(already depends on `common`).

## Documentation reconciliation

- Move `UserQuizLike`, `UserQuizGame`, `UserQuizGameError`,
  `UserQuizProgression`, and `GameStatus` out of
  `docs/domains/user/plantaludum-user-context.puml` and into the quiz-context
  PUML (`docs/domains/quiz/plantaludum-quiz-context-1.puml`), renamed to drop
  the `User` prefix (`QuizLike`, `QuizGame`, `QuizGameError`,
  `QuizProgression`).
- Clarify the context-map overlap: the play records live in Quiz / Learning;
  the User box keeps `profil, amis, favoris`. Update the
  `QUIZ --> USER` / `USER --> QUIZ` edge labels accordingly.

## Testing

Mirror the `quiz` + social test sets:

- **Domain unit tests:** `QuizGame` factory (score/duration/timestamp
  invariants), `QuizGameError` equal-taxon rejection, `QuizProgression.
  recordCompletion` (increment, best-score max, timestamp).
- **Workflow unit tests** (fake ports, `runBlocking`): record game happy path
  (COMPLETED updates progression; ABANDONED does not) + quiz-not-found + error
  referencing an unknown species + too many errors + bad score; like happy
  path + quiz-not-found + duplicate; unlike missing; the read use-cases.
- **Persistence contract tests** (Testcontainers + Liquibase, per
  `QuizPersistenceAdapterArrowContractTest`): game + errors cascade insert →
  find by user / by user+quiz; like insert → find, delete on unlike, unique
  conflict; progression insert → upsert (best-score/times-played) → find.
- **ArchUnit:** no rule change — new types sit in packages already covered by
  the `..` wildcards in `quiz/arch/DependencyRuleTests`. Re-run to confirm.
- **Web integration test** (`server/.../web/integration/quiz/`, per
  `BaseWebTest`): record a COMPLETED game → get history → get progression happy
  path, and a 401 unauthenticated check on one endpoint.

Verification: `mvn -pl quiz-api,quiz -am test`, then `mvn -pl server -am test`
(`ApplicationTests` / `ModulithHierarchyBootTest` are pre-existing failures
unrelated to this change), then `mvn test`.

## Notes / deliberate simplifications

- **Home = `quiz`, not `user`:** chosen because game/progression invariants
  depend on quiz-internal data, making validation a local check and needing no
  new cross-module dependency. Reverses the placement drawn in the User PUML;
  docs are reconciled above.
- Terminal-outcome game model: no live/in-progress sessions; `IN_PROGRESS`
  dropped from `GameStatus`.
- Validation is **internal** (load `Quiz` via `FindQuizPort`); no `quiz-api`
  self-call, no client-trust of `quizId`/species.
- Errors keyed by `TaxonId` (`correctTaxonId` + `answeredTaxonId`), not the
  PUML's `QuizSpeciesId` — `quiz` identifies species by `taxonId` within a quiz
  and never mints a stable species id.
- `ABANDONED` games are recorded but do not update progression.
- `score` has a lower bound (`>= 0`) only; a species-count-derived ceiling is
  deferred until the scoring formula is specified.
- Aggregate ids duplicate the `QuizId` UUID shape again (4th copy); extraction
  to a shared `common` UUID-id type is a deferred follow-up.
- No pagination on the list endpoints yet.
