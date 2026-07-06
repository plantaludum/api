package org.plantaludum.base.quiz.adapter.out.persistence.progression

import org.springframework.data.repository.CrudRepository
import org.springframework.stereotype.Repository

@Repository
internal interface UserQuizProgressionRepository : CrudRepository<UserQuizProgressionEntity, String> {
    fun findByUserIdAndQuizId(userId: String, quizId: String): UserQuizProgressionEntity?
    fun findByUserId(userId: String): List<UserQuizProgressionEntity>
}
