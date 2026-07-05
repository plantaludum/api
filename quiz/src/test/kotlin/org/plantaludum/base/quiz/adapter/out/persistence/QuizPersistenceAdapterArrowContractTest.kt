package org.plantaludum.base.quiz.adapter.out.persistence

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.isTrue
import kotlinx.coroutines.runBlocking
import liquibase.Contexts
import liquibase.Liquibase
import liquibase.database.DatabaseFactory
import liquibase.database.jvm.JdbcConnection
import liquibase.resource.ClassLoaderResourceAccessor
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.plantaludum.base.quiz.application.port.`in`.QuizCreatedEvent
import org.plantaludum.base.quiz.application.port.`in`.QuizDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizSpeciesDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizType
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

// Boots a minimal local context instead of QuizModuleConfig (in the config package) so this
// adapter-package test doesn't cross the "adapter must not depend on config" ArchUnit boundary.
@Configuration
@EnableAutoConfiguration
@EnableJdbcRepositories(basePackages = ["org.plantaludum.base.quiz.adapter.out.persistence"])
internal class TestPersistenceConfig {
  @Bean
  fun quizPersistenceAdapter(quizRepository: QuizRepository, jdbcAggregateOperations: JdbcAggregateOperations): QuizPersistenceAdapter =
    QuizPersistenceAdapter(quizRepository, jdbcAggregateOperations)
}

@Testcontainers
@SpringBootTest(classes = [TestPersistenceConfig::class])
class QuizPersistenceAdapterArrowContractTest {

  companion object {
    @Container
    @JvmStatic
    val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:16-alpine")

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
  fun `findById returns null for an unknown id`() {
    runBlocking {
      val result = quizPersistenceAdapter.findById(UUID.randomUUID().toString())
      assertThat(result.isRight()).isTrue()
      assertThat((result as Either.Right).value).isEqualTo(null)
    }
  }
}
