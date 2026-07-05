package org.plantaludum.base.quiz.adapter.out.persistence

import org.springframework.data.repository.CrudRepository
import org.springframework.stereotype.Repository

@Repository
internal interface QuizRepository : CrudRepository<QuizEntity, String>
