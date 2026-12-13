package org.plantaludum.base.observation.domain

internal data class Location(
    val decimalLatitude: Double? = null,
    val decimalLongitude: Double? = null,
    val countryCode: String? = null,
    /**
     * The most precise place name GBIF gives, in the language of the source, never translated:
     * `locality`, else `verbatimLocality`, else `stateProvince`.
     */
    val locality: String? = null,
) {
    fun hasCoordinates(): Boolean = decimalLatitude != null && decimalLongitude != null
}
