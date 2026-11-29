# Quiz Search Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add an advanced quiz search (combinable structured filters + whitelisted sort + offset pagination) to `QuizApi`, backed by a reusable pagination convention in `common`, without leaking quizzes a caller may not see.

**Architecture:** A framework-neutral pagination convention (`PageQuery`, `SortDirection`, `PagedResult<T>`) lives in `common`. The quiz search is a new in-port on `QuizApi`. A `SearchQuizzesUseCase` resolves the caller's friend ids via the existing `FriendshipApi` port, then delegates to a new `FindQuizPort.search` implemented with the Spring Data Relational `Criteria`/`Query` API (already on the classpath — no new dependency). Species (`taxonId`) filtering, which the Criteria API can't join, is resolved by a small pre-query against `quiz_species`.

**Tech Stack:** Kotlin, Spring Boot 4.0.3, Spring Data JDBC 4.0.3 (`JdbcAggregateOperations` + `Criteria`/`Query`), PostgreSQL, Arrow (`Either`), the in-house `io.liquidsoftware.workflow` use-case framework, Liquibase, JUnit5 + assertk + Testcontainers.

## Global Constraints

- **No new dependencies.** Use the Spring Data Relational `Criteria`/`Query` API already present.
- **`quiz-api` module must not depend on Spring** (enforced by `DependencyRuleTests`). The new contract types may reference only `common` (`PageQuery`, `SortDirection`, `PagedResult`) and existing quiz-api types (`QuizType`, `QuizDtoOut`).
- **Pagination is framework-neutral in `common`.** Spring's `Sort`/`Page` are used only inside the persistence adapter, never in an API contract.
- **Authorization is mandatory and non-negotiable:** every search result row must satisfy `visibility = GLOBAL OR author = callerId OR (visibility = FRIEND AND author ∈ friends)`. Anonymous callers see only `GLOBAL`.
- **Sort is whitelisted** via the `QuizSortField` enum → column; never interpolate a client string into `ORDER BY`.
- **`size` is clamped** to `[1, MAX_PAGE_SIZE]` (100), `page` to `>= 0` — done centrally in `PageQuery`.
- Follow existing package/file conventions; Arrow `Either` return types; `internal` visibility for adapter/use-case/port-out types.

---

### Task 1: Shared pagination convention in `common`

**Files:**
- Create: `common/src/main/kotlin/org/plantaludum/common/application/pagination/Pagination.kt`
- Test: `common/src/test/kotlin/org/plantaludum/common/application/pagination/PaginationTest.kt`

**Interfaces:**
- Consumes: nothing.
- Produces:
  - `PageQuery(page: Int = 0, size: Int = DEFAULT_PAGE_SIZE)` with `val safePage: Int`, `val safeSize: Int`, `val offset: Long`.
  - `enum class SortDirection { ASC, DESC }`.
  - `PagedResult<T>(items: List<T>, page: Int, size: Int, totalElements: Long)` with `val totalPages: Int`, `fun <R> map(transform: (T) -> R): PagedResult<R>`, and `companion object { fun <T> of(items: List<T>, query: PageQuery, total: Long): PagedResult<T> }`.
  - `const val DEFAULT_PAGE_SIZE = 20`, `const val MAX_PAGE_SIZE = 100`.

- [ ] **Step 1: Write the failing test**

```kotlin
package org.plantaludum.common.application.pagination

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test

class PaginationTest {

    @Test
    fun `PageQuery clamps size and page and computes offset`() {
        val over = PageQuery(page = -3, size = 999)
        assertThat(over.safePage).isEqualTo(0)
        assertThat(over.safeSize).isEqualTo(MAX_PAGE_SIZE)
        assertThat(over.offset).isEqualTo(0L)

        val p2 = PageQuery(page = 2, size = 20)
        assertThat(p2.offset).isEqualTo(40L)

        val defaults = PageQuery()
        assertThat(defaults.safeSize).isEqualTo(DEFAULT_PAGE_SIZE)
    }

    @Test
    fun `PagedResult totalPages rounds up and map transforms items`() {
        assertThat(PagedResult(emptyList<String>(), 0, 20, 0).totalPages).isEqualTo(0)
        assertThat(PagedResult(listOf("a"), 0, 20, 40).totalPages).isEqualTo(2)   // exact multiple
        assertThat(PagedResult(listOf("a"), 0, 20, 41).totalPages).isEqualTo(3)   // remainder

        val mapped = PagedResult(listOf(1, 2), page = 1, size = 20, totalElements = 2L).map { it * 10 }
        assertThat(mapped.items).isEqualTo(listOf(10, 20))
        assertThat(mapped.totalElements).isEqualTo(2L)
        assertThat(mapped.page).isEqualTo(1)
    }

    @Test
    fun `PagedResult of uses clamped page and size from the query`() {
        val result = PagedResult.of(listOf("x"), PageQuery(page = 1, size = 500), total = 1L)
        assertThat(result.page).isEqualTo(1)
        assertThat(result.size).isEqualTo(MAX_PAGE_SIZE)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./mvnw -q -pl common test -Dtest=PaginationTest`
Expected: FAIL — `PageQuery` / `PagedResult` unresolved (compilation error).

- [ ] **Step 3: Write minimal implementation**

```kotlin
package org.plantaludum.common.application.pagination

const val DEFAULT_PAGE_SIZE = 20
const val MAX_PAGE_SIZE = 100

/** Zero-based page request; self-clamping so callers and adapters never over-fetch. */
data class PageQuery(
    val page: Int = 0,
    val size: Int = DEFAULT_PAGE_SIZE,
) {
    val safePage: Int = page.coerceAtLeast(0)
    val safeSize: Int = size.coerceIn(1, MAX_PAGE_SIZE)
    val offset: Long = safePage.toLong() * safeSize
}

enum class SortDirection { ASC, DESC }

/** Stable, minimal response envelope — the JSON shape every list endpoint returns. */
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

- [ ] **Step 4: Run test to verify it passes**

Run: `./mvnw -q -pl common test -Dtest=PaginationTest`
Expected: PASS (3 tests).

- [ ] **Step 5: Commit**

```bash
git add common/src/main/kotlin/org/plantaludum/common/application/pagination/Pagination.kt \
        common/src/test/kotlin/org/plantaludum/common/application/pagination/PaginationTest.kt
