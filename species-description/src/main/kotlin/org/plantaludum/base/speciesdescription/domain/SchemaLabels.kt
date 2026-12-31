package org.plantaludum.base.speciesdescription.domain

enum class LabelKind { LABEL, HELP, PLACEHOLDER }

/** Who wrote a text: the Botascopia scheme, or Plantaludum (a translation, a replaced label). */
enum class LabelOrigin { BOTASCOPIA, PLANTALUDUM }

/**
 * The place a text belongs to: a node, the items of a list ([SchemaNode.RepeatableList.itemsPath])
 * or, with [optionKey], one option of a choice field. Two options with the same key in two fields
 * are two positions.
 */
data class LabelPosition(val path: SchemaPath, val optionKey: String? = null)

/** One text of the schema in one language (ISO 639-3). */
data class SchemaLabel(
    val position: LabelPosition,
    val kind: LabelKind,
    val language: String,
    val text: String,
)

/** The texts of the schema, in every language that has some. */
class SchemaLabels(labels: Collection<SchemaLabel>) {
    private val texts: Map<Key, Map<String, String>> =
        labels.groupBy { Key(it.position, it.kind) }.mapValues { (_, sameKey) -> sameKey.associate { it.language to it.text } }

    /**
     * The text in the first of [languages] that has it, else in French, the language of the
     * Botascopia scheme; null when the position has no such text.
     */
    fun text(position: LabelPosition, kind: LabelKind, languages: List<String>): String? {
        val byLanguage = texts[Key(position, kind)] ?: return null
        return languages.firstNotNullOfOrNull { byLanguage[it] } ?: byLanguage[SOURCE_LANGUAGE]
    }

    private data class Key(val position: LabelPosition, val kind: LabelKind)

    companion object {
        const val SOURCE_LANGUAGE = "fra"
        val EMPTY = SchemaLabels(emptyList())
    }
}
