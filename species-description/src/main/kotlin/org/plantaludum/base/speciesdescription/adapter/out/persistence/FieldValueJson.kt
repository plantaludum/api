package org.plantaludum.base.speciesdescription.adapter.out.persistence

import com.fasterxml.jackson.core.JacksonException
import com.fasterxml.jackson.core.JsonGenerator
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.plantaludum.base.speciesdescription.domain.ChosenOption
import org.plantaludum.base.speciesdescription.domain.DescriptionSource
import org.plantaludum.base.speciesdescription.domain.FieldValue

/**
 * The JSON stored in `taxon_description_value.value`: a choice is
 * `[{"key": "capsule", "weight": 0.5}]`, a range `{"min": 10, "max": 60}`, a text
 * `{"text": "..."}` and a taxon name `{"name": "..."}`.
 */
internal object FieldValueJson {
    private val mapper = ObjectMapper()
        .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
        .enable(JsonGenerator.Feature.WRITE_BIGDECIMAL_AS_PLAIN)

    fun encode(value: FieldValue): String = mapper.writeValueAsString(
        when (value) {
            is FieldValue.Choice -> value.options.map { mapOf("key" to it.key, "weight" to it.weight) }
            is FieldValue.Range -> mapOf("min" to value.min, "max" to value.max)
            is FieldValue.Text -> mapOf("text" to value.text)
            is FieldValue.TaxonName -> mapOf("name" to value.name)
        },
    )

    /** Null when [json] has none of the stored shapes. */
    fun decode(json: String): FieldValue? {
        val node = try {
            mapper.readTree(json)
        } catch (_: JacksonException) {
            return null
        }
        return when {
            node == null -> null
            node.isArray -> node.map { option -> option.chosenOption() ?: return null }.let(FieldValue::Choice)
            node.isObject && node.has("min") && node.has("max") -> {
                val min = node.get("min").takeIf { it.isNumber }?.decimalValue() ?: return null
                val max = node.get("max").takeIf { it.isNumber }?.decimalValue() ?: return null
                FieldValue.Range(min, max)
            }
            node.isObject && node.get("text")?.isTextual == true -> FieldValue.Text(node.get("text").textValue())
            node.isObject && node.get("name")?.isTextual == true -> FieldValue.TaxonName(node.get("name").textValue())
            else -> null
        }
    }

    /** The sources of a staged value, as the merge reads them: `[{"kind": "ISBN", "reference": "..."}]`. */
    fun encodeSources(sources: List<DescriptionSource>): String =
        mapper.writeValueAsString(sources.map { mapOf("kind" to it.kind.name, "reference" to it.reference) })

    private fun JsonNode.chosenOption(): ChosenOption? {
        val key = get("key")?.takeIf { it.isTextual }?.textValue() ?: return null
        val weight = get("weight")?.takeIf { it.isNumber }?.decimalValue() ?: return null
        return ChosenOption(key, weight)
    }
}
