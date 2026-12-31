package org.plantaludum.base.speciesdescription.domain

/**
 * Path of a node in the schema: the keys from the top joined by dots, as Botascopia writes them.
 * The items of a repeatable list are written `[]` after the key of the list, so the fields of an
 * item have a path such as `morphology.vegetative.buds[].bud-length`.
 */
@JvmInline
value class SchemaPath(val value: String) {
    override fun toString(): String = value

    companion object {
        const val ITEMS = "[]"
    }
}

/**
 * Path of a value in a description. It differs from a [SchemaPath] inside a repeatable list only:
 * an item is its own segment, `type` followed by its index from 0
 * (`morphology.vegetative.buds.type1.bud-length`).
 */
@ConsistentCopyVisibility
data class DataPath private constructor(val segments: List<String>) {
    val value: String get() = segments.joinToString(SEPARATOR)

    /**
     * The path of the same position in the schema. No key of the schema has the form of an item
     * segment, so the conversion needs no schema.
     */
    fun toSchemaPath(): SchemaPath = SchemaPath(
        buildString {
            segments.forEachIndexed { index, segment ->
                when {
                    index > 0 && itemIndex(segment) != null -> append(SchemaPath.ITEMS)
                    index > 0 -> append(SEPARATOR).append(segment)
                    else -> append(segment)
                }
            }
        },
    )

    /** The path of the first [length] segments. */
    fun prefix(length: Int): DataPath = DataPath(segments.take(length))

    override fun toString(): String = value

    companion object {
        private const val SEPARATOR = "."
        private val ITEM_SEGMENT = Regex("type(0|[1-9][0-9]{0,5})")

        /** Null when [raw] is empty or has an empty segment. */
        fun of(raw: String): DataPath? {
            val segments = raw.split(SEPARATOR)
            return if (segments.any { it.isEmpty() }) null else DataPath(segments)
        }

        /** The index of the list item that [segment] names, null when it is a key. */
        fun itemIndex(segment: String): Int? =
            ITEM_SEGMENT.matchEntire(segment)?.groupValues?.get(1)?.toInt()
    }
}