git commit -m "feat(common): add reusable pagination convention"
```

---

### Task 2: Quiz search API contract (`quiz-api`)

Adds the request/sort/event types only. The `searchQuizzes` method is added to the `QuizApi` interface later (Task 5), together with all its implementors, so the build stays green between tasks.

**Files:**
- Modify: `quiz-api/src/main/kotlin/org/plantaludum/base/quiz/application/port/in/QuizApi.kt`

**Interfaces:**
- Consumes: `PageQuery`, `SortDirection` (Task 1); `QuizType`, `QuizDtoOut` (existing).
- Produces:
  - `enum class QuizSortField { NAME, CREATED_AT }`
  - `data class SearchQuizzesQuery(callerId: String?, name: String?, visibility: String?, type: QuizType?, authorId: String?, taxonId: Long?, createdAfter: LocalDateTime?, createdBefore: LocalDateTime?, sort: QuizSortField = CREATED_AT, direction: SortDirection = DESC, page: PageQuery = PageQuery()) : Query`
  - `data class QuizzesSearchedEvent(result: PagedResult<QuizDtoOut>) : AppEvent(), QuizEvent`

- [ ] **Step 1: Add the contract types**

Add these imports to `QuizApi.kt` (alongside the existing ones):

```kotlin
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.application.pagination.SortDirection
import java.time.LocalDateTime
```

Add, in the `// Inputs` section after `CreateQuizCommand`:

```kotlin
/** Whitelisted sortable fields for quiz search (maps to a column in the adapter). */
enum class QuizSortField { NAME, CREATED_AT }

/**
 * Advanced quiz search. All filter fields are optional and combined with AND. Results are always
 * bounded by visibility authorization in the adapter: GLOBAL to anyone, plus the caller's own
 * quizzes and FRIEND-visible quizzes of the caller's friends. [callerId] is null for anonymous
 * callers (who then see only GLOBAL quizzes).
 */
data class SearchQuizzesQuery(
    val callerId: String?,
    val name: String? = null,
    val visibility: String? = null,
    val type: QuizType? = null,
    val authorId: String? = null,
    val taxonId: Long? = null,
    val createdAfter: LocalDateTime? = null,
    val createdBefore: LocalDateTime? = null,
    val sort: QuizSortField = QuizSortField.CREATED_AT,
    val direction: SortDirection = SortDirection.DESC,
    val page: PageQuery = PageQuery(),
) : Query
```

Add, in the `// Events` section after `QuizRetrievedEvent`:

```kotlin
data class QuizzesSearchedEvent(
    val result: PagedResult<QuizDtoOut>,
) : AppEvent(), QuizEvent
```

- [ ] **Step 2: Verify the module compiles and arch rules still hold**

Run: `./mvnw -q -pl quiz-api test`
Expected: PASS — compiles and `DependencyRuleTests` (no Spring dependency introduced; `PageQuery`/`PagedResult`/`SortDirection` are Spring-free) still passes.

- [ ] **Step 3: Commit**

```bash
git add quiz-api/src/main/kotlin/org/plantaludum/base/quiz/application/port/in/QuizApi.kt
git commit -m "feat(quiz): add quiz search request and event contract"
```

---

### Task 3: Persistence search — indexes, port, adapter

Adds the out-port `search`, the internal criteria type, the DB indexes, and the adapter implementation (including the taxon pre-query), with a Testcontainers contract test.

**Files:**
- Create: `quiz/src/main/kotlin/org/plantaludum/base/quiz/application/port/out/QuizSearchCriteria.kt`
- Modify: `quiz/src/main/kotlin/org/plantaludum/base/quiz/application/port/out/FindQuizPort.kt`
- Modify: `quiz/src/main/kotlin/org/plantaludum/base/quiz/adapter/out/persistence/QuizPersistenceAdapter.kt`
- Modify: `quiz/src/main/resources/db/changelog/quiz/db.changelog-quiz.yaml` (append an index changeset)
- Modify: `quiz/src/test/kotlin/org/plantaludum/base/quiz/adapter/out/persistence/QuizPersistenceAdapterArrowContractTest.kt` (adapter bean now needs `NamedParameterJdbcTemplate`; add search tests)

**Interfaces:**
- Consumes: `PageQuery`, `SortDirection`, `PagedResult` (Task 1); `QuizSortField`, `QuizType` (Task 2); `Quiz` domain, existing `QuizEntity` mapping.
- Produces:
  - `internal data class QuizSearchCriteria(callerId: String?, friendIds: Set<String>, name: String?, visibility: String?, type: QuizType?, authorId: String?, taxonId: Long?, createdAfter: LocalDateTime?, createdBefore: LocalDateTime?, sort: QuizSortField, direction: SortDirection, page: PageQuery)`
  - `suspend fun FindQuizPort.search(criteria: QuizSearchCriteria): Either<WorkflowError, PagedResult<Quiz>>`

- [ ] **Step 1: Add the index changeset**

Append to `quiz/src/main/resources/db/changelog/quiz/db.changelog-quiz.yaml`, as a new top-level `- changeSet:` entry after the existing `quiz-1` changeset (same indentation as `id: quiz-1`):

```yaml
  - changeSet:
      id: quiz-2-search-indexes
      author: celestin.besson
      changes:
        - createIndex:
            tableName: quiz
            indexName: idx_quiz_created_at
            columns:
              - column:
                  name: created_at
        - createIndex:
            tableName: quiz
            indexName: idx_quiz_visibility
            columns:
              - column:
                  name: visibility
        - createIndex:
            tableName: quiz
            indexName: idx_quiz_author
            columns:
              - column:
                  name: author
        - createIndex:
            tableName: quiz_species
            indexName: idx_quiz_species_taxon_id
            columns:
              - column:
                  name: taxon_id
```

- [ ] **Step 2: Add the criteria type and port method**

Create `quiz/src/main/kotlin/org/plantaludum/base/quiz/application/port/out/QuizSearchCriteria.kt`:

