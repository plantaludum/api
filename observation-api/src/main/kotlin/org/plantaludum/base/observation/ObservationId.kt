package org.plantaludum.base.observation

import arrow.core.raise.Raise
import arrow.core.raise.context.bind
import org.plantaludum.common.types.SimpleType
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.ensure
import org.valiktor.functions.isGreaterThanOrEqualTo
import org.valiktor.functions.isNotNull
import org.valiktor.validate

/**
 * `0` is a valid, deliberate sentinel: the GBIF ACL and workflows build a full
 * [ObservationId]-bearing domain object before persistence assigns the real
 * auto-increment id (same placeholder pattern as `taxon`'s
 * `TaxonRegisteredEvent(taxonId = 0L, ...)`), so only negative values are rejected.
 */
class ObservationId private constructor(override val value: Long) : SimpleType<Long>() {

    companion object {
        context(_: Raise<ValidationErrors>)
        fun of(value: Long): ObservationId = ensure {
            validate(ObservationId(value)) {
                validate(ObservationId::value).isGreaterThanOrEqualTo(0L).isNotNull()
            }
        }.bind()
    }

}
