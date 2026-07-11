# Quiz Search — Design Spec

**Date:** 2026-07-11
**Status:** Approved (design), pending implementation plan
**Scope:** Advanced quiz search (structured filters + sort + offset pagination) in the `quiz` module, plus a reusable pagination convention in `common`.

## Goal

Add a quiz search capability to `QuizApi` that supports combinable structured filters,
whitelisted sorting, and offset pagination with a total count — while never leaking quizzes
a caller isn't allowed to see. Introduce a small, framework-neutral pagination convention in
`common` so this and future list endpoints share one input shape and one response envelope.

## Library decision

**No new dependency.** The stack is Spring Data **JDBC** (not JPA), so JPA-oriented search
libraries (QueryDSL — effectively abandoned; RSQL/FIQL Specification libs; Hibernate Search)
do not fit. jOOQ would add codegen and a parallel query layer for no gain at this scope.

Structured filtering + sort + pagination is covered natively by the **Spring Data Relational
`Criteria`/`Query` API** already on the classpath: `JdbcAggregateOperations.findAll(Query, Class)`
and `count(Query, Class)` (Spring Boot 4.0.3 / Spring Data JDBC 4.0.3). Fuzzy/full-text ranking,
if ever needed, is a later additive step using Postgres `pg_trgm` — not a library.

## Non-goals (YAGNI)

- Fuzzy / full-text / relevance-ranked search.
- RSQL/FIQL query-language string parsing.
- Cursor/keyset pagination.
- FRIEND-graph caching or denormalization (resolved per-request via the existing port).
- A generic Spring-`Query`-building helper in `common` (inline in the adapter until a 2nd
  module needs paged Criteria).

## Shared pagination convention (`common`)

New package `org.plantaludum.common.application.pagination`. Framework-neutral so the `-api`
modules (which depend only on `common`) can use it without pulling in Spring Data. Spring's
`Sort` is used only internally by the persistence adapter, never in the API contract.

```kotlin
const val DEFAULT_PAGE_SIZE = 20
const val MAX_PAGE_SIZE = 100

/** Zero-based page request; self-clamping so callers/adapters never over-fetch. */
data class PageQuery(val page: Int = 0, val size: Int = DEFAULT_PAGE_SIZE) {
    val safePage: Int = page.coerceAtLeast(0)
    val safeSize: Int = size.coerceIn(1, MAX_PAGE_SIZE)
    val offset: Long = safePage.toLong() * safeSize
}

enum class SortDirection { ASC, DESC }

/** Stable, minimal response envelope — the JSON every list endpoint returns. */
data class PagedResult<T>(
    val items: List<T>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
) {
    val totalPages: Int = if (size == 0) 0 else ((totalElements + size - 1) / size).toInt()
    fun <R> map(transform: (T) -> R): PagedResult<R> =
        PagedResult(items.map(transform), page, size, totalElements)

    companion object {
        fun <T> of(items: List<T>, query: PageQuery, total: Long): PagedResult<T> =
            PagedResult(items, query.safePage, query.safeSize, total)
    }
}
```

- `PageQuery` — input convention. Clamps `size` to `[1, MAX_PAGE_SIZE]`, `page` to `>= 0`,
  and computes `offset` for adapters. Rejects nothing; clamps silently.
- `SortDirection` — reusable half of sorting. The sortable **field** stays a per-endpoint
  enum (e.g. `QuizSortField`) so each endpoint whitelists exactly the columns it allows —
  this is the injection-safe pattern; no generic string→column mapper.
- `PagedResult<T>` — one JSON envelope (`items`, `page`, `size`, `totalElements`, `totalPages`)
  reused by every future list endpoint. `.map` lets use cases convert domain→DTO in one line.
  Deliberately not Spring's `Page<T>` (which serializes to a noisy, unstable envelope Spring
  itself warns against returning from controllers).

## Quiz API contract (`quiz-api/.../application/port/in/QuizApi.kt`)

