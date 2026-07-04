package org.plantaludum.base.observation.application.port.`in`

data class MediaDtoOut(
    val url: String,
    val type: String,
    val title: String?,
    val attributionText: String,
    val licenseType: String,
    val allowsReuse: Boolean,
)
