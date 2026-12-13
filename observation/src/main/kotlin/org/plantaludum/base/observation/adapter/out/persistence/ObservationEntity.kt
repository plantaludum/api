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
    val gbifId: Long,
    val datasetKey: String?,
    val eventDate: LocalDate,
    val eventTime: LocalTime? = null,
    val recordedBy: String?,
    val decimalLatitude: Double?,
    val decimalLongitude: Double?,
    val geodeticDatum: String?,
    val coordinateUncertaintyInMeters: Double?,
    val countryCode: String?,
    val locality: String?,
    val identifiedBy: String?,
    val dateIdentified: LocalDate?,
    val verificationStatus: String,
    val remarks: String?,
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
    val format: String?,
    val title: String?,
    val creator: String?,
    val source: String?,
    val licenseType: String,
    val licenseRightsHolder: String?,
    val licenseAttributionRequired: Boolean,
    val licenseSourceUrl: String?,
    val createdDate: LocalDate?,
)
