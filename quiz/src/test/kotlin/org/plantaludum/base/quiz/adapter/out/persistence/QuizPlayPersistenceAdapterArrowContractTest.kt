package org.plantaludum.base.quiz.adapter.out.persistence

import arrow.core.Either
import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import liquibase.Contexts
import liquibase.Liquibase
import liquibase.database.DatabaseFactory
import liquibase.database.jvm.JdbcConnection
import liquibase.resource.ClassLoaderResourceAccessor
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.quiz.adapter.out.persistence.game.UserQuizGamePersistenceAdapter
import org.plantaludum.base.quiz.adapter.out.persistence.like.UserQuizLikePersistenceAdapter
import org.plantaludum.base.quiz.adapter.out.persistence.like.UserQuizLikeRepository
import org.plantaludum.base.quiz.adapter.out.persistence.progression.UserQuizProgressionPersistenceAdapter
import org.plantaludum.base.quiz.adapter.out.persistence.progression.UserQuizProgressionRepository
import org.plantaludum.base.quiz.application.mappers.toDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizUnlikedEvent
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameDtoOut
import org.plantaludum.base.quiz.application.port.`in`.UserQuizLikeDtoOut
import org.plantaludum.base.quiz.application.port.`in`.UserQuizLikedEvent
import org.plantaludum.base.quiz.application.port.out.game.GameRecording
import org.plantaludum.base.quiz.domain.game.GameErrorReason
import org.plantaludum.base.quiz.domain.game.GameLevel
import org.plantaludum.base.quiz.domain.game.GameNames
import org.plantaludum.base.quiz.domain.game.GameSettings
import org.plantaludum.base.quiz.domain.game.GameStatus
import org.plantaludum.base.quiz.domain.game.UserQuizGame
import org.plantaludum.base.quiz.domain.game.UserQuizGameError
import org.plantaludum.base.quiz.domain.game.UserQuizGameId
import org.plantaludum.base.user.UserId
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.types.ValidationErrors
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.jdbc.core.JdbcAggregateOperations
import org.springframework.data.jdbc.repository.config.EnableJdbcRepositories
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.PlatformTransactionManager
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.sql.DriverManager
import java.time.Instant
import java.time.LocalDateTime
import java.util.UUID

@Configuration
@EnableAutoConfiguration
@EnableJdbcRepositories(basePackages = ["org.plantaludum.base.quiz.adapter.out.persistence"])
internal class QuizPlayTestPersistenceConfig {
  @Bean
  fun quizLikePersistenceAdapter(repo: UserQuizLikeRepository, ops: JdbcAggregateOperations) =
    UserQuizLikePersistenceAdapter(repo, ops)

  @Bean
  fun quizGamePersistenceAdapter(jdbc: NamedParameterJdbcTemplate, transactionManager: PlatformTransactionManager) =
    UserQuizGamePersistenceAdapter(jdbc, transactionManager)

  @Bean
  fun quizProgressionPersistenceAdapter(repo: UserQuizProgressionRepository) =
    UserQuizProgressionPersistenceAdapter(repo)
}

