package org.plantaludum.base.quiz.adapter.out.persistence.like

import org.springframework.data.repository.CrudRepository
import org.springframework.stereotype.Repository

@Repository
internal interface UserQuizLikeRepository : CrudRepository<UserQuizLikeEntity, String> {
    fun findByUserIdAndQuizId(userId: String, quizId: String): UserQuizLikeEntity?
    fun findByUserId(userId: String): List<UserQuizLikeEntity>
}
