package org.plantaludum.base.observation.domain

internal data class License(
    val type: LicenseType,
    val rightsHolder: String? = null,
    val attributionRequired: Boolean = true,
    val sourceUrl: String? = null,
) {
    fun allowsReuse(): Boolean = type != LicenseType.ALL_RIGHTS_RESERVED && type != LicenseType.UNKNOWN
}
