package org.plantaludum.base.quiz.adapter.out.config

import org.plantaludum.base.quiz.adapter.out.persistence.game.UserQuizGamePersistenceAdapter
import org.plantaludum.base.quiz.adapter.out.persistence.game.UserQuizGameRepository
import org.plantaludum.base.quiz.adapter.out.persistence.like.UserQuizLikePersistenceAdapter
import org.plantaludum.base.quiz.adapter.out.persistence.like.UserQuizLikeRepository
import org.plantaludum.base.quiz.adapter.out.persistence.QuizPersistenceAdapter
import org.plantaludum.base.quiz.adapter.out.persistence.progression.UserQuizProgressionPersistenceAdapter
import org.plantaludum.base.quiz.adapter.out.persistence.progression.UserQuizProgressionRepository
import org.plantaludum.base.quiz.adapter.out.persistence.QuizRepository
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.jdbc.core.JdbcAggregateOperations
import org.springframework.data.jdbc.repository.config.EnableJdbcRepositories
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate

@Configuration
@EnableJdbcRepositories(basePackages = ["org.plantaludum.base.quiz.adapter.out.persistence"])
internal class QuizPersistenceConfig {
  @Bean
  fun quizPersistenceAdapter(
      quizRepository: QuizRepository,
      jdbcAggregateOperations: JdbcAggregateOperations,
      namedParameterJdbcTemplate: NamedParameterJdbcTemplate,
  ): QuizPersistenceAdapter =
      QuizPersistenceAdapter(quizRepository, jdbcAggregateOperations, namedParameterJdbcTemplate)

  @Bean
  fun quizLikePersistenceAdapter(quizLikeRepository: UserQuizLikeRepository, jdbcAggregateOperations: JdbcAggregateOperations): UserQuizLikePersistenceAdapter =
      UserQuizLikePersistenceAdapter(quizLikeRepository, jdbcAggregateOperations)

  @Bean
  fun quizGamePersistenceAdapter(quizGameRepository: UserQuizGameRepository, jdbcAggregateOperations: JdbcAggregateOperations): UserQuizGamePersistenceAdapter =
      UserQuizGamePersistenceAdapter(quizGameRepository, jdbcAggregateOperations)

  @Bean
  fun quizProgressionPersistenceAdapter(quizProgressionRepository: UserQuizProgressionRepository, jdbcAggregateOperations: JdbcAggregateOperations): UserQuizProgressionPersistenceAdapter =
      UserQuizProgressionPersistenceAdapter(quizProgressionRepository, jdbcAggregateOperations)
}
