package org.plantaludum.base.speciesdescription.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.speciesdescription.application.port.`in`.ChosenOptionDtoOut
import org.plantaludum.base.speciesdescription.application.port.`in`.DescribedTaxonNotFoundError
import org.plantaludum.base.speciesdescription.application.port.`in`.DescriptionNodeDtoOut
import org.plantaludum.base.speciesdescription.application.port.`in`.DescriptionSourceDtoOut
import org.plantaludum.base.speciesdescription.application.port.`in`.DescriptionValueDtoOut
import org.plantaludum.base.speciesdescription.application.port.`in`.GetTaxonDescriptionQuery
import org.plantaludum.base.speciesdescription.application.port.`in`.InvalidVerificationFilterError
import org.plantaludum.base.speciesdescription.application.port.`in`.TaxonDescriptionDtoOut
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionValueStorePort
import org.plantaludum.base.speciesdescription.application.port.out.StoredSchema
import org.plantaludum.base.speciesdescription.application.port.out.StoredValue
import org.plantaludum.base.speciesdescription.application.port.out.TaxonLookupPort
import org.plantaludum.base.speciesdescription.application.service.CurrentDescriptionSchema
import org.plantaludum.base.speciesdescription.domain.DataPath
import org.plantaludum.base.speciesdescription.domain.FieldDefinition
import org.plantaludum.base.speciesdescription.domain.FieldValue
import org.plantaludum.base.speciesdescription.domain.LabelKind
import org.plantaludum.base.speciesdescription.domain.LabelPosition
import org.plantaludum.base.speciesdescription.domain.SchemaNode
import org.plantaludum.base.speciesdescription.domain.SchemaPath
import org.plantaludum.common.application.error.ApplicationError

/**
 * Builds the description of a taxon from its stored values and the current schema.
 *
 * Only the values the current schema defines are served and counted; the others stay stored.
 * The counters cover the whole description, whatever the verification filter.
 */
internal class GetTaxonDescriptionUseCase(
    private val taxonLookup: TaxonLookupPort,
    private val currentSchema: CurrentDescriptionSchema,
    private val valueStore: DescriptionValueStorePort,
) {
    suspend fun execute(query: GetTaxonDescriptionQuery): Either<ApplicationError, TaxonDescriptionDtoOut> = either {
        val filter = VerificationFilter.of(query.verification)
            ?: raise(InvalidVerificationFilterError("verification must be one of: all, verified, unverified"))
        val known = taxonLookup.existing(listOf(query.taxonId)).mapLeft { it.toApplicationError() }.bind()
        if (query.taxonId !in known) raise(DescribedTaxonNotFoundError("No taxon found for id ${query.taxonId}"))

        val current = currentSchema.get().mapLeft { it.toApplicationError() }.bind()
            ?: return@either TaxonDescriptionDtoOut(query.taxonId, schemaVersion = null, filledCount = 0, verifiedCount = 0, sections = emptyList())
        val defined = valueStore.valuesOf(query.taxonId).mapLeft { it.toApplicationError() }.bind()
            .filter { current.schema.defines(it.path.toSchemaPath(), it.value) }

        val served = defined.filter(filter::keeps)

        TaxonDescriptionDtoOut(
            taxonId = query.taxonId,
            schemaVersion = current.schema.version.commit,
            filledCount = defined.size,
            verifiedCount = defined.count { it.verified },
            sections = DescriptionTree(current, query.language.languages, taxonIdsNamedIn(served)).of(served),
        )
    }

    /**
     * The id of the taxon of each name held by [values], for the names that exactly one accepted
     * taxon has. One lookup for all the names, and none without a name.
     *
     * A failing lookup gives no id instead of an error: the description is complete without the
     * ids, which only link a name to its taxon.
     */
    private suspend fun taxonIdsNamedIn(values: List<StoredValue>): Map<String, String> {
        val names = values.mapNotNull { (it.value as? FieldValue.TaxonName)?.name }.toSet()
        if (names.isEmpty()) return emptyMap()
        return taxonLookup.acceptedTaxaByCanonicalName(names).fold(
            { emptyMap() },
            { accepted -> accepted.mapNotNull { (name, ids) -> ids.singleOrNull()?.let { name to it } }.toMap() },
        )
    }
}

private enum class VerificationFilter {
    ALL, VERIFIED, UNVERIFIED;

    fun keeps(value: StoredValue): Boolean = when (this) {
        ALL -> true
        VERIFIED -> value.verified
        UNVERIFIED -> !value.verified
    }

