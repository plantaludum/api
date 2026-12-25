package org.plantaludum.base.quiz.application.port.out

import org.plantaludum.base.quiz.application.port.`in`.QuizSortField
import org.plantaludum.base.quiz.application.port.`in`.QuizType
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.application.pagination.SortDirection
import java.time.LocalDateTime

/**
 * Fully-resolved search inputs handed to the persistence adapter. [friendIds] is resolved by the
 * use case (empty for anonymous callers or callers with no friends). The adapter ANDs the filter
 * fields with a mandatory authorization group built from [callerId] + [friendIds].
 */
internal data class QuizSearchCriteria(
    val callerId: String?,
    val friendIds: Set<String>,
    val name: String?,
    val visibility: String?,
    val type: QuizType?,
    val authorId: String?,
    val taxonId: String?,
    val createdAfter: LocalDateTime?,
    val createdBefore: LocalDateTime?,
    val sort: QuizSortField?,
    val direction: SortDirection,
    val page: PageQuery,
    /**
     * Authors whose username matches [name] (resolved by the use case on the profile mirror
     * through `UserProfileApi`). Non-empty only with a name search; the adapter ORs `author IN (...)`
     * inside the full-text clause, never outside the authorization group.
     */
    val authorIdsMatchingName: Set<String> = emptySet(),
    /**
     * Restricts the results to the quizzes liked by [callerId]. The adapter ANDs this predicate with
     * the authorization group, so a liked quiz that is no longer visible is not returned.
     */
    val liked: Boolean = false,
    /**
     * When set, the adapter orders by language rank ahead of [sort]: the quizzes whose language is
     * one of these ISO 639-3 codes, then the quizzes in English, then every other quiz. Null keeps
     * the order of [sort] alone.
     */
    val languageRanking: List<String>? = null,
)
