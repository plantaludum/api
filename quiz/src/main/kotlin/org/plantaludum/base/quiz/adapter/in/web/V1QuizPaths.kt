package org.plantaludum.base.quiz.adapter.`in`.web

internal object V1QuizPaths {
  private const val API = "/api"
  private const val V1 = "$API/v1"

  const val CREATE_QUIZ = "$V1/quizzes"
  const val GET_QUIZ = "$V1/quizzes/{id}"
}
