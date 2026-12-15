package org.plantaludum.base.observation.domain

internal enum class EnrichmentOutcome { REACHED, PARTIAL, EMPTY, FAILED, OVERSIZE }

internal enum class EnrichmentReason {
    NO_SOURCE, ALL_REJECTED, NO_NET_GAIN, DEFICIT, LIMIT, TAXON_NOT_FOUND, INVALID_FILTER, TAXON_UNVERIFIED,
    ACCOUNT_MISSING, SUBMISSION_REFUSED, REMOTE_FAILURE, ARCHIVE_MISMATCH, IMPORT_FAILURE,
}

internal data class ImportOutcome(val outcome: EnrichmentOutcome, val reason: EnrichmentReason?, val deficit: Long) {
    companion object {
        fun completed(source: Long, importable: Long, added: Long, coverage: SpeciesCoverage, target: Int): ImportOutcome {
            val deficit = coverage.deficit(target)
            return when {
                importable == 0L -> ImportOutcome(
                    EnrichmentOutcome.EMPTY, if (source == 0L) EnrichmentReason.NO_SOURCE else EnrichmentReason.ALL_REJECTED, deficit,
                )
                deficit == 0L -> ImportOutcome(EnrichmentOutcome.REACHED, null, 0)
                added == 0L -> ImportOutcome(EnrichmentOutcome.PARTIAL, EnrichmentReason.NO_NET_GAIN, deficit)
                else -> ImportOutcome(EnrichmentOutcome.PARTIAL, EnrichmentReason.DEFICIT, deficit)
            }
        }
    }
}
