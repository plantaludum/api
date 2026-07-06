package org.plantaludum.base.quiz.domain.game

/**
 * The terminal state a recorded game ended in. The server only records finished games, so
 * `IN_PROGRESS` from the original PUML is deliberately absent — an in-progress game is
 * unrepresentable here rather than a runtime status.
 */
enum class GameStatus {
    COMPLETED,
    ABANDONED,
}
