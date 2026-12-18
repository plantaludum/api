package org.plantaludum.base.taxon.adapter.out.persistence

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.base.taxon.application.port.`in`.ObservationTaxaResolvedEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxaByCanonicalNameRetrievedEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxaRetrievedEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxonDtoIn
import org.plantaludum.base.taxon.application.port.`in`.TaxonEvent
import org.plantaludum.base.taxon.application.port.`in`.EnsureColSubspeciesCommand
import org.plantaludum.base.taxon.application.port.`in`.TaxonRegisteredEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxonRetrievedEvent
import org.plantaludum.base.taxon.application.port.out.FindTaxonPort
import org.plantaludum.base.taxon.application.port.out.TaxonEventPort
import org.plantaludum.base.taxon.application.port.out.TaxonSearchCriteria
import org.plantaludum.base.taxon.domain.Classification
import org.plantaludum.base.taxon.domain.Rank
import org.plantaludum.base.taxon.domain.RegisteredTaxon
import org.plantaludum.base.taxon.domain.ScientificName
import org.plantaludum.base.taxon.domain.Taxon
import org.plantaludum.base.taxon.domain.TaxonSearchTerm
import org.plantaludum.base.taxon.domain.VernacularName
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.ext.workflowBoundary
import org.plantaludum.common.persistence.FullTextSearch
import org.plantaludum.common.types.LanguagePreference
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import org.plantaludum.common.workflow.WorkflowValidationError
import org.springframework.data.jdbc.core.JdbcAggregateOperations
import org.springframework.jdbc.core.simple.JdbcClient

