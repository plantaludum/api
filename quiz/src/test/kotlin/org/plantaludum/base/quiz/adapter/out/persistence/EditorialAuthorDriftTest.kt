package org.plantaludum.base.quiz.adapter.out.persistence

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * Pins the three definitions of the editorial author UUID together: the `quiz-6` backfill literal in
 * the Liquibase changelog, the value derived from the seed phrase, and the constant the seeder uses.
 * Any one of them drifting silently would make the migration miss the seeded quizzes.
 */
class EditorialAuthorDriftTest {

    @Test
    fun `quiz-6 backfill literal matches the derived uuid and the shared constant`() {
        val changelog = requireNotNull(
            javaClass.classLoader.getResourceAsStream("db/changelog/quiz/db.changelog-quiz.yaml"),
        ) { "db.changelog-quiz.yaml must be on the test classpath" }.bufferedReader().use { it.readText() }

        val changeSet = requireNotNull(
            Regex("""id: quiz-6-editorial-quiz-type[\s\S]*?(?=\n  - changeSet:|\z)""").find(changelog),
        ) { "quiz-6-editorial-quiz-type changeset not found" }.value

        val literal = requireNotNull(
            Regex("""author = '([0-9a-fA-F-]{36})'""").find(changeSet),
        ) { "quiz-6 must filter on an author UUID literal" }.groupValues[1]

        val derived = UUID.nameUUIDFromBytes("plantaludum:editorial-author".toByteArray()).toString()

        assertThat(literal).isEqualTo(derived)
        assertThat(literal).isEqualTo(EDITORIAL_AUTHOR_ID)
    }
}
