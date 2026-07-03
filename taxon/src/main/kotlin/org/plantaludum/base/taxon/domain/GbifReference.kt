package org.plantaludum.base.taxon.domain

import arrow.core.raise.Raise
import arrow.core.raise.context.bind
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.ensure
import org.valiktor.functions.isPositive
import org.valiktor.validate

internal class GbifReference private constructor(
    val usageKey: Long,
    val nubKey: Long?,
    val parentKey: Long?,
    val acceptedKey: Long?,
) {
    companion object {
        context(_: Raise<ValidationErrors>)
        fun of(usageKey: Long, nubKey: Long? = null, parentKey: Long? = null, acceptedKey: Long? = null): GbifReference = ensure {
            validate(
                GbifReference(
                    usageKey,
                    nubKey,
                    parentKey,
                    acceptedKey
                )
            ) {
                validate(GbifReference::usageKey).isPositive()
            }
        }.bind()
    }
}
