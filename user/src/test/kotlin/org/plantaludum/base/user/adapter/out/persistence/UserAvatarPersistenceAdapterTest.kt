package org.plantaludum.base.user.adapter.out.persistence

import arrow.core.Either
import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isInstanceOf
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
import org.plantaludum.base.user.UserId
import org.plantaludum.base.user.domain.GeneratedUserAvatar
import org.plantaludum.base.user.domain.ProfileSource
import org.plantaludum.base.user.domain.UserAvatar
import org.plantaludum.base.user.domain.UserProfile
import org.plantaludum.base.user.domain.Username
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.DriverManager
import java.time.Instant

class UserAvatarPersistenceAdapterTest {

    companion object {
        private val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:17-alpine").apply { start() }
        private lateinit var jdbc: NamedParameterJdbcTemplate

        @JvmStatic
        @BeforeAll
        fun migrate() {
            DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
                val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
                Liquibase("db/changelog/user/db.changelog-user.yaml", ClassLoaderResourceAccessor(), database).update(Contexts())
            }
            jdbc = NamedParameterJdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
        }
    }

    private val avatars by lazy { UserAvatarPersistenceAdapter(jdbc) }
    private val profiles by lazy { UserProfilePersistenceAdapter(jdbc) }
    private val userId = "00000000-0000-0000-0000-000000000001"

    @BeforeEach
    fun clean() {
        jdbc.update("DELETE FROM user_profile", emptyMap<String, Any>())
    }

    private fun recordProfile(source: ProfileSource = ProfileSource.JWT) = runBlocking {
        val profile = (either { UserProfile(UserId.of(userId), Username.of("instelce")) } as Either.Right).value
        profiles.upsert(profile, source, Instant.parse("2026-12-07T10:00:00Z"))
    }

    private fun insert(svg: String, styleVersion: String = "0.1.0") = runBlocking {
        avatars.insertIfAbsent(GeneratedUserAvatar(userId, seed = userId, styleVersion = styleVersion, svg = svg))
    }

    private fun avatar() = runBlocking { (avatars.find(userId) as Either.Right).value }

    private fun revision() = runBlocking { (avatars.findRevision(userId) as Either.Right).value }

    @Test
    fun `an account without an avatar has no revision and no image`() {
        recordProfile()

        assertThat(revision()).isNull()
        assertThat(avatar()).isNull()
    }

    @Test
    fun `an inserted avatar is read back with the first revision`() {
        recordProfile()

        assertThat(insert("<svg>first</svg>").isRight()).isTrue()

        assertThat(revision()).isEqualTo(1)
        assertThat(avatar()).isEqualTo(UserAvatar(userId, "<svg>first</svg>", 1))
        val row = jdbc.queryForMap("SELECT seed, style_version FROM user_avatar WHERE user_id = :id", mapOf("id" to userId))
        assertThat(row).isEqualTo(mapOf("seed" to userId, "style_version" to "0.1.0"))
    }

    @Test
    fun `a second insert keeps the first image`() {
        recordProfile()
        insert("<svg>first</svg>")

        assertThat(insert("<svg>second</svg>", styleVersion = "0.2.0").isRight()).isTrue()

        assertThat(avatar()).isEqualTo(UserAvatar(userId, "<svg>first</svg>", 1))
    }

    @Test
    fun `an avatar cannot be kept for an account without a profile`() {
        assertThat(insert("<svg>orphan</svg>")).isInstanceOf(Either.Left::class)
        assertThat(avatar()).isNull()
    }

    @Test
    fun `deleting the profile removes the avatar`() {
        recordProfile()
        insert("<svg>first</svg>")

        val deleted = runBlocking { (profiles.deleteUnlessSeed(userId) as Either.Right).value }

        assertThat(deleted).isTrue()
        assertThat(avatar()).isNull()
    }

    @Test
    fun `a seed profile keeps its avatar through the reconciliation delete`() {
        recordProfile(ProfileSource.SEED)
        insert("<svg>demo</svg>")

        val deleted = runBlocking { (profiles.deleteUnlessSeed(userId) as Either.Right).value }

        assertThat(deleted).isFalse()
        assertThat(avatar()).isEqualTo(UserAvatar(userId, "<svg>demo</svg>", 1))
    }
}
