package org.plantaludum.base.quiz.application.port.`in`

import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

// Out
@Schema(description = "A user's progression on a single quiz.")
data class UserQuizProgressionDtoOut(
    @get:Schema(description = "Unique progression id.", example = "8a2b3c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5d")
    val id: String,
    @get:Schema(description = "Id of the user.")
    val userId: String,
    @get:Schema(description = "Id of the quiz.")
    val quizId: String,
    @get:Schema(description = "Number of completed games on this quiz.", example = "7")
    val timesPlayed: Long,
    @get:Schema(description = "Latest end time of the completed games on this quiz, as an instant in UTC.")
    val lastPlayedAt: Instant,
)
