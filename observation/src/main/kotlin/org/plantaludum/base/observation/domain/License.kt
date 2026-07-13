package org.plantaludum.base.observation.domain

internal data class License(
    val type: LicenseType,
    val rightsHolder: String? = null,
    val attributionRequired: Boolean = true,
    val sourceUrl: String? = null,
) {
    // Optimistic: only an explicit all-rights-reserved licence blocks reuse. UNKNOWN (an unrecognised
    // or absent licence on media from an already reuse-filtered occurrence) is treated as reusable so
    // we don't discard otherwise-showable images just because we couldn't classify their licence.
    fun allowsReuse(): Boolean = type != LicenseType.ALL_RIGHTS_RESERVED
}
