package org.plantaludum.base.observation.adapter.out.persistence

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.MappedCollection
import org.springframework.data.relational.core.mapping.Table
import java.time.LocalDate
import java.time.LocalTime

@Table("observation")
internal data class ObservationEntity(
    @Id val id: Long? = null,
    val taxonId: String,
    val speciesTaxonId: String? = null,
    val gbifId: Long,
    /** Id in `gbif_observation_dataset`, see [GbifDatasetDictionary]. */
    val datasetId: Short?,
    val eventDate: LocalDate,
    val eventTime: LocalTime? = null,
    val recordedBy: String?,
    val decimalLatitude: Double?,
    val decimalLongitude: Double?,
    val countryCode: String?,
    val locality: String?,
    val institutionCode: String? = null,
    val sourceUrl: String? = null,
    @MappedCollection(idColumn = "observation_id")
    val media: Set<MediaRecord> = emptySet(),
)

@Table("observation_media")
internal data class MediaRecord(
    @Id val id: Long? = null,
    val type: String,
    val url: String,
    val licenseType: String,
    val licenseRightsHolder: String?,
    val createdDate: LocalDate?,
)