```kotlin
package org.plantaludum.base.quiz.application.port.out

import org.plantaludum.base.quiz.application.port.`in`.QuizSortField
import org.plantaludum.base.quiz.application.port.`in`.QuizType
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.application.pagination.SortDirection
import java.time.LocalDateTime

/**
 * Fully-resolved search inputs handed to the persistence adapter. [friendIds] is resolved by the
 * use case (empty for anonymous callers or callers with no friends). The adapter ANDs the filter
 * fields with a mandatory authorization group built from [callerId] + [friendIds].
 */
internal data class QuizSearchCriteria(
    val callerId: String?,
    val friendIds: Set<String>,
    val name: String?,
    val visibility: String?,
    val type: QuizType?,
    val authorId: String?,
    val taxonId: Long?,
    val createdAfter: LocalDateTime?,
    val createdBefore: LocalDateTime?,
    val sort: QuizSortField,
    val direction: SortDirection,
    val page: PageQuery,
)
```

Modify `FindQuizPort.kt` to add the method (keep the existing `findById`):

```kotlin
package org.plantaludum.base.quiz.application.port.out

import arrow.core.Either
import org.plantaludum.base.quiz.domain.Quiz
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.workflow.WorkflowError

internal interface FindQuizPort {
    suspend fun findById(id: String): Either<WorkflowError, Quiz?>
    suspend fun search(criteria: QuizSearchCriteria): Either<WorkflowError, PagedResult<Quiz>>
}
```

- [ ] **Step 3: Write the failing adapter contract tests**

In `QuizPersistenceAdapterArrowContractTest.kt`:

First, update `TestPersistenceConfig` so the adapter bean gets a `NamedParameterJdbcTemplate` (auto-configured by `@EnableAutoConfiguration`):

```kotlin
@Bean
fun quizPersistenceAdapter(
    quizRepository: QuizRepository,
    jdbcAggregateOperations: JdbcAggregateOperations,
    namedParameterJdbcTemplate: org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate,
): QuizPersistenceAdapter =
    QuizPersistenceAdapter(quizRepository, jdbcAggregateOperations, namedParameterJdbcTemplate)
```

Add a helper that persists a quiz with explicit fields, and the search tests. Add these imports:
`import org.plantaludum.base.quiz.application.port.out.QuizSearchCriteria`,
`import org.plantaludum.base.quiz.application.port.`in`.QuizSortField`,
`import org.plantaludum.common.application.pagination.PageQuery`,
`import org.plantaludum.common.application.pagination.SortDirection`,
`import assertk.assertions.hasSize`, `import assertk.assertions.containsExactly`, `import assertk.assertions.isEmpty`.

```kotlin
private fun persist(
    name: String,
    visibility: String,
    author: String?,
    taxonIds: List<Long> = listOf(1L),
    id: String = UUID.randomUUID().toString(),
): String {
    runBlocking {
        quizPersistenceAdapter.handle(
            QuizCreatedEvent(
                QuizDtoOut(
                    id = id, name = name, type = QuizType.USER_REGISTERED,
                    visibility = visibility, author = author, assignedTo = null,
                    species = taxonIds.map { QuizSpeciesDtoOut(taxonId = it, observationIds = emptyList()) },
                    createdAt = LocalDateTime.now(), updatedAt = LocalDateTime.now(),
                ),
            ),
        )
    }
    return id
}

private fun criteria(
    callerId: String? = null,
    friendIds: Set<String> = emptySet(),
    name: String? = null,
    visibility: String? = null,
    type: QuizType? = null,
    authorId: String? = null,
    taxonId: Long? = null,
    page: PageQuery = PageQuery(page = 0, size = 20),
    sort: QuizSortField = QuizSortField.CREATED_AT,
    direction: SortDirection = SortDirection.DESC,
) = QuizSearchCriteria(
    callerId, friendIds, name, visibility, type, authorId, taxonId,
    createdAfter = null, createdBefore = null, sort = sort, direction = direction, page = page,
)

@Test
fun `search returns only GLOBAL quizzes for an anonymous caller`() {
    runBlocking {
        persist(name = "Public one", visibility = "GLOBAL", author = "author-1")
        persist(name = "Private one", visibility = "PRIVATE", author = "author-1")
        persist(name = "Friend one", visibility = "FRIEND", author = "author-1")

        val result = (quizPersistenceAdapter.search(criteria(callerId = null)) as Either.Right).value
        assertThat(result.items.map { it.name.value }).containsExactly("Public one")
        assertThat(result.totalElements).isEqualTo(1L)
    }
}

@Test
fun `search includes the caller's own non-global quizzes and friends' FRIEND quizzes`() {
    runBlocking {
        val caller = "caller-1"
        val friend = "friend-1"
        persist(name = "Own private", visibility = "PRIVATE", author = caller)
        persist(name = "Friend visible", visibility = "FRIEND", author = friend)
        persist(name = "Stranger private", visibility = "PRIVATE", author = "stranger")
        persist(name = "Stranger friend", visibility = "FRIEND", author = "stranger")

        val result = (quizPersistenceAdapter.search(
            criteria(callerId = caller, friendIds = setOf(friend)),
        ) as Either.Right).value

        assertThat(result.items.map { it.name.value }.toSet())
            .isEqualTo(setOf("Own private", "Friend visible"))
    }
}

@Test
fun `search filters by name case-insensitively within the authorized set`() {
    runBlocking {
        persist(name = "Flore des Alpes", visibility = "GLOBAL", author = "a")
        persist(name = "Oiseaux", visibility = "GLOBAL", author = "a")

        val result = (quizPersistenceAdapter.search(criteria(name = "flore")) as Either.Right).value
        assertThat(result.items.map { it.name.value }).containsExactly("Flore des Alpes")
    }
}

@Test
fun `search filters by taxonId via the species pre-query and short-circuits on no match`() {
    runBlocking {
        persist(name = "Has rose", visibility = "GLOBAL", author = "a", taxonIds = listOf(42L, 7L))
        persist(name = "No rose", visibility = "GLOBAL", author = "a", taxonIds = listOf(7L))

        val hit = (quizPersistenceAdapter.search(criteria(taxonId = 42L)) as Either.Right).value
        assertThat(hit.items.map { it.name.value }).containsExactly("Has rose")

        val miss = (quizPersistenceAdapter.search(criteria(taxonId = 9999L)) as Either.Right).value
        assertThat(miss.items).isEmpty()
        assertThat(miss.totalElements).isEqualTo(0L)
    }
}

@Test
fun `search paginates and reports totals and sorts by name ascending`() {
    runBlocking {
        persist(name = "B quiz", visibility = "GLOBAL", author = "a")
        persist(name = "A quiz", visibility = "GLOBAL", author = "a")
        persist(name = "C quiz", visibility = "GLOBAL", author = "a")

        val page0 = (quizPersistenceAdapter.search(
            criteria(page = PageQuery(page = 0, size = 2), sort = QuizSortField.NAME, direction = SortDirection.ASC),
        ) as Either.Right).value
        assertThat(page0.items.map { it.name.value }).containsExactly("A quiz", "B quiz")
        assertThat(page0.totalElements).isEqualTo(3L)
        assertThat(page0.totalPages).isEqualTo(2)

        val page1 = (quizPersistenceAdapter.search(
            criteria(page = PageQuery(page = 1, size = 2), sort = QuizSortField.NAME, direction = SortDirection.ASC),
        ) as Either.Right).value
        assertThat(page1.items.map { it.name.value }).containsExactly("C quiz")
    }
}
```

