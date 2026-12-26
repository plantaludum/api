package org.plantaludum.base.quiz.adapter.`in`.web

internal object V1QuizPaths {
  private const val API = "/api"
  private const val V1 = "$API/v1"

  const val CREATE_QUIZ = "$V1/quizzes"
  const val GET_QUIZ = "$V1/quizzes/{id}"
  const val UPDATE_QUIZ = "$V1/quizzes/{id}"
  const val DELETE_QUIZ = "$V1/quizzes/{id}"
  const val GET_QUIZ_DETAIL = "$V1/quizzes/{id}/detail"
  const val GET_QUIZ_GAME_PHOTOS = "$V1/quizzes/{id}/game-photos"

  // Declared as a literal segment; Spring matches it ahead of the GET_QUIZ "{id}" template.
  const val SEARCH_QUIZZES = "$V1/quizzes/search"

  const val LIKE_QUIZ = "${V1}/quiz-likes"
  const val UNLIKE_QUIZ = "${V1}/quiz-likes/{quizId}"
  const val GET_LIKES = "${V1}/quiz-likes"

  const val RECORD_GAME = "${V1}/quiz-games"
  const val GET_GAMES = "${V1}/quiz-games"
  const val GET_STATISTICS = "${V1}/quiz-statistics"
  const val GET_USER_STATISTICS = "${V1}/quiz-statistics/{userId}"

  const val GET_PROGRESSION = "${V1}/quiz-progression"
}
