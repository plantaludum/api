package org.plantaludum.base.quiz.adapter.out.persistence

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.hasSize
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotNull
import assertk.assertions.isTrue
import kotlinx.coroutines.runBlocking
import liquibase.Contexts
import liquibase.Liquibase
import liquibase.database.DatabaseFactory
import liquibase.database.jvm.JdbcConnection
import liquibase.resource.ClassLoaderResourceAccessor
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.plantaludum.base.quiz.application.port.`in`.QuizCreatedEvent
import org.plantaludum.base.quiz.application.port.`in`.QuizDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizSortField
import org.plantaludum.base.quiz.application.port.`in`.QuizSpeciesDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizType
import org.plantaludum.base.quiz.application.port.out.QuizSearchCriteria
import org.plantaludum.base.quiz.domain.EditorialQuiz
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.application.pagination.SortDirection
import org.plantaludum.common.workflow.WorkflowValidationError
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.jdbc.core.JdbcAggregateOperations
import org.springframework.data.jdbc.repository.config.EnableJdbcRepositories
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.sql.DriverManager
import java.time.LocalDateTime
import java.util.UUID

// Boots a minimal local context instead of QuizModuleConfig (in the config package) so this
// adapter-package test doesn't cross the "adapter must not depend on config" ArchUnit boundary.
@Configuration
@EnableAutoConfiguration
@EnableJdbcRepositories(basePackages = ["org.plantaludum.base.quiz.adapter.out.persistence"])
internal class TestPersistenceConfig {
  @Bean
  fun quizPersistenceAdapter(
    quizRepository: QuizRepository,
    jdbcAggregateOperations: JdbcAggregateOperations,
    namedParameterJdbcTemplate: NamedParameterJdbcTemplate,
  ): QuizPersistenceAdapter =
    QuizPersistenceAdapter(quizRepository, jdbcAggregateOperations, namedParameterJdbcTemplate)
}

@Testcontainers
@SpringBootTest(classes = [TestPersistenceConfig::class])
class QuizPersistenceAdapterArrowContractTest {

