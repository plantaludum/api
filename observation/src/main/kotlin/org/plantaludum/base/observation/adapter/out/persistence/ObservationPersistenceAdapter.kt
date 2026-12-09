package org.plantaludum.base.observation.adapter.out.persistence

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.observation.application.port.out.FindMediaPort
import org.plantaludum.base.observation.application.port.out.FindObservationPort
import org.plantaludum.base.observation.application.port.out.ObservationEventPort
import org.plantaludum.base.observation.domain.CachedObservation
import org.plantaludum.base.observation.domain.GbifReference
import org.plantaludum.base.observation.domain.Identification
import org.plantaludum.base.observation.domain.License
import org.plantaludum.base.observation.domain.LicenseType
import org.plantaludum.base.observation.domain.Location
import org.plantaludum.base.observation.domain.MediaItem
import org.plantaludum.base.observation.domain.MediaReusePolicy
import org.plantaludum.base.observation.domain.MediaType
import org.plantaludum.base.observation.domain.Observation
import org.plantaludum.base.observation.domain.VerificationStatus
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.ext.workflowBoundary
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.workflow.WorkflowError
import org.plantaludum.common.workflow.WorkflowValidationError

internal class ObservationPersistenceAdapter(
    private val observationRepository: ObservationRepository,
) : FindObservationPort, FindMediaPort, ObservationEventPort {

    override suspend fun findByGbifId(gbifId: Long): Either<WorkflowError, Observation?> = withContextIO {
        either {
            val entity = workflowBoundary { observationRepository.findByGbifId(gbifId) } ?: return@either null
            entity.toDomain().bind()
        }
    }

    override suspend fun findByTaxonId(taxonId: Long): Either<WorkflowError, List<Observation>> = withContextIO {
        either {
            workflowBoundary { observationRepository.findByTaxonId(taxonId) }.map { it.toDomain().bind() }
        }
    }

    override suspend fun findImagesByTaxonId(taxonId: Long, limit: Int, reuse: MediaReusePolicy): Either<WorkflowError, List<MediaItem>> =
        withContextIO {
            either {
                val entities = workflowBoundary { observationRepository.findByTaxonId(taxonId) }
                entities
                    .asSequence()
                    .flatMap { it.media.asSequence() }
                    .map { it.toMediaItem(taxonId).mapLeft { errors -> WorkflowValidationError(errors) }.bind() }
                    .filter { it.matches(reuse) }
                    .take(limit)
                    .toList()
            }
        }

    override suspend fun findFirstImageByTaxonIds(taxonIds: List<Long>, reuse: MediaReusePolicy): Either<WorkflowError, Map<Long, MediaItem>> =
        withContextIO {
            either {
                if (taxonIds.isEmpty()) return@either emptyMap()
                val entities = workflowBoundary { observationRepository.findByTaxonIdIn(taxonIds) }
                buildMap {
                    entities.forEach { entity ->
                        if (containsKey(entity.taxonId)) return@forEach
                        entity.media.asSequence()
                            .map { it.toMediaItem(entity.taxonId).mapLeft { errors -> WorkflowValidationError(errors) }.bind() }
                            .firstOrNull { it.matches(reuse) }
                            ?.let { put(entity.taxonId, it) }
                    }
                }
            }
        }

    // Both image queries return images only; REUSABLE_ONLY additionally restricts to reuse-permitting
    // licenses (what the app is allowed to display), ANY keeps every image regardless of license.
    private fun MediaItem.matches(reuse: MediaReusePolicy): Boolean =
        if (reuse == MediaReusePolicy.REUSABLE_ONLY) isReusableImage() else isImage()

    override suspend fun saveAll(observations: List<Observation>): Either<WorkflowError, List<Observation>> = withContextIO {
        either {
            observations.map { observation ->
                val saved = workflowBoundary { observationRepository.save(observation.toEntity()) }
                saved.toDomain().bind()
            }
        }
    }

    override suspend fun refreshAll(observations: List<Observation>): Either<WorkflowError, List<Observation>> = withContextIO {
        either {
            observations.map { observation ->
                val saved = workflowBoundary { observationRepository.save(observation.toEntity(id = observation.id.value)) }
                saved.toDomain().bind()
            }
        }
    }

    private fun ObservationEntity.toDomain(): Either<WorkflowError, Observation> =
        either<ValidationErrors, Observation> {
            CachedObservation.of(
                id = id!!,
                taxonId = taxonId,
                gbifRef = GbifReference.of(gbifId, datasetKey, institutionCode, sourceUrl),
                eventDate = eventDate,
                eventTime = eventTime,
                recordedBy = recordedBy,
                location = Location(
                    decimalLatitude = decimalLatitude,
                    decimalLongitude = decimalLongitude,
                    geodeticDatum = geodeticDatum,
                    coordinateUncertaintyInMeters = coordinateUncertaintyInMeters,
                    countryCode = countryCode,
                    locality = locality,
                ),
                identification = Identification(
                    identifiedBy = identifiedBy,
                    dateIdentified = dateIdentified,
                    verificationStatus = VerificationStatus.valueOf(verificationStatus),
                ),
                media = media.map { it.toMediaItem(taxonId).bind() },
                remarks = remarks,
            )
        }.mapLeft { WorkflowValidationError(it) }

    private fun MediaRecord.toMediaItem(taxonId: Long): Either<ValidationErrors, MediaItem> =
        either<ValidationErrors, MediaItem> {
            MediaItem.of(
                id = id!!,
                taxonId = taxonId,
                type = MediaType.valueOf(type),
                url = url,
                license = License(
                    type = LicenseType.valueOf(licenseType),
                    rightsHolder = licenseRightsHolder,
                    attributionRequired = licenseAttributionRequired,
                    sourceUrl = licenseSourceUrl,
                ),
                format = format,
                title = title,
                creator = creator,
                source = source,
                createdDate = createdDate,
            )
        }

    private fun Observation.toEntity(id: Long? = null): ObservationEntity = ObservationEntity(
        id = id,
        taxonId = taxonId.value,
        gbifId = gbifRef.gbifId,
        datasetKey = gbifRef.datasetKey,
        eventDate = eventDate,
        eventTime = eventTime,
        recordedBy = recordedBy,
        decimalLatitude = location.decimalLatitude,
        decimalLongitude = location.decimalLongitude,
        geodeticDatum = location.geodeticDatum,
        coordinateUncertaintyInMeters = location.coordinateUncertaintyInMeters,
        countryCode = location.countryCode,
        locality = location.locality,
        identifiedBy = identification.identifiedBy,
        dateIdentified = identification.dateIdentified,
        verificationStatus = identification.verificationStatus.name,
        remarks = remarks,
        institutionCode = gbifRef.institutionCode,
        sourceUrl = gbifRef.sourceUrl,
        media = media.map { it.toRecord() }.toSet(),
    )

    private fun MediaItem.toRecord(): MediaRecord = MediaRecord(
        type = type.name,
        url = url.value,
        format = format,
        title = title,
        creator = creator,
        source = source,
        licenseType = license.type.name,
        licenseRightsHolder = license.rightsHolder,
        licenseAttributionRequired = license.attributionRequired,
        licenseSourceUrl = license.sourceUrl,
        createdDate = createdDate,
    )
}