- [ ] **Step 4: Run the tests to verify they fail**

Run: `./mvnw -q -pl quiz test -Dtest=QuizPersistenceAdapterArrowContractTest`
Expected: FAIL — `QuizPersistenceAdapter` has no `search`, constructor arity mismatch (`NamedParameterJdbcTemplate`).

- [ ] **Step 5: Implement `search` in the adapter**

Add the constructor parameter and the `search` method to `QuizPersistenceAdapter`. New imports:

```kotlin
import org.plantaludum.base.quiz.application.port.out.QuizSearchCriteria
import org.plantaludum.base.quiz.application.port.`in`.QuizSortField
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.application.pagination.SortDirection
import org.springframework.data.domain.Sort
import org.springframework.data.relational.core.query.Criteria
import org.springframework.data.relational.core.query.Criteria.where
import org.springframework.data.relational.core.query.Query
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
```

Change the constructor:

```kotlin
internal class QuizPersistenceAdapter(
    private val quizRepository: QuizRepository,
    private val jdbcAggregateOperations: JdbcAggregateOperations,
    private val namedParameterJdbcTemplate: NamedParameterJdbcTemplate,
) : FindQuizPort, QuizEventPort {
```

Add the method (alongside `findById`):

```kotlin
override suspend fun search(criteria: QuizSearchCriteria): Either<WorkflowError, PagedResult<Quiz>> =
    withContextIO {
        either {
            // taxonId lives in quiz_species; the Criteria API can't join, so resolve matching
            // quiz ids first. No match -> empty page without touching the main query.
            // ponytail: id-list pre-query then id IN(...); swap for one EXISTS subquery (raw SQL)
            // only if the matched-id set gets large.
            val taxonQuizIds: Set<String>? = criteria.taxonId?.let { taxonId ->
                workflowBoundary {
                    namedParameterJdbcTemplate.queryForList(
                        "SELECT quiz_id FROM quiz_species WHERE taxon_id = :taxonId",
                        mapOf("taxonId" to taxonId),
                        String::class.java,
                    ).toSet()
                }
            }
            if (criteria.taxonId != null && taxonQuizIds!!.isEmpty()) {
                return@either PagedResult.of(emptyList<Quiz>(), criteria.page, 0L)
            }

            val query = Query.query(buildCriteria(criteria, taxonQuizIds))
            val total = workflowBoundary { jdbcAggregateOperations.count(query, QuizEntity::class.java) }

            val sort = Sort
                .by(springDirection(criteria.direction), sortProperty(criteria.sort))
                .and(Sort.by(Sort.Direction.ASC, "id")) // stable secondary key across pages
            val entities = workflowBoundary {
                jdbcAggregateOperations.findAll(
                    query.sort(sort).limit(criteria.page.safeSize).offset(criteria.page.offset),
                    QuizEntity::class.java,
                ).toList()
            }

            val quizzes = entities.map { it.toRegisteredQuiz().bind() }
            PagedResult.of(quizzes, criteria.page, total)
        }
    }

private fun buildCriteria(criteria: QuizSearchCriteria, taxonQuizIds: Set<String>?): Criteria {
    val predicates = mutableListOf<Criteria>()
    criteria.name?.let { predicates += where("name").like("%$it%").ignoreCase(true) }
    criteria.visibility?.let { predicates += where("visibility").`is`(it) }
    criteria.type?.let { predicates += where("type").`is`(it.name) }
    criteria.authorId?.let { predicates += where("author").`is`(it) }
    criteria.createdAfter?.let { predicates += where("createdAt").greaterThanOrEquals(it) }
    criteria.createdBefore?.let { predicates += where("createdAt").lessThanOrEquals(it) }
    taxonQuizIds?.let { predicates += where("id").`in`(it) }
    predicates += authorizationCriteria(criteria.callerId, criteria.friendIds)
    return predicates.reduce { acc, next -> acc.and(next) }
}

/**
 * Mandatory visibility guard, ANDed onto every search: GLOBAL to anyone, plus the caller's own
 * quizzes (any visibility) and FRIEND-visible quizzes authored by one of the caller's friends.
 * Each branch is a complete nested Criteria so grouping is preserved as
 * `GLOBAL OR author = caller OR (visibility = FRIEND AND author IN friends)`.
 */
private fun authorizationCriteria(callerId: String?, friendIds: Set<String>): Criteria {
    var group = where("visibility").`is`("GLOBAL")
    if (callerId != null) {
        group = group.or(where("author").`is`(callerId))
        if (friendIds.isNotEmpty()) {
            group = group.or(where("visibility").`is`("FRIEND").and("author").`in`(friendIds))
        }
    }
    return group
}

private fun sortProperty(field: QuizSortField): String = when (field) {
    QuizSortField.NAME -> "name"
    QuizSortField.CREATED_AT -> "createdAt"
}

private fun springDirection(direction: SortDirection): Sort.Direction =
    if (direction == SortDirection.DESC) Sort.Direction.DESC else Sort.Direction.ASC
```

- [ ] **Step 6: Run the tests to verify they pass**

Run: `./mvnw -q -pl quiz test -Dtest=QuizPersistenceAdapterArrowContractTest`
Expected: PASS (2 existing + 5 new).

If the nested-OR grouping does not produce the expected SQL (verify by the "anonymous sees only GLOBAL" and "friends" tests), adjust `authorizationCriteria` to build the branches with `Criteria.from(listOf(...))`; the tests are the contract.

- [ ] **Step 7: Commit**

