package org.plantaludum.base.quiz.adapter.out.persistence

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.hasSize
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotNull
import assertk.assertions.isNull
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
import org.plantaludum.base.quiz.application.port.`in`.QuizDeletedEvent
import org.plantaludum.base.quiz.application.port.`in`.QuizDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizSpeciesDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizType
import org.plantaludum.base.quiz.application.port.`in`.QuizUpdatedEvent
import org.plantaludum.base.quiz.application.port.out.QuizMissing
import org.plantaludum.base.quiz.application.port.out.QuizTaxonsObservationsEnrichmentOutboxPort
import org.plantaludum.common.workflow.WorkflowError
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.sql.DriverManager
import java.time.LocalDateTime
import java.util.UUID

/** What an edit and a deletion write, on a real database. */
@Testcontainers
@SpringBootTest(classes = [TestPersistenceConfig::class])
class QuizChangePersistenceTest {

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

    @JvmStatic
    @BeforeAll
    fun runMigrations() {
      DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
        val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
        // The master of the module, in the order of the application: the likes, games and progressions too.
        Liquibase("db/changelog/quiz/db.changelog-quiz.yaml", ClassLoaderResourceAccessor(), database).update(Contexts())
      }
    }

    private const val OUTBOX = "quiz_taxons_observations_enrichment_outbox"
  }

  @Autowired
  private lateinit var adapter: QuizPersistenceAdapter

  @Autowired
  private lateinit var outbox: QuizTaxonsObservationsEnrichmentOutboxPort

  @Autowired
  private lateinit var jdbc: JdbcTemplate

  @BeforeEach
  fun cleanTables() {
    listOf("quiz_game_error", "quiz_game", "quiz_like", "quiz_progression", OUTBOX, "quiz").forEach { jdbc.execute("DELETE FROM $it") }
  }

  private fun dto(id: String, taxa: List<String>, name: String = "Flore", pinned: Map<String, List<Long>> = emptyMap()): QuizDtoOut {
    val now = LocalDateTime.now()
    return QuizDtoOut(
      id = id, name = name, type = QuizType.USER_REGISTERED, visibility = "GLOBAL", author = "author-1", assignedTo = null,
      species = taxa.map { QuizSpeciesDtoOut(it, pinned[it].orEmpty()) }, createdAt = now, updatedAt = now, language = "fra",
    )
  }

  private fun create(vararg taxa: String, pinned: Map<String, List<Long>> = emptyMap()): String {
    val id = UUID.randomUUID().toString()
    assertThat(runBlocking { adapter.handle(QuizCreatedEvent(dto(id, taxa.toList(), pinned = pinned))) }.isRight()).isTrue()
    return id
  }

  private fun edit(
    id: String, vararg taxa: String, added: List<String> = emptyList(), changed: Boolean = added.isNotEmpty(),
    name: String = "Flore", pinned: Map<String, List<Long>> = emptyMap(),
  ): Either<WorkflowError, QuizUpdatedEvent> =
    runBlocking { adapter.handle(QuizUpdatedEvent(dto(id, taxa.toList(), name, pinned), added, changed)) }

  private fun delete(id: String) = runBlocking { adapter.handle(QuizDeletedEvent(id)) }

  private fun read(id: String) = runBlocking { (adapter.findById(id) as Either.Right).value }

  private fun taxa(id: String) = requireNotNull(read(id)).species.map { it.taxonId.value }

  private fun count(table: String, id: String, column: String = "quiz_id"): Long =
    requireNotNull(jdbc.queryForObject("SELECT count(*) FROM $table WHERE $column = ?", Long::class.java, id))

  private fun insertPlayRecords(quizId: String) {
    listOf("player-1", "player-2").forEach { player ->
      jdbc.update("INSERT INTO quiz_like (id, user_id, quiz_id, liked_at) VALUES (?, ?, ?, now())", UUID.randomUUID().toString(), player, quizId)
      jdbc.update(
        "INSERT INTO quiz_progression (id, user_id, quiz_id, times_played, last_played_at) VALUES (?, ?, ?, 1, now())",
        UUID.randomUUID().toString(), player, quizId,
      )
      val gameId = UUID.randomUUID().toString()
      jdbc.update(
        "INSERT INTO quiz_game (id, user_id, quiz_id, status, level, plant_count, photos_per_question, names, question_count, " +
          "right_answer_count, duration_seconds, started_at, finished_at) " +
          "VALUES (?, ?, ?, 'COMPLETED', 'DISCOVERY', 4, 3, 'BOTH', 8, 7, 60, now(), now())",
        gameId, player, quizId,
      )
      jdbc.update("INSERT INTO quiz_game_error (game_id, correct_taxon_id, reason, position) VALUES (?, 'A', 'SKIPPED', 0)", gameId)
    }
  }

  private fun rowsOf(quizId: String) = listOf(
    count("quiz", quizId, "id"), count("quiz_species", quizId), count("quiz_like", quizId),
    count("quiz_progression", quizId), count(OUTBOX, quizId), count("quiz_game", quizId),
  )

  @Test
  fun `the species are read back in the order sent, edit after edit`() {
    val id = create("A", "B", "C", "D", "E")
    val orders = listOf(
      listOf("E", "D", "C", "B", "A"), listOf("C", "A", "E", "B", "D"), listOf("D", "F", "A", "G"), listOf("G", "A", "F", "D", "B", "C"),
    )

    orders.forEach { order ->
      assertThat(edit(id, *order.toTypedArray()).isRight()).isTrue()
      // The vacuum frees the space of the rows replaced, so the next rows are not written after the last ones.
      jdbc.execute("VACUUM quiz_species")
      assertThat(taxa(id)).isEqualTo(order)
    }
  }

  @Test
  fun `an edit stores the name and the pinned observations sent, and drops those left out`() {
    val id = create("A", "B", "C", "D", pinned = mapOf("A" to listOf(1L, 2L), "B" to listOf(3L)))

    edit(id, "A", "B", "C", "D", name = "Flore des Alpes", pinned = mapOf("A" to listOf(1L, 2L)))

    val quiz = requireNotNull(read(id))
    assertThat(quiz.name.value).isEqualTo("Flore des Alpes")
    assertThat(quiz.language?.value).isEqualTo("fra")
    assertThat(quiz.species.map { species -> species.observations.map { it.value }.toSet() })
      .isEqualTo(listOf(setOf(1L, 2L), emptySet(), emptySet(), emptySet()))
  }

  @Test
  fun `the time of the species change is set by a change of species only and survives a later rename`() {
    val id = create("A", "B", "C", "D")
    assertThat(requireNotNull(read(id)).speciesChangedAt).isNull()

    edit(id, "D", "C", "B", "A", name = "Renommé")
    assertThat(requireNotNull(read(id)).speciesChangedAt).isNull()

    edit(id, "D", "C", "B", "E", added = listOf("E"))
    val changedAt = requireNotNull(read(id)).speciesChangedAt
    assertThat(changedAt).isNotNull()

    edit(id, "D", "C", "B", "E", name = "Renommé encore")
    assertThat(requireNotNull(read(id)).speciesChangedAt).isEqualTo(changedAt)
  }

  @Test
  fun `only an edit that adds species requests their enrichment, each with its own source`() {
    val id = create("A", "B", "C", "D")
    edit(id, "A", "B", "C", "D", name = "Renommé")
    assertThat(count(OUTBOX, id)).isEqualTo(1L)

    edit(id, "A", "B", "C", "D", "E", added = listOf("E"))
    edit(id, "A", "B", "C", "D", "E", "F", added = listOf("F"))

    val edits = jdbc.queryForList("SELECT source_id, taxon_ids::text AS taxa FROM $OUTBOX WHERE quiz_id = ? AND trigger_type = 'QUIZ_EDITED' ORDER BY id", id)
    assertThat(edits.map { it["taxa"] }).containsExactly("{E}", "{F}")
    assertThat(edits.map { it["source_id"] }.toSet()).hasSize(2)
    assertThat(edits.all { (it["source_id"] as String).startsWith("$id:") }).isTrue()
  }

  @Test
  fun `the requests of one quiz are leased and acknowledged one by one, with their own source`() = runBlocking<Unit> {
    val id = create("A", "B", "C", "D")
    edit(id, "A", "B", "C", "D", "E", added = listOf("E"))

    val creation = requireNotNull(outbox.claim())
    val edition = requireNotNull(outbox.claim())
    assertThat(outbox.claim()).isNull()

    assertThat(listOf(creation.quizId, creation.sourceId, creation.triggerType)).containsExactly(id, id, "QUIZ_CREATED")
    assertThat(creation.taxonIds).containsExactly("A", "B", "C", "D")
    assertThat(edition.quizId).isEqualTo(id)
    assertThat(edition.sourceId.startsWith("$id:")).isTrue()
    assertThat(edition.triggerType).isEqualTo("QUIZ_EDITED")
    assertThat(edition.taxonIds).containsExactly("E")

    assertThat(outbox.acknowledge(creation)).isTrue()
    assertThat(count(OUTBOX, id)).isEqualTo(1L)
    assertThat(outbox.renew(edition)).isTrue()
    assertThat(outbox.acknowledge(edition)).isTrue()
    assertThat(count(OUTBOX, id)).isEqualTo(0L)
  }

  @Test
  fun `a request deleted with its quiz during its delivery is a lost lease`() = runBlocking<Unit> {
    val id = create("A", "B", "C", "D")
    val lease = requireNotNull(outbox.claim())

    assertThat(delete(id).isRight()).isTrue()

    assertThat(outbox.renew(lease)).isFalse()
    assertThat(outbox.acknowledge(lease)).isFalse()
    assertThat(outbox.retry(lease)).isNull()
  }

  @Test
  fun `an edit of a quiz deleted meanwhile writes nothing and says that the quiz is missing`() {
    val id = create("A", "B", "C", "D")
    delete(id)

    val outcome = edit(id, "A", "B", "C", "E", added = listOf("E"))

    val error: Any = requireNotNull(outcome.leftOrNull())
    assertThat(error).isInstanceOf(QuizMissing::class)
    assertThat(rowsOf(id)).containsExactly(0L, 0L, 0L, 0L, 0L, 0L)
  }

  @Test
  fun `an edit whose request cannot be written leaves the quiz unchanged`() {
    val id = create("A", "B", "C", "D")
    val tooManyForTheOutbox = (1..11).map { "T$it" }

    val outcome = edit(id, "A", "B", "C", "E", added = tooManyForTheOutbox, name = "Perdu")

    assertThat(outcome.isLeft()).isTrue()
    val quiz = requireNotNull(read(id))
    assertThat(quiz.name.value).isEqualTo("Flore")
    assertThat(quiz.speciesChangedAt).isNull()
    assertThat(taxa(id)).containsExactly("A", "B", "C", "D")
  }

  @Test
  fun `a deletion removes the quiz and what depends on it, keeps the games and spares the other quizzes`() {
    val deleted = create("A", "B", "C", "D")
    val other = create("A", "B", "C", "D")
    edit(deleted, "A", "B", "C", "D", "E", added = listOf("E"))
    listOf(deleted, other).forEach(::insertPlayRecords)

    assertThat(delete(deleted).isRight()).isTrue()

    assertThat(read(deleted)).isNull()
    assertThat(rowsOf(deleted)).containsExactly(0L, 0L, 0L, 0L, 0L, 2L)
    assertThat(rowsOf(other)).containsExactly(1L, 4L, 2L, 2L, 1L, 2L)
    assertThat(jdbc.queryForObject("SELECT count(*) FROM quiz_game_error", Long::class.java)).isEqualTo(4L)
  }

  @Test
  fun `a second deletion says that the quiz is missing`() {
    val id = create("A", "B", "C", "D")
    delete(id)

    val error: Any = requireNotNull(delete(id).leftOrNull())
    assertThat(error).isInstanceOf(QuizMissing::class)
  }

  @Test
  fun `a deletion whose last statement fails removes nothing`() {
    val id = create("A", "B", "C", "D")
    insertPlayRecords(id)
    jdbc.execute(
      """
      CREATE FUNCTION reject_quiz_deletion() RETURNS trigger LANGUAGE plpgsql
      AS ${'$'}${'$'} BEGIN RAISE EXCEPTION 'fixture deletion failure' USING ERRCODE = '23514'; END; ${'$'}${'$'}
      """.trimIndent(),
    )
    jdbc.execute("CREATE TRIGGER reject_quiz_deletion BEFORE DELETE ON quiz FOR EACH ROW EXECUTE FUNCTION reject_quiz_deletion()")
    try {
      assertThat(delete(id).isLeft()).isTrue()
      assertThat(rowsOf(id)).containsExactly(1L, 4L, 2L, 2L, 1L, 2L)
    } finally {
      jdbc.execute("DROP TRIGGER reject_quiz_deletion ON quiz")
      jdbc.execute("DROP FUNCTION reject_quiz_deletion()")
    }
  }
}
