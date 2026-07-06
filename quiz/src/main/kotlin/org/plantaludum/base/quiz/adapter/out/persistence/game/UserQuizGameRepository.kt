package org.plantaludum.base.quiz.adapter.out.persistence.game

import org.springframework.data.repository.CrudRepository
import org.springframework.stereotype.Repository

@Repository
internal interface UserQuizGameRepository : CrudRepository<UserQuizGameEntity, String> {
    fun findByUserId(userId: String): List<UserQuizGameEntity>
    fun findByUserIdAndQuizId(userId: String, quizId: String): List<UserQuizGameEntity>
}