  companion object {
    @Container
    @JvmStatic
    val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:17-alpine")

    @DynamicPropertySource
    @JvmStatic
    fun registerProperties(registry: DynamicPropertyRegistry) {
      registry.add("spring.datasource.url", postgres::getJdbcUrl)
      registry.add("spring.datasource.username", postgres::getUsername)
      registry.add("spring.datasource.password", postgres::getPassword)
    }

    // Migrations run at build time via the liquibase-maven-plugin, not at Spring startup, so
    // apply the quiz changelog directly against the container before the context boots.
    @JvmStatic
    @BeforeAll
    fun runMigrations() {
      DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
        val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
        Liquibase("db/changelog/quiz/db.changelog-quiz.yaml", ClassLoaderResourceAccessor(), database)
          .update(Contexts())
      }
    }
  }

  @Autowired
  private lateinit var quizPersistenceAdapter: QuizPersistenceAdapter

  @Autowired
  private lateinit var namedParameterJdbcTemplate: NamedParameterJdbcTemplate

  // The search tests assert on exact counts/lists, so each test needs a clean table — this suite
  // shares one Testcontainers Postgres instance across all test methods, with no isolation.
  @BeforeEach
  fun cleanQuizTable() {
    namedParameterJdbcTemplate.jdbcTemplate.execute("DELETE FROM quiz")
  }

  private fun quizDtoOutFixture(id: String) = QuizDtoOut(
    id = id,
    name = "Flore des prés",
    type = QuizType.USER_REGISTERED,
    visibility = "GLOBAL",
    author = "user-abc12345",
    assignedTo = null,
    species = listOf(
      QuizSpeciesDtoOut(taxonId = 3170048L, observationIds = listOf(101L, 102L)),
      QuizSpeciesDtoOut(taxonId = 5L, observationIds = emptyList()),
      QuizSpeciesDtoOut(taxonId = 6L, observationIds = emptyList()),
      QuizSpeciesDtoOut(taxonId = 7L, observationIds = emptyList()),
    ),
    createdAt = LocalDateTime.now(),
    updatedAt = LocalDateTime.now(),
  )

  @Test
  fun `handle create persists the quiz with its nested species and observations, then finds it by id`() {
    runBlocking {
      val quizId = UUID.randomUUID().toString()
      val created = quizPersistenceAdapter.handle(QuizCreatedEvent(quizDtoOutFixture(quizId)))
      assertThat(created.isRight()).isTrue()

      val byId = quizPersistenceAdapter.findById(quizId)
      assertThat(byId.isRight()).isTrue()
      val quiz = (byId as Either.Right).value
      assertThat(quiz).isNotNull()
      assertThat(quiz!!.id.value).isEqualTo(quizId)
      assertThat(quiz.species.size).isEqualTo(4)

      val pinned = quiz.species.first { it.taxonId.value == 3170048L }
      assertThat(pinned.observations.map { it.value }.toSet()).isEqualTo(setOf(101L, 102L))
    }
  }

  @Test
  fun `an EDITORIAL quiz is rehydrated as EditorialQuiz`() {
    runBlocking {
      val id = persist(
        name = "Les fleurs des prés", visibility = "GLOBAL", author = "editorial-author",
        type = QuizType.EDITORIAL,
      )

      val quiz = requireNotNull((quizPersistenceAdapter.findById(id) as Either.Right).value)
      assertThat(quiz.name.value).isEqualTo("Les fleurs des prés")
      assertThat(quiz as Any).isInstanceOf(EditorialQuiz::class)
    }
  }

  @Test
  fun `an EDITORIAL quiz stored with a non-GLOBAL visibility is rejected by rehydration`() {
    runBlocking {
      // The DTO is persisted as-is (no domain validation on the write path), which is exactly the
      // corruption this invariant guards against. No raw SQL needed to plant it.
      val id = persist(
        name = "Corrupted editorial", visibility = "PRIVATE", author = "editorial-author",
        type = QuizType.EDITORIAL,
      )

      val byId = quizPersistenceAdapter.findById(id)
      assertThat(byId.isLeft()).isTrue()
      val error: Any = requireNotNull(byId.leftOrNull())
      assertThat(error).isInstanceOf(WorkflowValidationError::class)
    }
  }

  @Test
  fun `findById returns null for an unknown id`() {
    runBlocking {
      val result = quizPersistenceAdapter.findById(UUID.randomUUID().toString())
      assertThat(result.isRight()).isTrue()
      assertThat((result as Either.Right).value).isEqualTo(null)
    }
  }

  private fun persist(
    name: String,
    visibility: String,
    author: String?,
    // A quiz must cover at least MIN_SPECIES (4) species (see Quiz.kt); default covers that floor.
    taxonIds: List<Long> = listOf(1L, 2L, 3L, 4L),
    id: String = UUID.randomUUID().toString(),
    createdAt: LocalDateTime = LocalDateTime.now(),
    type: QuizType = QuizType.USER_REGISTERED,
    assignedTo: String? = null,
  ): String {
    runBlocking {
      quizPersistenceAdapter.handle(
        QuizCreatedEvent(
          QuizDtoOut(
            id = id, name = name, type = type,
            visibility = visibility, author = author, assignedTo = assignedTo,
            species = taxonIds.map { QuizSpeciesDtoOut(taxonId = it, observationIds = emptyList()) },
            createdAt = createdAt, updatedAt = createdAt,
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
      persist(name = "Flore des Alpes", visibility = "GLOBAL", author = "author-a")
      persist(name = "Oiseaux", visibility = "GLOBAL", author = "author-a")

      val result = (quizPersistenceAdapter.search(criteria(name = "flore")) as Either.Right).value
      assertThat(result.items.map { it.name.value }).containsExactly("Flore des Alpes")
    }
  }

  @Test
  fun `search matches every word of the term as a prefix`() {
    runBlocking {
      persist(name = "Les fleurs des prés", visibility = "GLOBAL", author = "author-a")
      persist(name = "Fleurs du jardin", visibility = "GLOBAL", author = "author-a")

      // User acceptance criterion: two words across the title, out of order, both prefixes.
      val combined = (quizPersistenceAdapter.search(criteria(name = "pres fleur")) as Either.Right).value
      assertThat(combined.items.map { it.name.value }).containsExactly("Les fleurs des prés")
      assertThat(combined.totalElements).isEqualTo(1L)

      val single = (quizPersistenceAdapter.search(criteria(name = "pres")) as Either.Right).value
      assertThat(single.items.map { it.name.value }).containsExactly("Les fleurs des prés")
    }
  }

  @Test
  fun `search requires every word of the term`() {
    runBlocking {
      persist(name = "Les fleurs des prés", visibility = "GLOBAL", author = "author-a")
      persist(name = "Fleurs du jardin", visibility = "GLOBAL", author = "author-a") // fleur, no pres
      persist(name = "Prés sauvages", visibility = "GLOBAL", author = "author-a") // pres, no fleur

      val result = (quizPersistenceAdapter.search(criteria(name = "pres fleur")) as Either.Right).value
      assertThat(result.items.map { it.name.value }).containsExactly("Les fleurs des prés")
    }
  }

  @Test
  fun `search matches word prefixes including short words`() {
    runBlocking {
      persist(name = "Les fleurs des prés", visibility = "GLOBAL", author = "author-a")
      persist(name = "Oiseaux", visibility = "GLOBAL", author = "author-a")

      // "fleur" -> "fleurs", "de" -> "des": both are prefixes, not whole words.
      val fleur = (quizPersistenceAdapter.search(criteria(name = "fleur")) as Either.Right).value
      assertThat(fleur.items.map { it.name.value }).containsExactly("Les fleurs des prés")

      val de = (quizPersistenceAdapter.search(criteria(name = "de")) as Either.Right).value
      assertThat(de.items.map { it.name.value }).containsExactly("Les fleurs des prés")
    }
  }

  @Test
  fun `search ignores accents and case in the name filter`() {
    runBlocking {
      persist(name = "Espèces du jardin", visibility = "GLOBAL", author = "author-a")
      persist(name = "Flore des prés", visibility = "GLOBAL", author = "author-a")
      persist(name = "Oiseaux des champs", visibility = "GLOBAL", author = "author-a")

      val unaccented = (quizPersistenceAdapter.search(criteria(name = "espece")) as Either.Right).value
      assertThat(unaccented.items.map { it.name.value }).containsExactly("Espèces du jardin")

      val upperUnaccented = (quizPersistenceAdapter.search(criteria(name = "ESPECES")) as Either.Right).value
      assertThat(upperUnaccented.items.map { it.name.value }).containsExactly("Espèces du jardin")

      val accented = (quizPersistenceAdapter.search(criteria(name = "espèce")) as Either.Right).value
      assertThat(accented.items.map { it.name.value }).containsExactly("Espèces du jardin")

      val pres = (quizPersistenceAdapter.search(criteria(name = "pres")) as Either.Right).value
      assertThat(pres.items.map { it.name.value }).containsExactly("Flore des prés")
    }
  }

  @Test
  fun `search treats punctuation and wildcards as inert`() {
    runBlocking {
      persist(name = "100% fleurs", visibility = "GLOBAL", author = "author-a")
      persist(name = "100 fleurs", visibility = "GLOBAL", author = "author-a")

      // Both the plain and the punctuated term tokenize to "100" + "fleur", so both titles match.
      val plain = (quizPersistenceAdapter.search(criteria(name = "100 fleurs")) as Either.Right).value
      assertThat(plain.items.map { it.name.value })
        .containsExactlyInAnyOrder("100% fleurs", "100 fleurs")

      val punctuated = (quizPersistenceAdapter.search(criteria(name = "100% fleurs")) as Either.Right).value
      assertThat(punctuated.items.map { it.name.value })
        .containsExactlyInAnyOrder("100% fleurs", "100 fleurs")

      // No alphanumeric token at all: documented empty page, never a SQL error.
      val inert = (quizPersistenceAdapter.search(criteria(name = "%_!")) as Either.Right).value
      assertThat(inert.items).isEmpty()
      assertThat(inert.totalElements).isEqualTo(0L)
    }
  }

  @Test
  fun `search orders by relevance then recency then id`() {
    runBlocking {
      val now = LocalDateTime.now()
      persist(
        name = "fleur fleur fleur", visibility = "GLOBAL", author = "author-a",
        id = "aaaaaaaa-0000-0000-0000-000000000001", createdAt = now.minusDays(10),
      ) // densest, oldest: relevance still wins
      persist(
        name = "fleur du jardin", visibility = "GLOBAL", author = "author-a",
        id = "bbbbbbbb-0000-0000-0000-000000000002", createdAt = now.minusDays(1),
      )
      persist(
        name = "fleur alpha", visibility = "GLOBAL", author = "author-a",
        id = "cccccccc-0000-0000-0000-000000000003", createdAt = now.minusDays(3),
      )
      persist(
        name = "fleur beta", visibility = "GLOBAL", author = "author-a",
        id = "dddddddd-0000-0000-0000-000000000004", createdAt = now.minusDays(2),
      )
      // Same rank and same created_at: the id breaks the tie ascending.
      persist(
        name = "fleur gamma", visibility = "GLOBAL", author = "author-a",
        id = "00000000-0000-0000-0000-000000000002", createdAt = now.minusDays(5),
      )
      persist(
        name = "fleur delta", visibility = "GLOBAL", author = "author-a",
        id = "00000000-0000-0000-0000-000000000001", createdAt = now.minusDays(5),
      )

      val result = (quizPersistenceAdapter.search(criteria(name = "fleur")) as Either.Right).value
      assertThat(result.items.map { it.name.value }).containsExactly(
        "fleur fleur fleur",
        "fleur du jardin",
        "fleur beta",
        "fleur alpha",
        "fleur delta",
        "fleur gamma",
      )
      assertThat(result.totalElements).isEqualTo(6L)
    }
  }

  @Test
  fun `search paginates stably on the relevance order`() {
    runBlocking {
      val now = LocalDateTime.now()
      listOf("fleur un", "fleur deux", "fleur trois", "fleur quatre", "fleur cinq").forEachIndexed { index, name ->
        persist(name = name, visibility = "GLOBAL", author = "author-a", createdAt = now.minusMinutes(index.toLong()))
      }

      val page0 = (quizPersistenceAdapter.search(
        criteria(name = "fleur", page = PageQuery(page = 0, size = 2)),
      ) as Either.Right).value
      val page1 = (quizPersistenceAdapter.search(
        criteria(name = "fleur", page = PageQuery(page = 1, size = 2)),
      ) as Either.Right).value
      val page2 = (quizPersistenceAdapter.search(
        criteria(name = "fleur", page = PageQuery(page = 2, size = 2)),
      ) as Either.Right).value

      assertThat(page0.totalElements).isEqualTo(5L)
      assertThat(page0.totalPages).isEqualTo(3)
      val names = (page0.items + page1.items + page2.items).map { it.name.value }
      assertThat(names).hasSize(5)
      assertThat(names.toSet()).hasSize(5) // no duplicate and no loss across pages
    }
  }

  @Test
  fun `name search keeps the visibility guard`() {
    runBlocking {
      val caller = "caller-1"
      val friend = "friend-1"
      persist(name = "fleur public", visibility = "GLOBAL", author = "author-a")
      persist(name = "fleur prive", visibility = "PRIVATE", author = caller)
      persist(name = "fleur ami", visibility = "FRIEND", author = friend)
      persist(name = "fleur etranger", visibility = "PRIVATE", author = "stranger")

      val anonymous = (quizPersistenceAdapter.search(criteria(name = "fleur")) as Either.Right).value
      assertThat(anonymous.items.map { it.name.value }).containsExactly("fleur public")
      assertThat(anonymous.totalElements).isEqualTo(1L)

      val connected = (quizPersistenceAdapter.search(
        criteria(callerId = caller, friendIds = setOf(friend), name = "fleur"),
      ) as Either.Right).value
      assertThat(connected.items.map { it.name.value }.toSet())
        .isEqualTo(setOf("fleur public", "fleur prive", "fleur ami"))
      assertThat(connected.totalElements).isEqualTo(3L)
    }
  }

  @Test
  fun `name search combines with the taxon filter`() {
    runBlocking {
      persist(name = "fleur rose", visibility = "GLOBAL", author = "author-a", taxonIds = listOf(42L, 7L, 100L, 101L))
      persist(name = "fleur tulipe", visibility = "GLOBAL", author = "author-a", taxonIds = listOf(7L, 102L, 103L, 104L))

      val result = (quizPersistenceAdapter.search(
        criteria(name = "fleur", taxonId = 42L),
      ) as Either.Right).value
      assertThat(result.items.map { it.name.value }).containsExactly("fleur rose")
      assertThat(result.totalElements).isEqualTo(1L)
    }
  }

  @Test
  fun `migrations install unaccent and the generated full-text column`() {
    val extensions = namedParameterJdbcTemplate.jdbcTemplate.queryForList(
      "SELECT extname FROM pg_extension WHERE extname IN ('pg_trgm', 'unaccent') ORDER BY extname",
      String::class.java,
    )
    assertThat(extensions).containsExactly("unaccent") // pg_trgm left the changelog

    val functionVolatility = namedParameterJdbcTemplate.jdbcTemplate.queryForList(
      "SELECT provolatile FROM pg_proc WHERE proname = 'plantaludum_unaccent'",
      String::class.java,
    )
    assertThat(functionVolatility).containsExactly("i") // IMMUTABLE, required by the generated column

    val generated = namedParameterJdbcTemplate.jdbcTemplate.queryForList(
      "SELECT is_generated FROM information_schema.columns " +
        "WHERE table_name = 'quiz' AND column_name = 'name_search'",
      String::class.java,
    )
    assertThat(generated).containsExactly("ALWAYS")

    val indexDefs = namedParameterJdbcTemplate.jdbcTemplate.queryForList(
      "SELECT indexdef FROM pg_indexes WHERE tablename = 'quiz' AND indexname = 'idx_quiz_name_search'",
      String::class.java,
    )
    assertThat(indexDefs).hasSize(1)
    val indexDef = requireNotNull(indexDefs.first()).lowercase()
    assertThat(indexDef.contains("using gin")).isTrue()
    assertThat(indexDef.contains("name_search")).isTrue()

    val trigramIndex = namedParameterJdbcTemplate.jdbcTemplate.queryForObject(
      "SELECT count(*) FROM pg_indexes WHERE indexname = 'idx_quiz_name_trgm'",
      Long::class.java,
    )
    assertThat(trigramIndex).isEqualTo(0L)
  }

  @Test
  fun `search filters by taxonId via the species pre-query and short-circuits on no match`() {
    runBlocking {
      persist(name = "Has rose", visibility = "GLOBAL", author = "author-a", taxonIds = listOf(42L, 7L, 100L, 101L))
      persist(name = "No rose", visibility = "GLOBAL", author = "author-a", taxonIds = listOf(7L, 102L, 103L, 104L))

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
      persist(name = "B quiz", visibility = "GLOBAL", author = "author-a")
      persist(name = "A quiz", visibility = "GLOBAL", author = "author-a")
      persist(name = "C quiz", visibility = "GLOBAL", author = "author-a")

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
}
