package org.plantaludum.base.quiz.adapter.out.persistence

import org.plantaludum.base.quiz.adapter.out.persistence.like.UserQuizLikePersistenceAdapter
import org.plantaludum.base.quiz.adapter.out.persistence.like.UserQuizLikeRepository
import org.plantaludum.base.quiz.adapter.out.persistence.game.UserQuizGamePersistenceAdapter
import org.plantaludum.base.quiz.adapter.out.persistence.game.UserQuizGameRepository
import org.plantaludum.base.quiz.adapter.out.persistence.progression.UserQuizProgressionPersistenceAdapter
import org.plantaludum.base.quiz.adapter.out.persistence.progression.UserQuizProgressionRepository

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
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
import org.junit.jupiter.api.Test
import org.plantaludum.base.quiz.application.port.`in`.GameStatusDto
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameDtoOut
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameErrorDtoOut
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameRecordedEvent
import org.plantaludum.base.quiz.application.port.`in`.UserQuizLikeDtoOut
import org.plantaludum.base.quiz.application.port.`in`.UserQuizLikedEvent
import org.plantaludum.base.quiz.application.port.`in`.UserQuizProgressionDtoOut
import org.plantaludum.base.quiz.application.port.`in`.UserQuizProgressionUpdatedEvent
import org.plantaludum.base.quiz.application.port.`in`.QuizUnlikedEvent
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.jdbc.core.JdbcAggregateOperations
import org.springframework.data.jdbc.repository.config.EnableJdbcRepositories
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.sql.DriverManager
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
  fun quizGamePersistenceAdapter(repo: UserQuizGameRepository, ops: JdbcAggregateOperations) =
    UserQuizGamePersistenceAdapter(repo, ops)

  @Bean
  fun quizProgressionPersistenceAdapter(repo: UserQuizProgressionRepository, ops: JdbcAggregateOperations) =
    UserQuizProgressionPersistenceAdapter(repo, ops)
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

  @Test
  fun `game insert persists nested errors, then finds by user and by user-and-quiz`() {
    runBlocking {
      val user = "user-${UUID.randomUUID()}"
      val quiz = UUID.randomUUID().toString()
      val now = LocalDateTime.now()
      val game = UserQuizGameDtoOut(
        id = UUID.randomUUID().toString(),
        userId = user,
        quizId = quiz,
        status = GameStatusDto.COMPLETED,
        score = 80,
        durationSeconds = 150,
        startedAt = now.minusMinutes(3),
        finishedAt = now,
        errors = listOf(UserQuizGameErrorDtoOut("1", "2"), UserQuizGameErrorDtoOut("3", "4")),
      )

      assertThat(gameAdapter.handle(UserQuizGameRecordedEvent(game)).isRight()).isTrue()

      val byUser = (gameAdapter.findByUser(user) as Either.Right).value
      assertThat(byUser.size).isEqualTo(1)
      assertThat(byUser.first().errors.size).isEqualTo(2)

      val byUserAndQuiz = (gameAdapter.findByUserAndQuiz(user, quiz) as Either.Right).value
      assertThat(byUserAndQuiz.size).isEqualTo(1)
    }
  }

  @Test
  fun `progression insert then upsert updates the stats in place`() {
    runBlocking {
      val user = "user-${UUID.randomUUID()}"
      val quiz = UUID.randomUUID().toString()
      val id = UUID.randomUUID().toString()
      val now = LocalDateTime.now()

      val first = UserQuizProgressionDtoOut(id, user, quiz, bestScore = 50, timesPlayed = 1, lastPlayedAt = now)
      assertThat(progressionAdapter.handle(UserQuizProgressionUpdatedEvent(first)).isRight()).isTrue()

      // Same id + (user, quiz): upsert path updates rather than inserting a second row.
      val updated = first.copy(bestScore = 90, timesPlayed = 2, lastPlayedAt = now.plusDays(1))
      assertThat(progressionAdapter.handle(UserQuizProgressionUpdatedEvent(updated)).isRight()).isTrue()

      val rows = (progressionAdapter.findByUser(user) as Either.Right).value
      assertThat(rows.size).isEqualTo(1)
      assertThat(rows.first().bestScore).isEqualTo(90)
      assertThat(rows.first().timesPlayed).isEqualTo(2)

      val single = (progressionAdapter.findByUserAndQuiz(user, quiz) as Either.Right).value
      assertThat(single).isNotNull()
      assertThat(single!!.bestScore < 90).isFalse()
    }
  }
}
