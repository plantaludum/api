package org.plantaludum.base.observation.domain

/**
 * The licence of one media item. [rightsHolder] is the credit shown with the image: the source's
 * rights holder, or its creator when the source names no rights holder.
 */
internal data class License(
    val type: LicenseType,
    val rightsHolder: String? = null,
) {
    fun allowsReuse(): Boolean = when (type) {
        LicenseType.CC0, LicenseType.CC_BY, LicenseType.CC_BY_NC, LicenseType.CC_BY_SA, LicenseType.CC_BY_NC_SA -> true
        LicenseType.ALL_RIGHTS_RESERVED, LicenseType.NO_DERIVATIVES, LicenseType.UNKNOWN -> false
    }
}