internal class TaxonPersistenceAdapter(
    private val taxonRepository: TaxonRepository,
    private val jdbcAggregateOperations: JdbcAggregateOperations,
    private val jdbcClient: JdbcClient,
) : FindTaxonPort, TaxonEventPort {

    override suspend fun ensureColSubspecies(command: EnsureColSubspeciesCommand): Either<WorkflowError, Boolean> = withContextIO {
        either {
            workflowBoundary {
                val args = mapOf("id" to command.taxonId, "species" to command.speciesId,
                    "canonical" to command.scientificName, "full" to listOfNotNull(command.scientificName, command.authorship).joinToString(" "))
                jdbcClient.sql(
                    """
                    INSERT INTO taxon (id, scientific_name_full, scientific_name_canonical, rank, status, parent_id,
                      kingdom, phylum, clazz, "order", family, genus)
                    SELECT :id, :full, :canonical, 'subspecies', 'accepted', p.id,
                      p.kingdom, p.phylum, p.clazz, p."order", p.family, p.genus
                    FROM taxon p WHERE p.id = :species AND p.rank = 'species' AND p.id <> :id
                    ON CONFLICT (id) DO NOTHING
                    """.trimIndent(),
                ).params(args).update()
                jdbcClient.sql("SELECT EXISTS (SELECT FROM taxon WHERE id = :id AND parent_id = :species AND rank = 'subspecies')")
                    .params(args).query(Boolean::class.javaObjectType).single()
            }
        }
    }

    override suspend fun findById(id: TaxonId, language: LanguagePreference): Either<WorkflowError, Taxon?> = withContextIO {
        either {
            val entity = workflowBoundary { taxonRepository.findById(id.value).orElse(null) } ?: return@either null
            val names = namesIn(listOf(entity.id), language).bind()
            entity.toRegisteredTaxon(names[entity.id].orEmpty()).bind()
        }
    }

    override suspend fun findByIds(ids: List<TaxonId>, language: LanguagePreference): Either<WorkflowError, List<Taxon>> = withContextIO {
        either { load(ids.map { it.value }, language).bind() }
    }

    override suspend fun search(criteria: TaxonSearchCriteria): Either<WorkflowError, PagedResult<Taxon>> = withContextIO {
        either {
            val term = workflowBoundary { fold(criteria.term) }
            if (term.tokens.isEmpty()) return@either PagedResult.of(emptyList<Taxon>(), criteria.page, 0L)
            val params = mutableMapOf<String, Any>("size" to criteria.page.safeSize, "offset" to criteria.page.offset)
            // NOT IN () is invalid SQL, so the clause is only added when there is something to exclude.
            val exclusion = if (criteria.excludedIds.isEmpty()) "" else {
                params["excluded"] = criteria.excludedIds.map { it.value }
                "WHERE b.id NOT IN (:excluded)"
            }
            val matching = searchMatching(term, criteria.language)
            val page = workflowBoundary {
                jdbcClient.sql(
                    "$matching SELECT b.id, count(*) OVER () AS total FROM best b JOIN taxon t ON t.id = b.id $exclusion " +
                        "ORDER BY b.tier, b.len, lower(t.scientific_name_canonical), b.id LIMIT :size OFFSET :offset"
                )
                    .params(params)
                    .query { rs, _ -> rs.getString("id") to rs.getLong("total") }
                    .list()
            }
            val ids = page.map { it.first }
            // A page past the end has no row to carry the total, so it is counted on its own.
            val total = page.firstOrNull()?.second ?: if (criteria.page.offset == 0L) 0L else workflowBoundary {
                jdbcClient.sql("$matching SELECT count(*) FROM best b $exclusion")
                    .params(params - "size" - "offset")
                    .query(Long::class.javaObjectType)
                    .single()
            }
            PagedResult.of(load(ids, criteria.language).bind(), criteria.page, total)
        }
    }

    /**
     * Folds the term in PostgreSQL, with the functions that built the searched columns, so that
     * both sides agree on accents and word boundaries.
     */
    private fun fold(term: TaxonSearchTerm): FoldedTerm =
        jdbcClient.sql(
            "SELECT (${FullTextSearch.tokensSql()}) AS tokens, " +
                "plantaludum_unaccent(lower(regexp_replace(:term, '\\s+', ' ', 'g'))) AS whole"
        )
            .param("term", term.value)
            .query { rs, _ ->
                val tokens = (rs.getArray("tokens").array as Array<*>).map { it as String }
                FoldedTerm(rs.getString("whole"), tokens)
            }
            .single()

    override suspend fun findSpeciesByCanonicalNames(names: Collection<String>): Either<WorkflowError, List<Taxon>> = withContextIO {
        either {
            if (names.isEmpty()) return@either emptyList()
            val ids = workflowBoundary {
                jdbcClient.sql(
                    """
                    SELECT id FROM taxon
                    WHERE rank = '${Rank.SPECIES}' AND status = '${Taxon.ACCEPTED}' AND scientific_name_canonical IN (:names)
                    ORDER BY id
                    """.trimIndent()
                ).param("names", names.distinct()).query(String::class.java).list().filterNotNull()
            }
            load(ids, LanguagePreference.DEFAULT).bind()
        }
    }

    override suspend fun resolveSpecies(ids: Collection<TaxonId>): Either<WorkflowError, Map<TaxonId, TaxonId?>> = withContextIO {
        either {
            if (ids.isEmpty()) return@either emptyMap()
            val rows = workflowBoundary {
                jdbcClient.sql(RESOLVE_SPECIES)
                    .param("ids", ids.map { it.value }.distinct())
                    .query { rs, _ -> rs.getString("start_id") to rs.getString("species_id") }
                    .list()
            }
            either<ValidationErrors, Map<TaxonId, TaxonId?>> {
                rows.associate { (start, species) -> TaxonId.of(start) to species?.let { TaxonId.of(it) } }
            }.mapLeft { WorkflowValidationError(it) }.bind()
        }
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun <T : TaxonEvent> handle(event: T): Either<WorkflowError, T> = withContextIO {
        either {
            when (event) {
                is TaxonRegisteredEvent -> {
                    // The id is assigned by the referential, so insert() is explicit: save() would
                    // take an entity with an id for an existing row and issue an UPDATE.
                    workflowBoundary { jdbcAggregateOperations.insert(event.taxonDto.toEntity()) }
                    event.taxonDto.vernacularName?.let { name -> insertPreferredFrenchName(event.taxonId, name) }
                    event as T
                }
                is TaxonRetrievedEvent -> raise(ServerError("TaxonRetrievedEvent is not a persistable event"))
                is TaxaRetrievedEvent -> raise(ServerError("TaxaRetrievedEvent is not a persistable event"))
                is TaxaByCanonicalNameRetrievedEvent -> raise(ServerError("TaxaByCanonicalNameRetrievedEvent is not a persistable event"))
                is ObservationTaxaResolvedEvent -> raise(ServerError("ObservationTaxaResolvedEvent is not a persistable event"))
            }
        }
    }

    /** Taxa of [ids] in the order of [ids]; unknown ids are skipped. */
    private suspend fun load(ids: List<String>, language: LanguagePreference): Either<WorkflowError, List<Taxon>> = either {
        if (ids.isEmpty()) return@either emptyList()
        // The repository does not keep the order of the ids, so the result is reordered here.
        val entities = workflowBoundary { taxonRepository.findAllById(ids) }.associateBy { it.id }
        val names = namesIn(entities.keys, language).bind()
        ids.distinct().mapNotNull(entities::get).map { it.toRegisteredTaxon(names[it.id].orEmpty()).bind() }
    }

    /**
     * The names of [taxonIds] in the languages of [language]. No other language is read because a
     * taxon can have names in hundreds of them.
     */
    private suspend fun namesIn(
        taxonIds: Collection<String>,
        language: LanguagePreference,
    ): Either<WorkflowError, Map<String, List<VernacularName>>> = either {
        if (taxonIds.isEmpty()) return@either emptyMap()
        val rows = workflowBoundary {
            jdbcClient.sql(
                """
                SELECT taxon_id, language, name, preferred FROM taxon_vernacular_name
                WHERE language IN (:languages) AND taxon_id IN (:ids)
                ORDER BY taxon_id, language, preferred DESC, name
                """.trimIndent()
            ).param("languages", language.languages).param("ids", taxonIds.toList()).query { rs, _ ->
                rs.getString("taxon_id") to
                    NameRow(rs.getString("language"), rs.getString("name"), rs.getBoolean("preferred"))
            }.list()
        }
        either<ValidationErrors, Map<String, List<VernacularName>>> {
            rows.groupBy({ it.first }) { (_, row) -> VernacularName.of(row.name, row.language, row.preferred) }
        }.mapLeft { WorkflowValidationError(it) }.bind()
    }

    private data class NameRow(val language: String, val name: String, val preferred: Boolean)

    private fun insertPreferredFrenchName(taxonId: String, name: String) {
        jdbcClient.sql(
            "INSERT INTO taxon_vernacular_name (taxon_id, language, name, preferred) VALUES (:taxonId, :language, :name, true)"
        )
            .param("taxonId", taxonId)
            .param("language", VernacularName.FRENCH)
            .param("name", name)
            .update()
    }

    private fun TaxonEntity.toRegisteredTaxon(names: List<VernacularName>): Either<WorkflowError, Taxon> =
        either<ValidationErrors, Taxon> {
            RegisteredTaxon.of(
                id = TaxonId.of(id),
                scientificName = ScientificName.of(scientificNameFull, scientificNameCanonical, scientificNameAuthorship),
                rank = Rank.of(rank),
                classification = Classification(kingdom, phylum, clazz, order, family, genus),
                parentId = parentId?.let { TaxonId.of(it) },
                status = status,
                vernacularNames = names,
            )
        }.mapLeft { WorkflowValidationError(it) }

    private fun TaxonDtoIn.toEntity(): TaxonEntity = TaxonEntity(
        id = id,
        scientificNameFull = scientificName.full,
        scientificNameCanonical = scientificName.canonical,
        scientificNameAuthorship = scientificName.authorship,
        rank = rank,
        status = Taxon.ACCEPTED,
        parentId = parentId,
        kingdom = classification?.kingdom,
        phylum = classification?.phylum,
        clazz = classification?.clazz,
        order = classification?.order,
        family = classification?.family,
        genus = classification?.genus,
    )
}

/** A search term folded like the searched columns: the whole term and its words. */
internal data class FoldedTerm(val whole: String, val tokens: List<String>)

/** pg_trgm extracts no trigram from a shorter word, so its fragment pattern cannot use an index. */
private const val MIN_FRAGMENT_LENGTH = 3

/**
 * The species that match the term by their canonical name or by a vernacular name in one of the
 * languages of [language], as a `best (id, tier, len)` CTE with the best rank of each species and
 * the length of the name that gave it. Ranks: the name is the term (0), starts with it (1), has a
 * word starting with each word of the term (2), or only holds each word as a fragment (3).
 *
 * A name matches when it holds every word of the term as a fragment, or, when no word is long
 * enough for that, has a word starting with each of them. The fragment predicate alone is enough in
 * the first case because a word prefix is also a fragment, so one index serves each name source.
 * The two sources are matched separately and united, because an `OR` across the two tables prevents
 * both indexes. Only `rank = 'species'` is kept: the referential also holds genera, families and
 * unranked groups that a quiz cannot use.
 *
 * The term and the languages are written as SQL literals on purpose. With bind parameters, a
 * prepared statement soon runs on a generic plan, which reads a whole index for a short term
 * instead of choosing from its selectivity, and takes seconds on the full referential.
 */
// Internal so that the tests can check the execution plan of the query the adapter runs.
internal fun searchMatching(term: FoldedTerm, language: LanguagePreference): String {
    val tsQuery = "to_tsquery('${FullTextSearch.CONFIG}', ${term.tokens.joinToString(" & ") { "$it:*" }.toSqlLiteral()})"
    val prefix = "${term.whole.escapeLikeWildcards()}%".toSqlLiteral()
    val byFragment = term.tokens.any { it.codePointCount(0, it.length) >= MIN_FRAGMENT_LENGTH }

    fun matches(alias: String): String =
        if (byFragment) {
            term.tokens.joinToString(" AND ") { "$alias.search_name LIKE ${"%${it.escapeLikeWildcards()}%".toSqlLiteral()} ESCAPE '\\'" }
        } else {
            "$alias.search_vector @@ $tsQuery"
        }

    fun tier(alias: String): String =
        "CASE WHEN $alias.search_name = ${term.whole.toSqlLiteral()} THEN 0 " +
            "WHEN $alias.search_name LIKE $prefix ESCAPE '\\' THEN 1 " +
            "WHEN $alias.search_vector @@ $tsQuery THEN 2 ELSE 3 END"

    val languages = language.languages.joinToString(", ") { it.toSqlLiteral() }
    return """
WITH names AS (
    SELECT t.id, ${tier("t")} AS tier, length(t.search_name) AS len
    FROM taxon t
    WHERE t.rank = '${Rank.SPECIES}' AND ${matches("t")}
    UNION ALL
    SELECT v.taxon_id, ${tier("v")}, length(v.search_name)
    FROM taxon_vernacular_name v JOIN taxon t ON t.id = v.taxon_id AND t.rank = '${Rank.SPECIES}'
    WHERE v.language IN ($languages) AND ${matches("v")}
), best AS (
    SELECT DISTINCT ON (id) id, tier, len FROM names ORDER BY id, tier, len
)"""
}

/** A standard SQL string literal (standard_conforming_strings is on: only quotes are doubled). */
private fun String.toSqlLiteral(): String = "'" + replace("'", "''") + "'"

/**
 * Walks up `parent_id` from each requested taxon and stops at the first taxon of rank species.
 * The depth bound only protects against a cycle in the data; the referential has no chain that
 * long.
 */
private val RESOLVE_SPECIES = """
WITH RECURSIVE walk (start_id, id, rank, parent_id, depth) AS (
    SELECT t.id, t.id, t.rank, t.parent_id, 0 FROM taxon t WHERE t.id IN (:ids)
    UNION ALL
    SELECT w.start_id, p.id, p.rank, p.parent_id, w.depth + 1
    FROM walk w JOIN taxon p ON p.id = w.parent_id
    WHERE w.rank <> '${Rank.SPECIES}' AND w.depth < 64
)
SELECT start_id, max(id) FILTER (WHERE rank = '${Rank.SPECIES}') AS species_id
FROM walk
GROUP BY start_id
""".trimIndent()

/** Makes `%`, `_` and the escape character itself match literally in a LIKE pattern. */
private fun String.escapeLikeWildcards(): String =
    replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
