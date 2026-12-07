package org.plantaludum.base.server.seeder

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.plantaludum.common.seeder.DemoIdentities
import org.plantaludum.common.seeder.SeederType
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate

/** EXP-02C: `user:demo-user-profiles` writes exactly the demo pool, idempotently, and owns only it. */
class DemoUserProfilesSeederTest : SeederTestSupport() {

    @Autowired lateinit var runner: SeederRunner
    @Autowired lateinit var jdbcTemplate: JdbcTemplate
    @Autowired lateinit var history: SeederHistoryRepository

    private val foreignId = "f0f0f0f0-0000-0000-0000-000000000001"

    private fun seedRows(): Int =
        jdbcTemplate.queryForObject("select count(*) from user_profile where source = 'SEED'", Int::class.java)!!

    @BeforeEach
    fun clean() {
        runner.down(SeederType.DEV, only = "user:demo-user-profiles")
        // The ledger is shared by every seeder test class (one database): undo the demo quizzes a
        // previous class may have left before wiping it, or their rows would outlive their entry.
        runner.down(SeederType.DEV, only = "quiz:demo-quizzes")
        history.deleteAll()
        jdbcTemplate.update("delete from user_profile where id = ?", foreignId)
    }

    @AfterEach
    fun tearDown() {
        jdbcTemplate.update("delete from user_profile where id = ?", foreignId)
    }

    @Test
    fun `up writes the 8 demo authors with their deterministic ids and usernames`() {
        runner.up(SeederType.DEV, only = "user:demo-user-profiles")
        assertThat(seedRows()).isEqualTo(8)
        DemoIdentities.authors.forEach { (id, username) ->
            assertThat(jdbcTemplate.queryForObject("select username from user_profile where id = ?", String::class.java, id))
                .isEqualTo(username)
        }
    }

    @Test
    fun `up and down are idempotent and down never touches a JWT row`() {
        jdbcTemplate.update(
            "insert into user_profile (id, username, source, source_as_of, created_at, updated_at) " +
                "values (?, 'real-user', 'JWT', now(), now(), now())",
            foreignId,
        )
        runner.up(SeederType.DEV, only = "user:demo-user-profiles")
        runner.replay("user:demo-user-profiles")
        assertThat(seedRows()).isEqualTo(8)

        runner.down(SeederType.DEV, only = "user:demo-user-profiles")
        runner.down(SeederType.DEV, only = "user:demo-user-profiles")
        assertThat(seedRows()).isEqualTo(0)
        assertThat(jdbcTemplate.queryForObject("select count(*) from user_profile where id = ?", Int::class.java, foreignId))
            .isEqualTo(1)
    }
}