```bash
git add quiz/src/main/kotlin/org/plantaludum/base/quiz/application/port/out/QuizSearchCriteria.kt \
        quiz/src/main/kotlin/org/plantaludum/base/quiz/application/port/out/FindQuizPort.kt \
        quiz/src/main/kotlin/org/plantaludum/base/quiz/adapter/out/persistence/QuizPersistenceAdapter.kt \
        quiz/src/main/resources/db/changelog/quiz/db.changelog-quiz.yaml \
        quiz/src/test/kotlin/org/plantaludum/base/quiz/adapter/out/persistence/QuizPersistenceAdapterArrowContractTest.kt
git commit -m "feat(quiz): add authorized paginated quiz search to persistence"
```

---

### Task 4: `SearchQuizzesUseCase`

Resolves friend ids via `FriendshipApi`, runs the search port, maps to DTOs. Mirrors `GetQuizUseCase`'s workflow structure (`.toUseCaseEither()` on the port result, `toApplicationUseCaseEither(::mapQuizDomainError)` on the projection).

**Files:**
- Create: `quiz/src/main/kotlin/org/plantaludum/base/quiz/application/workflows/SearchQuizzesUseCase.kt`
- Test: `quiz/src/test/kotlin/org/plantaludum/base/quiz/application/workflows/SearchQuizzesUseCaseTest.kt`

**Interfaces:**
- Consumes: `FindQuizPort.search` + `QuizSearchCriteria` (Task 3); `SearchQuizzesQuery`, `QuizzesSearchedEvent`, `QuizSortField` (Task 2); `FriendshipApi`, `GetFriendsQuery`, `FriendshipStatusDto` (user-api); `Quiz.toDtoOut()` (existing mapper).
- Produces: `class SearchQuizzesUseCase(findQuizPort: FindQuizPort, friendshipApi: FriendshipApi)` with `suspend fun execute(query: SearchQuizzesQuery): Either<ApplicationError, QuizzesSearchedEvent>`.

- [ ] **Step 1: Write the failing test**

```kotlin
package org.plantaludum.base.quiz.application.workflows

import arrow.core.Either
import arrow.core.right
import assertk.assertThat
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.quiz.application.port.`in`.SearchQuizzesQuery
import org.plantaludum.base.quiz.application.port.out.FindQuizPort
import org.plantaludum.base.quiz.application.port.out.QuizSearchCriteria
import org.plantaludum.base.quiz.domain.Quiz
import org.plantaludum.base.user.application.port.`in`.AreFriendsQuery
import org.plantaludum.base.user.application.port.`in`.CancelFriendRequestCommand
import org.plantaludum.base.user.application.port.`in`.FriendshipApi
import org.plantaludum.base.user.application.port.`in`.FriendshipDtoOut
import org.plantaludum.base.user.application.port.`in`.FriendshipStatusDto
import org.plantaludum.base.user.application.port.`in`.FriendsRetrievedEvent
import org.plantaludum.base.user.application.port.`in`.GetFriendsQuery
import org.plantaludum.base.user.application.port.`in`.GetPendingFriendRequestsQuery
import org.plantaludum.base.user.application.port.`in`.RemoveFriendCommand
import org.plantaludum.base.user.application.port.`in`.RespondToFriendRequestCommand
import org.plantaludum.base.user.application.port.`in`.SendFriendRequestCommand
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.workflow.WorkflowError
import java.time.LocalDateTime

private class RecordingFindQuizPort(private val result: PagedResult<Quiz>) : FindQuizPort {
    var lastCriteria: QuizSearchCriteria? = null
    override suspend fun findById(id: String): Either<WorkflowError, Quiz?> = Either.Right(null)
    override suspend fun search(criteria: QuizSearchCriteria): Either<WorkflowError, PagedResult<Quiz>> {
        lastCriteria = criteria
        return Either.Right(result)
    }
}

// Fake FriendshipApi: only getFriends is exercised; other methods are unused in search.
private class FakeFriendshipApi(private val friends: List<FriendshipDtoOut>) : FriendshipApi {
    var getFriendsCalls = 0
    override suspend fun getFriends(query: GetFriendsQuery) =
        FriendsRetrievedEvent(friends).right<org.plantaludum.common.application.error.ApplicationError, FriendsRetrievedEvent>()
            .also { getFriendsCalls++ }
    override suspend fun sendFriendRequest(command: SendFriendRequestCommand) = TODO()
    override suspend fun respondToFriendRequest(command: RespondToFriendRequestCommand) = TODO()
    override suspend fun cancelFriendRequest(command: CancelFriendRequestCommand) = TODO()
    override suspend fun removeFriend(command: RemoveFriendCommand) = TODO()
    override suspend fun getPendingFriendRequests(query: GetPendingFriendRequestsQuery) = TODO()
    override suspend fun areFriends(query: AreFriendsQuery) = TODO()
}

private fun friendship(userA: String, userB: String, status: FriendshipStatusDto) = FriendshipDtoOut(
    id = "f", userA = userA, userB = userB, requestedBy = userA, status = status,
    createdAt = LocalDateTime.now(), respondedAt = null,
)

class SearchQuizzesUseCaseTest {

    private val emptyPage = PagedResult<Quiz>(emptyList(), page = 0, size = 20, totalElements = 0L)

    @Test
    fun `anonymous caller does not resolve friends and passes empty friend set`() {
        runBlocking {
            val port = RecordingFindQuizPort(emptyPage)
            val friendshipApi = FakeFriendshipApi(emptyList())
            val useCase = SearchQuizzesUseCase(port, friendshipApi)

            val result = useCase.execute(SearchQuizzesQuery(callerId = null, name = "flore"))

            assertThat(result.isRight()).isTrue()
            assertThat(friendshipApi.getFriendsCalls).isEqualTo(0)
            assertThat(port.lastCriteria!!.friendIds).isEqualTo(emptySet())
            assertThat(port.lastCriteria!!.name).isEqualTo("flore")
        }
    }

    @Test
    fun `authenticated caller resolves accepted friends as the other user id`() {
        runBlocking {
            val caller = "caller-1"
            val port = RecordingFindQuizPort(emptyPage)
            val friendshipApi = FakeFriendshipApi(
                listOf(
                    friendship(userA = caller, userB = "friend-a", status = FriendshipStatusDto.ACCEPTED),
                    friendship(userA = "friend-b", userB = caller, status = FriendshipStatusDto.ACCEPTED),
                    friendship(userA = caller, userB = "pending-c", status = FriendshipStatusDto.PENDING),
                ),
            )
            val useCase = SearchQuizzesUseCase(port, friendshipApi)

            useCase.execute(SearchQuizzesQuery(callerId = caller))

            assertThat(friendshipApi.getFriendsCalls).isEqualTo(1)
            assertThat(port.lastCriteria!!.friendIds.toList())
                .containsExactlyInAnyOrder("friend-a", "friend-b")
        }
    }
}
```

