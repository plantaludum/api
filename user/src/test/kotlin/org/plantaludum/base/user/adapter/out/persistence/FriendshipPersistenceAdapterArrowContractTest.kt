package org.plantaludum.base.user.adapter.out.persistence

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.isEqualTo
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
import org.plantaludum.base.user.application.port.`in`.FriendRequestCancelledEvent
import org.plantaludum.base.user.application.port.`in`.FriendRequestRespondedEvent
import org.plantaludum.base.user.application.port.`in`.FriendRequestSentEvent
import org.plantaludum.base.user.application.port.`in`.FriendshipDtoOut
import org.plantaludum.base.user.application.port.`in`.FriendshipStatusDto
import org.plantaludum.base.user.domain.FriendshipStatus
import org.plantaludum.base.user.domain.RespondedFriendship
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
@EnableJdbcRepositories(basePackages = ["org.plantaludum.base.user.adapter.out.persistence"])
internal class FriendshipTestPersistenceConfig {
    @Bean
    fun friendshipPersistenceAdapter(
        friendshipRepository: FriendshipRepository,
        jdbcAggregateOperations: JdbcAggregateOperations,
    ): FriendshipPersistenceAdapter = FriendshipPersistenceAdapter(friendshipRepository, jdbcAggregateOperations)
}

@Testcontainers
@SpringBootTest(classes = [FriendshipTestPersistenceConfig::class])
class FriendshipPersistenceAdapterArrowContractTest {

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

        @JvmStatic
        @BeforeAll
        fun runMigrations() {
            DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
                val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
                Liquibase("db/changelog/user/db.changelog-user.yaml", ClassLoaderResourceAccessor(), database)
                    .update(Contexts())
            }
        }
    }

    @Autowired
    private lateinit var adapter: FriendshipPersistenceAdapter

    private fun pendingDto(id: String, lower: String = "aaaaaaaa", upper: String = "bbbbbbbb", requester: String = "aaaaaaaa") =
        FriendshipDtoOut(
            id = id,
            userA = lower,
            userB = upper,
            requestedBy = requester,
            status = FriendshipStatusDto.PENDING,
            createdAt = LocalDateTime.now(),
            respondedAt = null,
        )

    @Test
    fun `sends, finds by pair and by member, then accepts and cancels`() {
        runBlocking {
            val id = UUID.randomUUID().toString()
            assertThat(adapter.handle(FriendRequestSentEvent(pendingDto(id))).isRight()).isTrue()

            val byPair = adapter.findByPair("aaaaaaaa", "bbbbbbbb")
            assertThat((byPair as Either.Right).value).isNotNull()
            assertThat(byPair.value!!.id.value).isEqualTo(id)

            // pending shows up for a member
            val pending = (adapter.findPendingForUser("bbbbbbbb") as Either.Right).value
            assertThat(pending.size).isEqualTo(1)

            // accept -> update
            val acceptedDto = pendingDto(id).copy(status = FriendshipStatusDto.ACCEPTED, respondedAt = LocalDateTime.now())
            assertThat(adapter.handle(FriendRequestRespondedEvent(acceptedDto)).isRight()).isTrue()
            val reloaded = (adapter.findById(id) as Either.Right).value as RespondedFriendship
            assertThat(reloaded.status).isEqualTo(FriendshipStatus.ACCEPTED)
            assertThat((adapter.findAcceptedForUser("aaaaaaaa") as Either.Right).value.size).isEqualTo(1)

            // cancel -> delete
            assertThat(adapter.handle(FriendRequestCancelledEvent(id)).isRight()).isTrue()
            assertThat((adapter.findById(id) as Either.Right).value).isNull()
        }
    }

    @Test
    fun `the unique pair constraint rejects a second friendship for the same pair`() {
        runBlocking {
            val first = adapter.handle(FriendRequestSentEvent(pendingDto(UUID.randomUUID().toString(), lower = "uuuuuuuu", upper = "vvvvvvvv", requester = "uuuuuuuu")))
            assertThat(first.isRight()).isTrue()

            val second = adapter.handle(FriendRequestSentEvent(pendingDto(UUID.randomUUID().toString(), lower = "uuuuuuuu", upper = "vvvvvvvv", requester = "uuuuuuuu")))
            assertThat(second.isLeft()).isTrue()
        }
    }

    @Test
    fun `findById returns null for an unknown id`() {
        runBlocking {
            assertThat(((adapter.findById(UUID.randomUUID().toString())) as Either.Right).value).isNull()
        }
    }
}
