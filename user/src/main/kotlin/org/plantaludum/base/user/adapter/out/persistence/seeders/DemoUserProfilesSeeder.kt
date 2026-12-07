package org.plantaludum.base.user.adapter.out.persistence.seeders

import org.plantaludum.common.seeder.DemoIdentities
import org.plantaludum.common.seeder.Seeder
import org.plantaludum.common.seeder.SeederType
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Component
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * DEV seeder (EXP-02C): profile-mirror rows of the demo author pool ([DemoIdentities]), so that the
 * demo quizzes (`quiz:demo-quizzes`, order 30) have searchable, displayable author names. Runs
 * before them (order 20). Rows are `source = 'SEED'` with the epoch as freshness: never deleted by
 * the Keycloak reconciliation, overwritable by any real value.
 *
 * Idempotent: [up] upserts the 8 rows but never takes over a non-SEED row with the same id; [down]
 * deletes exactly those 8 ids, and only while they are still SEED rows.
 */
@Component
internal class DemoUserProfilesSeeder(
    private val jdbc: NamedParameterJdbcTemplate,
) : Seeder {

    override val module = "user"
    override val name = "demo-user-profiles"
    override val type = SeederType.DEV
    override val order = 20

    override fun up() {
        val now = LocalDateTime.now(ZoneOffset.UTC)
        val epoch = LocalDateTime.ofEpochSecond(0, 0, ZoneOffset.UTC)
        DemoIdentities.authors.forEach { (id, username) ->
            jdbc.update(
                """
                INSERT INTO user_profile (id, username, source, source_as_of, created_at, updated_at)
                VALUES (:id, :username, 'SEED', :epoch, :now, :now)
                ON CONFLICT (id) DO UPDATE
                  SET username = EXCLUDED.username, updated_at = EXCLUDED.updated_at
                  WHERE user_profile.source = 'SEED'
                """.trimIndent(),
                mapOf("id" to id, "username" to username, "epoch" to epoch, "now" to now),
            )
        }
    }

    override fun down() {
        jdbc.update(
            "DELETE FROM user_profile WHERE id IN (:ids) AND source = 'SEED'",
            mapOf("ids" to DemoIdentities.authors.keys),
        )
    }
}