- [ ] **Step 2: Run the test to verify it fails**

Run: `./mvnw -q -pl quiz test -Dtest=SearchQuizzesUseCaseTest`
Expected: FAIL — `SearchQuizzesUseCase` unresolved.

- [ ] **Step 3: Implement the use case**

Create `SearchQuizzesUseCase.kt`. It mirrors `GetQuizUseCase`: friend resolution happens in `execute` (a cross-module call returning `ApplicationError`), then a one-step workflow performs the search and emits the event.

```kotlin
package org.plantaludum.base.quiz.application.workflows

import arrow.core.Either
import arrow.core.getOrElse
import org.plantaludum.base.quiz.application.mappers.toDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizzesSearchedEvent
import org.plantaludum.base.quiz.application.port.`in`.SearchQuizzesQuery
import org.plantaludum.base.quiz.application.port.out.FindQuizPort
import org.plantaludum.base.quiz.application.port.out.QuizSearchCriteria
import org.plantaludum.base.user.application.port.`in`.FriendshipApi
import org.plantaludum.base.user.application.port.`in`.FriendshipStatusDto
import org.plantaludum.base.user.application.port.`in`.GetFriendsQuery
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.toApplicationUseCaseEither
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.usecase.Command as UseCaseCommand
import org.plantaludum.common.usecase.Workflow as UseCaseWorkflow
import org.plantaludum.common.usecase.WorkflowContext
import org.plantaludum.common.usecase.WorkflowResult
import org.plantaludum.common.usecase.WorkflowState
import org.plantaludum.common.usecase.toUseCaseEither
import org.plantaludum.common.usecase.useCase
import org.plantaludum.base.quiz.domain.Quiz
import io.liquidsoftware.workflow.WorkflowError as UseCaseError

internal class SearchQuizzesUseCase(
    private val findQuizPort: FindQuizPort,
    private val friendshipApi: FriendshipApi,
) {

    private val useCase = useCase<SearchQuizzesRequest> {
        startWith { request -> Either.Right(SearchQuizzesState(request.criteria)) }
        then(SearchStep("search", findQuizPort))
    }

    suspend fun execute(query: SearchQuizzesQuery): Either<ApplicationError, QuizzesSearchedEvent> {
        val friendIds = resolveFriendIds(query.callerId).getOrElse { return Either.Left(it) }
        val criteria = query.toCriteria(friendIds)
        return useCase.executeProjected(
            SearchQuizzesRequest(criteria),
            projector = { result ->
                result.requireState<SearchResultState>("search").fold(
                    { Either.Left(it) },
                    { state -> Either.Right(QuizzesSearchedEvent(state.page.map { quiz -> quiz.toDtoOut() })) },
                )
            },
        ).toApplicationUseCaseEither(::mapQuizDomainError)
    }

    private suspend fun resolveFriendIds(callerId: String?): Either<ApplicationError, Set<String>> {
        if (callerId == null) return Either.Right(emptySet())
        return friendshipApi.getFriends(GetFriendsQuery(callerId)).map { event ->
            event.friends
                .filter { it.status == FriendshipStatusDto.ACCEPTED }
                .map { if (it.userA == callerId) it.userB else it.userA }
                .toSet()
        }
    }

    private fun SearchQuizzesQuery.toCriteria(friendIds: Set<String>) = QuizSearchCriteria(
        callerId = callerId, friendIds = friendIds, name = name, visibility = visibility,
        type = type, authorId = authorId, taxonId = taxonId, createdAfter = createdAfter,
        createdBefore = createdBefore, sort = sort, direction = direction, page = page,
    )

    private class SearchStep(
        override val id: String,
        private val findQuizPort: FindQuizPort,
    ) : UseCaseWorkflow<SearchQuizzesState, SearchResultState>() {

        override suspend fun executeWorkflow(
            input: SearchQuizzesState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<SearchResultState>> =
            findQuizPort.search(input.criteria)
                .toUseCaseEither()
                .map { page -> WorkflowResult(state = SearchResultState(page), context = context) }
    }
}

private data class SearchQuizzesRequest(
    val criteria: QuizSearchCriteria,
) : UseCaseCommand

private data class SearchQuizzesState(
    val criteria: QuizSearchCriteria,
) : WorkflowState

private data class SearchResultState(
    val page: PagedResult<Quiz>,
) : WorkflowState
```

- [ ] **Step 4: Run the test to verify it passes**

Run: `./mvnw -q -pl quiz test -Dtest=SearchQuizzesUseCaseTest`
Expected: PASS (2 tests).

> If `Either.map` on the `arrow.core.Either.Map` import conflicts, use `arrow.core.flatMap`/`.map` as `GetQuizUseCase` does (it imports `arrow.core.flatMap`). Match that file's imports exactly if the compiler complains.

- [ ] **Step 5: Commit**

```bash
git add quiz/src/main/kotlin/org/plantaludum/base/quiz/application/workflows/SearchQuizzesUseCase.kt \
        quiz/src/test/kotlin/org/plantaludum/base/quiz/application/workflows/SearchQuizzesUseCaseTest.kt
git commit -m "feat(quiz): add SearchQuizzesUseCase with friend-aware scoping"
```

---

### Task 5: Wire the endpoint (interface, delegate, config, controller)

Adds `searchQuizzes` to `QuizApi` and all implementors together (keeping the build green), plus the REST endpoint.

