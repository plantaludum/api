package org.plantaludum.base.observation.application.mappers

import org.plantaludum.base.observation.application.port.`in`.MediaDtoOut
import org.plantaludum.base.observation.domain.MediaItem

internal fun MediaItem.toDtoOut(): MediaDtoOut = MediaDtoOut(
    url = url.value,
    type = type.name,
    title = title,
    attributionText = attributionText(),
    licenseType = license.type.name,
    allowsReuse = license.allowsReuse(),
)
