package org.plantaludum.base.speciesdescription.domain

/**
 * The canonical form of a scientific name written with its author: the first word, then an
 * epithet in lowercase, then `subsp.`, `var.` or `f.` with its epithet. The hybrid sign is kept
 * where the name has it. `Trifolium pratense L.` gives `Trifolium pratense`, and a name of one
 * word (a genus, a family) gives that word. A division of a genus keeps its marker and its name
 * (`Taraxacum sect. Taraxacum`), so that it is never taken for its genus.
 */
object CanonicalName {
    private const val HYBRID = "×"
    private val RANK_MARKERS = setOf("subsp.", "var.", "f.")
    private val GENUS_DIVISION_MARKERS = setOf("subg.", "sect.", "subsect.", "ser.", "subser.")
    private val EPITHET = Regex("[\\p{Ll}][\\p{Ll}-]*")
    private val SPACES = Regex("\\s+")

    /** Null when [name] is blank. */
    fun of(name: String): String? {
        val words = name.trim().split(SPACES).filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        val kept = mutableListOf<String>()
        var index = 0
        if (words[index] == HYBRID && words.size > 1) kept += words[index++]
        kept += words[index++]

        if (index + 1 < words.size && words[index] in GENUS_DIVISION_MARKERS) {
            return (kept + words[index] + words[index + 1]).joinToString(" ")
        }
        index = takeEpithet(words, index, kept) ?: return kept.joinToString(" ")
        if (index < words.size && words[index] in RANK_MARKERS && index + 1 < words.size && isEpithet(words[index + 1])) {
            kept += words[index]
            kept += words[index + 1]
        }
        return kept.joinToString(" ")
    }

    /** Adds the epithet at [index], with its hybrid sign, and returns the next index; null when there is none. */
    private fun takeEpithet(words: List<String>, index: Int, kept: MutableList<String>): Int? {
        if (index >= words.size) return null
        if (words[index] == HYBRID) {
            if (index + 1 >= words.size || !isEpithet(words[index + 1])) return null
            kept += words[index]
            kept += words[index + 1]
            return index + 2
        }
        val word = words[index]
        if (!isEpithet(word.removePrefix(HYBRID)) || word in RANK_MARKERS) return null
        kept += word
        return index + 1
    }

    private fun isEpithet(word: String): Boolean = EPITHET.matches(word)
}
