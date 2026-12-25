package org.plantaludum.base.observation.adapter.out.persistence

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.observation.application.port.out.DatasetInformationStorePort
import org.plantaludum.base.observation.application.port.out.FindPhotoSourcesPort
import org.plantaludum.base.observation.domain.DatasetInformation
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.ext.workflowBoundary
import org.plantaludum.common.workflow.WorkflowError
import org.springframework.jdbc.core.simple.JdbcClient
import java.sql.Timestamp
import java.time.Instant

internal class DatasetInformationPersistenceAdapter(
    private val jdbcClient: JdbcClient,
) : DatasetInformationStorePort, FindPhotoSourcesPort {

    // `observation.dataset_id` has no index on purpose, so one pass over the observations and
    // their media finds the datasets with a displayable photo. A lookup per dataset would scan
    // the whole table for each dataset that has none.
    override suspend fun refreshDisplayablePhotoFlags(): Either<WorkflowError, Int> = boundary {
        jdbcClient.sql(
            """
            WITH displayable AS (
                SELECT DISTINCT o.dataset_id
                  FROM observation o
                  JOIN observation_media m ON m.observation_id = o.id
                 WHERE o.dataset_id IS NOT NULL AND $REUSABLE_MEDIA_PREDICATE
            )
            UPDATE gbif_observation_dataset d
               SET has_displayable_photo = NOT d.has_displayable_photo
             WHERE d.has_displayable_photo <> EXISTS (SELECT 1 FROM displayable s WHERE s.dataset_id = d.id)
            """.trimIndent(),
        ).update()
    }

    override suspend fun findDueForReading(now: Instant, limit: Int): Either<WorkflowError, List<String>> = boundary {
        jdbcClient.sql(
            """
            SELECT dataset_key FROM gbif_observation_dataset
             WHERE metadata_next_read_at IS NULL OR metadata_next_read_at <= :now
             ORDER BY metadata_next_read_at NULLS FIRST, id
             LIMIT :limit
            """.trimIndent(),
        ).param("now", Timestamp.from(now)).param("limit", limit).query { rs, _ -> rs.getString("dataset_key") }.list()
    }

    override suspend fun storeCompleteReading(
        information: DatasetInformation,
        readAt: Instant,
        nextReadAt: Instant,
    ): Either<WorkflowError, Unit> = write {
        jdbcClient.sql(
            """
            UPDATE gbif_observation_dataset
               SET title = :title, doi = :doi, publisher_name = :publisher, license = :license, citation = :citation,
                   metadata_read_at = :readAt, metadata_next_read_at = :nextReadAt
             WHERE dataset_key = :key
            """.trimIndent(),
        ).datasetFields(information)
            .param("publisher", information.publisherName)
            .param("readAt", Timestamp.from(readAt))
            .param("nextReadAt", Timestamp.from(nextReadAt))
            .update()
    }

    override suspend fun storeReadingWithoutPublisher(information: DatasetInformation, nextReadAt: Instant): Either<WorkflowError, Unit> =
        write {
            jdbcClient.sql(
                """
                UPDATE gbif_observation_dataset
                   SET title = :title, doi = :doi, license = :license, citation = :citation, metadata_next_read_at = :nextReadAt
                 WHERE dataset_key = :key
                """.trimIndent(),
            ).datasetFields(information).param("nextReadAt", Timestamp.from(nextReadAt)).update()
        }

    override suspend fun postponeReading(datasetKey: String, nextReadAt: Instant): Either<WorkflowError, Unit> = write {
        jdbcClient.sql("UPDATE gbif_observation_dataset SET metadata_next_read_at = :nextReadAt WHERE dataset_key = :key")
            .param("key", datasetKey).param("nextReadAt", Timestamp.from(nextReadAt)).update()
    }

    override suspend fun findPhotoSources(page: PageQuery): Either<WorkflowError, PagedResult<DatasetInformation>> = boundary {
        val total = jdbcClient.sql("SELECT count(*) FROM gbif_observation_dataset WHERE has_displayable_photo")
            .query(Long::class.java).single()
        val items = jdbcClient.sql(
            """
            SELECT dataset_key, title, doi, publisher_name, license, citation
              FROM gbif_observation_dataset
             WHERE has_displayable_photo
             ORDER BY title IS NULL, lower(title), dataset_key
             LIMIT :limit OFFSET :offset
            """.trimIndent(),
        ).param("limit", page.safeSize).param("offset", page.offset)
            .query { rs, _ ->
                DatasetInformation.of(
                    datasetKey = rs.getString("dataset_key"),
                    title = rs.getString("title"),
                    doi = rs.getString("doi"),
                    publisherName = rs.getString("publisher_name"),
                    license = rs.getString("license"),
                    citation = rs.getString("citation"),
                )
            }
            .list()
        PagedResult.of(items, page, total)
    }

    private fun JdbcClient.StatementSpec.datasetFields(information: DatasetInformation): JdbcClient.StatementSpec =
        param("key", information.datasetKey)
            .param("title", information.title)
            .param("doi", information.doi)
            .param("license", information.license)
            .param("citation", information.citation)

    private suspend fun write(statement: () -> Int): Either<WorkflowError, Unit> = boundary { statement() }.map { }

    private suspend fun <T> boundary(block: () -> T): Either<WorkflowError, T> = withContextIO {
        either { workflowBoundary { block() } }
    }
}
