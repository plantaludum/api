package org.plantaludum.base.quiz.adapter.out.persistence

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.hasSize
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotNull
import assertk.assertions.isTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import org.plantaludum.base.quiz.application.port.out.QuizTaxonsObservationsEnrichmentOutboxPort
import org.plantaludum.base.quiz.adapter.out.persistence.ranking.CompletedGamesPopularity
import org.plantaludum.base.quiz.adapter.out.persistence.ranking.QuizPopularityMetric
import org.plantaludum.base.quiz.domain.EditorialQuiz
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.application.pagination.SortDirection
import org.plantaludum.common.workflow.WorkflowValidationError
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.ApplicationContext
import org.springframework.data.jdbc.core.JdbcAggregateOperations
import org.springframework.data.jdbc.repository.config.EnableJdbcRepositories
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.PlatformTransactionManager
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
  fun quizTaxonsObservationsEnrichmentOutbox(jdbc: NamedParameterJdbcTemplate): QuizTaxonsObservationsEnrichmentOutboxPort =
      QuizTaxonsObservationsEnrichmentOutboxAdapter(jdbc)

  @Bean
  fun quizPersistenceAdapter(
    quizRepository: QuizRepository,
    jdbcAggregateOperations: JdbcAggregateOperations,
    namedParameterJdbcTemplate: NamedParameterJdbcTemplate,
    transactionManager: PlatformTransactionManager,
  ): QuizPersistenceAdapter =
    QuizPersistenceAdapter(
      quizRepository,
      jdbcAggregateOperations,
      namedParameterJdbcTemplate,
      CompletedGamesPopularity(),
      transactionManager,
    )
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

  @Autowired
  private lateinit var quizRepository: QuizRepository

  @Autowired
  private lateinit var jdbcAggregateOperations: JdbcAggregateOperations

  @Autowired
  private lateinit var transactionManager: PlatformTransactionManager

  @Autowired
  private lateinit var applicationContext: ApplicationContext

  // The search tests assert on exact counts/lists, so each test needs clean tables — this suite
  // shares one Testcontainers Postgres instance across all test methods, with no isolation.
  @BeforeEach
  fun cleanQuizTable() {
    // quiz_game has no FK to quiz, so it would otherwise leak between tests.
    namedParameterJdbcTemplate.jdbcTemplate.execute("DELETE FROM quiz_game")
    namedParameterJdbcTemplate.jdbcTemplate.execute("DELETE FROM quiz_like")
    namedParameterJdbcTemplate.jdbcTemplate.execute("DELETE FROM quiz_taxons_observations_enrichment_outbox")
    namedParameterJdbcTemplate.jdbcTemplate.execute("DELETE FROM quiz")
  }

  private fun insertGame(quizId: String, status: String, userId: String = "player-1") {
    val now = LocalDateTime.now()
    namedParameterJdbcTemplate.update(
      "INSERT INTO quiz_game (id, user_id, quiz_id, status, level, plant_count, photos_per_question, names, " +
        "question_count, right_answer_count, duration_seconds, started_at, finished_at) " +
        "VALUES (:id, :userId, :quizId, :status, 'DISCOVERY', 4, 3, 'BOTH', 8, 8, 60, :startedAt, :finishedAt)",
      mapOf(
        "id" to UUID.randomUUID().toString(),
        "userId" to userId,
        "quizId" to quizId,
        "status" to status,
        "startedAt" to now,
        "finishedAt" to now,
      ),
    )
  }

  private fun persistWithSpecies(name: String, species: List<QuizSpeciesDtoOut>, id: String = UUID.randomUUID().toString()): String {
    runBlocking {
      quizPersistenceAdapter.handle(
        QuizCreatedEvent(
          QuizDtoOut(
            id = id, name = name, type = QuizType.USER_REGISTERED,
            visibility = "GLOBAL", author = "author-a", assignedTo = null,
            species = species, createdAt = LocalDateTime.now(), updatedAt = LocalDateTime.now(),
          ),
        ),
      )
    }
    return id
  }

  private fun quizDtoOutFixture(id: String) = QuizDtoOut(
    id = id,
    name = "Flore des prés",
    type = QuizType.USER_REGISTERED,
    visibility = "GLOBAL",
    author = "user-abc12345",
    assignedTo = null,
    species = listOf(
      QuizSpeciesDtoOut(taxonId = "3170048", observationIds = listOf(101L, 102L)),
      QuizSpeciesDtoOut(taxonId = "5", observationIds = emptyList()),
      QuizSpeciesDtoOut(taxonId = "6", observationIds = emptyList()),
      QuizSpeciesDtoOut(taxonId = "7", observationIds = emptyList()),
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

      val pinned = quiz.species.first { it.taxonId.value == "3170048" }
      assertThat(pinned.observations.map { it.value }.toSet()).isEqualTo(setOf(101L, 102L))
    }
  }

  @Test
  fun `create records only the distinct selected keys in the committed outbox`() = runBlocking {
    val id = UUID.randomUUID().toString()
    val quiz = quizDtoOutFixture(id)
    val repeated = quiz.species.last().copy(observationIds = listOf(401L))
    val outcome = quizPersistenceAdapter.handle(QuizCreatedEvent(quiz.copy(species = quiz.species + repeated)))

    assertThat(outcome.isRight()).isTrue()
    val keys = namedParameterJdbcTemplate.queryForList(
        "SELECT unnest(taxon_ids) FROM quiz_taxons_observations_enrichment_outbox WHERE quiz_id = :id",
        mapOf("id" to id),
        String::class.java,
    )
    assertThat(keys).containsExactlyInAnyOrder("3170048", "5", "6", "7")
  }

  @Test
  fun `an outbox failure during commit rolls back the aggregate and the outbox`() = runBlocking {
    val jdbc = namedParameterJdbcTemplate.jdbcTemplate
    val id = UUID.randomUUID().toString()
    jdbc.execute(
        """
        CREATE FUNCTION reject_enrichment_commit() RETURNS trigger LANGUAGE plpgsql
        AS ${'$'}${'$'} BEGIN RAISE EXCEPTION 'fixture commit failure' USING ERRCODE = '23514'; END; ${'$'}${'$'}
        """.trimIndent(),
    )
    jdbc.execute(
        """
        CREATE CONSTRAINT TRIGGER reject_enrichment_commit AFTER INSERT ON quiz_taxons_observations_enrichment_outbox
        DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION reject_enrichment_commit()
        """.trimIndent(),
    )
    try {
      val outcome = quizPersistenceAdapter.handle(QuizCreatedEvent(quizDtoOutFixture(id)))
      assertThat(outcome.isRight()).isFalse()
      assertThat(jdbc.queryForObject("SELECT count(*) FROM quiz WHERE id = ?", Long::class.java, id))
          .isEqualTo(0L)
      assertThat(jdbc.queryForObject("SELECT count(*) FROM quiz_species WHERE quiz_id = ?", Long::class.java, id))
          .isEqualTo(0L)
      assertThat(jdbc.queryForObject("SELECT count(*) FROM quiz_taxons_observations_enrichment_outbox WHERE quiz_id = ?", Long::class.java, id))
          .isEqualTo(0L)
    } finally {
      jdbc.execute("DROP TRIGGER reject_enrichment_commit ON quiz_taxons_observations_enrichment_outbox")
      jdbc.execute("DROP FUNCTION reject_enrichment_commit()")
    }
  }

  @Test
  fun `another connection cannot see the aggregate or outbox before create commits`() = runBlocking {
    val jdbc = namedParameterJdbcTemplate.jdbcTemplate
    val id = UUID.randomUUID().toString()
    jdbc.execute(
        """
        CREATE FUNCTION defer_enrichment_commit() RETURNS trigger LANGUAGE plpgsql
        AS ${'$'}${'$'} BEGIN PERFORM pg_advisory_xact_lock(661001); RETURN NEW; END; ${'$'}${'$'}
        """.trimIndent(),
    )
    jdbc.execute(
        """
        CREATE CONSTRAINT TRIGGER defer_enrichment_commit AFTER INSERT ON quiz_taxons_observations_enrichment_outbox
        DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION defer_enrichment_commit()
        """.trimIndent(),
    )
    try {
      DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { blocker ->
        blocker.autoCommit = false
        blocker.createStatement().use { it.execute("SELECT pg_advisory_xact_lock(661001)") }
        val outcome = async { quizPersistenceAdapter.handle(QuizCreatedEvent(quizDtoOutFixture(id))) }
        try {
          withTimeout(5_000) {
            while (jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM pg_locks WHERE locktype = 'advisory' AND objid = 661001 AND NOT granted)",
                Boolean::class.java,
            ) != true) {
              assertThat(outcome.isCompleted).isFalse()
              delay(10)
            }
          }
          assertThat(jdbc.queryForObject("SELECT count(*) FROM quiz WHERE id = ?", Long::class.java, id))
              .isEqualTo(0L)
          assertThat(jdbc.queryForObject("SELECT count(*) FROM quiz_taxons_observations_enrichment_outbox WHERE quiz_id = ?", Long::class.java, id))
              .isEqualTo(0L)
        } finally {
          blocker.rollback()
        }
        assertThat(outcome.await().isRight()).isTrue()
        assertThat(jdbc.queryForObject("SELECT count(*) FROM quiz_taxons_observations_enrichment_outbox WHERE quiz_id = ?", Long::class.java, id))
            .isEqualTo(1L)
      }
    } finally {
      jdbc.execute("DROP TRIGGER defer_enrichment_commit ON quiz_taxons_observations_enrichment_outbox")
      jdbc.execute("DROP FUNCTION defer_enrichment_commit()")
    }
  }

  @Test
  fun `outbox skips a row locked by another session and fences an expired lease`() = runBlocking {
    val registered = applicationContext.getBeansOfType(QuizTaxonsObservationsEnrichmentOutboxPort::class.java).values
    assertThat(registered).hasSize(1)
    val outbox = registered.single()
    val jdbc = namedParameterJdbcTemplate.jdbcTemplate
    val first = persist("First", "GLOBAL", "author")
    val second = persist("Second", "GLOBAL", "author")

    val old = DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { other ->
      other.autoCommit = false
      other.prepareStatement("SELECT FROM quiz_taxons_observations_enrichment_outbox WHERE quiz_id = ? FOR UPDATE").use {
        it.setString(1, first)
        it.execute()
      }
      val lease = requireNotNull(outbox.claim())
      assertThat(lease.quizId).isEqualTo(second)
      other.rollback()
      lease
    }

    jdbc.update("UPDATE quiz_taxons_observations_enrichment_outbox SET lease_until = clock_timestamp() - interval '1 second' WHERE quiz_id = ?", second)
    jdbc.update("UPDATE quiz_taxons_observations_enrichment_outbox SET next_attempt_at = clock_timestamp() + interval '1 minute' WHERE quiz_id = ?", first)
    val replacement = requireNotNull(outbox.claim())
    assertThat(replacement.quizId).isEqualTo(second)
    assertThat(old.token == replacement.token).isFalse()
    assertThat(outbox.acknowledge(old)).isFalse()
    assertThat(outbox.renew(old)).isFalse()
    assertThat(outbox.retry(old)).isEqualTo(null)
    outbox.release(old)
    assertThat(outbox.renew(replacement)).isTrue()
    assertThat(outbox.acknowledge(replacement)).isTrue()
    assertThat(outbox.claim()).isEqualTo(null)
  }

  @Test
  fun `outbox advances the durable retry schedule from five seconds to five minutes`() = runBlocking {
    val registered = applicationContext.getBeansOfType(QuizTaxonsObservationsEnrichmentOutboxPort::class.java).values
    assertThat(registered).hasSize(1)
    val outbox = registered.single()
    val jdbc = namedParameterJdbcTemplate.jdbcTemplate
    val quiz = persist("Waiting", "GLOBAL", "author")

    listOf(5, 10, 20, 40, 80, 160, 300, 300).forEachIndexed { index, seconds ->
      val lease = requireNotNull(outbox.claim())
      assertThat(outbox.retry(lease)).isEqualTo(index + 1)
      val storedDelay = jdbc.queryForObject(
          "SELECT ceil(extract(epoch FROM next_attempt_at - clock_timestamp()))::integer FROM quiz_taxons_observations_enrichment_outbox WHERE quiz_id = ?",
          Int::class.java,
          quiz,
      )
      assertThat(storedDelay).isEqualTo(seconds)
      assertThat(outbox.claim()).isEqualTo(null)
      jdbc.update("UPDATE quiz_taxons_observations_enrichment_outbox SET next_attempt_at = clock_timestamp() WHERE quiz_id = ?", quiz)
    }
  }

  @Test
  fun `outbox cannot acknowledge after expiry while waiting for an unchanged row lock`() = runBlocking {
    val outbox = applicationContext.getBean(QuizTaxonsObservationsEnrichmentOutboxPort::class.java)
    val quiz = persist("Late acknowledgment", "GLOBAL", "author")
    val lease = requireNotNull(outbox.claim())
    val jdbc = namedParameterJdbcTemplate.jdbcTemplate
    jdbc.update("UPDATE quiz_taxons_observations_enrichment_outbox SET lease_until = clock_timestamp() + interval '1 second' WHERE quiz_id = ?", quiz)
    DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { other ->
      other.autoCommit = false
      other.prepareStatement("SELECT FROM quiz_taxons_observations_enrichment_outbox WHERE quiz_id = ? FOR UPDATE").use {
        it.setString(1, quiz)
        it.execute()
      }
      val acknowledgment = async { outbox.acknowledge(lease) }
      try {
        withTimeout(3_000) {
          while (jdbc.queryForObject(
              "SELECT NOT (lease_until > clock_timestamp()) FROM quiz_taxons_observations_enrichment_outbox WHERE quiz_id = ?",
              Boolean::class.java,
              quiz,
          ) != true) delay(10)
        }
        assertThat(acknowledgment.isCompleted).isFalse()
      } finally {
        other.rollback()
      }
      assertThat(acknowledgment.await()).isFalse()
    }
    val retried = requireNotNull(outbox.claim())
    assertThat(retried.quizId).isEqualTo(quiz)
    assertThat(outbox.acknowledge(retried)).isTrue()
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
            species = taxonIds.map { QuizSpeciesDtoOut(taxonId = "$it", observationIds = emptyList()) },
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
    taxonId: String? = null,
    page: PageQuery = PageQuery(page = 0, size = 20),
    // No explicit sort by default: this is what keeps name searches on their relevance order
    // (an explicit CREATED_AT would route them through the "explicit sort" branch).
    sort: QuizSortField? = null,
    direction: SortDirection = SortDirection.DESC,
    nameAuthors: Set<String> = emptySet(),
    liked: Boolean = false,
  ) = QuizSearchCriteria(
    callerId, friendIds, name, visibility, type, authorId, taxonId,
    createdAfter = null, createdBefore = null, sort = sort, direction = direction, page = page,
    authorIdsMatchingName = nameAuthors, liked = liked,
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
        criteria(name = "fleur", taxonId = "42"),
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

      val hit = (quizPersistenceAdapter.search(criteria(taxonId = "42")) as Either.Right).value
      assertThat(hit.items.map { it.name.value }).containsExactly("Has rose")

      val miss = (quizPersistenceAdapter.search(criteria(taxonId = "9999")) as Either.Right).value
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

  // ── Aggregate sorts, explicit sort in FTS, direction, substitutability ──────────────

  @Test
  fun `POPULARITY counts COMPLETED games only and orders by the metric then recency`() {
    runBlocking {
      val base = LocalDateTime.of(2026, 1, 10, 12, 0)
      val a = persist(name = "alpha", visibility = "GLOBAL", author = "author-a", createdAt = base.minusDays(3))
      val b = persist(name = "beta", visibility = "GLOBAL", author = "author-a", createdAt = base.minusDays(2))
      val c = persist(name = "gamma", visibility = "GLOBAL", author = "author-a", createdAt = base.minusDays(1))

      // a: 3 completed + 5 abandoned; b: 4 completed. ABANDONED must not count, so b ranks first.
      repeat(3) { insertGame(a, "COMPLETED") }
      repeat(5) { insertGame(a, "ABANDONED") }
      repeat(4) { insertGame(b, "COMPLETED") }

      val result = (quizPersistenceAdapter.search(
        criteria(sort = QuizSortField.POPULARITY),
      ) as Either.Right).value

      assertThat(result.items.map { it.name.value }).containsExactly("beta", "alpha", "gamma")
      assertThat(result.totalElements).isEqualTo(3L)
    }
  }

  @Test
  fun `POPULARITY with zero games still returns the whole list and ties break by recency`() {
    runBlocking {
      val base = LocalDateTime.of(2026, 1, 10, 12, 0)
      persist(name = "oldest", visibility = "GLOBAL", author = "author-a", createdAt = base.minusDays(3))
      persist(name = "middle", visibility = "GLOBAL", author = "author-a", createdAt = base.minusDays(2))
      persist(name = "newest", visibility = "GLOBAL", author = "author-a", createdAt = base.minusDays(1))

      val result = (quizPersistenceAdapter.search(
        criteria(sort = QuizSortField.POPULARITY),
      ) as Either.Right).value

      assertThat(result.items.map { it.name.value }).containsExactly("newest", "middle", "oldest")
      assertThat(result.totalElements).isEqualTo(3L)
    }
  }

  @Test
  fun `POPULARITY with direction ASC orders by score and then created_at ascending`() {
    runBlocking {
      val base = LocalDateTime.of(2026, 1, 10, 12, 0)
      persist(name = "zero-old", visibility = "GLOBAL", author = "author-a", createdAt = base.minusDays(4))
      persist(name = "zero-new", visibility = "GLOBAL", author = "author-a", createdAt = base.minusDays(3))
      val one = persist(name = "one", visibility = "GLOBAL", author = "author-a", createdAt = base.minusDays(5))
      val two = persist(name = "two", visibility = "GLOBAL", author = "author-a", createdAt = base.minusDays(6))

      repeat(1) { insertGame(one, "COMPLETED") }
      repeat(2) { insertGame(two, "COMPLETED") }

      val result = (quizPersistenceAdapter.search(
        criteria(sort = QuizSortField.POPULARITY, direction = SortDirection.ASC),
      ) as Either.Right).value

      assertThat(result.items.map { it.name.value })
        .containsExactly("zero-old", "zero-new", "one", "two")
    }
  }

  @Test
  fun `PLANT_COUNT counts DISTINCT taxa of the whole quiz, not restricted by the taxon filter`() {
    runBlocking {
      val base = LocalDateTime.of(2026, 1, 10, 12, 0)
      // Five species rows but a single distinct taxon.
      val duplicateTaxon = persistWithSpecies(
        name = "duplicates",
        species = (1..5).map { QuizSpeciesDtoOut(taxonId = "42", observationIds = listOf(it.toLong())) },
      )
      // Four distinct taxa, one of them the filtered one; newest, so recency would rank it first.
      persist(
        name = "four-distinct", visibility = "GLOBAL", author = "author-a",
        taxonIds = listOf(42L, 100L, 101L, 102L), createdAt = base.minusDays(1),
      )
      // The duplicate-taxon quiz is older, and COUNT(*) would have ranked it first.
      namedParameterJdbcTemplate.update(
        "UPDATE quiz SET created_at = :createdAt WHERE id = :id",
        mapOf("createdAt" to base.minusDays(2), "id" to duplicateTaxon),
      )

      val byCount = (quizPersistenceAdapter.search(
        criteria(sort = QuizSortField.PLANT_COUNT),
      ) as Either.Right).value
      assertThat(byCount.items.map { it.name.value }).containsExactly("four-distinct", "duplicates")

      // taxonId=42 matches both; the plant count stays the whole-quiz count (4 vs 1).
      val filtered = (quizPersistenceAdapter.search(
        criteria(sort = QuizSortField.PLANT_COUNT, taxonId = "42"),
      ) as Either.Right).value
      assertThat(filtered.items.map { it.name.value }).containsExactly("four-distinct", "duplicates")
      assertThat(filtered.totalElements).isEqualTo(2L)
    }
  }

  @Test
  fun `PLANT_COUNT with direction ASC orders by count and then created_at ascending`() {
    runBlocking {
      val base = LocalDateTime.of(2026, 1, 10, 12, 0)
      persist(name = "many", visibility = "GLOBAL", author = "author-a", taxonIds = listOf(1L, 2L, 3L, 4L, 5L), createdAt = base.minusDays(1))
      persist(name = "few", visibility = "GLOBAL", author = "author-a", taxonIds = listOf(1L, 2L, 3L, 4L), createdAt = base.minusDays(2))

      val result = (quizPersistenceAdapter.search(
        criteria(sort = QuizSortField.PLANT_COUNT, direction = SortDirection.ASC),
      ) as Either.Right).value

      assertThat(result.items.map { it.name.value }).containsExactly("few", "many")
    }
  }

  @Test
  fun `FTS honours an explicit sort and keeps the same result set and total`() {
    runBlocking {
      val base = LocalDateTime.of(2026, 1, 10, 12, 0)
      val alpha = persist(name = "fleur alpha", visibility = "GLOBAL", author = "author-a", taxonIds = listOf(1L, 2L, 3L, 4L), createdAt = base.minusDays(3))
      val beta = persist(name = "fleur beta", visibility = "GLOBAL", author = "author-a", taxonIds = listOf(1L, 2L, 3L, 4L, 5L, 6L), createdAt = base.minusDays(2))
      persist(name = "fleur gamma", visibility = "GLOBAL", author = "author-a", taxonIds = listOf(1L, 2L, 3L, 4L, 5L), createdAt = base.minusDays(1))
      persist(name = "autre chose", visibility = "GLOBAL", author = "author-a")

      repeat(1) { insertGame(alpha, "COMPLETED") }
      repeat(3) { insertGame(beta, "COMPLETED") }

      fun searchWith(sort: QuizSortField?, direction: SortDirection = SortDirection.DESC) = runBlocking {
        (quizPersistenceAdapter.search(
          criteria(name = "fleur", sort = sort, direction = direction),
        ) as Either.Right).value
      }

      val relevance = searchWith(null)
      assertThat(relevance.items.map { it.name.value }.toSet())
        .isEqualTo(setOf("fleur alpha", "fleur beta", "fleur gamma"))
      assertThat(relevance.totalElements).isEqualTo(3L)

      val byName = searchWith(QuizSortField.NAME, SortDirection.ASC)
      assertThat(byName.items.map { it.name.value })
        .containsExactly("fleur alpha", "fleur beta", "fleur gamma")

      val byNameDesc = searchWith(QuizSortField.NAME)
      assertThat(byNameDesc.items.map { it.name.value })
        .containsExactly("fleur gamma", "fleur beta", "fleur alpha")

      val byRecency = searchWith(QuizSortField.CREATED_AT)
      assertThat(byRecency.items.map { it.name.value })
        .containsExactly("fleur gamma", "fleur beta", "fleur alpha")

      val byPopularity = searchWith(QuizSortField.POPULARITY)
      assertThat(byPopularity.items.map { it.name.value })
        .containsExactly("fleur beta", "fleur alpha", "fleur gamma")

      val byPlantCount = searchWith(QuizSortField.PLANT_COUNT)
      assertThat(byPlantCount.items.map { it.name.value })
        .containsExactly("fleur beta", "fleur gamma", "fleur alpha")

      listOf(byName, byNameDesc, byRecency, byPopularity, byPlantCount).forEach { page ->
        assertThat(page.totalElements).isEqualTo(relevance.totalElements)
        assertThat(page.items.map { it.name.value }.toSet())
          .isEqualTo(relevance.items.map { it.name.value }.toSet())
      }
    }
  }

  @Test
  fun `aggregate sort paginates exhaustively without duplicate or loss`() {
    runBlocking {
      val now = LocalDateTime.now()
      // 4..8 distinct species: above MIN_SPECIES (a shorter quiz cannot be rehydrated at all).
      (1..5).forEach { i ->
        persist(
          name = "quiz $i", visibility = "GLOBAL", author = "author-a",
          taxonIds = (1..(3 + i)).map { it.toLong() }, createdAt = now.minusMinutes(i.toLong()),
        )
      }

      val pages = (0..2).map { index ->
        (quizPersistenceAdapter.search(
          criteria(sort = QuizSortField.PLANT_COUNT, page = PageQuery(page = index, size = 2)),
        ) as Either.Right).value
      }

      assertThat(pages.map { it.totalElements }).isEqualTo(listOf(5L, 5L, 5L))
      val names = pages.flatMap { page -> page.items.map { it.name.value } }
      assertThat(names).hasSize(5)
      assertThat(names.toSet()).isEqualTo(setOf("quiz 1", "quiz 2", "quiz 3", "quiz 4", "quiz 5"))
    }
  }

  @Test
  fun `aggregate sorts never reveal more than the Criteria path, across types and authz`() {
    runBlocking {
      val now = LocalDateTime.now()
      val editorial = persist(
        name = "editorial", visibility = "GLOBAL", author = "editorial-author",
        type = QuizType.EDITORIAL, taxonIds = listOf(1L, 2L, 3L, 4L), createdAt = now.minusDays(1),
      )
      val community = persist(
        name = "community", visibility = "GLOBAL", author = "author-b",
        taxonIds = listOf(1L, 2L, 3L, 4L, 5L), createdAt = now.minusDays(2),
      )
      val own = persist(name = "own", visibility = "PRIVATE", author = "caller-1", taxonIds = listOf(1L, 2L, 3L, 4L))
      val friend = persist(name = "friend", visibility = "FRIEND", author = "friend-1", taxonIds = listOf(1L, 2L, 3L, 4L))
      persist(name = "stranger", visibility = "PRIVATE", author = "stranger", taxonIds = listOf(1L, 2L, 3L, 4L))

      repeat(2) { insertGame(editorial, "COMPLETED") }
      insertGame(community, "COMPLETED")
      insertGame(own, "COMPLETED")
      insertGame(friend, "COMPLETED")

      fun names(criteriaBuilder: () -> QuizSearchCriteria): Set<String> = runBlocking {
        (quizPersistenceAdapter.search(criteriaBuilder()) as Either.Right).value.items
          .map { it.name.value }.toSet()
      }

      val anonymousCriteriaPath = names { criteria(sort = QuizSortField.CREATED_AT) }
      val anonymousPopularity = names { criteria(sort = QuizSortField.POPULARITY) }
      val anonymousPlantCount = names { criteria(sort = QuizSortField.PLANT_COUNT) }
      assertThat(anonymousCriteriaPath).isEqualTo(setOf("editorial", "community"))
      assertThat(anonymousPopularity).isEqualTo(anonymousCriteriaPath)
      assertThat(anonymousPlantCount).isEqualTo(anonymousCriteriaPath)

      val connectedCriteriaPath = names {
        criteria(callerId = "caller-1", friendIds = setOf("friend-1"), sort = QuizSortField.CREATED_AT)
      }
      val connectedPopularity = names {
        criteria(callerId = "caller-1", friendIds = setOf("friend-1"), sort = QuizSortField.POPULARITY)
      }
      val connectedPlantCount = names {
        criteria(callerId = "caller-1", friendIds = setOf("friend-1"), sort = QuizSortField.PLANT_COUNT)
      }
      assertThat(connectedCriteriaPath).isEqualTo(setOf("editorial", "community", "own", "friend"))
      assertThat(connectedPopularity).isEqualTo(connectedCriteriaPath)
      assertThat(connectedPlantCount).isEqualTo(connectedCriteriaPath)

      // type=EDITORIAL narrows identically on every path.
      assertThat(names { criteria(type = QuizType.EDITORIAL, sort = QuizSortField.POPULARITY) })
        .isEqualTo(setOf("editorial"))
      assertThat(names {
        criteria(callerId = "caller-1", friendIds = setOf("friend-1"), type = QuizType.EDITORIAL, sort = QuizSortField.PLANT_COUNT)
      }).isEqualTo(setOf("editorial"))
    }
  }

  @Test
  fun `direction without sort is normalized to DESC on the Criteria path`() {
    runBlocking {
      val base = LocalDateTime.of(2026, 1, 10, 12, 0)
      persist(name = "older", visibility = "GLOBAL", author = "author-a", createdAt = base.minusDays(2))
      persist(name = "newer", visibility = "GLOBAL", author = "author-a", createdAt = base.minusDays(1))

      // sort absent + direction ASC: the default order stays CREATED_AT DESC.
      val result = (quizPersistenceAdapter.search(
        criteria(direction = SortDirection.ASC),
      ) as Either.Right).value

      assertThat(result.items.map { it.name.value }).containsExactly("newer", "older")
    }
  }

  @Test
  fun `direction without sort is normalized to DESC on the native FTS path`() {
    runBlocking {
      val base = LocalDateTime.of(2026, 1, 10, 12, 0)
      // Same token count and length: identical ts_rank, so the created_at tie-break decides.
      persist(name = "fleur aaa", visibility = "GLOBAL", author = "author-a", createdAt = base.minusDays(2))
      persist(name = "fleur bbb", visibility = "GLOBAL", author = "author-a", createdAt = base.minusDays(1))

      val result = (quizPersistenceAdapter.search(
        criteria(name = "fleur", direction = SortDirection.ASC),
      ) as Either.Right).value

      assertThat(result.items.map { it.name.value }).containsExactly("fleur bbb", "fleur aaa")
    }
  }

  @Test
  fun `a substitute popularity metric changes the actual order without touching the adapter`() {
    runBlocking {
      val base = LocalDateTime.of(2026, 1, 10, 12, 0)
      // Recency order (newest first: short, medium, long) is the reverse of name length, so a
      // constant or no-op metric cannot accidentally pass this test.
      persist(name = "long-name-here-now", visibility = "GLOBAL", author = "author-a", createdAt = base.minusDays(3))
      persist(name = "medium-length", visibility = "GLOBAL", author = "author-a", createdAt = base.minusDays(2))
      persist(name = "short", visibility = "GLOBAL", author = "author-a", createdAt = base.minusDays(1))

      val lengthBased = QuizPersistenceAdapter(
        quizRepository,
        jdbcAggregateOperations,
        namedParameterJdbcTemplate,
        QuizPopularityMetric { "SELECT id AS quiz_id, length(name) AS score FROM quiz" },
        transactionManager,
      )

      val substituted = (lengthBased.search(
        criteria(sort = QuizSortField.POPULARITY),
      ) as Either.Right).value
      assertThat(substituted.items.map { it.name.value })
        .containsExactly("long-name-here-now", "medium-length", "short")

      // The default metric (no completed games) keeps the recency tie-break: proof the order changed.
      val defaultMetric = (quizPersistenceAdapter.search(
        criteria(sort = QuizSortField.POPULARITY),
      ) as Either.Right).value
      assertThat(defaultMetric.items.map { it.name.value })
        .containsExactly("short", "medium-length", "long-name-here-now")
    }
  }

  // The use case resolves the author ids on the profile mirror; here they are given directly.

  private fun names(c: QuizSearchCriteria) =
    runBlocking { (quizPersistenceAdapter.search(c) as Either.Right).value }

  @Test
  fun `an author match is OR-ed with the title match and the union is exact`() {
    val base = LocalDateTime.of(2026, 1, 10, 12, 0)
    persist(name = "Les fleurs des prés", visibility = "GLOBAL", author = "author-x", createdAt = base.minusDays(5))
    persist(name = "Arbres du parc", visibility = "GLOBAL", author = "author-inst", createdAt = base.minusDays(1))
    persist(name = "Champignons", visibility = "GLOBAL", author = "author-inst", createdAt = base.minusDays(2))
    persist(name = "Mousses", visibility = "GLOBAL", author = "author-other", createdAt = base)

    val byAuthor = names(criteria(name = "instelce", nameAuthors = setOf("author-inst")))
    assertThat(byAuthor.items.map { it.name.value }).containsExactly("Arbres du parc", "Champignons")
    assertThat(byAuthor.totalElements).isEqualTo(2L)

    // "fleur" matches a title; "author-x" stands for an author whose username also matches.
    val both = names(criteria(name = "fleur", nameAuthors = setOf("author-inst")))
    assertThat(both.items.map { it.name.value }).containsExactly("Les fleurs des prés", "Arbres du parc", "Champignons")
    assertThat(both.totalElements).isEqualTo(3L)
  }

  @Test
  fun `title matches come first, then author-only matches by recency, then id`() {
    val base = LocalDateTime.of(2026, 1, 10, 12, 0)
    persist(name = "Fleur ancienne", visibility = "GLOBAL", author = "author-z", createdAt = base.minusDays(9))
    persist(name = "Sans rapport récent", visibility = "GLOBAL", author = "author-fleur", createdAt = base)
    persist(name = "Sans rapport ancien", visibility = "GLOBAL", author = "author-fleur", createdAt = base.minusDays(3))
    val sameTime = base.minusDays(1)
    val idB = persist(name = "Égalité b", visibility = "GLOBAL", author = "author-fleur", id = "bbbbbbbb-0000-0000-0000-000000000000", createdAt = sameTime)
    val idA = persist(name = "Égalité a", visibility = "GLOBAL", author = "author-fleur", id = "aaaaaaaa-0000-0000-0000-000000000000", createdAt = sameTime)

    val result = names(criteria(name = "fleur", nameAuthors = setOf("author-fleur")))
    assertThat(result.items.map { it.id.value }.drop(1).take(3)).containsExactly(
      result.items[1].id.value, idA, idB,
    )
    assertThat(result.items.map { it.name.value })
      .containsExactly("Fleur ancienne", "Sans rapport récent", "Égalité a", "Égalité b", "Sans rapport ancien")
  }

  @Test
  fun `the combined order paginates stably without duplicates`() {
    val base = LocalDateTime.of(2026, 1, 10, 12, 0)
    (1..5).forEach { persist(name = "Fleur $it", visibility = "GLOBAL", author = "author-z", createdAt = base.minusHours(it.toLong())) }
    (1..5).forEach { persist(name = "Autre $it", visibility = "GLOBAL", author = "author-fleur", createdAt = base.minusMinutes(it.toLong())) }
    val pages = (0..3).flatMap { page ->
      names(criteria(name = "fleur", nameAuthors = setOf("author-fleur"), page = PageQuery(page = page, size = 3))).items.map { it.name.value }
    }
    assertThat(pages.size).isEqualTo(10)
    assertThat(pages.toSet().size).isEqualTo(10)
    assertThat(pages.take(5).all { it.startsWith("Fleur") }).isTrue()
  }

  @Test
  fun `an author match never widens visibility`() {
    val caller = "caller-1"
    val friend = "friend-1"
    persist(name = "Public", visibility = "GLOBAL", author = "author-m")
    persist(name = "Privé de l'auteur", visibility = "PRIVATE", author = "author-m")
    persist(name = "Amis de l'auteur", visibility = "FRIEND", author = "author-m")
    persist(name = "Privé de l'ami", visibility = "PRIVATE", author = friend)
    persist(name = "Amis de l'ami", visibility = "FRIEND", author = friend)

    // Anonymous: GLOBAL only.
    assertThat(names(criteria(name = "m", nameAuthors = setOf("author-m", friend))).items.map { it.name.value })
      .containsExactly("Public")
    // A stranger: still GLOBAL only.
    assertThat(names(criteria(callerId = caller, name = "m", nameAuthors = setOf("author-m"))).items.map { it.name.value })
      .containsExactly("Public")
    // The author sees all of their own quizzes.
    assertThat(names(criteria(callerId = "author-m", name = "m", nameAuthors = setOf("author-m"))).items.map { it.name.value }.toSet())
      .isEqualTo(setOf("Public", "Privé de l'auteur", "Amis de l'auteur"))
    // A friend sees FRIEND quizzes of their friend, never their PRIVATE ones.
    assertThat(names(criteria(callerId = caller, friendIds = setOf(friend), name = "f", nameAuthors = setOf(friend))).items.map { it.name.value })
      .containsExactly("Amis de l'ami")
  }

  @Test
  fun `an author match combines with the author id, type and taxon filters`() {
    persist(name = "Quiz A", visibility = "GLOBAL", author = "author-1", taxonIds = listOf(1L, 2L, 3L, 4L))
    persist(name = "Quiz B", visibility = "GLOBAL", author = "author-1", taxonIds = listOf(5L, 6L, 7L, 8L))
    persist(name = "Quiz C", visibility = "GLOBAL", author = "author-2", taxonIds = listOf(1L, 6L, 7L, 8L))
    persist(name = "Officiel", visibility = "GLOBAL", author = "author-1", type = QuizType.EDITORIAL, taxonIds = listOf(9L, 10L, 11L, 12L))

    val authors = setOf("author-1", "author-2")
    assertThat(names(criteria(name = "x", nameAuthors = authors, authorId = "author-2")).items.map { it.name.value })
      .containsExactly("Quiz C")
    assertThat(names(criteria(name = "x", nameAuthors = authors, taxonId = "1")).items.map { it.name.value }.toSet())
      .isEqualTo(setOf("Quiz A", "Quiz C"))
    assertThat(names(criteria(name = "x", nameAuthors = authors, type = QuizType.USER_REGISTERED)).totalElements)
      .isEqualTo(3L)
  }

  @Test
  fun `an author match stays active under POPULARITY and PLANT_COUNT with the requested order`() {
    val base = LocalDateTime.of(2026, 1, 10, 12, 0)
    val title = persist(name = "Fleur des champs", visibility = "GLOBAL", author = "author-z", createdAt = base.minusDays(2))
    val few = persist(name = "Peu joué", visibility = "GLOBAL", author = "author-fleur", createdAt = base.minusDays(1))
    val many = persist(name = "Très joué", visibility = "GLOBAL", author = "author-fleur", createdAt = base.minusDays(3),
      taxonIds = listOf(1L, 2L, 3L, 4L, 5L, 6L))
    persist(name = "Hors sujet", visibility = "GLOBAL", author = "author-z", createdAt = base)
    persist(name = "Privé", visibility = "PRIVATE", author = "author-fleur", createdAt = base)
    repeat(3) { insertGame(many, "COMPLETED") }
    insertGame(few, "COMPLETED")

    val popular = names(criteria(name = "fleur", nameAuthors = setOf("author-fleur"), sort = QuizSortField.POPULARITY))
    assertThat(popular.items.map { it.id.value }).containsExactly(many, few, title)
    assertThat(popular.totalElements).isEqualTo(3L)

    val plants = names(criteria(name = "fleur", nameAuthors = setOf("author-fleur"), sort = QuizSortField.PLANT_COUNT))
    assertThat(plants.items.first().id.value).isEqualTo(many)
    assertThat(plants.items.map { it.id.value }.toSet()).isEqualTo(setOf(many, few, title))
    assertThat(plants.totalElements).isEqualTo(3L)
  }

  @Test
  fun `without a matching author the title search is unchanged`() {
    persist(name = "Les fleurs des prés", visibility = "GLOBAL", author = "author-1")
    persist(name = "Arbres", visibility = "GLOBAL", author = "author-1")
    val exp02a = names(criteria(name = "pres fleur"))
    assertThat(exp02a.items.map { it.name.value }).containsExactly("Les fleurs des prés")
    // An author set matching none of these quizzes changes nothing.
    val withUnrelated = names(criteria(name = "pres fleur", nameAuthors = setOf("nobody")))
    assertThat(withUnrelated.items.map { it.name.value }).containsExactly("Les fleurs des prés")
    assertThat(withUnrelated.totalElements).isEqualTo(1L)
  }

  // Liked filter and LIKED_AT order. quiz_like has no FK to quiz, so likes are planted in JDBC.

  private val liker = "liker-00001"

  private fun insertLike(quizId: String, likedAt: LocalDateTime, userId: String = liker) {
    namedParameterJdbcTemplate.update(
      "INSERT INTO quiz_like (id, user_id, quiz_id, liked_at) VALUES (:id, :userId, :quizId, :likedAt)",
      mapOf("id" to UUID.randomUUID().toString(), "userId" to userId, "quizId" to quizId, "likedAt" to likedAt),
    )
  }

  private fun likedIds(c: QuizSearchCriteria) = names(c).items.map { it.id.value }

  @Test
  fun `liked returns exactly the caller's liked quizzes, ignoring other users' likes`() {
    val base = LocalDateTime.of(2026, 6, 1, 12, 0)
    val mine = persist(name = "Aimé", visibility = "GLOBAL", author = "author-1")
    val theirs = persist(name = "Aimé par un autre", visibility = "GLOBAL", author = "author-1")
    persist(name = "Jamais aimé", visibility = "GLOBAL", author = "author-1")
    insertLike(mine, base)
    insertLike(theirs, base, userId = "someone-else-1")

    val page = names(criteria(callerId = liker, liked = true))
    assertThat(page.items.map { it.id.value }).containsExactly(mine)
    assertThat(page.totalElements).isEqualTo(1L)
  }

  @Test
  fun `a liked quiz that is no longer visible is not returned`() {
    val base = LocalDateTime.of(2026, 6, 1, 12, 0)
    val visible = persist(name = "Public", visibility = "GLOBAL", author = "author-1")
    val hidden = persist(name = "Devenu privé", visibility = "PRIVATE", author = "author-1")
    val friendOnly = persist(name = "Amis", visibility = "FRIEND", author = "friend-0001")
    insertLike(visible, base)
    insertLike(hidden, base.plusMinutes(1))
    insertLike(friendOnly, base.plusMinutes(2))

    assertThat(likedIds(criteria(callerId = liker, liked = true))).containsExactly(visible)
    assertThat(likedIds(criteria(callerId = liker, friendIds = setOf("friend-0001"), liked = true)))
      .containsExactly(friendOnly, visible)
    assertThat(names(criteria(callerId = liker, liked = true)).totalElements).isEqualTo(1L)
  }

  @Test
  fun `liked defaults to liked_at DESC, ties broken by created_at DESC then id ASC`() {
    val base = LocalDateTime.of(2026, 6, 1, 12, 0)
    val older = persist(name = "Ancien", visibility = "GLOBAL", author = "author-1", createdAt = base.minusDays(5))
    val newer = persist(name = "Récent", visibility = "GLOBAL", author = "author-1", createdAt = base.minusDays(1))
    val first = persist(name = "Premier aimé", visibility = "GLOBAL", author = "author-1", createdAt = base.minusDays(3))
    val tiedA = persist(name = "Égal A", visibility = "GLOBAL", author = "author-1", createdAt = base.minusDays(2),
      id = "00000000-0000-0000-0000-00000000000a")
    val tiedB = persist(name = "Égal B", visibility = "GLOBAL", author = "author-1", createdAt = base.minusDays(2),
      id = "00000000-0000-0000-0000-00000000000b")
    insertLike(first, base.minusHours(5))
    // Same second for three likes: created_at DESC, then id ASC decide.
    listOf(older, newer, tiedA, tiedB).forEach { insertLike(it, base) }

    assertThat(likedIds(criteria(callerId = liker, liked = true)))
      .containsExactly(newer, tiedA, tiedB, older, first)
    assertThat(likedIds(criteria(callerId = liker, liked = true, sort = QuizSortField.LIKED_AT, direction = SortDirection.ASC)))
      .containsExactly(first, older, tiedA, tiedB, newer)
    // Without an explicit sort the direction is normalized to DESC.
    assertThat(likedIds(criteria(callerId = liker, liked = true, direction = SortDirection.ASC)))
      .containsExactly(newer, tiedA, tiedB, older, first)
  }

  @Test
  fun `liked with a name keeps the liked order instead of relevance`() {
    val base = LocalDateTime.of(2026, 6, 1, 12, 0)
    val dense = persist(name = "Fleurs fleurs fleurs", visibility = "GLOBAL", author = "author-1")
    val sparse = persist(name = "Quelques fleurs des champs", visibility = "GLOBAL", author = "author-1")
    persist(name = "Fleurs non aimées", visibility = "GLOBAL", author = "author-1")
    insertLike(dense, base)
    insertLike(sparse, base.plusMinutes(1))

    val page = names(criteria(callerId = liker, liked = true, name = "fleur"))
    assertThat(page.items.map { it.id.value }).containsExactly(sparse, dense)
    assertThat(page.totalElements).isEqualTo(2L)
  }

  @Test
  fun `liked pages cover every liked quiz once`() {
    val base = LocalDateTime.of(2026, 6, 1, 12, 0)
    val ids = (1..7).map { i ->
      persist(name = "Aimé $i", visibility = "GLOBAL", author = "author-1", createdAt = base.minusDays(i.toLong()))
        .also { insertLike(it, base.minusMinutes((i % 3).toLong())) }
    }
    val seen = (0..2).flatMap { p -> likedIds(criteria(callerId = liker, liked = true, page = PageQuery(page = p, size = 3))) }
    assertThat(seen).hasSize(7)
    assertThat(seen.toSet()).isEqualTo(ids.toSet())
    assertThat(names(criteria(callerId = liker, liked = true, page = PageQuery(page = 0, size = 3))).totalElements).isEqualTo(7L)
  }

  @Test
  fun `liked combines with type, taxon and aggregate sorts`() {
    val base = LocalDateTime.of(2026, 6, 1, 12, 0)
    val editorial = persist(name = "Officiel", visibility = "GLOBAL", author = "editorial-author", type = QuizType.EDITORIAL,
      createdAt = base.minusDays(1))
    val community = persist(name = "Communauté", visibility = "GLOBAL", author = "author-1",
      taxonIds = listOf(1L, 2L, 3L, 4L, 5L, 6L), createdAt = base.minusDays(2))
    val notLiked = persist(name = "Non aimé", visibility = "GLOBAL", author = "author-1", taxonIds = listOf(9L, 2L, 3L, 4L))
    insertLike(editorial, base)
    insertLike(community, base)
    repeat(2) { insertGame(editorial, "COMPLETED") }
    repeat(3) { insertGame(notLiked, "COMPLETED") }

    assertThat(likedIds(criteria(callerId = liker, liked = true, type = QuizType.EDITORIAL))).containsExactly(editorial)
    assertThat(likedIds(criteria(callerId = liker, liked = true, taxonId = "6"))).containsExactly(community)
    assertThat(likedIds(criteria(callerId = liker, liked = true, sort = QuizSortField.POPULARITY)))
      .containsExactly(editorial, community)
    assertThat(likedIds(criteria(callerId = liker, liked = true, sort = QuizSortField.PLANT_COUNT)))
      .containsExactly(community, editorial)
  }

  @Test
  fun `liked without a caller and LIKED_AT without liked return an empty page`() {
    val quiz = persist(name = "Aimé", visibility = "GLOBAL", author = "author-1")
    insertLike(quiz, LocalDateTime.of(2026, 6, 1, 12, 0))

    val anonymous = names(criteria(callerId = null, liked = true))
    assertThat(anonymous.items).isEmpty()
    assertThat(anonymous.totalElements).isEqualTo(0L)

    val likedAtAlone = names(criteria(callerId = liker, sort = QuizSortField.LIKED_AT))
    assertThat(likedAtAlone.items).isEmpty()
    assertThat(likedAtAlone.totalElements).isEqualTo(0L)
  }
}
