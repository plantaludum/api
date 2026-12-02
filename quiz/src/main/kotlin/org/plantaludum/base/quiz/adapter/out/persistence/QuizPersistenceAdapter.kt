package org.plantaludum.base.quiz.adapter.out.persistence

import arrow.core.Either
import arrow.core.nonEmptyListOf
import arrow.core.raise.either
import arrow.core.raise.ensure
import arrow.core.raise.ensureNotNull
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
import org.plantaludum.base.quiz.domain.EditorialQuiz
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
import org.plantaludum.common.types.ValidationError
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
                // A name search is word-based and ranked (ts_rank), which neither the Criteria API
                // nor a Sort can express: it runs as raw SQL over the generated name_search column.
                // Everything else keeps the existing Criteria path untouched.
                criteria.name?.let { term -> return@either searchByFullText(criteria, term).bind() }

                // taxonId lives in quiz_species; the Criteria API can't join, so resolve matching
                // quiz ids first. No match -> empty page without touching the main query.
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
                if (criteria.taxonId != null && taxonQuizIds!!.isEmpty()) {
                    return@either PagedResult.of(emptyList<Quiz>(), criteria.page, 0L)
                }

                val query = Query.query(buildCriteria(criteria, taxonQuizIds))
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

    /**
     * Word-based search: every alphanumeric token of the term must be present in the title
     * (prefix match), ranked by relevance then recency. The tsquery is built in SQL from
     * [regexp_matches] over the sanitized term, so only plain alphanumeric tokens can reach
     * [to_tsquery] — punctuation and LIKE wildcards are inert by construction.
     */
    private suspend fun searchByFullText(
        criteria: QuizSearchCriteria,
        term: String,
    ): Either<WorkflowError, PagedResult<Quiz>> = either {
        val tsQuery = workflowBoundary {
            namedParameterJdbcTemplate.queryForObject(
                "SELECT COALESCE(string_agg(m[1] || ':*', ' & '), '') " +
                    "FROM regexp_matches(lower(plantaludum_unaccent(:term)), '[[:alnum:]]+', 'g') AS m",
                mapOf("term" to term),
                String::class.java,
            )
        } ?: ""
        // No usable word (%_!, punctuation, blank): documented empty page, nothing else runs.
        if (tsQuery.isEmpty()) return@either PagedResult.of(emptyList<Quiz>(), criteria.page, 0L)

        val filter = nameSqlFilter(criteria, tsQuery)
        val total = workflowBoundary {
            namedParameterJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM quiz WHERE ${filter.where}",
                filter.params,
                Long::class.java,
            )
        } ?: 0L
        if (total == 0L) return@either PagedResult.of(emptyList<Quiz>(), criteria.page, 0L)

        val pageIds = workflowBoundary {
            namedParameterJdbcTemplate.queryForList(
                // Relevance first, then recency, then id: a total order keeps pages stable.
                // sort/direction are intentionally ignored for a name search.
                "SELECT id FROM quiz WHERE ${filter.where} " +
                    "ORDER BY ts_rank(name_search, to_tsquery('simple', :tsQuery)) DESC, " +
                    "created_at DESC, id ASC LIMIT :limit OFFSET :offset",
                filter.params + mapOf("limit" to criteria.page.safeSize, "offset" to criteria.page.offset),
                String::class.java,
            ).filterNotNull()
        }
        if (pageIds.isEmpty()) return@either PagedResult.of(emptyList<Quiz>(), criteria.page, total)

        // Re-load through the aggregate machinery with the visibility guard re-applied (defence
        // in depth: the native WHERE already filters), then restore the ranked id order in memory.
        val entities = workflowBoundary {
            jdbcAggregateOperations.findAll(
                Query.query(
                    where("id").`in`(pageIds)
                        .and(authorizationCriteria(criteria.callerId, criteria.friendIds)),
                ),
                QuizEntity::class.java,
            ).toList()
        }
        val byId = entities.associateBy { it.id }
        val quizzes = pageIds.mapNotNull { byId[it] }.map { it.toRegisteredQuiz().bind() }
        PagedResult.of(quizzes, criteria.page, total)
    }

    private data class NameSqlFilter(val where: String, val params: Map<String, Any>)

    /** Mirrors [buildCriteria] and [authorizationCriteria] for the native full-text branch. */
    private fun nameSqlFilter(criteria: QuizSearchCriteria, tsQuery: String): NameSqlFilter {
        val clauses = mutableListOf("name_search @@ to_tsquery('simple', :tsQuery)")
        val params = mutableMapOf<String, Any>("tsQuery" to tsQuery)
        criteria.visibility?.let { clauses += "visibility = :visibility"; params["visibility"] = it }
        criteria.type?.let { clauses += "type = :type"; params["type"] = it.name }
        criteria.authorId?.let { clauses += "author = :authorId"; params["authorId"] = it }
        criteria.createdAfter?.let { clauses += "created_at >= :createdAfter"; params["createdAfter"] = it }
        criteria.createdBefore?.let { clauses += "created_at <= :createdBefore"; params["createdBefore"] = it }
        criteria.taxonId?.let {
            clauses += "id IN (SELECT quiz_id FROM quiz_species WHERE taxon_id = :taxonId)"
            params["taxonId"] = it
        }

        var authorization = "visibility = 'GLOBAL'"
        if (criteria.callerId != null) {
            authorization += " OR author = :callerAuthor"
            params["callerAuthor"] = criteria.callerId
            if (criteria.friendIds.isNotEmpty()) {
                authorization += " OR (visibility = 'FRIEND' AND author IN (:friendAuthors))"
                params["friendAuthors"] = criteria.friendIds
            }
        }
        clauses += "($authorization)"
        return NameSqlFilter(clauses.joinToString(" AND "), params)
    }

    private fun buildCriteria(
        criteria: QuizSearchCriteria,
        taxonQuizIds: Set<String>?,
    ): Criteria {
        val predicates = mutableListOf<Criteria>()
        criteria.visibility?.let { predicates += where("visibility").`is`(it) }
        criteria.type?.let { predicates += where("type").`is`(it.name) }
        criteria.authorId?.let { predicates += where("author").`is`(it) }
        criteria.createdAfter?.let { predicates += where("createdAt").greaterThanOrEquals(it) }
        criteria.createdBefore?.let { predicates += where("createdAt").lessThanOrEquals(it) }
        taxonQuizIds?.let { predicates += where("id").`in`(it) }
        predicates += authorizationCriteria(criteria.callerId, criteria.friendIds)
        return predicates.reduce { acc, next -> acc.and(next) }
    }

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
                // EditorialQuiz.of always builds GLOBAL, so a non-GLOBAL stored row is a corruption:
                // report it as a validation error instead of silently coercing the column. The check
                // must run before `of` (no visibility parameter) and inside the Raise — never as a
                // require/requireNotNull, which would escape as a 500.
                QuizType.EDITORIAL -> {
                    ensure(visibility == QuizVisibility.GLOBAL.name) {
                        nonEmptyListOf(ValidationError("EDITORIAL quiz $id must be GLOBAL"))
                    }
                    val quizAuthor = ensureNotNull(author) {
                        nonEmptyListOf(ValidationError("EDITORIAL quiz $id has no author"))
                    }
                    EditorialQuiz.of(
                        id = quizId,
                        name = quizName,
                        author = UserId.of(quizAuthor),
                        species = quizSpecies,
                        createdAt = createdAt,
                        updatedAt = updatedAt,
                    )
                }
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
