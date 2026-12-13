package org.plantaludum.base.observation.domain

/**
 * The licence of one media item. [rightsHolder] is the credit shown with the image: the source's
 * rights holder, or its creator when the source names no rights holder.
 */
internal data class License(
    val type: LicenseType,
    val rightsHolder: String? = null,
) {
    // Optimistic: only an explicit all-rights-reserved licence blocks reuse. UNKNOWN (an unrecognised
    // or absent licence on media from an already reuse-filtered occurrence) is treated as reusable so
    // we don't discard otherwise-showable images just because we couldn't classify their licence.
    fun allowsReuse(): Boolean = type != LicenseType.ALL_RIGHTS_RESERVED
}
