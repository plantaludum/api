package org.plantaludum.base.taxon.adapter.out.persistence

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.base.taxon.application.port.`in`.ObservationTaxaResolvedEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxaByCanonicalNameRetrievedEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxaRetrievedEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxonDtoIn
import org.plantaludum.base.taxon.application.port.`in`.TaxonEvent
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
import org.plantaludum.base.taxon.domain.VernacularName
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.ext.workflowBoundary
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
            val pattern = workflowBoundary {
                jdbcClient.sql("SELECT '%' || plantaludum_unaccent(lower(:term)) || '%'")
                    .param("term", criteria.term.value.escapeLikeWildcards())
                    .query(String::class.java)
                    .single()
            }
            val params = mutableMapOf<String, Any>("size" to criteria.page.safeSize, "offset" to criteria.page.offset)
            // NOT IN () is invalid SQL, so the clause is only added when there is something to exclude.
            val exclusion = if (criteria.excludedIds.isEmpty()) "" else {
                params["excluded"] = criteria.excludedIds.map { it.value }
                "WHERE id NOT IN (:excluded)"
            }
            val matching = searchMatching(pattern.toSqlLiteral())
            val page = workflowBoundary {
                jdbcClient.sql("$matching SELECT id, count(*) OVER () AS total FROM matching $exclusion ORDER BY canonical_key, id LIMIT :size OFFSET :offset")
                    .params(params)
                    .query { rs, _ -> rs.getString("id") to rs.getLong("total") }
                    .list()
            }
            val ids = page.map { it.first }
            // A page past the end has no row to carry the total, so it is counted on its own.
            val total = page.firstOrNull()?.second ?: if (criteria.page.offset == 0L) 0L else workflowBoundary {
                jdbcClient.sql("$matching SELECT count(*) FROM matching $exclusion")
                    .params(params - "size" - "offset")
                    .query(Long::class.javaObjectType)
                    .single()
            }
            PagedResult.of(load(ids, criteria.language).bind(), criteria.page, total)
        }
    }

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

/**
 * The species whose canonical name or any French name contains the term, case- and
 * accent-insensitive, as a `matching (id, canonical_key)` CTE. The two name sources are matched
 * separately on their precomputed `search_name` (each served by its trigram index) and united,
 * because an `OR` across the two tables prevents both indexes. Every French row matches, not only
 * the preferred one, because the exposed name falls back to a non-preferred French name. Only
 * `rank = 'species'` is kept: the referential also holds genera, families and unranked groups
 * that a quiz cannot use.
 *
 * [sqlPattern] is the already folded and escaped LIKE pattern, written as a SQL literal on
 * purpose. With a bind parameter, a prepared statement soon runs on a generic plan, which reads
 * the whole trigram index for a 2-character term (no trigram to look up) instead of a sequential
 * scan, and takes seconds instead of tens of milliseconds on the full referential.
 */
private fun searchMatching(sqlPattern: String): String = """
WITH matching AS (
    SELECT t.id, lower(t.scientific_name_canonical) AS canonical_key
    FROM taxon t
    WHERE t.rank = '${Rank.SPECIES}' AND t.search_name LIKE $sqlPattern ESCAPE '\'
    UNION
    SELECT t.id, lower(t.scientific_name_canonical)
    FROM taxon_vernacular_name v JOIN taxon t ON t.id = v.taxon_id
    WHERE v.language = '${VernacularName.FRENCH}' AND v.search_name LIKE $sqlPattern ESCAPE '\' AND t.rank = '${Rank.SPECIES}'
)"""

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
