package org.plantaludum.base.observation.domain

internal data class Location(
    val decimalLatitude: Double? = null,
    val decimalLongitude: Double? = null,
    val geodeticDatum: String? = null,
    val coordinateUncertaintyInMeters: Double? = null,
    val country: String? = null,
    val countryCode: String? = null,
    val locality: String? = null,
) {
    fun hasCoordinates(): Boolean = decimalLatitude != null && decimalLongitude != null
}
