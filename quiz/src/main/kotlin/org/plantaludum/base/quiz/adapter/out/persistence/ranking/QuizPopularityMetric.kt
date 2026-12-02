package org.plantaludum.base.quiz.adapter.out.persistence.ranking

/**
 * Defines what "popular" means for the `POPULARITY` sort, as SQL yielding one `(quiz_id, score)`
 * row per scored quiz.
 *
 * Only this component (and its own test) changes when the definition changes: the adapter injects
 * it and wraps [scoreSql] in a `LEFT JOIN`, so switching to likes, a composite, or a snapshot is a
 * new implementation plus a bean change. No caller, contract, or mobile code is affected.
 *
 * Contract for [scoreSql]: a single `SELECT` with exactly two columns named `quiz_id` and `score`,
 * no trailing semicolon (it is embedded as a derived table). A quiz absent from the result scores
 * 0 through `COALESCE`; the join never filters a quiz out.
 */
internal fun interface QuizPopularityMetric {
    fun scoreSql(): String
}

/**
 * v1 (EXP-02B, Q2): popularity counts **completed** games only. `ABANDONED` is ignored, mirroring
 * `quiz_progression.times_played` (the stat exposed to players).
 */
internal class CompletedGamesPopularity : QuizPopularityMetric {
    override fun scoreSql(): String =
        "SELECT quiz_id, COUNT(*) AS score FROM quiz_game WHERE status = 'COMPLETED' GROUP BY quiz_id"
}
