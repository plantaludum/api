package org.plantaludum.base.observation.adapter.out.persistence

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.observation.application.port.out.FindRandomPhotosPort
import org.plantaludum.base.observation.domain.License
import org.plantaludum.base.observation.domain.LicenseType
import org.plantaludum.base.observation.domain.MediaItem
import org.plantaludum.base.observation.domain.MediaType
import org.plantaludum.base.observation.domain.SpeciesPhoto
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.ext.workflowBoundary
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.workflow.WorkflowError
import org.springframework.jdbc.core.simple.JdbcClient
import java.time.LocalDate

/**
 * Draws photos over the whole `observation` table, which archive imports fill with millions of
 * rows. Above [sampleFrom] estimated rows, the draw reads a `TABLESAMPLE SYSTEM` sample of about
 * [sampledRows] rows, so that its cost does not grow with the table. Smaller tables, and samples
 * that hold fewer than [minimumSpecies] species, are drawn with a full `ORDER BY random()`.
 */
internal class RandomPhotosPersistenceAdapter(
    private val jdbcClient: JdbcClient,
    private val sampleFrom: Long = 50_000,
    private val sampledRows: Long = 20_000,
    private val minimumSpecies: Int = 20,
) : FindRandomPhotosPort {

    override suspend fun findRandomSpeciesPhotos(count: Int): Either<WorkflowError, List<SpeciesPhoto>> = withContextIO {
        either {
            val rows = workflowBoundary {
                val estimated = jdbcClient.sql("SELECT reltuples::bigint FROM pg_class WHERE oid = 'observation'::regclass")
                    .query(Long::class.java).single()
                val sampled = if (estimated >= sampleFrom) draw(count, sampledRows * 100.0 / estimated) else null
                if (sampled != null && sampled.size >= minOf(count, minimumSpecies)) sampled else draw(count, percent = null)
            }
            // The photos are decorative: a row that the domain refuses costs one photo, not the draw.
            rows.mapNotNull { it.toSpeciesPhoto().getOrNull() }
        }
    }

    private fun draw(count: Int, percent: Double?): List<PhotoRow> {
        val source = if (percent == null) "observation o"
            else "observation o TABLESAMPLE SYSTEM (CAST(:percent AS real))"
        // One random observation per species is picked first, then twice as many species as asked
        // are kept before the media lookup: each lookup is an index read, and the first photo of a
        // kept observation can be undisplayable, which drops its species from this draw.
        val statement = jdbcClient.sql(
            """
            WITH per_species AS (
                SELECT DISTINCT ON (coalesce(o.species_taxon_id, o.taxon_id))
                       coalesce(o.species_taxon_id, o.taxon_id) AS species_id, o.id, o.taxon_id
                  FROM $source
                 ORDER BY coalesce(o.species_taxon_id, o.taxon_id), random()
            ), candidates AS (
                SELECT * FROM per_species ORDER BY random() LIMIT :candidates
            )
            SELECT c.species_id, c.taxon_id, m.id AS media_id, m.type, m.url, m.license_type,
                   m.license_rights_holder, m.created_date
              FROM candidates c
             CROSS JOIN LATERAL (
                   SELECT m.* FROM observation_media m
                    WHERE m.observation_id = c.id AND $REUSABLE_MEDIA_PREDICATE
                    ORDER BY m.id
                    LIMIT 1
             ) m
             LIMIT :count
            """.trimIndent(),
        ).param("candidates", count * 2).param("count", count)
        return (if (percent == null) statement else statement.param("percent", percent.coerceAtMost(100.0)))
            .query { rs, _ ->
                PhotoRow(
                    speciesId = rs.getString("species_id"),
                    taxonId = rs.getString("taxon_id"),
                    mediaId = rs.getLong("media_id"),
                    type = rs.getString("type"),
                    url = rs.getString("url"),
                    licenseType = rs.getString("license_type"),
                    rightsHolder = rs.getString("license_rights_holder"),
                    createdDate = rs.getObject("created_date", LocalDate::class.java),
                )
            }
            .list()
    }

    private class PhotoRow(
        val speciesId: String,
        val taxonId: String,
        val mediaId: Long,
        val type: String,
        val url: String,
        val licenseType: String,
        val rightsHolder: String?,
        val createdDate: LocalDate?,
    ) {
        fun toSpeciesPhoto(): Either<ValidationErrors, SpeciesPhoto> = either {
            SpeciesPhoto(
                speciesId = TaxonId.of(speciesId),
                image = MediaItem.of(
                    id = mediaId,
                    taxonId = taxonId,
                    type = MediaType.valueOf(type),
                    url = url,
                    license = License(type = LicenseType.valueOf(licenseType), rightsHolder = rightsHolder),
                    createdDate = createdDate,
                ),
            )
        }
    }
}
