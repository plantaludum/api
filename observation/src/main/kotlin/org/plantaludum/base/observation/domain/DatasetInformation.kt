package org.plantaludum.base.observation.domain

/**
 * What GBIF publishes about the dataset of stored observations. A null field is one that GBIF does
 * not give, or that was never read: [neverRead] has every optional field null.
 *
 * [license] is the text GBIF gives, usually the address of a Creative Commons deed.
 */
internal data class DatasetInformation private constructor(
    val datasetKey: String,
    val title: String?,
    val doi: String?,
    val publisherName: String?,
    val license: String?,
    val citation: String?,
) {
    /**
     * The licence as a photo licence code. Null when [license] names no licence under which a
     * photo can be served, so that a dataset is never credited under a licence it does not have.
     */
    val licenseType: LicenseType? = LicenseType.parse(license)?.takeIf { it in CREDITED_LICENSES }

    /** The DOI address of the dataset, or its GBIF page when it has no DOI. */
    val sourceUrl: String = doi?.let { "$DOI_RESOLVER$it" } ?: "$GBIF_DATASET_PAGE$datasetKey"

    companion object {
        private const val DOI_RESOLVER = "https://doi.org/"
        private const val GBIF_DATASET_PAGE = "https://www.gbif.org/dataset/"
        private val DOI_PREFIX = Regex("^(https?://(dx\\.)?doi\\.org/|doi:)", RegexOption.IGNORE_CASE)
        private val CREDITED_LICENSES = setOf(
            LicenseType.CC0, LicenseType.CC_BY, LicenseType.CC_BY_NC, LicenseType.CC_BY_SA, LicenseType.CC_BY_NC_SA,
        )

        /** Blank texts count as missing, and a DOI written as an address or with `doi:` is reduced to the bare DOI. */
        fun of(
            datasetKey: String,
            title: String? = null,
            doi: String? = null,
            publisherName: String? = null,
            license: String? = null,
            citation: String? = null,
        ): DatasetInformation = DatasetInformation(
            datasetKey = datasetKey,
            title = title.textOrNull(),
            doi = doi.textOrNull()?.replace(DOI_PREFIX, "")?.textOrNull(),
            publisherName = publisherName.textOrNull(),
            license = license.textOrNull(),
            citation = citation.textOrNull(),
        )

        fun neverRead(datasetKey: String): DatasetInformation = of(datasetKey)

        private fun String?.textOrNull(): String? = this?.trim()?.ifEmpty { null }
    }
}
