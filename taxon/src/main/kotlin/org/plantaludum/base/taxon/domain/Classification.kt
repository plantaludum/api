package org.plantaludum.base.taxon.domain

/**
 * The six Linnaean ranks a client shows, stored on the taxon row so that a read needs no join.
 * Each name is null when the referential gives none for that rank.
 */
internal data class Classification(
    val kingdom: String? = null,
    val phylum: String? = null,
    val clazz: String? = null,
    val order: String? = null,
    val family: String? = null,
    val genus: String? = null,
) {
    /**
     * The ColDP row of a genus (or of any other of the six ranks) leaves the column of its own
     * rank empty. A taxon of one of the six ranks therefore carries its own name in that column,
     * so that a genus card shows its genus like a species card does.
     */
    fun completedWith(rank: Rank, name: String): Classification = when (rank.value) {
        "kingdom" -> copy(kingdom = name)
        "phylum" -> copy(phylum = name)
        "class" -> copy(clazz = name)
        "order" -> copy(order = name)
        "family" -> copy(family = name)
        "genus" -> copy(genus = name)
        else -> this
    }
}