**Files:**
- Modify: `quiz-api/src/main/kotlin/org/plantaludum/base/quiz/application/port/in/QuizApi.kt` (add method to interface)
- Modify: `quiz/src/main/kotlin/org/plantaludum/base/quiz/adapter/out/module/LocalQuizApi.kt`
- Modify: `quiz/src/main/kotlin/org/plantaludum/base/quiz/config/QuizApiConfig.kt`
- Modify: `quiz/src/main/kotlin/org/plantaludum/base/quiz/adapter/in/web/V1QuizPaths.kt`
- Modify: `quiz/src/main/kotlin/org/plantaludum/base/quiz/adapter/in/web/api/v1/QuizController.kt`
- Test: `quiz/src/test/kotlin/org/plantaludum/base/quiz/adapter/in/web/api/v1/QuizSearchControllerTest.kt`

**Interfaces:**
- Consumes: `SearchQuizzesUseCase` (Task 4); `SearchQuizzesQuery`/`QuizzesSearchedEvent`/`QuizSortField` (Task 2); `PageQuery`/`SortDirection`/`PagedResult` (Task 1); `FriendshipApi` bean (`LocalFriendshipApi`, from user module).
- Produces: `GET /api/v1/quizzes/search` returning `PagedResult<QuizDtoOut>`; `QuizApi.searchQuizzes(...)`.

- [ ] **Step 1: Add `searchQuizzes` to the `QuizApi` interface**

In `QuizApi.kt`, add to the `interface QuizApi` block:

```kotlin
suspend fun searchQuizzes(query: SearchQuizzesQuery): Either<ApplicationError, QuizzesSearchedEvent>
```

- [ ] **Step 2: Implement the delegate and the registration**

In `LocalQuizApi.kt`, add (import `SearchQuizzesQuery` from the same package):

```kotlin
override suspend fun searchQuizzes(query: SearchQuizzesQuery) =
    ModuleApiRegistry.require(QuizApi::class).searchQuizzes(query)
```

In `QuizApiConfig.kt`, change `quizApiRegistration` to inject `FriendshipApi` and register the new use case. Add imports:
`import org.plantaludum.base.quiz.application.port.`in`.SearchQuizzesQuery`,
`import org.plantaludum.base.quiz.application.workflows.SearchQuizzesUseCase`,
`import org.plantaludum.base.user.application.port.`in`.FriendshipApi`.

```kotlin
@Bean
internal fun quizApiRegistration(
    findQuizPort: FindQuizPort,
    quizEventPort: QuizEventPort,
    friendshipApi: FriendshipApi,
): ModuleApiRegistration<QuizApi> {
    val getQuizUseCase = GetQuizUseCase(findQuizPort)
    val createQuizUseCase = CreateQuizUseCase(quizEventPort)
    val searchQuizzesUseCase = SearchQuizzesUseCase(findQuizPort, friendshipApi)

    return ModuleApiRegistry.register(QuizApi::class, object : QuizApi {
        override suspend fun getQuizWithId(query: GetQuizWithIdQuery) =
            getQuizUseCase.execute(query)

        override suspend fun createQuiz(command: CreateQuizCommand) =
            createQuizUseCase.execute(command)

        override suspend fun searchQuizzes(query: SearchQuizzesQuery) =
            searchQuizzesUseCase.execute(query)
    })
}
```

> Wiring note: `FriendshipApi` is provided by the user module's `LocalFriendshipApi` bean and is present in the assembled `server` context. The only test that boots this config path is the web test in Step 5 (mock the `QuizApi` bean there, so no real `FriendshipApi` is required).

- [ ] **Step 3: Add the path**

In `V1QuizPaths.kt`, add after `GET_QUIZ`:

```kotlin
// Declared as a literal segment; Spring matches it ahead of the GET_QUIZ "{id}" template.
const val SEARCH_QUIZZES = "$V1/quizzes/search"
```

- [ ] **Step 4: Add the controller endpoint**

In `QuizController.kt`, add imports:
`import org.plantaludum.base.quiz.application.port.`in`.QuizSortField`,
`import org.plantaludum.base.quiz.application.port.`in`.SearchQuizzesQuery`,
`import org.plantaludum.common.application.pagination.PageQuery`,
`import org.plantaludum.common.application.pagination.SortDirection`,
`import org.springframework.web.bind.annotation.RequestParam`,
`import java.time.LocalDateTime`.

Add the handler (anonymous-tolerant: `AuthenticatedUser?` is null when unauthenticated, so `callerId` is null):

```kotlin
@Operation(
    operationId = "searchQuizzes",
    summary = "Search quizzes",
    description = "Filters quizzes by name, visibility, type, author, species and creation date, " +
        "with whitelisted sorting and offset pagination. Results are bounded by visibility: GLOBAL " +
        "to anyone, plus the caller's own quizzes and FRIEND-visible quizzes of the caller's friends.",
)
@ApiResponse(
    responseCode = "200",
    description = "A page of matching quizzes.",
    content = [Content(schema = Schema(implementation = QuizDtoOut::class))],
)
@GetMapping(V1QuizPaths.SEARCH_QUIZZES)
suspend fun search(
    @CurrentUser user: AuthenticatedUser?,
    @Parameter(description = "Case-insensitive substring match on the quiz name.")
    @RequestParam(required = false) name: String?,
    @Parameter(description = "Exact visibility filter (GLOBAL/UNLISTED/FRIEND/PRIVATE); still authz-bounded.")
    @RequestParam(required = false) visibility: String?,
    @Parameter(description = "Quiz type filter (USER_REGISTERED/SYSTEM_GENERATED).")
    @RequestParam(required = false) type: QuizType?,
    @Parameter(description = "Filter by author user id.")
    @RequestParam(required = false) author: String?,
    @Parameter(description = "Only quizzes containing this taxon id.")
    @RequestParam(required = false) taxonId: Long?,
    @Parameter(description = "Only quizzes created at or after this timestamp.")
    @RequestParam(required = false) createdAfter: LocalDateTime?,
    @Parameter(description = "Only quizzes created at or before this timestamp.")
    @RequestParam(required = false) createdBefore: LocalDateTime?,
    @Parameter(description = "Sort field.")
    @RequestParam(required = false, defaultValue = "CREATED_AT") sort: QuizSortField,
    @Parameter(description = "Sort direction.")
    @RequestParam(required = false, defaultValue = "DESC") direction: SortDirection,
    @Parameter(description = "Zero-based page index.")
    @RequestParam(required = false, defaultValue = "0") page: Int,
    @Parameter(description = "Page size (clamped to 100).")
    @RequestParam(required = false, defaultValue = "20") size: Int,
): ResponseEntity<*> =
    quizApi.searchQuizzes(
        SearchQuizzesQuery(
            callerId = user?.id, name = name, visibility = visibility, type = type,
            authorId = author, taxonId = taxonId, createdAfter = createdAfter,
            createdBefore = createdBefore, sort = sort, direction = direction,
            page = PageQuery(page = page, size = size),
        ),
    ).fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.result) })
```

