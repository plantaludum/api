package org.plantaludum.base.quiz.adapter.out.persistence

import arrow.core.Either
import arrow.core.nonEmptyListOf
import arrow.core.raise.Raise
import arrow.core.raise.either
import arrow.core.raise.ensure
import arrow.core.raise.ensureNotNull
import org.plantaludum.base.observation.application.port.`in`.QUIZ_EDITED_TRIGGER
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.quiz.application.port.`in`.QuizCreatedEvent
import org.plantaludum.base.quiz.application.port.`in`.QuizDeletedEvent
import org.plantaludum.base.quiz.application.port.`in`.QuizDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizEvent
import org.plantaludum.base.quiz.application.port.`in`.QuizDetailRetrievedEvent
import org.plantaludum.base.quiz.application.port.`in`.QuizGamePhotosDrawnEvent
import org.plantaludum.base.quiz.application.port.`in`.QuizRetrievedEvent
import org.plantaludum.base.quiz.application.port.`in`.QuizSortField
import org.plantaludum.base.quiz.application.port.`in`.QuizType
import org.plantaludum.base.quiz.application.port.`in`.QuizUpdatedEvent
import org.plantaludum.base.quiz.application.port.`in`.QuizzesSearchedEvent
import org.plantaludum.base.quiz.application.port.out.FindQuizPort
import org.plantaludum.base.quiz.application.port.out.QuizEventPort
import org.plantaludum.base.quiz.application.port.out.QuizMissing
import org.plantaludum.base.quiz.application.port.out.QuizSearchCriteria
import org.plantaludum.base.quiz.adapter.out.persistence.ranking.QuizPopularityMetric
import org.plantaludum.base.quiz.domain.EditorialQuiz
import org.plantaludum.base.quiz.domain.Quiz
import org.plantaludum.base.quiz.domain.QuizLanguage
import org.plantaludum.base.quiz.domain.QuizSpecies
import org.plantaludum.base.quiz.domain.QuizVisibility
import org.plantaludum.base.quiz.domain.SystemGeneratedQuiz
import org.plantaludum.base.quiz.domain.UserRegisteredQuiz
import org.plantaludum.base.user.UserId
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.application.pagination.SortDirection
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.ext.workflowBoundary
import org.plantaludum.common.persistence.FullTextSearch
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
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionException
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID

