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
import org.plantaludum.base.user.application.port.`in`.BlockDtoOut
import org.plantaludum.base.user.application.port.`in`.UserBlockedEvent
import org.plantaludum.base.user.application.port.`in`.UserUnblockedEvent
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
internal class BlockTestPersistenceConfig {
    @Bean
    fun blockPersistenceAdapter(
        blockRepository: BlockRepository,
        jdbcAggregateOperations: JdbcAggregateOperations,
    ): BlockPersistenceAdapter = BlockPersistenceAdapter(blockRepository, jdbcAggregateOperations)
}

@Testcontainers
@SpringBootTest(classes = [BlockTestPersistenceConfig::class])
class BlockPersistenceAdapterArrowContractTest {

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
                Liquibase("db/changelog/user/db.changelog-user.yaml", ClassLoaderResourceAccessor(), database)
                    .update(Contexts())
            }
        }
    }

    @Autowired
    private lateinit var adapter: BlockPersistenceAdapter

    private fun blockDto(id: String, blocker: String = "aaaaaaaa", blocked: String = "bbbbbbbb") =
        BlockDtoOut(id = id, blocker = blocker, blocked = blocked, createdAt = LocalDateTime.now())

    @Test
    fun `blocks, finds, then unblocks`() {
        runBlocking {
            val id = UUID.randomUUID().toString()
            assertThat(adapter.handle(UserBlockedEvent(blockDto(id, blocker = "blocker01", blocked = "blocked01"))).isRight()).isTrue()

            val found = adapter.findByBlockerAndBlocked("blocker01", "blocked01")
            assertThat((found as Either.Right).value).isNotNull()
            assertThat((adapter.findByBlocker("blocker01") as Either.Right).value.size).isEqualTo(1)

            assertThat(adapter.handle(UserUnblockedEvent("blocker01", "blocked01")).isRight()).isTrue()
            assertThat((adapter.findByBlockerAndBlocked("blocker01", "blocked01") as Either.Right).value).isNull()
        }
    }

    @Test
    fun `the unique constraint rejects a duplicate block`() {
        runBlocking {
            assertThat(adapter.handle(UserBlockedEvent(blockDto(UUID.randomUUID().toString(), blocker = "dupblkr0", blocked = "dupblkd0"))).isRight()).isTrue()
            val second = adapter.handle(UserBlockedEvent(blockDto(UUID.randomUUID().toString(), blocker = "dupblkr0", blocked = "dupblkd0")))
            assertThat(second.isLeft()).isTrue()
        }
    }
}
