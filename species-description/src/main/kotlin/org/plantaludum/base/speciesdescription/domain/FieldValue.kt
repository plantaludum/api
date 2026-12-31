package org.plantaludum.base.speciesdescription.domain

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import java.math.BigDecimal

data class ChosenOption(val key: String, val weight: BigDecimal)

/** The value of one field of a description. Photos have no value here: they are not stored. */
sealed interface FieldValue {
    data class Choice(val options: List<ChosenOption>) : FieldValue

    /** A single number is a range whose bounds are equal. */
    data class Range(val min: BigDecimal, val max: BigDecimal) : FieldValue

    data class Text(val text: String) : FieldValue

    data class TaxonName(val name: String) : FieldValue
}

/** Why a field refuses a value. */
enum class ValueRefusal {
    /** The value is not of the kind of the field, is empty, or gives several options to a single choice. */
    WRONG_SHAPE,

    /** The value names an option the field does not have. */
    UNKNOWN_OPTION,

    /** A weight is not above 0 and at most 1. */
    INVALID_WEIGHT,
}

/**
 * Checks [value] against this field. The limits a field sets for data entry (bounds of a range,
 * length of a text) are not checked: a value written before a limit existed stays valid.
 */
fun SchemaNode.Field.check(value: FieldValue): Either<ValueRefusal, FieldValue> = when (val definition = definition) {
    is FieldDefinition.Choice -> when {
        value !is FieldValue.Choice || value.options.isEmpty() -> ValueRefusal.WRONG_SHAPE.left()
        value.options.distinctBy { it.key }.size != value.options.size -> ValueRefusal.WRONG_SHAPE.left()
        definition.mode == FieldDefinition.Choice.Mode.SINGLE && value.options.size != 1 -> ValueRefusal.WRONG_SHAPE.left()
        value.options.any { !definition.has(it.key) } -> ValueRefusal.UNKNOWN_OPTION.left()
        value.options.any { it.weight <= BigDecimal.ZERO || it.weight > BigDecimal.ONE } -> ValueRefusal.INVALID_WEIGHT.left()
        else -> value.right()
    }
    is FieldDefinition.Range -> if (value is FieldValue.Range) value.right() else ValueRefusal.WRONG_SHAPE.left()
    is FieldDefinition.Text -> if (value is FieldValue.Text && value.text.isNotBlank()) value.right() else ValueRefusal.WRONG_SHAPE.left()
    FieldDefinition.TaxonName -> if (value is FieldValue.TaxonName && value.name.isNotBlank()) value.right() else ValueRefusal.WRONG_SHAPE.left()
    FieldDefinition.Photo -> ValueRefusal.WRONG_SHAPE.left()
}
