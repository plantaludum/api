package org.plantaludum.base.user.adapter.out.persistence

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.user.application.port.out.UserAvatarPort
import org.plantaludum.base.user.domain.GeneratedUserAvatar
import org.plantaludum.base.user.domain.UserAvatar
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.ext.workflowBoundary
import org.plantaludum.common.workflow.WorkflowError
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import java.time.Clock
import java.time.LocalDateTime
import java.time.ZoneOffset

internal class UserAvatarPersistenceAdapter(
    private val jdbc: NamedParameterJdbcTemplate,
    private val clock: Clock = Clock.systemUTC(),
) : UserAvatarPort {

    override suspend fun findRevision(userId: String): Either<WorkflowError, Int?> = withContextIO {
        either {
            workflowBoundary {
                jdbc.queryForList(
                    "SELECT revision FROM user_avatar WHERE user_id = :userId",
                    mapOf("userId" to userId),
                    Int::class.javaObjectType,
                ).firstOrNull()
            }
        }
    }

    override suspend fun find(userId: String): Either<WorkflowError, UserAvatar?> = withContextIO {
        either {
            workflowBoundary {
                jdbc.query(
                    "SELECT user_id, svg, revision FROM user_avatar WHERE user_id = :userId",
                    mapOf("userId" to userId),
                ) { rs, _ -> UserAvatar(rs.getString("user_id"), rs.getString("svg"), rs.getInt("revision")) }
                    .firstOrNull()
            }
        }
    }

    override suspend fun insertIfAbsent(avatar: GeneratedUserAvatar): Either<WorkflowError, Unit> = withContextIO {
        either {
            workflowBoundary {
                // Two first reads of the same account can both reach this statement. The second
                // one writes nothing, and its caller then reads the row of the first.
                jdbc.update(
                    """
                    INSERT INTO user_avatar (user_id, seed, style_version, svg, created_at)
                    VALUES (:userId, :seed, :styleVersion, :svg, :now)
                    ON CONFLICT (user_id) DO NOTHING
                    """.trimIndent(),
                    mapOf(
                        "userId" to avatar.userId,
                        "seed" to avatar.seed,
                        "styleVersion" to avatar.styleVersion,
                        "svg" to avatar.svg,
                        // The column is a TIMESTAMP without time zone, so the UTC time is written.
                        "now" to LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC),
                    ),
                )
            }
        }
    }
}