```kotlin
enum class QuizSortField { NAME, CREATED_AT }

data class SearchQuizzesQuery(
    val callerId: String?,            // null = anonymous caller
    val name: String?,                // ILIKE %name% (case-insensitive substring)
    val visibility: String?,          // optional explicit filter; still authz-bounded
    val type: QuizType?,
    val authorId: String?,
    val taxonId: Long?,               // quiz contains this species
    val createdAfter: LocalDateTime?,
    val createdBefore: LocalDateTime?,
    val sort: QuizSortField = QuizSortField.CREATED_AT,
    val direction: SortDirection = SortDirection.DESC,
    val page: PageQuery = PageQuery(),
) : Query

data class QuizzesSearchedEvent(
    val result: PagedResult<QuizDtoOut>,
) : AppEvent(), QuizEvent

interface QuizApi {
    // …existing getQuizWithId / createQuiz…
    suspend fun searchQuizzes(query: SearchQuizzesQuery): Either<ApplicationError, QuizzesSearchedEvent>
}
```

`QuizDtoOut` (existing) is reused as the item type — no bespoke result DTO. Response body is
`PagedResult<QuizDtoOut>`.

## Authorization scoping (security-critical)

The persistence query **always** ANDs the caller's explicit filters with a mandatory authz
OR-group, so private quizzes can never leak:

```
(explicit user filters…)
AND (
      visibility = 'GLOBAL'
   OR author = :callerId                                  -- only when authenticated
   OR (visibility = 'FRIEND' AND author IN :friendIds)    -- only when authenticated
)
```

- Anonymous caller (`callerId == null`) → the OR-group collapses to `visibility = 'GLOBAL'`.
- An explicit `visibility = PRIVATE` filter therefore returns only the caller's **own** private
  quizzes (bounded by `author = :callerId`), never anyone else's.
- `:friendIds` is resolved per request by the **`SearchQuizzesUseCase` calling the existing
  `FriendshipApi.getFriends(GetFriendsQuery(callerId))` port** — the clean cross-module seam the
  quiz module already uses. The use case maps `FriendsRetrievedEvent.friends` (canonical
  `userA`/`userB` pairs) to the set of "the other user" ids relative to `callerId`. Empty when
  the caller has no friends, which drops the FRIEND clause.

## Persistence (`quiz` module)

New out-port method on `FindQuizPort`:

```kotlin
suspend fun search(criteria: QuizSearchCriteria): Either<WorkflowError, PagedResult<Quiz>>
```

`QuizSearchCriteria` is an internal application type carrying the resolved filters, the resolved
`friendIds` set, the effective `callerId`, sort, direction, and `PageQuery`. The use case builds
it (after friend resolution) and hands it to the adapter, keeping SQL concerns out of the app layer.

`QuizPersistenceAdapter.search` (Spring Data Relational `Criteria`/`Query`):

1. Build a `Criteria` dynamically from the non-null filter fields:
   - `name` → `Criteria.where("name").like("%$name%").ignoreCase(true)` (Postgres `ILIKE`).
   - `visibility` / `type` / `authorId` → equality predicates.
   - `createdAfter` / `createdBefore` → `greaterThanOrEquals` / `lessThanOrEquals` on `createdAt`.
   - authz OR-group (see above) — nested `Criteria` group ANDed onto the rest.
2. **`taxonId`** — the Criteria API cannot join to `quiz_species`, so pre-query
   `SELECT quiz_id FROM quiz_species WHERE taxon_id = :t` (via `QuizRepository` derived method or
   `NamedParameterJdbcTemplate`), then add `Criteria.where("id").in(quizIds)`. If the taxon matches
   no quiz, short-circuit to an empty `PagedResult` (skip the main query).
   `// ponytail: taxon resolved via id-list pre-query then id IN(...); swap for one EXISTS`
   `// subquery (raw SQL) only if the matched-id set gets large.`
3. `count(query, QuizEntity::class)` for `totalElements` (query without limit/offset).
4. `findAll(query.limit(size).offset(offset).sort(sort), QuizEntity::class)` for the page.
   Sort built from `QuizSortField` → column name (whitelisted map) + Spring `Sort.Direction`.
5. Map `QuizEntity` → domain `Quiz` (reuse existing `toRegisteredQuiz`), assemble
   `PagedResult.of(items, page, total)`.

`findAll(Query, Class)` returns full aggregates including the `species` MappedCollection, so items
carry their species with no extra work.

### DB indexes (Liquibase)

