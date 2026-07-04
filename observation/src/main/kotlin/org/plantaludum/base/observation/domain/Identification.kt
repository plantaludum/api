package org.plantaludum.base.observation.domain

import java.time.LocalDate

internal data class Identification(
    val identifiedBy: String? = null,
    val dateIdentified: LocalDate? = null,
    val verificationStatus: VerificationStatus = VerificationStatus.UNVERIFIED,
    val remarks: String? = null,
)
