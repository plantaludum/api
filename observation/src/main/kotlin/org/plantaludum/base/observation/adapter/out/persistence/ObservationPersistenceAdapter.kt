package org.plantaludum.base.observation.adapter.out.persistence

import arrow.core.Either
import arrow.core.nonEmptyListOf
import arrow.core.raise.either
import org.plantaludum.base.observation.application.port.out.FindMediaPort
import org.plantaludum.base.observation.application.port.out.FindObservationPort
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
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.ext.workflowBoundary
import org.plantaludum.common.types.ValidationError
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.workflow.WorkflowError
import org.plantaludum.common.workflow.WorkflowValidationError
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

internal class ObservationPersistenceAdapter(
    private val observationRepository: ObservationRepository,
    private val jdbcClient: JdbcClient,
    transactionManager: PlatformTransactionManager,
    private val datasets: GbifDatasetDictionary = GbifDatasetDictionary(jdbcClient),
) : FindObservationPort, FindMediaPort, ObservationEventPort {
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
            workflowBoundary { observationRepository.findAllById(ids.toSet()) }.map { it.toDomain().bind() }
        }
    }

    override suspend fun findDisplayCandidates(
        taxonIds: Collection<String>,
        perTaxon: Int,
        reuse: MediaReusePolicy,
    ): Either<WorkflowError, Map<String, List<Observation>>> = withContextIO {
        either { candidates(taxonIds.distinct(), perTaxon, reuse).bind() }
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
            workflowBoundary { observationRepository.findAllById(ids) }.map { it.toDomain().bind() }.associateBy { it.id.value }
        val grouped = pairs.groupBy({ it.first }, { it.second })
        taxonIds.associateWith { taxonId -> grouped[taxonId].orEmpty().sorted().mapNotNull(byId::get) }
    }

    // Both image queries return images only; REUSABLE_ONLY additionally restricts to reuse-permitting
    // licenses (what the app is allowed to display), ANY keeps every image regardless of license.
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
        return observation.withMedia(observation.media.filter { it.url.value !in blocked || !it.isReusableImage() })
    }

    /**
     * Last line of the media-only rule: an observation is stored only with at least one image
     * that the app may show. The earlier lines are the GBIF query filter (`StillImage` and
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
    "m.type = 'STILL_IMAGE' AND m.license_type NOT IN ('ALL_RIGHTS_RESERVED', 'NO_DERIVATIVES')"

private const val REUSABLE_IMAGE =
    "EXISTS (SELECT 1 FROM observation_media m WHERE m.observation_id = o.id AND $REUSABLE_MEDIA_PREDICATE)"

private const val ANY_IMAGE = """EXISTS (SELECT 1 FROM observation_media m WHERE m.observation_id = o.id AND m.type = 'STILL_IMAGE')"""
