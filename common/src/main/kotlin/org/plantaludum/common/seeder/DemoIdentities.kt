package org.plantaludum.common.seeder

import java.util.UUID

/**
 * Deterministic pool of demo authors shared by two DEV seeders of two modules:
 * `user:demo-user-profiles` writes their profile-mirror rows and `quiz:demo-quizzes` assigns them as
 * quiz authors, so that the author-name search and the author line are demonstrable in dev while
 * neither seeder depends on the other module.
 *
 * Lives in `common` and outside any `seeders` package because it is not a `Seeder`, and ArchUnit's
 * `seederClassesFollowConvention` only allows `Seeder` types there.
 * The usernames cover an accent and the `.`, `_`, `-` separators so that the accent-folding and
 * separator tokenization of the name search can be checked by hand.
 */
object DemoIdentities {

    /** Usernames of the pool, index = author number. */
    val authorUsernames: List<String> = listOf(
        "instelce", "élodie", "jane.doe", "marc_dupont", "lea-fleurs", "botaniste75", "camille", "pierre",
    )

    val AUTHOR_COUNT: Int = authorUsernames.size

    /** Stable id of demo author [n] (0-based), shaped like a Keycloak subject. */
    fun authorId(n: Int): String {
        require(n in 0 until AUTHOR_COUNT) { "demo author index out of range: $n" }
        return UUID.nameUUIDFromBytes("demo-author:$n".toByteArray()).toString()
    }

    /** `id -> username` of the whole pool. */
    val authors: Map<String, String> get() = authorUsernames.indices.associate { authorId(it) to authorUsernames[it] }
}
