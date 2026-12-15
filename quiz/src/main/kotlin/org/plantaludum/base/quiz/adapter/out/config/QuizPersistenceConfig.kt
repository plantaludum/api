package org.plantaludum.base.quiz.adapter.out.config

import org.plantaludum.base.quiz.adapter.out.persistence.game.UserQuizGamePersistenceAdapter
import org.plantaludum.base.quiz.adapter.out.persistence.game.UserQuizGameRepository
import org.plantaludum.base.quiz.adapter.out.persistence.like.UserQuizLikePersistenceAdapter
import org.plantaludum.base.quiz.adapter.out.persistence.like.UserQuizLikeRepository
import org.plantaludum.base.quiz.adapter.out.persistence.QuizPersistenceAdapter
import org.plantaludum.base.quiz.adapter.out.persistence.QuizEnrichmentOutboxAdapter
import org.plantaludum.base.quiz.application.port.out.QuizEnrichmentOutboxPort
import org.plantaludum.base.quiz.adapter.out.persistence.progression.UserQuizProgressionPersistenceAdapter
import org.plantaludum.base.quiz.adapter.out.persistence.progression.UserQuizProgressionRepository
import org.plantaludum.base.quiz.adapter.out.persistence.QuizRepository
import org.plantaludum.base.quiz.adapter.out.persistence.ranking.CompletedGamesPopularity
import org.plantaludum.base.quiz.adapter.out.persistence.ranking.QuizPopularityMetric
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.jdbc.core.JdbcAggregateOperations
import org.springframework.data.jdbc.repository.config.EnableJdbcRepositories
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.transaction.PlatformTransactionManager

@Configuration
@EnableJdbcRepositories(basePackages = ["org.plantaludum.base.quiz.adapter.out.persistence"])
internal class QuizPersistenceConfig {
  @Bean
  fun quizPopularityMetric(): QuizPopularityMetric = CompletedGamesPopularity()

  @Bean
  fun quizEnrichmentOutbox(jdbc: NamedParameterJdbcTemplate): QuizEnrichmentOutboxPort =
      QuizEnrichmentOutboxAdapter(jdbc)

  @Bean
  fun quizPersistenceAdapter(
      quizRepository: QuizRepository,
      jdbcAggregateOperations: JdbcAggregateOperations,
      namedParameterJdbcTemplate: NamedParameterJdbcTemplate,
      quizPopularityMetric: QuizPopularityMetric,
      transactionManager: PlatformTransactionManager,
  ): QuizPersistenceAdapter =
      QuizPersistenceAdapter(quizRepository, jdbcAggregateOperations, namedParameterJdbcTemplate, quizPopularityMetric, transactionManager)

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
