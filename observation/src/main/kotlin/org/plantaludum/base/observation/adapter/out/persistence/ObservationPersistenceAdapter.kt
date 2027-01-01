package org.plantaludum.base.observation.adapter.out.persistence

import arrow.core.Either
import arrow.core.nonEmptyListOf
import arrow.core.raise.either
import org.plantaludum.base.observation.application.port.out.FindMediaPort
import org.plantaludum.base.observation.application.port.out.FindObservationPort
import org.plantaludum.base.observation.application.port.out.FindTaxonPhotosPort
import org.plantaludum.base.observation.application.port.out.ObservationEventPort
import org.plantaludum.base.observation.domain.CachedObservation
import org.plantaludum.base.observation.domain.GbifReference
import org.plantaludum.base.observation.domain.License
import org.plantaludum.base.observation.domain.LicenseType
import org.plantaludum.base.observation.domain.Location
import org.plantaludum.base.observation.domain.MediaItem
import org.plantaludum.base.observation.domain.MediaReusePolicy
import org.plantaludum.base.observation.domain.MediaType
import org.plantaludum.base.observation.domain.Observation
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.ext.workflowBoundary
import org.plantaludum.common.types.ValidationError
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.workflow.WorkflowError
import org.plantaludum.common.workflow.WorkflowValidationError
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Types
import java.time.LocalDate
import java.time.LocalTime

