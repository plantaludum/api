package org.plantaludum.base.taxon

import arrow.core.raise.Raise
import arrow.core.raise.context.bind
import org.plantaludum.common.types.SimpleType
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.ensure
import org.valiktor.functions.isNotNull
import org.valiktor.functions.isPositive
import org.valiktor.validate

class TaxonId private constructor(override val value: Long): SimpleType<Long>() {

    companion object {
        context(_: Raise<ValidationErrors>)
        fun of(value: Long): TaxonId = ensure {
            validate(TaxonId(value)) {
                validate(TaxonId::value).isPositive().isNotNull()
            }
        }.bind()
    }

}