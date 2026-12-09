package org.plantaludum.base.observation.application.mappers

import org.plantaludum.base.observation.application.port.`in`.SpeciesImageDtoOut
import org.plantaludum.base.observation.application.port.`in`.SpeciesObservationDtoOut
import org.plantaludum.base.observation.domain.Observation
import org.plantaludum.base.observation.domain.displayImage
import java.time.format.DateTimeFormatter

private val EVENT_TIME = DateTimeFormatter.ofPattern("HH:mm:ss")

/**
 * The detail view of an observation, or null when it has no displayable image. The source URL is
 * left out on purpose: it is stored but not part of the contract (EXP-04 D6). The country is sent
 * as a code only, because GBIF names countries in English and clients localise them.
 */
internal fun Observation.toSpeciesObservationDtoOut(): SpeciesObservationDtoOut? {
    val image = displayImage() ?: return null
    return SpeciesObservationDtoOut(
        id = id.value,
        image = SpeciesImageDtoOut(
            url = image.url.value,
            attributionText = image.attributionText(),
            licenseType = image.license.type.name,
            creator = image.creator,
            rightsHolder = image.license.rightsHolder,
        ),
        eventDate = eventDate.toString(),
        eventTime = eventTime?.format(EVENT_TIME),
        countryCode = location.countryCode,
        locality = location.locality,
        institutionCode = gbifRef.institutionCode,
    )
}