internal class ObservationPersistenceAdapter(
    private val observationRepository: ObservationRepository,
    private val jdbcClient: JdbcClient,
    transactionManager: PlatformTransactionManager,
    private val datasets: GbifDatasetDictionary = GbifDatasetDictionary(jdbcClient),
) : FindObservationPort, FindMediaPort, FindTaxonPhotosPort, ObservationEventPort {
    private val transaction = TransactionTemplate(transactionManager)

    override suspend fun findByGbifId(gbifId: Long): Either<WorkflowError, Observation?> = withContextIO {
        either {
            val entity = workflowBoundary { observationRepository.findByGbifId(gbifId) } ?: return@either null
            entity.toDomain().bind()
        }
    }

    override suspend fun findByGbifIds(gbifIds: Collection<Long>): Either<WorkflowError, List<Observation>> = withContextIO {
        either {
            if (gbifIds.isEmpty()) return@either emptyList()
            workflowBoundary { observationRepository.findByGbifIdIn(gbifIds.toSet()) }.map { it.toDomain().bind() }
        }
    }

    override suspend fun findByIds(ids: Collection<Long>): Either<WorkflowError, List<Observation>> = withContextIO {
        either {
            if (ids.isEmpty()) return@either emptyList()
            workflowBoundary { loadByIds(ids.toSet()) }.map { it.toDomain().bind() }
        }
    }

    override suspend fun findDisplayCandidates(
        taxonIds: Collection<String>,
        perTaxon: Int,
        reuse: MediaReusePolicy,
    ): Either<WorkflowError, Map<String, List<Observation>>> = withContextIO {
        either { candidates(taxonIds.distinct(), perTaxon, reuse).bind() }
    }

    /**
     * The ids of the taxon are shuffled before the images are checked: checking the image of every
     * observation of a species that has thousands of them costs more than the shuffle, and the
     * walk stops at [perTaxon]. `OFFSET 0` keeps the planner from moving the checks below the sort.
     */
    override suspend fun drawDisplayCandidates(
        taxonIds: Collection<String>,
        perTaxon: Int,
        seen: Map<String, List<Long>>,
    ): Either<WorkflowError, Map<String, List<Observation>>> = withContextIO {
        either {
            val requested = taxonIds.distinct()
            if (perTaxon <= 0) return@either requested.associateWith { emptyList() }
            val seenPairs = requested.flatMap { taxonId -> seen[taxonId].orEmpty().map { taxonId to it } }
            val drawn = workflowBoundary {
                val freshByTaxon = jdbcClient.sql(
                    """
                    SELECT t.id AS requested_id, d.id AS observation_id
                    FROM unnest(:taxonIds::varchar[]) AS t (id)
                    CROSS JOIN LATERAL (
                        SELECT coalesce(array_agg(s.id), '{}') AS ids
                        FROM unnest(:seenTaxonIds::varchar[], :seenIds::bigint[]) AS s (taxon_id, id)
                        WHERE s.taxon_id = t.id
                    ) seen
                    CROSS JOIN LATERAL (
                        SELECT o.id FROM (
                            SELECT u.id FROM (
                                SELECT id FROM observation WHERE species_taxon_id = t.id
                                UNION
                                SELECT id FROM observation WHERE taxon_id = t.id
                            ) u
                            ORDER BY random()
                            OFFSET 0
                        ) o
                        WHERE o.id <> ALL(seen.ids) AND $REUSABLE_IMAGE
                        LIMIT :limit
                    ) d
                    """.trimIndent()
                )
                    .param("taxonIds", requested.toTypedArray(), Types.ARRAY)
                    .param("seenTaxonIds", seenPairs.map { it.first }.toTypedArray(), Types.ARRAY)
                    .param("seenIds", seenPairs.map { it.second }.toTypedArray(), Types.ARRAY)
                    .param("limit", perTaxon)
                    .query { row, _ -> row.getString("requested_id") to row.getLong("observation_id") }
                    .list()
                    .groupBy({ it.first }, { it.second })
                requested.associateWith { taxonId ->
                    val seenIds = seen[taxonId].orEmpty().toTypedArray()
                    val fresh = freshByTaxon[taxonId].orEmpty()
                    if (fresh.size >= perTaxon || seenIds.isEmpty()) return@associateWith fresh
                    fresh + jdbcClient.sql(
                        """
                        SELECT o.id FROM (
                            SELECT s.id, max(s.rank) AS rank FROM unnest(:seen::bigint[]) WITH ORDINALITY AS s (id, rank) GROUP BY s.id
                        ) latest
                        JOIN observation o ON o.id = latest.id
                        WHERE (o.species_taxon_id = :taxonId OR o.taxon_id = :taxonId) AND $REUSABLE_IMAGE
                        ORDER BY latest.rank
                        LIMIT :limit
                        """.trimIndent()
                    )
                        .param("taxonId", taxonId)
                        .param("seen", seenIds, Types.ARRAY)
                        .param("limit", perTaxon - fresh.size)
                        .query { row, _ -> row.getLong(1) }
                        .list()
                }
            }
            val ids = drawn.values.flatten().toSet()
            val byId = if (ids.isEmpty()) emptyMap() else
                workflowBoundary { loadByIds(ids) }.map { it.toDomain().bind() }.associateBy { it.id.value }
            drawn.mapValues { (_, observationIds) -> observationIds.mapNotNull(byId::get) }
        }
    }

    override suspend fun countByTaxonId(taxonId: String): Either<WorkflowError, Int> = withContextIO {
        either {
            workflowBoundary {
                jdbcClient.sql("SELECT count(*) FROM observation WHERE taxon_id = :taxonId OR species_taxon_id = :taxonId")
                    .param("taxonId", taxonId)
                    .query(Int::class.java)
                    .single()
            }
        }
    }

    override suspend fun findDisplayablePage(taxonId: String, page: PageQuery): Either<WorkflowError, PagedResult<Observation>> =
        withContextIO {
            either {
                val (total, ids) = workflowBoundary {
                    val total = jdbcClient.sql("SELECT count(*) FROM observation o WHERE $OF_TAXON AND $REUSABLE_IMAGE")
                        .param("taxonId", taxonId)
                        .query(Long::class.java)
                        .single()
                    val ids = jdbcClient.sql(
                        """
                        SELECT o.id FROM observation o
                        WHERE $OF_TAXON AND $REUSABLE_IMAGE
                        ORDER BY o.event_date DESC, o.id DESC
                        LIMIT :limit OFFSET :offset
                        """.trimIndent()
                    )
                        .param("taxonId", taxonId)
                        .param("limit", page.safeSize)
                        .param("offset", page.offset)
                        .query { row, _ -> row.getLong(1) }
                        .list()
                    total to ids
                }
                val byId = workflowBoundary { loadByIds(ids.toSet()) }.map { it.toDomain().bind() }.associateBy { it.id.value }
                PagedResult.of(ids.mapNotNull(byId::get), page, total)
            }
        }

    override suspend fun findImagesByTaxonId(taxonId: String, limit: Int, reuse: MediaReusePolicy): Either<WorkflowError, List<MediaItem>> =
        withContextIO {
            either {
                candidates(listOf(taxonId), limit, reuse).bind()[taxonId].orEmpty()
                    .asSequence()
                    .flatMap { observation -> observation.media.sortedBy { it.id }.asSequence() }
                    .filter { it.matches(reuse) }
                    .take(limit)
                    .toList()
            }
        }

    override suspend fun findFirstImageByTaxonIds(taxonIds: List<String>, reuse: MediaReusePolicy): Either<WorkflowError, Map<String, MediaItem>> =
        withContextIO {
            either {
                candidates(taxonIds.distinct(), 1, reuse).bind()
                    .mapNotNull { (taxonId, observations) ->
                        observations.firstOrNull()?.media?.filter { it.matches(reuse) }?.minByOrNull { it.id }?.let { taxonId to it }
                    }
                    .toMap()
            }
        }

    /**
     * One query, two index ranges per taxon: the observations whose species is the taxon and those
     * whose exact taxon is it, each cut at [perTaxon] by `(…, id)` index order, then merged and cut
     * again. The full observations are then loaded by id, so at most `taxa × perTaxon` aggregates
     * are read whatever the size of the cache.
     */
    private suspend fun candidates(
        taxonIds: List<String>,
        perTaxon: Int,
        reuse: MediaReusePolicy,
    ): Either<WorkflowError, Map<String, List<Observation>>> = either {
        if (taxonIds.isEmpty() || perTaxon <= 0) return@either taxonIds.associateWith { emptyList() }
        val media = if (reuse == MediaReusePolicy.REUSABLE_ONLY) REUSABLE_IMAGE else ANY_IMAGE
        val pairs = workflowBoundary {
            jdbcClient.sql(
                """
                SELECT t.id AS requested_id, c.id AS observation_id
                FROM unnest(ARRAY[:taxonIds]::varchar[]) AS t (id)
                CROSS JOIN LATERAL (
                    SELECT u.id FROM (
                        (SELECT o.id FROM observation o WHERE o.species_taxon_id = t.id AND $media ORDER BY o.id LIMIT :perTaxon)
                        UNION
                        (SELECT o.id FROM observation o WHERE o.taxon_id = t.id AND $media ORDER BY o.id LIMIT :perTaxon)
                    ) u
                    ORDER BY u.id
                    LIMIT :perTaxon
                ) c
                """.trimIndent()
            )
                .param("taxonIds", taxonIds)
                .param("perTaxon", perTaxon)
                .query { rs, _ -> rs.getString("requested_id") to rs.getLong("observation_id") }
                .list()
        }
        val ids = pairs.map { it.second }.toSet()
        val byId = if (ids.isEmpty()) emptyMap() else
            workflowBoundary { loadByIds(ids) }.map { it.toDomain().bind() }.associateBy { it.id.value }
        val grouped = pairs.groupBy({ it.first }, { it.second })
        taxonIds.associateWith { taxonId -> grouped[taxonId].orEmpty().sorted().mapNotNull(byId::get) }
    }

    /**
     * Reads the observations and their media in two queries. The repository would read the media
     * of each observation in a query of its own.
     */
    private fun loadByIds(ids: Set<Long>): List<ObservationEntity> {
        if (ids.isEmpty()) return emptyList()
        val idArray = ids.toTypedArray()
        val media = jdbcClient.sql(
            """
            SELECT observation_id, id, type, url, license_type, license_rights_holder, created_date
            FROM observation_media WHERE observation_id = ANY(:ids::bigint[]) ORDER BY id
            """.trimIndent()
        )
            .param("ids", idArray, Types.ARRAY)
            .query { rs, _ ->
                rs.getLong("observation_id") to MediaRecord(
                    id = rs.getLong("id"),
                    type = rs.getString("type"),
                    url = rs.getString("url"),
                    licenseType = rs.getString("license_type"),
                    licenseRightsHolder = rs.getString("license_rights_holder"),
                    createdDate = rs.getObject("created_date", LocalDate::class.java),
                )
            }
            .list()
            .groupBy({ it.first }, { it.second })
        return jdbcClient.sql(
            """
            SELECT id, taxon_id, species_taxon_id, gbif_id, dataset_id, event_date, event_time, recorded_by,
                   decimal_latitude, decimal_longitude, country_code, locality, institution_code, source_url
            FROM observation WHERE id = ANY(:ids::bigint[])
            """.trimIndent()
        )
            .param("ids", idArray, Types.ARRAY)
            .query { rs, _ ->
                val id = rs.getLong("id")
                ObservationEntity(
                    id = id,
                    taxonId = rs.getString("taxon_id"),
                    speciesTaxonId = rs.getString("species_taxon_id"),
                    gbifId = rs.getLong("gbif_id"),
                    datasetId = rs.getObject("dataset_id", Int::class.javaObjectType),
                    eventDate = rs.getObject("event_date", LocalDate::class.java),
                    eventTime = rs.getObject("event_time", LocalTime::class.java),
                    recordedBy = rs.getString("recorded_by"),
                    decimalLatitude = rs.getObject("decimal_latitude", Double::class.javaObjectType),
                    decimalLongitude = rs.getObject("decimal_longitude", Double::class.javaObjectType),
                    countryCode = rs.getString("country_code"),
                    locality = rs.getString("locality"),
                    institutionCode = rs.getString("institution_code"),
                    sourceUrl = rs.getString("source_url"),
                    media = media[id].orEmpty().toSet(),
                )
            }
            .list()
    }

    // Both image queries return images only; REUSABLE_ONLY additionally restricts to reuse-permitting
    // licenses (the only ones that may be served), ANY keeps every image regardless of license.
    private fun MediaItem.matches(reuse: MediaReusePolicy): Boolean =
        if (reuse == MediaReusePolicy.REUSABLE_ONLY) isReusableImage() else isImage()

    override suspend fun saveAll(observations: List<Observation>): Either<WorkflowError, List<Observation>> = withContextIO {
        either {
            ensureDisplayableMedia(observations).bind()
            observations.mapNotNull { observation ->
                val saved = workflowBoundary {
                    transaction.execute {
                        lockOccurrenceIds(jdbcClient, listOf(observation.gbifRef.gbifId))
                        val allowed = excludeDeniedMedia(observation)
                        if (!allowed.hasUsableMedia()) return@execute null
                        observationRepository.save(allowed.toEntity())
                    }
                }
                saved?.toDomain()?.bind()
            }
        }
    }

    override suspend fun refreshAll(observations: List<Observation>): Either<WorkflowError, List<Observation>> = withContextIO {
        either {
            ensureDisplayableMedia(observations).bind()
            observations.map { observation ->
                val saved = workflowBoundary { observationRepository.save(observation.toEntity(id = observation.id.value)) }
                saved.toDomain().bind()
            }
        }
    }

    override suspend fun refreshIfUnchanged(before: Observation, after: Observation): Either<WorkflowError, Boolean> =
        withContextIO {
            either {
                if (!after.addsNdEvidenceTo(before)) ensureDisplayableMedia(listOf(after)).bind()
                workflowBoundary {
                    transaction.execute {
                        val species = before.speciesTaxonId?.value ?: before.taxonId.value
                        jdbcClient.sql("SELECT species_id FROM species_enrichment WHERE species_id = :species FOR UPDATE")
                            .param("species", species).query(String::class.java).optional()
                        // An import prohibits media under this lock without locking the row read below.
                        lockOccurrenceIds(jdbcClient, listOf(before.gbifRef.gbifId))
                        val parent = jdbcClient.sql("SELECT id FROM observation WHERE id = :id FOR UPDATE")
                            .param("id", before.id.value).query(Long::class.javaObjectType).optional()
                        if (parent.isEmpty) return@execute false
                        val current = observationRepository.findById(before.id.value).orElseThrow()
                        if (current != before.toEntity(before.id.value).copy(
                                media = before.media.map { media -> media.toRecord().copy(id = media.id) }.toSet(),
                            )
                        ) return@execute false
                        val allowed = excludeDeniedMedia(after)
                        if (!allowed.hasUsableMedia() && !allowed.addsNdEvidenceTo(before)) return@execute false
                        observationRepository.save(allowed.toEntity(before.id.value))
                        jdbcClient.sql("UPDATE species_enrichment SET batch_media_revision = batch_media_revision + 1 WHERE species_id = :species")
                            .param("species", species).update()
                        true
                    } == true
                }
            }
        }

    private fun excludeDeniedMedia(observation: Observation): Observation {
        val blocked = jdbcClient.sql("SELECT url FROM observation_media_permanent_denial WHERE gbif_id = :id")
            .param("id", observation.gbifRef.gbifId).query { row, _ -> row.getString(1) }.list().toHashSet()
        val known = observation.withoutUnknownLicences()
        return known.withMedia(known.media.filter { it.url.value !in blocked || !it.isReusableImage() })
    }

    /**
     * Last line of the media-only rule: an observation is stored only with at least one image
     * under a reusable licence. The earlier lines are the GBIF query filter (`StillImage` and
     * reusable licences), `toObservation` dropping records without an image, and the use cases
     * filtering on [Observation.hasUsableMedia]. The whole batch is checked before the first
     * write, so a rejected batch writes nothing.
     *
     * Rows already stored are not checked here: an observation that lost its usable media before
     * this rule existed stays as it is until it is written again.
     */
    private fun ensureDisplayableMedia(observations: List<Observation>): Either<WorkflowError, Unit> {
        val withoutMedia = observations.filterNot { it.hasUsableMedia() }
        if (withoutMedia.isEmpty()) return Either.Right(Unit)
        val gbifIds = withoutMedia.joinToString { it.gbifRef.gbifId.toString() }
        return Either.Left(
            WorkflowValidationError(nonEmptyListOf(ValidationError("observations without a displayable image: $gbifIds"))),
        )
    }

    private fun ObservationEntity.toDomain(): Either<WorkflowError, Observation> =
        either<ValidationErrors, Observation> {
            CachedObservation.of(
                id = id!!,
                taxonId = taxonId,
                speciesTaxonId = speciesTaxonId,
                gbifRef = GbifReference.of(gbifId, datasetId?.let(datasets::keyOf), institutionCode, sourceUrl),
                eventDate = eventDate,
                eventTime = eventTime,
                recordedBy = recordedBy,
                location = Location(
                    decimalLatitude = decimalLatitude,
                    decimalLongitude = decimalLongitude,
                    countryCode = countryCode,
                    locality = locality,
                ),
                media = media.map { it.toMediaItem(taxonId).bind() },
            )
        }.mapLeft { WorkflowValidationError(it) }

    private fun MediaRecord.toMediaItem(taxonId: String): Either<ValidationErrors, MediaItem> =
        either<ValidationErrors, MediaItem> {
            MediaItem.of(
                id = id!!,
                taxonId = taxonId,
                type = MediaType.valueOf(type),
                url = url,
                license = License(type = LicenseType.valueOf(licenseType), rightsHolder = licenseRightsHolder),
                createdDate = createdDate,
            )
        }

    private fun Observation.toEntity(id: Long? = null): ObservationEntity = ObservationEntity(
        id = id,
        taxonId = taxonId.value,
        speciesTaxonId = speciesTaxonId?.value,
        gbifId = gbifRef.gbifId,
        datasetId = gbifRef.datasetKey?.let(datasets::idOf),
        eventDate = eventDate,
        eventTime = eventTime,
        recordedBy = recordedBy,
        decimalLatitude = location.decimalLatitude,
        decimalLongitude = location.decimalLongitude,
        countryCode = location.countryCode,
        locality = location.locality,
        institutionCode = gbifRef.institutionCode,
        sourceUrl = gbifRef.sourceUrl,
        media = media.map { it.toRecord() }.toSet(),
    )

    private fun MediaItem.toRecord(): MediaRecord = MediaRecord(
        type = type.name,
        url = url.value,
        licenseType = license.type.name,
        licenseRightsHolder = license.rightsHolder,
        createdDate = createdDate,
    )
}

/** SQL form of [MediaItem.isReusableImage]; `License.allowsReuse` and this clause change together. */
internal const val REUSABLE_MEDIA_PREDICATE =
    "m.type = 'STILL_IMAGE' AND m.license_type NOT IN ('ALL_RIGHTS_RESERVED', 'NO_DERIVATIVES', 'UNKNOWN')"

private const val REUSABLE_IMAGE =
    "EXISTS (SELECT 1 FROM observation_media m WHERE m.observation_id = o.id AND $REUSABLE_MEDIA_PREDICATE)"

private const val OF_TAXON = "(o.species_taxon_id = :taxonId OR o.taxon_id = :taxonId)"

private const val ANY_IMAGE = """EXISTS (SELECT 1 FROM observation_media m WHERE m.observation_id = o.id AND m.type = 'STILL_IMAGE')"""
