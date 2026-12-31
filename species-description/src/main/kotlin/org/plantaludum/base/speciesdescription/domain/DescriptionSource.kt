package org.plantaludum.base.speciesdescription.domain

enum class SourceKind {
    ISBN,
    URL,
    DOI,

    /** A work cited as free text. */
    REFERENCE,

    /** A personal observation. */
    OBSERVATION,
}

/** Where a value comes from. [reference] is never blank. */
@ConsistentCopyVisibility
data class DescriptionSource private constructor(val kind: SourceKind, val reference: String) {
    companion object {
        /** Null when [reference] is blank. */
        fun of(kind: SourceKind, reference: String): DescriptionSource? =
            reference.trim().takeIf { it.isNotEmpty() }?.let { DescriptionSource(kind, it) }
    }
}
