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

    override suspend fun findById(id: TaxonId): Either<WorkflowError, Taxon?> = withContextIO {
        either {
            val entity = workflowBoundary { taxonRepository.findById(id.value).orElse(null) } ?: return@either null
            val names = frenchNames(listOf(entity.id)).bind()
            entity.toRegisteredTaxon(names[entity.id].orEmpty()).bind()
        }
    }

    override suspend fun findByIds(ids: List<TaxonId>): Either<WorkflowError, List<Taxon>> = withContextIO {
        either { load(ids.map { it.value }).bind() }
    }

    override suspend fun search(criteria: TaxonSearchCriteria): Either<WorkflowError, PagedResult<Taxon>> = withContextIO {
        either {
            val params = mutableMapOf<String, Any>("term" to criteria.term.value.escapeLikeWildcards())
            // NOT IN () is invalid SQL, so the clause is only added when there is something to exclude.
            val exclusion = if (criteria.excludedIds.isEmpty()) "" else {
                params["excluded"] = criteria.excludedIds.map { it.value }
                " AND t.id NOT IN (:excluded)"
            }
            val where = SEARCH_WHERE + exclusion
            val total = workflowBoundary {
                jdbcClient.sql("SELECT count(*) FROM taxon t $where").params(params).query(Long::class.javaObjectType).single()
            }
            val ids = workflowBoundary {
                jdbcClient.sql("SELECT t.id FROM taxon t $where ORDER BY lower(t.scientific_name_canonical), t.id LIMIT :size OFFSET :offset")
                    .params(params + mapOf("size" to criteria.page.safeSize, "offset" to criteria.page.offset))
                    .query(String::class.java)
                    .list()
                    .filterNotNull()
            }
            PagedResult.of(load(ids).bind(), criteria.page, total)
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
            load(ids).bind()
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
    private suspend fun load(ids: List<String>): Either<WorkflowError, List<Taxon>> = either {
        if (ids.isEmpty()) return@either emptyList()
        // The repository does not keep the order of the ids, so the result is reordered here.
        val entities = workflowBoundary { taxonRepository.findAllById(ids) }.associateBy { it.id }
        val names = frenchNames(entities.keys).bind()
        ids.distinct().mapNotNull(entities::get).map { it.toRegisteredTaxon(names[it.id].orEmpty()).bind() }
    }

    /**
     * The French names of [taxonIds], preferred first. Only French is read because the API exposes
     * no other language, and a taxon can have names in hundreds of them.
     */
    private suspend fun frenchNames(taxonIds: Collection<String>): Either<WorkflowError, Map<String, List<VernacularName>>> = either {
        if (taxonIds.isEmpty()) return@either emptyMap()
        val rows = workflowBoundary {
            jdbcClient.sql(
                """
                SELECT taxon_id, name, preferred FROM taxon_vernacular_name
                WHERE language = '${VernacularName.FRENCH}' AND taxon_id IN (:ids)
                ORDER BY taxon_id, preferred DESC, name
                """.trimIndent()
            ).param("ids", taxonIds.toList()).query { rs, _ ->
                Triple(rs.getString("taxon_id"), rs.getString("name"), rs.getBoolean("preferred"))
            }.list()
        }
        either<ValidationErrors, Map<String, List<VernacularName>>> {
            rows.groupBy({ it.first }) { (_, name, preferred) -> VernacularName.of(name, VernacularName.FRENCH, preferred) }
        }.mapLeft { WorkflowValidationError(it) }.bind()
    }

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
 * Canonical name OR any French name, case- and accent-insensitive, as a substring. Every French
 * row matches, not only the preferred one, because the exposed name falls back to a non-preferred
 * French name (`preferredFrench()`). The term goes through the same normalization as the columns.
 */
private const val SEARCH_WHERE = """
WHERE (plantaludum_unaccent(lower(t.scientific_name_canonical)) LIKE '%' || plantaludum_unaccent(lower(:term)) || '%' ESCAPE '\'
    OR EXISTS (SELECT 1 FROM taxon_vernacular_name v
               WHERE v.taxon_id = t.id
                 AND v.language = '${VernacularName.FRENCH}'
                 AND plantaludum_unaccent(lower(v.name)) LIKE '%' || plantaludum_unaccent(lower(:term)) || '%' ESCAPE '\'))"""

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
