package org.plantaludum.base.observation.application.mappers

import org.plantaludum.base.observation.application.port.`in`.PhotoSourceDtoOut
import org.plantaludum.base.observation.domain.DatasetInformation

internal fun DatasetInformation.toDtoOut(): PhotoSourceDtoOut = PhotoSourceDtoOut(
    datasetKey = datasetKey,
    title = title,
    publisher = publisherName,
    doi = doi,
    licenseType = licenseType?.name,
    citation = citation,
    url = sourceUrl,
)
