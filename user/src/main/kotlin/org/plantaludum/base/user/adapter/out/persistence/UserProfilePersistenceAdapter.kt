package org.plantaludum.base.user.adapter.out.persistence

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.user.application.port.out.MatchedUserIds
import org.plantaludum.base.user.application.port.out.UserProfilePort
import org.plantaludum.base.user.domain.ProfileSource
import org.plantaludum.base.user.domain.RecordedUserProfile
import org.plantaludum.base.user.domain.UserProfile
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.ext.workflowBoundary
import org.plantaludum.common.persistence.FullTextSearch
import org.plantaludum.common.workflow.WorkflowError
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * Timestamps are stored as UTC `LocalDateTime` because the columns are `TIMESTAMP` without time
 * zone.
 *
 * The full-text search reuses [FullTextSearch]: the term is tokenized exactly like quiz titles and
 * matched against the generated `username_search` vector (GIN `idx_user_profile_username_search`).
 */
internal class UserProfilePersistenceAdapter(
    private val jdbc: NamedParameterJdbcTemplate,
    private val clock: Clock = Clock.systemUTC(),
) : UserProfilePort {

    override suspend fun findUsernames(ids: Set<String>): Either<WorkflowError, Map<String, String>> =
        withContextIO {
            either {
                if (ids.isEmpty()) return@either emptyMap()
                workflowBoundary {
                    jdbc.query(
                        "SELECT id, username FROM user_profile WHERE id IN (:ids)",
                        mapOf("ids" to ids),
                    ) { rs, _ -> rs.getString("id") to rs.getString("username") }.toMap()
                }
            }
        }

    override suspend fun findIdsByName(term: String, limit: Int): Either<WorkflowError, MatchedUserIds> =
        withContextIO {
            either {
                require(limit > 0) { "limit must be positive" }
                val tsQuery = workflowBoundary {
                    jdbc.queryForObject(FullTextSearch.tsQuerySql("term"), mapOf("term" to term), String::class.java)
                }.orEmpty()
                if (tsQuery.isEmpty()) return@either MatchedUserIds(emptyList(), truncated = false)
                val ids = workflowBoundary {
                    jdbc.queryForList(
                        "SELECT id FROM user_profile " +
                            "WHERE username_search @@ to_tsquery('${FullTextSearch.CONFIG}', :tsQuery) " +
                            "ORDER BY username, id LIMIT :limit",
                        // One more than the cap tells whether the result was truncated.
                        mapOf("tsQuery" to tsQuery, "limit" to limit + 1),
                        String::class.java,
                    ).filterNotNull()
                }
                MatchedUserIds(ids.take(limit), truncated = ids.size > limit)
            }
        }

    override suspend fun findRecorded(id: String): Either<WorkflowError, RecordedUserProfile?> = withContextIO {
        either {
            workflowBoundary {
                jdbc.query(
                    "SELECT id, username, created_at, registered_at FROM user_profile WHERE id = :id",
                    mapOf("id" to id),
                ) { rs, _ ->
                    RecordedUserProfile(
                        id = rs.getString("id"),
                        username = rs.getString("username"),
                        firstRecordedAt = instant(rs.getObject("created_at", LocalDateTime::class.java)),
                        registeredAt = rs.getObject("registered_at", LocalDateTime::class.java)?.let(::instant),
                    )
                }.firstOrNull()
            }
        }
    }

    override suspend fun upsert(
        profile: UserProfile,
        source: ProfileSource,
        asOf: Instant,
        registeredAt: Instant?,
    ): Either<WorkflowError, Boolean> = withContextIO {
        either {
            val now = utc(clock.instant())
            val written = workflowBoundary {
                jdbc.update(
                    """
                    INSERT INTO user_profile (id, username, source, source_as_of, registered_at, created_at, updated_at)
                    VALUES (:id, :username, :source, :asOf, :registeredAt, :now, :now)
                    ON CONFLICT (id) DO UPDATE
                      SET username = EXCLUDED.username, source = EXCLUDED.source,
                          source_as_of = EXCLUDED.source_as_of, updated_at = EXCLUDED.updated_at
                      WHERE user_profile.username IS DISTINCT FROM EXCLUDED.username
                        AND user_profile.source_as_of <= EXCLUDED.source_as_of
                    """.trimIndent(),
                    mapOf(
                        "id" to profile.id.value,
                        "username" to profile.username.value,
                        "source" to source.name,
                        "asOf" to utc(asOf),
                        "registeredAt" to registeredAt?.let(::utc),
                        "now" to now,
                    ),
                )
            }
            // A separate statement because the upsert above is skipped when the username is
            // unchanged or the stored value is fresher, and the date must be written in both cases.
            val dated = if (registeredAt == null) 0 else workflowBoundary {
                jdbc.update(
                    """
                    UPDATE user_profile SET registered_at = :registeredAt, updated_at = :now
                    WHERE id = :id AND registered_at IS DISTINCT FROM :registeredAt
                    """.trimIndent(),
                    mapOf("id" to profile.id.value, "registeredAt" to utc(registeredAt), "now" to now),
                )
            }
            written + dated > 0
        }
    }

    override suspend fun deleteUnlessSeed(id: String): Either<WorkflowError, Boolean> = withContextIO {
        either {
            workflowBoundary {
                jdbc.update(
                    "DELETE FROM user_profile WHERE id = :id AND source <> '${ProfileSource.SEED.name}'",
                    mapOf("id" to id),
                )
            } > 0
        }
    }

    override suspend fun findNonSeedIds(): Either<WorkflowError, Set<String>> = withContextIO {
        either {
            workflowBoundary {
                jdbc.queryForList(
                    "SELECT id FROM user_profile WHERE source <> '${ProfileSource.SEED.name}'",
                    emptyMap<String, Any>(),
                    String::class.java,
                ).filterNotNull().toSet()
            }
        }
    }

    private fun utc(instant: Instant): LocalDateTime = LocalDateTime.ofInstant(instant, ZoneOffset.UTC)

    private fun instant(utc: LocalDateTime): Instant = utc.toInstant(ZoneOffset.UTC)
}