    companion object {
        fun of(raw: String?): VerificationFilter? =
            if (raw == null) ALL else entries.firstOrNull { it.name.lowercase() == raw }
    }
}

/** Assembles the nodes that lead to the values of one description, in the order of the schema. */
private class DescriptionTree(
    private val current: StoredSchema,
    private val languages: List<String>,
    private val taxonIdsByName: Map<String, String>,
) {

    fun of(values: List<StoredValue>): List<DescriptionNodeDtoOut> {
        val root = Draft(path = null, schemaPath = null, itemIndex = null)
        values.forEach { value ->
            var draft = root
            for (length in 1..value.path.segments.size) {
                val path = value.path.prefix(length)
                draft = draft.children.getOrPut(path.value) {
                    Draft(path, path.toSchemaPath(), DataPath.itemIndex(path.segments.last()).takeIf { length > 1 })
                }
            }
            draft.value = value
        }
        return root.sortedChildren().mapNotNull { it.toDto() }
    }

    private class Draft(val path: DataPath?, val schemaPath: SchemaPath?, val itemIndex: Int?) {
        val children = LinkedHashMap<String, Draft>()
        var value: StoredValue? = null
    }

    // The items of a list share the schema position of their list, so their index orders them.
    private fun Draft.sortedChildren(): List<Draft> =
        children.values.sortedWith(compareBy({ it.itemIndex ?: -1 }, { it.schemaPath?.let(current.schema::position) ?: Int.MAX_VALUE }))

    private fun Draft.toDto(): DescriptionNodeDtoOut? {
        val path = path ?: return null
        val schemaPath = schemaPath ?: return null
        val children = sortedChildren().mapNotNull { it.toDto() }
        if (itemIndex != null) {
            return node(path, type = ITEM, label = label(LabelPosition(schemaPath)), openedBy = null, children = children)
        }
        return when (val node = current.schema.node(schemaPath) ?: return null) {
            is SchemaNode.Group -> node(path, GROUP, label(LabelPosition(node.path)), node.openedBy, children)
            is SchemaNode.RepeatableList -> node(path, LIST, label(LabelPosition(node.path)), node.openedBy, children)
            is SchemaNode.Field -> field(path, node, value, children)
        }
    }

    private fun field(path: DataPath, field: SchemaNode.Field, stored: StoredValue?, children: List<DescriptionNodeDtoOut>) =
        DescriptionNodeDtoOut(
            path = path.value,
            key = field.key,
            type = FIELD,
            label = label(LabelPosition(field.path)),
            openedBy = field.openedBy,
            kind = field.kind.name,
            unit = (field.definition as? FieldDefinition.Range)?.unit,
            value = stored?.let { value(field, it.value) },
            sources = stored?.sources?.map { DescriptionSourceDtoOut(it.kind.name, it.reference) },
            verified = stored?.verified,
            children = children,
        )

    private fun value(field: SchemaNode.Field, value: FieldValue): DescriptionValueDtoOut = when (value) {
        is FieldValue.Choice -> {
            val order = (field.definition as? FieldDefinition.Choice)?.options.orEmpty().withIndex().associate { (index, option) -> option.key to index }
            DescriptionValueDtoOut(
                options = value.options
                    .sortedBy { order[it.key] ?: Int.MAX_VALUE }
                    .map { ChosenOptionDtoOut(it.key, label(LabelPosition(field.path, it.key)), it.weight) },
            )
        }
        is FieldValue.Range -> DescriptionValueDtoOut(min = value.min, max = value.max)
        is FieldValue.Text -> DescriptionValueDtoOut(text = value.text)
        is FieldValue.TaxonName -> DescriptionValueDtoOut(name = value.name, taxonId = taxonIdsByName[value.name])
    }

    private fun node(path: DataPath, type: String, label: String?, openedBy: String?, children: List<DescriptionNodeDtoOut>) =
        DescriptionNodeDtoOut(
            path = path.value,
            key = path.segments.last(),
            type = type,
            label = label,
            openedBy = openedBy,
            kind = null,
            unit = null,
            value = null,
            sources = null,
            verified = null,
            children = children,
        )

    private fun label(position: LabelPosition): String? = current.labels.text(position, LabelKind.LABEL, languages)

    private companion object {
        const val GROUP = "GROUP"
        const val LIST = "LIST"
        const val ITEM = "ITEM"
        const val FIELD = "FIELD"
    }
}