New changeset in the quiz changelog:
- `quiz(created_at)` — default sort.
- `quiz(visibility)` and `quiz(author)` — authz OR-group predicates.
- `quiz_species(taxon_id)` — the taxon pre-query.

## Use case (`SearchQuizzesUseCase`)

Mirrors `GetQuizUseCase`'s workflow-step structure:

1. **resolve-friends** — if `callerId != null`, call `FriendshipApi.getFriends`; derive the friend
   id set. If `callerId == null`, empty set. On port error → propagate.
2. **load-page** — build `QuizSearchCriteria`, call `FindQuizPort.search`.
3. **emit-event** — `QuizzesSearchedEvent(pagedResult.map { it.toDtoOut() })`.

Injects `FindQuizPort` and `FriendshipApi`. Errors mapped via the existing
`toApplicationUseCaseEither` / `mapQuizDomainError` machinery.

## Wiring

- `LocalQuizApi.searchQuizzes` — delegate to the registered `QuizApi` (same pattern as existing).
- `QuizController` — `GET /v1/quizzes/search` with `@RequestParam` for each filter (all optional),
  `page`/`size`/`sort`/`direction` params, and `@CurrentUser` **anonymous-tolerant** (no
  `@PreAuthorize`; `callerId` is null when unauthenticated). Returns `PagedResult<QuizDtoOut>`.
  Add `SEARCH_QUIZZES` to `V1QuizPaths`.
- Register `SearchQuizzesUseCase` in `QuizModuleConfig` / `QuizApiConfig` following the existing
  use-case registration.

## Testing

- **Adapter contract test** (Testcontainers Postgres, following
  `QuizPersistenceAdapterArrowContractTest`): each filter in isolation and combined; authz
  OR-group incl. the FRIEND `IN` branch and anonymous GLOBAL-only; taxon pre-query (match and
  no-match short-circuit); pagination (`totalElements`, `totalPages`, offset correctness); sort
  by NAME and CREATED_AT, both directions.
- **Use-case test** (fake `FindQuizPort` + fake `FriendshipApi`): friend-set derivation
  (canonical pair → other-user id), anonymous path (no friend call), domain→DTO mapping, error
  propagation from each port.
- **`PagedResult` unit check**: `totalPages` rounding (e.g. 0 items, exact multiple, remainder)
  and `PageQuery` clamping (`size` over `MAX_PAGE_SIZE`, negative `page`). One small `assert`-based
  check is sufficient.

## Files touched

**New**
- `common/.../application/pagination/Pagination.kt` — `PageQuery`, `SortDirection`, `PagedResult`.
- `quiz/.../application/workflows/SearchQuizzesUseCase.kt`.
- `quiz/.../application/port/out/QuizSearchCriteria.kt` (internal criteria type).
- Liquibase changeset for search indexes.
- Adapter + use-case tests.

**Modified**
- `quiz-api/.../port/in/QuizApi.kt` — `SearchQuizzesQuery`, `QuizSortField`, `QuizzesSearchedEvent`,
  `searchQuizzes` on the interface.
- `quiz/.../port/out/FindQuizPort.kt` — `search(...)`.
- `quiz/.../persistence/QuizPersistenceAdapter.kt` — `search` impl (+ taxon pre-query).
- `quiz/.../persistence/QuizRepository.kt` — derived taxon→quizId lookup (if used).
- `quiz/.../adapter/out/module/LocalQuizApi.kt` — `searchQuizzes` delegate.
- `quiz/.../adapter/in/web/api/v1/QuizController.kt` — `GET /v1/quizzes/search`.
- `quiz/.../adapter/in/web/V1QuizPaths.kt` — `SEARCH_QUIZZES` path.
- Quiz module config — register `SearchQuizzesUseCase`.

## Open considerations

- **Sort stability**: for deterministic pages, append `id` as a secondary sort key so equal
  `createdAt`/`name` values don't reorder across pages. Include in the whitelisted sort builder.
- **`DependencyRuleTests`**: `SearchQuizzesUseCase` depending on `FriendshipApi` (a user-api
  in-port) must be allowed by the arch rules — the quiz module already depends on user-api ports,
  so expected to pass; verify during implementation.
