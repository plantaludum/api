package org.plantaludum.base.quiz.adapter.out.persistence

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.quiz.application.port.`in`.QuizCreatedEvent
import org.plantaludum.base.quiz.application.port.`in`.QuizDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizEvent
import org.plantaludum.base.quiz.application.port.`in`.QuizRetrievedEvent
import org.plantaludum.base.quiz.application.port.`in`.QuizSortField
import org.plantaludum.base.quiz.application.port.`in`.QuizType
import org.plantaludum.base.quiz.application.port.`in`.QuizzesSearchedEvent
import org.plantaludum.base.quiz.application.port.out.FindQuizPort
import org.plantaludum.base.quiz.application.port.out.QuizEventPort
import org.plantaludum.base.quiz.application.port.out.QuizSearchCriteria
import org.plantaludum.base.quiz.domain.Quiz
import org.plantaludum.base.quiz.domain.QuizSpecies
import org.plantaludum.base.quiz.domain.QuizVisibility
import org.plantaludum.base.quiz.domain.SystemGeneratedQuiz
import org.plantaludum.base.quiz.domain.UserRegisteredQuiz
import org.plantaludum.base.user.UserId
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.application.pagination.SortDirection
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.ext.workflowBoundary
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.toNonEmptyString
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import org.plantaludum.common.workflow.WorkflowValidationError
import org.springframework.data.domain.Sort
import org.springframework.data.jdbc.core.JdbcAggregateOperations
import org.springframework.data.relational.core.query.Criteria
import org.springframework.data.relational.core.query.Criteria.where
import org.springframework.data.relational.core.query.Query
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate

internal class QuizPersistenceAdapter(
    private val quizRepository: QuizRepository,
    private val jdbcAggregateOperations: JdbcAggregateOperations,
    private val namedParameterJdbcTemplate: NamedParameterJdbcTemplate,
) : FindQuizPort, QuizEventPort {

    override suspend fun findById(id: String): Either<WorkflowError, Quiz?> = withContextIO {
        either {
            val entity = workflowBoundary { quizRepository.findById(id).orElse(null) } ?: return@either null
            entity.toRegisteredQuiz().bind()
        }
    }

    override suspend fun search(criteria: QuizSearchCriteria): Either<WorkflowError, PagedResult<Quiz>> =
        withContextIO {
            either {
                // taxonId lives in quiz_species and the name filter needs an accent-folding function
                // call, so the Criteria API can express neither: resolve matching quiz ids first.
                // No match -> empty page without touching the main query.
                // ponytail: id-list pre-query then id IN(...); swap for one EXISTS subquery (raw SQL)
                // only if the matched-id set gets large.
                val taxonQuizIds: Set<String>? = criteria.taxonId?.let { taxonId ->
                    workflowBoundary {
                        namedParameterJdbcTemplate.queryForList(
                            "SELECT quiz_id FROM quiz_species WHERE taxon_id = :taxonId",
                            mapOf("taxonId" to taxonId),
                            String::class.java,
                        ).filterNotNull().toSet()
                    }
                }
                val nameQuizIds: Set<String>? = criteria.name?.let { term ->
                    workflowBoundary {
                        namedParameterJdbcTemplate.queryForList(
                            // Both sides are unaccented in SQL so the column and the term share a
                            // single definition of "accent-insensitive". escapeLike keeps % / _
                            // literal; the outer wildcards added by the concatenation stay wildcards.
                            "SELECT id FROM quiz " +
                                "WHERE plantaludum_unaccent(upper(name)) " +
                                "LIKE '%' || plantaludum_unaccent(upper(:pattern)) || '%'",
                            mapOf("pattern" to escapeLike(term)),
                            String::class.java,
                        ).filterNotNull().toSet()
                    }
                }
                if ((criteria.taxonId != null && taxonQuizIds!!.isEmpty()) ||
                    (criteria.name != null && nameQuizIds!!.isEmpty())
                ) {
                    return@either PagedResult.of(emptyList<Quiz>(), criteria.page, 0L)
                }

                val query = Query.query(buildCriteria(criteria, taxonQuizIds, nameQuizIds))
                val total = workflowBoundary { jdbcAggregateOperations.count(query, QuizEntity::class.java) }

                val sort = Sort
                    .by(springDirection(criteria.direction), sortProperty(criteria.sort))
                    .and(Sort.by(Sort.Direction.ASC, "id")) // stable secondary key across pages
                val entities = workflowBoundary {
                    jdbcAggregateOperations.findAll(
                        query.sort(sort).limit(criteria.page.safeSize).offset(criteria.page.offset),
                        QuizEntity::class.java,
                    ).toList()
                }

                val quizzes = entities.map { it.toRegisteredQuiz().bind() }
                PagedResult.of(quizzes, criteria.page, total)
            }
        }

    private fun buildCriteria(
        criteria: QuizSearchCriteria,
        taxonQuizIds: Set<String>?,
        nameQuizIds: Set<String>?,
    ): Criteria {
        val predicates = mutableListOf<Criteria>()
        criteria.visibility?.let { predicates += where("visibility").`is`(it) }
        criteria.type?.let { predicates += where("type").`is`(it.name) }
        criteria.authorId?.let { predicates += where("author").`is`(it) }
        criteria.createdAfter?.let { predicates += where("createdAt").greaterThanOrEquals(it) }
        criteria.createdBefore?.let { predicates += where("createdAt").lessThanOrEquals(it) }
        taxonQuizIds?.let { predicates += where("id").`in`(it) }
        nameQuizIds?.let { predicates += where("id").`in`(it) }
        predicates += authorizationCriteria(criteria.callerId, criteria.friendIds)
        return predicates.reduce { acc, next -> acc.and(next) }
    }

    /**
     * Escapes the LIKE metacharacters so a user term matches literally. PostgreSQL's LIKE uses
     * backslash as its default escape character, so no custom `ESCAPE` clause is needed; the
     * backslash itself must be escaped first or it would double-escape the wildcards added after.
     */
    private fun escapeLike(term: String): String =
        term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    /**
     * Mandatory visibility guard, ANDed onto every search: GLOBAL to anyone, plus the caller's own
     * quizzes (any visibility) and FRIEND-visible quizzes authored by one of the caller's friends.
     * Each branch is a complete nested Criteria so grouping is preserved as
     * `GLOBAL OR author = caller OR (visibility = FRIEND AND author IN friends)`.
     */
    private fun authorizationCriteria(callerId: String?, friendIds: Set<String>): Criteria {
        var group = where("visibility").`is`("GLOBAL")
        if (callerId != null) {
            group = group.or(where("author").`is`(callerId))
            if (friendIds.isNotEmpty()) {
                group = group.or(where("visibility").`is`("FRIEND").and("author").`in`(friendIds))
            }
        }
        return group
    }

    private fun sortProperty(field: QuizSortField): String = when (field) {
        QuizSortField.NAME -> "name"
        QuizSortField.CREATED_AT -> "createdAt"
    }

    private fun springDirection(direction: SortDirection): Sort.Direction =
        if (direction == SortDirection.DESC) Sort.Direction.DESC else Sort.Direction.ASC

    @Suppress("UNCHECKED_CAST")
    override suspend fun <T : QuizEvent> handle(event: T): Either<WorkflowError, T> = withContextIO {
        either {
            when (event) {
                is QuizCreatedEvent -> {
                    // Assigned (non-generated) id: insert() explicitly rather than save().
                    workflowBoundary { jdbcAggregateOperations.insert(event.quizDto.toEntity()) }
                    event
                }
                is QuizRetrievedEvent -> raise(ServerError("QuizRetrievedEvent is not a persistable event"))
                is QuizzesSearchedEvent -> raise(ServerError("QuizzesSearchedEvent is not a persistable event"))
            }
        }
    }

    private fun QuizEntity.toRegisteredQuiz(): Either<WorkflowError, Quiz> =
        either<ValidationErrors, Quiz> {
            val quizId = QuizId.of(id)
            val quizName = name.toNonEmptyString()
            val quizSpecies = species.map { record ->
                QuizSpecies.of(record.taxonId, record.observations.map { it.observationId })
            }
            when (QuizType.valueOf(type)) {
                QuizType.USER_REGISTERED -> UserRegisteredQuiz.of(
                    id = quizId,
                    name = quizName,
                    visibility = QuizVisibility.valueOf(visibility),
                    author = UserId.of(requireNotNull(author) { "USER_REGISTERED quiz $id has no author" }),
                    species = quizSpecies,
                    createdAt = createdAt,
                    updatedAt = updatedAt,
                )
                QuizType.SYSTEM_GENERATED -> SystemGeneratedQuiz.of(
                    id = quizId,
                    name = quizName,
                    assignedTo = UserId.of(requireNotNull(assignedTo) { "SYSTEM_GENERATED quiz $id has no assignedTo" }),
                    species = quizSpecies,
                    createdAt = createdAt,
                    updatedAt = updatedAt,
                )
            }
        }.mapLeft { WorkflowValidationError(it) }

    private fun QuizDtoOut.toEntity(): QuizEntity = QuizEntity(
        id = id,
        name = name,
        type = type.name,
        visibility = visibility,
        author = author,
        assignedTo = assignedTo,
        createdAt = createdAt,
        updatedAt = updatedAt,
        species = species.map { s ->
            QuizSpeciesRecord(
                taxonId = s.taxonId,
                observations = s.observationIds.map { QuizSpeciesObservationRecord(it) }.toSet(),
            )
        }.toSet(),
    )
}
