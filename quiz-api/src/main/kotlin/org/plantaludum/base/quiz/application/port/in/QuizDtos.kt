package org.plantaludum.base.quiz.application.port.`in`

import java.time.LocalDateTime

/** Which flavor of quiz a [QuizDtoOut] represents (mirrors the domain's sealed Quiz types). */
enum class QuizType {
    USER_REGISTERED,
    SYSTEM_GENERATED,
}

// In
// A user always creates a USER_REGISTERED quiz; SYSTEM_GENERATED quizzes are produced by an
// internal generation workflow (future), never through this create contract.
data class CreateQuizDtoIn(
    val name: String,
    val visibility: String,
    val species: List<QuizSpeciesDtoIn>,
)

data class QuizSpeciesDtoIn(
    val taxonId: Long,
    // Optional: observations the author pins to this species. If empty, the app draws a
    // random media of the taxon at play time.
    val observationIds: List<Long> = emptyList(),
)

// Out
data class QuizDtoOut(
    val id: String,
    val name: String,
    val type: QuizType,
    val visibility: String,
    // Set only when type == USER_REGISTERED: a system-generated quiz has no human author.
    val author: String?,
    // Set only when type == SYSTEM_GENERATED: the user the quiz was generated for.
    val assignedTo: String?,
    val species: List<QuizSpeciesDtoOut>,
    val createdAt: LocalDateTime,
    val updatedAt: LocalDateTime,
)

data class QuizSpeciesDtoOut(
    val taxonId: Long,
    val observationIds: List<Long>,
)