internal class QuizPersistenceAdapter(
    private val quizRepository: QuizRepository,
    private val jdbcAggregateOperations: JdbcAggregateOperations,
    private val namedParameterJdbcTemplate: NamedParameterJdbcTemplate,
    private val popularityMetric: QuizPopularityMetric,
    transactionManager: PlatformTransactionManager,
) : FindQuizPort, QuizEventPort {

    private val transaction = TransactionTemplate(transactionManager)

    override suspend fun findById(id: String): Either<WorkflowError, Quiz?> = withContextIO {
        either {
            val entity = workflowBoundary { quizRepository.findById(id).orElse(null) } ?: return@either null
            entity.toRegisteredQuiz().bind()
        }
    }

    override suspend fun findByIds(ids: Set<String>): Either<WorkflowError, List<Quiz>> = withContextIO {
        either {
            if (ids.isEmpty()) return@either emptyList()
            workflowBoundary { quizRepository.findAllById(ids).toList() }.map { it.toRegisteredQuiz().bind() }
        }
    }

    /**
     * Search routing:
     * - when no explicit `sort` is given, `direction` is normalized to DESC first, so the default
     *   order (LIKED_AT for a liked search, relevance for a name search, CREATED_AT otherwise) is
     *   fixed on **both** paths; a liked search orders by LIKED_AT even with a name;
     * - a liked search without a caller, or LIKED_AT without a liked search, returns an empty page:
     *   the web layer already answers 401/400, and without a caller there is no `:likedBy` to bind;
     * - no name, no liked filter, no language ranking and `sort` in {null, NAME, CREATED_AT} keeps
     *   the historical Criteria path untouched;
     * - otherwise the unified native branch runs: full-text, liked predicate, language ranking
     *   and/or aggregate ordering.
     *
     * A name search is word-based and ranked (ts_rank), which neither the Criteria API nor a Sort
     * can express; POPULARITY/PLANT_COUNT are aggregates and the language rank is a computed key,
     * likewise out of reach. Both share the same
     * filter builder, so their authorization and filters cannot drift apart.
     */
    override suspend fun search(criteria: QuizSearchCriteria): Either<WorkflowError, PagedResult<Quiz>> =
        withContextIO {
            either {
                val effective = when {
                    criteria.liked && criteria.sort == null ->
                        criteria.copy(sort = QuizSortField.LIKED_AT, direction = SortDirection.DESC)
                    criteria.sort == null -> criteria.copy(direction = SortDirection.DESC)
                    else -> criteria
                }
                if ((effective.liked && effective.callerId == null) ||
                    (effective.sort == QuizSortField.LIKED_AT && !effective.liked)
                ) {
                    return@either PagedResult.of(emptyList<Quiz>(), effective.page, 0L)
                }

                if (effective.name != null ||
                    effective.liked ||
                    effective.languageRanking != null ||
                    effective.sort == QuizSortField.POPULARITY ||
                    effective.sort == QuizSortField.PLANT_COUNT
                ) {
                    return@either searchNative(effective).bind()
                }

                // taxonId lives in quiz_species; the Criteria API can't join, so resolve matching
                // quiz ids first. No match -> empty page without touching the main query.
                // ponytail: id-list pre-query then id IN(...); swap for one EXISTS subquery (raw SQL)
                // only if the matched-id set gets large.
                val taxonQuizIds: Set<String>? = effective.taxonId?.let { taxonId ->
                    workflowBoundary {
                        namedParameterJdbcTemplate.queryForList(
                            "SELECT quiz_id FROM quiz_species WHERE taxon_id = :taxonId",
                            mapOf("taxonId" to taxonId),
                            String::class.java,
                        ).filterNotNull().toSet()
                    }
                }
                if (effective.taxonId != null && taxonQuizIds!!.isEmpty()) {
                    return@either PagedResult.of(emptyList<Quiz>(), effective.page, 0L)
                }

                val query = Query.query(buildCriteria(effective, taxonQuizIds))
                val total = workflowBoundary { jdbcAggregateOperations.count(query, QuizEntity::class.java) }

                val sort = Sort
                    .by(springDirection(effective.direction), sortProperty(effective.sort))
                    .and(Sort.by(Sort.Direction.ASC, "id")) // stable secondary key across pages
                val entities = workflowBoundary {
                    jdbcAggregateOperations.findAll(
                        query.sort(sort).limit(effective.page.safeSize).offset(effective.page.offset),
                        QuizEntity::class.java,
                    ).toList()
                }

                val quizzes = entities.map { it.toRegisteredQuiz().bind() }
                PagedResult.of(quizzes, effective.page, total)
            }
        }

    /**
     * Unified native branch. [criteria] has already been normalized by [search].
     *
     * A name search is word-based: every alphanumeric token of the term must be present as a prefix
     * in the title, or in the username of the author (ids resolved beforehand on the profile
     * mirror through `UserProfileApi`); with no explicit sort the results are ranked by
     * relevance, title matches first. The tsquery is built
     * in SQL from [regexp_matches] over the sanitized term, so only plain alphanumeric tokens can
     * reach [to_tsquery] — punctuation and LIKE wildcards are inert by construction.
     *
     * Aggregate sorts (`POPULARITY`, `PLANT_COUNT`) left-join a one-row-per-quiz derived table and
     * order by `COALESCE(score, 0)`; a quiz with no game/species is never filtered out.
     */
    private suspend fun searchNative(criteria: QuizSearchCriteria): Either<WorkflowError, PagedResult<Quiz>> = either {
        val tsQuery = if (criteria.name == null) {
            null
        } else {
            workflowBoundary {
                namedParameterJdbcTemplate.queryForObject(
                    FullTextSearch.tsQuerySql("term"),
                    mapOf("term" to criteria.name),
                    String::class.java,
                )
            } ?: ""
        }
        // No usable word (%_!, punctuation, blank): documented empty page, nothing else runs.
        if (criteria.name != null && tsQuery!!.isEmpty()) {
            return@either PagedResult.of(emptyList<Quiz>(), criteria.page, 0L)
        }

        val filter = sqlFilter(criteria, tsQuery)
        val ranking = languageRank(criteria.languageRanking)
        val total = workflowBoundary {
            namedParameterJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM quiz q WHERE ${filter.where}",
                filter.params,
                Long::class.java,
            )
        } ?: 0L
        if (total == 0L) return@either PagedResult.of(emptyList<Quiz>(), criteria.page, 0L)

        val pageIds = workflowBoundary {
            namedParameterJdbcTemplate.queryForList(
                // One total order per sort, so pages stay stable at fixed data.
                "SELECT q.id FROM quiz q${metricJoin(criteria.sort)} WHERE ${filter.where} " +
                    "ORDER BY ${ranking.orderPrefix}${orderBy(criteria, tsQuery)} LIMIT :limit OFFSET :offset",
                filter.params + ranking.params +
                    mapOf("limit" to criteria.page.safeSize, "offset" to criteria.page.offset),
                String::class.java,
            ).filterNotNull()
        }
        if (pageIds.isEmpty()) return@either PagedResult.of(emptyList<Quiz>(), criteria.page, total)

        // Re-load through the aggregate machinery with the visibility guard re-applied (defence
        // in depth: the native WHERE already filters), then restore the ordered id order in memory.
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

    private data class SqlFilter(val where: String, val params: Map<String, Any>)

    /**
     * The single source of native SQL filters: type, visibility, author, dates, taxon and the
     * authorization group (mirrors [buildCriteria] + [authorizationCriteria]). Columns are qualified
     * with `q.` because aggregate sorts add a derived table joined as `m`. The full-text clause is
     * optional so the same builder serves plain aggregate sorts and FTS combined with a sort.
     */
    private fun sqlFilter(criteria: QuizSearchCriteria, tsQuery: String?): SqlFilter {
        val clauses = mutableListOf<String>()
        val params = mutableMapOf<String, Any>()
        if (tsQuery != null) {
            var fullText = "q.name_search @@ to_tsquery('simple', :tsQuery)"
            params["tsQuery"] = tsQuery
            // The OR is confined to this clause, which is ANDed with the filters and the
            // authorization group below, so that a matching author can never widen visibility.
            // Without a matching author the SQL stays the plain title search.
            if (criteria.authorIdsMatchingName.isNotEmpty()) {
                fullText = "($fullText OR q.author IN (:nameAuthors))"
                params["nameAuthors"] = criteria.authorIdsMatchingName
            }
            clauses += fullText
        }
        criteria.visibility?.let { clauses += "q.visibility = :visibility"; params["visibility"] = it }
        criteria.type?.let { clauses += "q.type = :type"; params["type"] = it.name }
        criteria.authorId?.let { clauses += "q.author = :authorId"; params["authorId"] = it }
        criteria.createdAfter?.let { clauses += "q.created_at >= :createdAfter"; params["createdAfter"] = it }
        criteria.createdBefore?.let { clauses += "q.created_at <= :createdBefore"; params["createdBefore"] = it }
        criteria.taxonId?.let {
            clauses += "q.id IN (SELECT quiz_id FROM quiz_species WHERE taxon_id = :taxonId)"
            params["taxonId"] = it
        }
        if (criteria.liked) {
            clauses += "EXISTS (SELECT 1 FROM quiz_like ql WHERE ql.quiz_id = q.id AND ql.user_id = :likedBy)"
            params["likedBy"] = checkNotNull(criteria.callerId) { "search() returns early for a liked search without caller" }
        }

        var authorization = "q.visibility = 'GLOBAL'"
        if (criteria.callerId != null) {
            authorization += " OR q.author = :callerAuthor"
            params["callerAuthor"] = criteria.callerId
            if (criteria.friendIds.isNotEmpty()) {
                authorization += " OR (q.visibility = 'FRIEND' AND q.author IN (:friendAuthors))"
                params["friendAuthors"] = criteria.friendIds
            }
        }
        clauses += "($authorization)"
        return SqlFilter(clauses.joinToString(" AND "), params)
    }

    private data class LanguageRank(val orderPrefix: String, val params: Map<String, Any>)

    /**
     * The language rank, placed ahead of the other sort keys: the requested languages, then
     * English, then every other quiz, a quiz without a language included. Without a requested
     * language the first branch is left out, because PostgreSQL refuses an empty `IN` list.
     */
    private fun languageRank(requested: List<String>?): LanguageRank = when {
        requested == null -> LanguageRank("", emptyMap())
        requested.isEmpty() ->
            LanguageRank("CASE WHEN q.language = '$ENGLISH' THEN 1 ELSE 2 END, ", emptyMap())
        else -> LanguageRank(
            "CASE WHEN q.language IN (:rankedLanguages) THEN 0 WHEN q.language = '$ENGLISH' THEN 1 ELSE 2 END, ",
            mapOf("rankedLanguages" to requested),
        )
    }

    /** Only aggregate sorts join a metric table; the join is one row per quiz_id, so COUNT stays exact. */
    private fun metricJoin(sort: QuizSortField?): String = when (sort) {
        QuizSortField.POPULARITY ->
            " LEFT JOIN (${popularityMetric.scoreSql()}) m ON m.quiz_id = q.id"
        QuizSortField.PLANT_COUNT ->
            " LEFT JOIN (SELECT quiz_id, COUNT(DISTINCT taxon_id) AS score FROM quiz_species " +
                "GROUP BY quiz_id) m ON m.quiz_id = q.id"
        // One row per quiz because of uq_quiz_like_user_quiz; `:likedBy` is bound by the liked filter,
        // which search() guarantees whenever LIKED_AT reaches this point.
        QuizSortField.LIKED_AT ->
            " LEFT JOIN (SELECT quiz_id, liked_at AS score FROM quiz_like WHERE user_id = :likedBy) m " +
                "ON m.quiz_id = q.id"
        else -> ""
    }

    /**
     * Total order: the requested key, then recency in the same direction, then id ascending.
     * Without a sort, the primary key is relevance for a name search. A search ranked by language
     * also reaches this branch without a sort or a name: its order is then recency alone.
     */
    private fun orderBy(criteria: QuizSearchCriteria, tsQuery: String?): String {
        val dir = sqlDirection(criteria.direction)
        val primary = when (criteria.sort) {
            null -> {
                if (tsQuery == null) return "q.created_at $dir, q.id ASC"
                val rank = "ts_rank(q.name_search, to_tsquery('simple', :tsQuery)) DESC"
                // Title matches sort first through an explicit boolean (false < true), because
                // author-only matches have rank 0 and would otherwise rely on an implicit ordering.
                if (criteria.authorIdsMatchingName.isEmpty()) rank
                else "(q.name_search @@ to_tsquery('simple', :tsQuery)) DESC, $rank"
            }
            QuizSortField.NAME -> "q.name $dir"
            QuizSortField.CREATED_AT -> "q.created_at $dir"
            QuizSortField.POPULARITY, QuizSortField.PLANT_COUNT -> "COALESCE(m.score, 0) $dir"
            QuizSortField.LIKED_AT -> "m.score $dir"
        }
        return "$primary, q.created_at $dir, q.id ASC"
    }

    private fun sqlDirection(direction: SortDirection): String =
        if (direction == SortDirection.DESC) "DESC" else "ASC"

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

    private fun sortProperty(field: QuizSortField?): String = when (field ?: QuizSortField.CREATED_AT) {
        QuizSortField.NAME -> "name"
        QuizSortField.CREATED_AT -> "createdAt"
        // Routing in search() sends these to the native branch; reaching here is a programming error.
        QuizSortField.POPULARITY, QuizSortField.PLANT_COUNT, QuizSortField.LIKED_AT ->
            error("$field is handled by the native branch")
    }

    private fun springDirection(direction: SortDirection): Sort.Direction =
        if (direction == SortDirection.DESC) Sort.Direction.DESC else Sort.Direction.ASC

    @Suppress("UNCHECKED_CAST")
    override suspend fun <T : QuizEvent> handle(event: T): Either<WorkflowError, T> = withContextIO {
        either {
            when (event) {
                is QuizCreatedEvent -> {
                    inTransaction {
                        // Assigned (non-generated) id: insert() explicitly rather than save().
                        jdbcAggregateOperations.insert(event.quizDto.toEntity())
                        namedParameterJdbcTemplate.update(
                            "INSERT INTO quiz_taxons_observations_enrichment_outbox (quiz_id, taxon_ids) VALUES (:id, :taxa)",
                            mapOf(
                                "id" to event.quizDto.id,
                                "taxa" to varcharArray(event.quizDto.species.map { it.taxonId }.distinct()),
                            ),
                        )
                    }
                    event
                }
                is QuizUpdatedEvent -> {
                    inTransaction { update(event) }
                    event
                }
                is QuizDeletedEvent -> {
                    inTransaction { delete(event.quizId) }
                    event
                }
                is QuizRetrievedEvent -> raise(ServerError("QuizRetrievedEvent is not a persistable event"))
                is QuizzesSearchedEvent -> raise(ServerError("QuizzesSearchedEvent is not a persistable event"))
                is QuizDetailRetrievedEvent -> raise(ServerError("QuizDetailRetrievedEvent is not a persistable event"))
                is QuizGamePhotosDrawnEvent -> raise(ServerError("QuizGamePhotosDrawnEvent is not a persistable event"))
            }
        }
    }

    /** A failure must leave [block] as an exception: a value returned from it commits. */
    context(raise: Raise<WorkflowError>)
    private suspend fun inTransaction(block: () -> Unit) {
        try {
            workflowBoundary { transaction.executeWithoutResult { block() } }
        } catch (missing: QuizMissing) {
            raise.raise(missing)
        } catch (failure: TransactionException) {
            raise.raise(ServerError(failure.message ?: "Quiz transaction failed"))
        }
    }

    private fun update(event: QuizUpdatedEvent) {
        val quizId = event.quizDto.id
        lockQuiz(quizId)
        jdbcAggregateOperations.update(event.quizDto.toEntity())
        if (event.speciesChanged) {
            namedParameterJdbcTemplate.update(
                "UPDATE quiz SET species_changed_at = clock_timestamp() WHERE id = :id",
                mapOf("id" to quizId),
            )
        }
        if (event.addedTaxonIds.isNotEmpty()) {
            namedParameterJdbcTemplate.update(
                """
                INSERT INTO quiz_taxons_observations_enrichment_outbox (quiz_id, taxon_ids, trigger_type, source_id)
                VALUES (:id, :taxa, :trigger, :source)
                """.trimIndent(),
                mapOf(
                    "id" to quizId,
                    "taxa" to varcharArray(event.addedTaxonIds),
                    "trigger" to QUIZ_EDITED_TRIGGER,
                    // The receiver ignores a pair (trigger, source) it has already accepted, so the
                    // quiz id alone would make it drop every edit after the first one.
                    "source" to "$quizId:${UUID.randomUUID()}",
                ),
            )
        }
    }

    /**
     * Likes and progressions hold the quiz id without a foreign key, so nothing cascades to them.
     * The recorded games hold it too and stay on purpose: they belong to the history of the players.
     */
    private fun delete(quizId: String) {
        lockQuiz(quizId)
        listOf(
            "DELETE FROM quiz_taxons_observations_enrichment_outbox WHERE quiz_id = :id",
            "DELETE FROM quiz_like WHERE quiz_id = :id",
            "DELETE FROM quiz_progression WHERE quiz_id = :id",
            "DELETE FROM quiz WHERE id = :id",
        ).forEach { namedParameterJdbcTemplate.update(it, mapOf("id" to quizId)) }
    }

    /**
     * Makes the edits and the deletion of one quiz run one after the other. Without the lock, an
     * edit that commits during a deletion could leave an enrichment request without its quiz.
     */
    private fun lockQuiz(quizId: String) {
        val found = namedParameterJdbcTemplate.queryForList(
            "SELECT id FROM quiz WHERE id = :id FOR UPDATE",
            mapOf("id" to quizId),
            String::class.java,
        )
        if (found.isEmpty()) throw QuizMissing(quizId)
    }

    private fun varcharArray(values: List<String>) = SqlArrayValue("varchar", *values.toTypedArray())

    private fun QuizEntity.toRegisteredQuiz(): Either<WorkflowError, Quiz> =
        either<ValidationErrors, Quiz> {
            val quizId = QuizId.of(id)
            val quizName = name.toNonEmptyString()
            // Rows are read without an order, and an edit can write new rows into the space freed by
            // the old ones. The generated ids follow the order in which the author gave the species.
            val quizSpecies = species.sortedBy { it.id }.map { record ->
                QuizSpecies.of(record.taxonId, record.observations.map { it.observationId })
            }
            val quizLanguage = language?.let { QuizLanguage.of(it) }
            when (QuizType.valueOf(type)) {
                QuizType.USER_REGISTERED -> UserRegisteredQuiz.of(
                    id = quizId,
                    name = quizName,
                    visibility = QuizVisibility.valueOf(visibility),
                    author = UserId.of(requireNotNull(author) { "USER_REGISTERED quiz $id has no author" }),
                    species = quizSpecies,
                    createdAt = createdAt,
                    updatedAt = updatedAt,
                    language = quizLanguage,
                    speciesChangedAt = speciesChangedAt,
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
                        language = quizLanguage,
                        speciesChangedAt = speciesChangedAt,
                    )
                }
                QuizType.SYSTEM_GENERATED -> SystemGeneratedQuiz.of(
                    id = quizId,
                    name = quizName,
                    assignedTo = UserId.of(requireNotNull(assignedTo) { "SYSTEM_GENERATED quiz $id has no assignedTo" }),
                    species = quizSpecies,
                    createdAt = createdAt,
                    updatedAt = updatedAt,
                    language = quizLanguage,
                    speciesChangedAt = speciesChangedAt,
                )
            }
        }.mapLeft { WorkflowValidationError(it) }

    private companion object {
        const val ENGLISH = "eng"
    }

    private fun QuizDtoOut.toEntity(): QuizEntity = QuizEntity(
        id = id,
        name = name,
        type = type.name,
        visibility = visibility,
        author = author,
        assignedTo = assignedTo,
        createdAt = createdAt,
        updatedAt = updatedAt,
        language = language,
        species = species.map { s ->
            QuizSpeciesRecord(
                taxonId = s.taxonId,
                observations = s.observationIds.map { QuizSpeciesObservationRecord(it) }.toSet(),
            )
        }.toSet(),
    )
}