- [ ] **Step 5: Write and run the web slice test**

Create `QuizSearchControllerTest.kt`. Mock the `QuizApi` bean so the config path (and `FriendshipApi`) is not exercised. Follow whatever web-test harness the repo already uses for controllers; if none exists, a `@WebMvcTest(QuizController::class)` with a `@MockkBean`/`@MockBean QuizApi` asserting the query mapping and 200 envelope is sufficient:

```kotlin
package org.plantaludum.base.quiz.adapter.`in`.web.api.v1

import arrow.core.right
import assertk.assertThat
import assertk.assertions.isEqualTo
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.quiz.application.port.`in`.QuizApi
import org.plantaludum.base.quiz.application.port.`in`.QuizSortField
import org.plantaludum.base.quiz.application.port.`in`.QuizzesSearchedEvent
import org.plantaludum.base.quiz.application.port.`in`.SearchQuizzesQuery
import org.plantaludum.common.application.pagination.PagedResult

class QuizSearchControllerTest {

    @Test
    fun `search maps request params into the query and returns the paged envelope`() {
        runBlocking {
            var captured: SearchQuizzesQuery? = null
            val api = object : StubQuizApi() {
                override suspend fun searchQuizzes(query: SearchQuizzesQuery) =
                    QuizzesSearchedEvent(PagedResult(emptyList(), 0, 20, 0L))
                        .right<org.plantaludum.common.application.error.ApplicationError, QuizzesSearchedEvent>()
                        .also { captured = query }
            }
            val controller = QuizController(api)

            controller.search(
                user = null, name = "flore", visibility = "GLOBAL", type = null, author = null,
                taxonId = 42L, createdAfter = null, createdBefore = null,
                sort = QuizSortField.NAME, direction = org.plantaludum.common.application.pagination.SortDirection.ASC,
                page = 1, size = 500,
            )

            assertThat(captured!!.callerId).isEqualTo(null)
            assertThat(captured!!.name).isEqualTo("flore")
            assertThat(captured!!.taxonId).isEqualTo(42L)
            assertThat(captured!!.page.safeSize).isEqualTo(100) // clamped
            assertThat(captured!!.page.safePage).isEqualTo(1)
        }
    }
}
```

Add a `StubQuizApi` base in the test file implementing `QuizApi` with `TODO()` for `getQuizWithId`/`createQuiz` so only `searchQuizzes` is overridden. (If the repo already has a controller test harness/pattern, use it instead of this direct-call style.)

Run: `./mvnw -q -pl quiz test -Dtest=QuizSearchControllerTest`
Expected: PASS.

- [ ] **Step 6: Full module build**

Run: `./mvnw -q -pl quiz-api,quiz test`
Expected: PASS — including `DependencyRuleTests` (quiz-api still Spring-free) and all adapter/use-case/controller tests.

- [ ] **Step 7: Commit**

```bash
git add quiz-api/src/main/kotlin/org/plantaludum/base/quiz/application/port/in/QuizApi.kt \
        quiz/src/main/kotlin/org/plantaludum/base/quiz/adapter/out/module/LocalQuizApi.kt \
        quiz/src/main/kotlin/org/plantaludum/base/quiz/config/QuizApiConfig.kt \
        quiz/src/main/kotlin/org/plantaludum/base/quiz/adapter/in/web/V1QuizPaths.kt \
        quiz/src/main/kotlin/org/plantaludum/base/quiz/adapter/in/web/api/v1/QuizController.kt \
        quiz/src/test/kotlin/org/plantaludum/base/quiz/adapter/in/web/api/v1/QuizSearchControllerTest.kt
git commit -m "feat(quiz): expose GET /v1/quizzes/search endpoint"
```

---

## Notes for the implementer

- **Maven wrapper:** if `./mvnw` is absent, use `mvn`. The repo builds per-module with `-pl`. Testcontainers needs a running Docker daemon for the adapter test.
- **The authorization group is the crux.** The two adapter tests "anonymous sees only GLOBAL" and "own + friends" are the guard against a data leak — do not weaken them. If `Criteria` grouping misbehaves, fix the query, not the tests.
- **Spring Data Relational `Criteria` verification:** the exact fluent form for the nested OR/AND group (`.or(Criteria)`, `.and(String).in(...)`) is validated by the tests. If the generated SQL flattens the FRIEND `AND` into the top-level `OR`, wrap each branch explicitly as its own `Criteria` before combining.
- **`LocalDateTime` request params** bind from ISO-8601 strings by default; no extra config expected. If binding fails, add `@DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)`.

## Self-review

- **Spec coverage:** shared pagination (Task 1) ✓; library decision = none, native Criteria (Task 3) ✓; API contract incl. `PagedResult<QuizDtoOut>` (Tasks 2, 5) ✓; all filters name/visibility/type/author/taxonId/createdAt (Task 3 `buildCriteria`) ✓; authz GLOBAL+own+FRIEND via `FriendshipApi.getFriends` (Tasks 3, 4) ✓; taxon pre-query with no-match short-circuit (Task 3) ✓; offset pagination + total count + `totalPages` (Tasks 1, 3) ✓; whitelisted sort + secondary `id` for stable pages (Task 3) ✓; DB indexes (Task 3) ✓; endpoint `GET /v1/quizzes/search` (Task 5) ✓; tests at adapter/use-case/controller layers ✓; `DependencyRuleTests` check (Tasks 2, 5 Step 6) ✓.
- **Placeholder scan:** no TBD/"handle appropriately"; every code step is concrete. The two "if the repo already has a harness" notes are fallbacks, not gaps — the direct-call test is complete and runnable on its own.
- **Type consistency:** `SearchQuizzesQuery`, `QuizSearchCriteria`, `QuizzesSearchedEvent`, `PagedResult<T>`, `QuizSortField`, `SortDirection`, `PageQuery`, `FindQuizPort.search`, `SearchQuizzesUseCase.execute` names/signatures match across Tasks 2–5.
