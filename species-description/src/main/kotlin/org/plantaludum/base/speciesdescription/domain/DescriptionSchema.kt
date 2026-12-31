package org.plantaludum.base.speciesdescription.domain

import java.math.BigDecimal
import java.time.Instant

enum class FieldKind {
    /** Several options, each with a frequency. */
    WEIGHTED_CHOICE,

    /** Several options without frequency. */
    MULTIPLE_CHOICE,

    /** One option. */
    SINGLE_CHOICE,
    TEXT,

    /** A minimum and a maximum number. */
    RANGE,
    PHOTO,
    TAXON_NAME,
}

data class FieldOption(val key: String, val defaultWeight: BigDecimal?)

/** What a field accepts, by kind. */
sealed interface FieldDefinition {
    val kind: FieldKind

    data class Choice(val mode: Mode, val options: List<FieldOption>) : FieldDefinition {
        enum class Mode(val kind: FieldKind) {
            WEIGHTED(FieldKind.WEIGHTED_CHOICE),
            MULTIPLE(FieldKind.MULTIPLE_CHOICE),
            SINGLE(FieldKind.SINGLE_CHOICE),
        }

        override val kind: FieldKind get() = mode.kind
        private val keys: Set<String> = options.mapTo(HashSet()) { it.key }

        fun has(optionKey: String): Boolean = optionKey in keys
    }

    /** [unit] is null for a number without unit. [min] and [max] bound what a person may enter. */
    data class Range(val unit: String?, val min: BigDecimal?, val max: BigDecimal?) : FieldDefinition {
        override val kind: FieldKind get() = FieldKind.RANGE
    }

    data class Text(val maxLength: Int?, val markdown: Boolean) : FieldDefinition {
        override val kind: FieldKind get() = FieldKind.TEXT
    }

    data object TaxonName : FieldDefinition {
        override val kind: FieldKind get() = FieldKind.TAXON_NAME
    }

    data object Photo : FieldDefinition {
        override val kind: FieldKind get() = FieldKind.PHOTO
    }
}

/**
 * A node of the schema tree. [openedBy] is the key of the option of the parent choice field that
 * opens this node, null when the node is always present.
 */
sealed interface SchemaNode {
    val path: SchemaPath
    val key: String
    val openedBy: String?
    val children: List<SchemaNode>

    data class Group(
        override val path: SchemaPath,
        override val key: String,
        override val openedBy: String?,
        override val children: List<SchemaNode>,
    ) : SchemaNode

    /** A repeatable list. Its [children] are the nodes of one item. */
    data class RepeatableList(
        override val path: SchemaPath,
        override val key: String,
        override val openedBy: String?,
        override val children: List<SchemaNode>,
    ) : SchemaNode {
        /** Position of the items, which carries their label. */
        val itemsPath: SchemaPath get() = SchemaPath(path.value + SchemaPath.ITEMS)
    }

    /** A field. Its [children] are the nodes its options open. */
    data class Field(
        override val path: SchemaPath,
        override val key: String,
        override val openedBy: String?,
        override val children: List<SchemaNode>,
        val definition: FieldDefinition,
        /** True for the fields that name an item of the list they belong to. */
        val identifiesItem: Boolean,
    ) : SchemaNode {
        val kind: FieldKind get() = definition.kind
    }
}

/** The commit of the Botascopia scheme repository a schema was produced from. */
data class SchemaVersion(
    val repository: String,
    val ref: String,
    val commit: String,
    val committedAt: Instant,
)

/** One version of the description schema: a tree of nodes in the order of the Botascopia scheme. */
class DescriptionSchema(
    val version: SchemaVersion,
    val sections: List<SchemaNode>,
) {
    /** Every node, parents before their children, in the order of the tree. */
    val nodes: List<SchemaNode> = buildList { sections.forEach { collect(it, this) } }

    private val byPath: Map<SchemaPath, SchemaNode> = nodes.associateBy { it.path }
    private val positions: Map<SchemaPath, Int> = nodes.withIndex().associate { (index, node) -> node.path to index }

    val fields: List<SchemaNode.Field> get() = nodes.filterIsInstance<SchemaNode.Field>()

    fun node(path: SchemaPath): SchemaNode? = byPath[path]

    fun field(path: SchemaPath): SchemaNode.Field? = byPath[path] as? SchemaNode.Field

    /** Rank of a node in the order of the tree, null for a path the schema does not have. */
    fun position(path: SchemaPath): Int? = positions[path]

    /**
     * The value when this schema defines it: [path] is a field, the value has the shape of its
     * kind and its options are options of the field.
     */
    fun defines(path: SchemaPath, value: FieldValue): Boolean =
        field(path)?.check(value)?.isRight() ?: false

    /** What this schema changes from [previous]; a null [previous] gives everything as added. */
    fun differencesFrom(previous: DescriptionSchema?): SchemaDifferences {
        val before = previous?.fields.orEmpty().associateBy { it.path }
        val after = fields.associateBy { it.path }
        val optionsBefore = before.values.optionPositions()
        val optionsAfter = after.values.optionPositions()
        return SchemaDifferences(
            fieldsAdded = after.keys.count { it !in before },
            fieldsRemoved = before.keys.count { it !in after },
            fieldsKindChanged = after.count { (path, field) -> before[path]?.let { it.kind != field.kind } ?: false },
            optionsAdded = optionsAfter.count { it !in optionsBefore },
            optionsRemoved = optionsBefore.count { it !in optionsAfter },
        )
    }

    private fun collect(node: SchemaNode, into: MutableList<SchemaNode>) {
        into += node
        node.children.forEach { collect(it, into) }
    }

    private fun Collection<SchemaNode.Field>.optionPositions(): Set<Pair<SchemaPath, String>> =
        flatMapTo(HashSet()) { field ->
            (field.definition as? FieldDefinition.Choice)?.options.orEmpty().map { field.path to it.key }
        }
}

/**
 * Differences between two versions of the schema. A field is identified by its path and an
 * option by the path of its field and its key, so the options of an added field count as added.
 */
data class SchemaDifferences(
    val fieldsAdded: Int,
    val fieldsRemoved: Int,
    val fieldsKindChanged: Int,
    val optionsAdded: Int,
    val optionsRemoved: Int,
)
