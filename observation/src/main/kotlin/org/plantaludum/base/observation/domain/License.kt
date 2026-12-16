package org.plantaludum.base.observation.domain

/**
 * The licence of one media item. [rightsHolder] is the credit shown with the image: the source's
 * rights holder, or its creator when the source names no rights holder.
 */
internal data class License(
    val type: LicenseType,
    val rightsHolder: String? = null,
) {
    // Historical UNKNOWN rows still work because the original declarations cannot be recovered from storage.
    fun allowsReuse(): Boolean = type != LicenseType.ALL_RIGHTS_RESERVED && type != LicenseType.NO_DERIVATIVES
}