@Testcontainers
@SpringBootTest(classes = [QuizPlayTestPersistenceConfig::class])
class QuizPlayPersistenceAdapterArrowContractTest {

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
        Liquibase("db/changelog/quiz/db.changelog-quiz.yaml", ClassLoaderResourceAccessor(), database)
          .update(Contexts())
      }
    }
  }

  @Autowired
  private lateinit var likeAdapter: UserQuizLikePersistenceAdapter

  @Autowired
  private lateinit var gameAdapter: UserQuizGamePersistenceAdapter

  @Autowired
  private lateinit var progressionAdapter: UserQuizProgressionPersistenceAdapter

  @Test
  fun `like insert, find, unique conflict, then unlike deletes`() {
    runBlocking {
      val user = "user-${UUID.randomUUID()}"
      val quiz = UUID.randomUUID().toString()
      val like = UserQuizLikeDtoOut(UUID.randomUUID().toString(), user, quiz, LocalDateTime.now())

      assertThat(likeAdapter.handle(UserQuizLikedEvent(like)).isRight()).isTrue()
      assertThat((likeAdapter.findByUserAndQuiz(user, quiz) as Either.Right).value).isNotNull()
      assertThat((likeAdapter.findByUser(user) as Either.Right).value.size).isEqualTo(1)

      // Same (user, quiz) again violates the unique constraint.
      val duplicate = like.copy(id = UUID.randomUUID().toString())
      assertThat(likeAdapter.handle(UserQuizLikedEvent(duplicate)).isLeft()).isTrue()

      assertThat(likeAdapter.handle(QuizUnlikedEvent(user, quiz)).isRight()).isTrue()
      assertThat((likeAdapter.findByUserAndQuiz(user, quiz) as Either.Right).value).isNull()
    }
  }

  @Autowired
  private lateinit var jdbcTemplate: JdbcTemplate

  private val finishedAt: Instant = Instant.parse("2026-07-06T20:00:00Z")

  private fun newUser() = "user-${UUID.randomUUID()}"

  private fun newQuiz() = UUID.randomUUID().toString()

  private fun game(
    user: String,
    quiz: String,
    id: String = UUID.randomUUID().toString(),
    status: GameStatus = GameStatus.COMPLETED,
    finishedAt: Instant = this.finishedAt,
    errors: List<Triple<String, GameErrorReason, String?>> = emptyList(),
    questionCount: Int = 16,
    rightAnswerCount: Int = questionCount - errors.size,
  ): UserQuizGame = either<ValidationErrors, UserQuizGame> {
    UserQuizGame.of(
      id = UserQuizGameId.of(id),
      userId = UserId.of(user),
      quizId = QuizId.of(quiz),
      status = status,
      settings = GameSettings.of(GameLevel.EXPERT, 8, 1, GameNames.SCIENTIFIC, 20),
      questionCount = questionCount,
      rightAnswerCount = rightAnswerCount,
      durationSeconds = 150,
      startedAt = finishedAt.minusSeconds(180),
      finishedAt = finishedAt,
      errors = errors.map { (correct, reason, answered) -> UserQuizGameError.of(correct, reason, answered) },
    )
  }.getOrNull()!!

  private suspend fun record(game: UserQuizGame): GameRecording = (gameAdapter.record(game) as Either.Right).value

  // The id types have no structural equality, so games are compared in their DTO form.
  private suspend fun history(
    user: String,
    quiz: String? = null,
    status: GameStatus? = null,
    page: PageQuery = PageQuery(),
  ) = (gameAdapter.findPage(user, quiz, status, page) as Either.Right).value.map { it.toDtoOut() }

  private fun GameRecording.storedGame(): UserQuizGameDtoOut = (this as GameRecording.AlreadyRecorded).game.toDtoOut()

  private suspend fun progression(user: String, quiz: String) =
    (progressionAdapter.findByUserAndQuiz(user, quiz) as Either.Right).value

  @Test
  fun `a recorded game is read back with its settings, its numbers and its instants`() {
    runBlocking {
      val user = newUser()
      val quiz = newQuiz()
      val sent = game(user, quiz, errors = listOf(Triple("3W7ZK", GameErrorReason.WRONG_ANSWER, "6Z5L7")))

      assertThat(record(sent)).isInstanceOf(GameRecording.Created::class)

      val page = history(user)
      assertThat(page.totalElements).isEqualTo(1L)
      assertThat(page.items.single()).isEqualTo(sent.toDtoOut())
      assertThat(page.items.single().finishedAt).isEqualTo(Instant.parse("2026-07-06T20:00:00Z"))
    }
  }

  @Test
  fun `the statistics count the completed games of the user only`() {
    runBlocking {
      val user = newUser()
      val other = newUser()
      val quiz = newQuiz()
      val monday = Instant.parse("2026-12-21T00:00:00Z")
      val nextMonday = Instant.parse("2026-12-28T00:00:00Z")
      record(game(user, quiz, finishedAt = Instant.parse("2026-12-20T23:59:59Z")))
      record(game(user, quiz, finishedAt = monday))
      record(game(user, newQuiz(), finishedAt = Instant.parse("2026-12-25T21:00:00Z")))
      record(game(user, quiz, finishedAt = nextMonday))
      record(game(user, quiz, status = GameStatus.ABANDONED, finishedAt = Instant.parse("2026-12-23T10:00:00Z")))
      record(game(other, quiz, finishedAt = Instant.parse("2026-12-23T10:00:00Z")))

      assertThat((gameAdapter.countCompleted(user) as Either.Right).value).isEqualTo(4)
      assertThat((gameAdapter.countCompleted(newUser()) as Either.Right).value).isEqualTo(0)

      val endTimes = (gameAdapter.findCompletedEndTimes(user, monday, nextMonday) as Either.Right).value
      assertThat(endTimes.sorted()).containsExactly(monday, Instant.parse("2026-12-25T21:00:00Z"))
      assertThat((gameAdapter.findCompletedEndTimes(newUser(), monday, nextMonday) as Either.Right).value).isEmpty()
    }
  }

  @Test
  fun `mistakes keep their order, their reason and two identical ones`() {
    runBlocking {
      val user = newUser()
      val mistakes = listOf(
        Triple("3W7ZK", GameErrorReason.WRONG_ANSWER, "6Z5L7"),
        Triple("4XYZ", GameErrorReason.SKIPPED, null),
        Triple("3W7ZK", GameErrorReason.WRONG_ANSWER, "6Z5L7"),
        Triple("5ABC", GameErrorReason.TIME_UP, null),
      )
      record(game(user, newQuiz(), errors = mistakes))

      val stored = history(user).items.single().errors
      assertThat(stored.map { Triple(it.correctTaxonId, GameErrorReason.valueOf(it.reason.name), it.answeredTaxonId) }).isEqualTo(mistakes)
    }
  }

  @Test
  fun `a second sending returns the game first recorded and counts one completed game`() {
    runBlocking {
      val user = newUser()
      val quiz = newQuiz()
      val first = game(user, quiz)
      val again = game(user, quiz, id = first.id.value, questionCount = 8, finishedAt = finishedAt.plusSeconds(3600))

      assertThat(record(first)).isInstanceOf(GameRecording.Created::class)
      assertThat(record(again).storedGame()).isEqualTo(first.toDtoOut())

      assertThat(history(user).items).containsExactly(first.toDtoOut())
      assertThat(progression(user, quiz)!!.timesPlayed).isEqualTo(1L)
      assertThat(progression(user, quiz)!!.lastPlayedAt).isEqualTo(finishedAt)
    }
  }

  @Test
  fun `the same game sent twice at once is recorded once and neither sending fails`() {
    runBlocking {
      val user = newUser()
      val quiz = newQuiz()
      val sent = game(user, quiz)

      val outcomes = List(8) { async { gameAdapter.record(sent) } }.awaitAll()

      assertThat(outcomes.all { it.isRight() }).isTrue()
      assertThat(outcomes.count { (it as Either.Right).value is GameRecording.Created }).isEqualTo(1)
      assertThat(history(user).totalElements).isEqualTo(1L)
      assertThat(progression(user, quiz)!!.timesPlayed).isEqualTo(1L)
    }
  }

  @Test
  fun `the id of another user is refused and nothing is recorded`() {
    runBlocking {
      val owner = newUser()
      val other = newUser()
      val quiz = newQuiz()
      val owned = game(owner, quiz)
      record(owned)

      assertThat(record(game(other, quiz, id = owned.id.value))).isEqualTo(GameRecording.IdOwnedByAnotherUser)

      assertThat(history(other).items).isEmpty()
      assertThat(progression(other, quiz)).isNull()
      assertThat(history(owner).items).containsExactly(owned.toDtoOut())
    }
  }

  @Test
  fun `two completed games recorded at once on one quiz are both counted`() {
    runBlocking {
      val user = newUser()
      val quiz = newQuiz()

      val outcomes = List(8) { async { gameAdapter.record(game(user, quiz)) } }.awaitAll()

      assertThat(outcomes.all { it.isRight() }).isTrue()
      assertThat(history(user).totalElements).isEqualTo(8L)
      assertThat(progression(user, quiz)!!.timesPlayed).isEqualTo(8L)
    }
  }

  @Test
  fun `an older game sent late counts but keeps the last played time`() {
    runBlocking {
      val user = newUser()
      val quiz = newQuiz()
      record(game(user, quiz, finishedAt = finishedAt))
      record(game(user, quiz, finishedAt = finishedAt.minusSeconds(86_400)))

      assertThat(progression(user, quiz)!!.timesPlayed).isEqualTo(2L)
      assertThat(progression(user, quiz)!!.lastPlayedAt).isEqualTo(finishedAt)

      record(game(user, quiz, finishedAt = finishedAt.plusSeconds(60)))
      assertThat(progression(user, quiz)!!.lastPlayedAt).isEqualTo(finishedAt.plusSeconds(60))
    }
  }

  @Test
  fun `an abandoned game is recorded without a progression`() {
    runBlocking {
      val user = newUser()
      val quiz = newQuiz()
      record(game(user, quiz, status = GameStatus.ABANDONED, rightAnswerCount = 5))
      assertThat(history(user).totalElements).isEqualTo(1L)
      assertThat(progression(user, quiz)).isNull()

      record(game(user, quiz))
      record(game(user, quiz, status = GameStatus.ABANDONED, rightAnswerCount = 5, finishedAt = finishedAt.plusSeconds(60)))
      assertThat(progression(user, quiz)!!.timesPlayed).isEqualTo(1L)
      assertThat(progression(user, quiz)!!.lastPlayedAt).isEqualTo(finishedAt)
    }
  }

  @Test
  fun `a progression that cannot be written fails the recording and leaves no game`() {
    runBlocking {
      val user = newUser()
      val quiz = newQuiz()
      jdbcTemplate.execute(
        """
        CREATE FUNCTION refuse_progression() RETURNS trigger AS $$
        BEGIN RAISE EXCEPTION 'progression refused'; END; $$ LANGUAGE plpgsql;
        CREATE TRIGGER refuse_progression BEFORE INSERT OR UPDATE ON quiz_progression
        FOR EACH ROW WHEN (NEW.user_id = '$user') EXECUTE FUNCTION refuse_progression();
        """.trimIndent(),
      )
      try {
        val outcome = gameAdapter.record(game(user, quiz, errors = listOf(Triple("3W7ZK", GameErrorReason.SKIPPED, null))))

        assertThat(outcome.isLeft()).isTrue()
        assertThat(history(user).items).isEmpty()
        assertThat(
          jdbcTemplate.queryForObject("SELECT count(*) FROM quiz_game_error e JOIN quiz_game g ON g.id = e.game_id WHERE g.user_id = ?", Int::class.java, user),
        ).isEqualTo(0)
      } finally {
        jdbcTemplate.execute("DROP TRIGGER refuse_progression ON quiz_progression; DROP FUNCTION refuse_progression();")
      }
    }
  }

  @Test
  fun `the history is paginated, the latest end time first, then by id`() {
    runBlocking {
      val user = newUser()
      val quiz = newQuiz()
      val other = newQuiz()
      val oldest = game(user, quiz, finishedAt = finishedAt.minusSeconds(120))
      val twins = listOf(game(user, quiz, finishedAt = finishedAt), game(user, other, finishedAt = finishedAt))
        .sortedBy { it.id.value }
      val latest = game(user, other, status = GameStatus.ABANDONED, rightAnswerCount = 2, finishedAt = finishedAt.plusSeconds(120))
      (twins + oldest + latest).forEach { record(it) }

      val firstPage = history(user, page = PageQuery(page = 0, size = 3))
      assertThat(firstPage.items).containsExactly(latest.toDtoOut(), twins[0].toDtoOut(), twins[1].toDtoOut())
      assertThat(firstPage.totalElements).isEqualTo(4L)

      val secondPage = history(user, page = PageQuery(page = 1, size = 3))
      assertThat(secondPage.items).containsExactly(oldest.toDtoOut())
      assertThat(secondPage.totalElements).isEqualTo(4L)

      val onOneQuiz = history(user, quiz = quiz)
      assertThat(onOneQuiz.items.map { it.id }.toSet()).isEqualTo(setOf(oldest.id.value, twins.first { it.quizId.value == quiz }.id.value))
      assertThat(onOneQuiz.totalElements).isEqualTo(2L)

      assertThat(history(user, quiz = newQuiz()).items).isEmpty()
      assertThat(history(newUser()).totalElements).isEqualTo(0L)
    }
  }

  @Test
  fun `the history of one status lists and counts the games of that status only`() {
    runBlocking {
      val user = newUser()
      val quiz = newQuiz()
      val completed = (0 until 5).map { game(user, quiz, finishedAt = finishedAt.plusSeconds(it * 60L)) }
      val abandoned = (0 until 2).map {
        game(user, quiz, status = GameStatus.ABANDONED, rightAnswerCount = 2, finishedAt = finishedAt.plusSeconds(30 + it * 60L))
      }
      (completed + abandoned).forEach { record(it) }

      val completedOnly = history(user, status = GameStatus.COMPLETED)
      assertThat(completedOnly.items).isEqualTo(completed.reversed().map { it.toDtoOut() })
      assertThat(completedOnly.totalElements).isEqualTo(5L)

      val abandonedOnly = history(user, status = GameStatus.ABANDONED)
      assertThat(abandonedOnly.items).isEqualTo(abandoned.reversed().map { it.toDtoOut() })
      assertThat(abandonedOnly.totalElements).isEqualTo(2L)

      val everyStatus = history(user)
      assertThat(everyStatus.items.size).isEqualTo(7)
      assertThat(everyStatus.totalElements).isEqualTo(7L)
    }
  }

  @Test
  fun `the pages and the totals of one status ignore the games of the other status`() {
    runBlocking {
      val user = newUser()
      val quiz = newQuiz()
      val completed = (0 until 25).map { game(user, quiz, finishedAt = finishedAt.plusSeconds(it * 60L)) }
      completed.forEach { record(it) }
      repeat(10) {
        record(game(user, quiz, status = GameStatus.ABANDONED, rightAnswerCount = 2, finishedAt = finishedAt.plusSeconds(30 + it * 60L)))
      }

      val secondPage = history(user, status = GameStatus.COMPLETED, page = PageQuery(page = 1))

      assertThat(secondPage.items).isEqualTo(completed.take(5).reversed().map { it.toDtoOut() })
      assertThat(secondPage.totalElements).isEqualTo(25L)
      assertThat(secondPage.totalPages).isEqualTo(2)
    }
  }

  @Test
  fun `the status combines with the quiz filter`() {
    runBlocking {
      val user = newUser()
      val quizA = newQuiz()
      val quizB = newQuiz()
      val completedOnA = listOf(game(user, quizA), game(user, quizA, finishedAt = finishedAt.plusSeconds(60)))
      completedOnA.forEach { record(it) }
      record(game(user, quizA, status = GameStatus.ABANDONED, rightAnswerCount = 2, finishedAt = finishedAt.plusSeconds(120)))
      record(game(user, quizB, finishedAt = finishedAt.plusSeconds(180)))

      val listed = history(user, quiz = quizA, status = GameStatus.COMPLETED)

      assertThat(listed.items).isEqualTo(completedOnA.reversed().map { it.toDtoOut() })
      assertThat(listed.totalElements).isEqualTo(2L)
    }
  }

  @Test
  fun `the progression lists one entry per completed quiz`() {
    runBlocking {
      val user = newUser()
      val quizzes = listOf(newQuiz(), newQuiz())
      quizzes.forEach { record(game(user, it)) }

      val rows = (progressionAdapter.findByUser(user) as Either.Right).value
      assertThat(rows.map { it.quizId.value }.toSet()).isEqualTo(quizzes.toSet())
      assertThat(progression(user, quizzes.first())).isNotNull()
      assertThat(progression(user, newQuiz())).isNull()
    }
  }
}
