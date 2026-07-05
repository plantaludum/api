package org.plantaludum.base.quiz.adapter.out.config

import org.plantaludum.base.quiz.adapter.out.persistence.QuizPersistenceAdapter
import org.plantaludum.base.quiz.adapter.out.persistence.QuizRepository
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.jdbc.core.JdbcAggregateOperations
import org.springframework.data.jdbc.repository.config.EnableJdbcRepositories

@Configuration
@EnableJdbcRepositories(basePackages = ["org.plantaludum.base.quiz.adapter.out.persistence"])
internal class QuizPersistenceConfig {
  @Bean
  fun quizPersistenceAdapter(quizRepository: QuizRepository, jdbcAggregateOperations: JdbcAggregateOperations): QuizPersistenceAdapter =
      QuizPersistenceAdapter(quizRepository, jdbcAggregateOperations)
}