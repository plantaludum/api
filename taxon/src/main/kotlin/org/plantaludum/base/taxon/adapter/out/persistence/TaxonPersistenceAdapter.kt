package org.plantaludum.base.taxon.adapter.out.persistence

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.taxon.application.port.`in`.TaxaRetrievedEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxonDtoIn
import org.plantaludum.base.taxon.application.port.`in`.TaxonEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxonRegisteredEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxonRetrievedEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxonVernacularNameEnrichedEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxonVernacularNameRefreshedEvent
import org.plantaludum.base.taxon.application.port.out.FindTaxonPort
import org.plantaludum.base.taxon.application.port.out.TaxonSearchCriteria
import org.plantaludum.base.taxon.application.port.out.TaxonEventPort
import org.plantaludum.base.taxon.domain.GbifReference
import org.plantaludum.base.taxon.domain.Lineage
import org.plantaludum.base.taxon.domain.RegisteredTaxon
import org.plantaludum.base.taxon.domain.ScientificName
import org.plantaludum.base.taxon.domain.Taxon
import org.plantaludum.base.taxon.domain.TaxonRank
import org.plantaludum.base.taxon.domain.TaxonRef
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

    override suspend fun findById(id: Long): Either<WorkflowError, Taxon?> = withContextIO {
        either {
            val entity = workflowBoundary { taxonRepository.findById(id).orElse(null) } ?: return@either null
            entity.toRegisteredTaxon().bind()
        }
    }

    override suspend fun findByIds(ids: List<Long>): Either<WorkflowError, List<Taxon>> = withContextIO {
        either {
            if (ids.isEmpty()) return@either emptyList()
            val entities = workflowBoundary { taxonRepository.findAllById(ids) }
            entities.map { it.toRegisteredTaxon().bind() }
        }
    }

    override suspend fun search(criteria: TaxonSearchCriteria): Either<WorkflowError, PagedResult<Taxon>> = withContextIO {
        either {
            val params = mutableMapOf<String, Any>("term" to criteria.term.value.escapeLikeWildcards())
            // NOT IN () is invalid SQL, so the clause is only added when there is something to exclude.
            val exclusion = if (criteria.excludedIds.isEmpty()) "" else {
                params["excluded"] = criteria.excludedIds.toList()
                " AND t.id NOT IN (:excluded)"
            }
            val where = SEARCH_WHERE + exclusion
            val total = workflowBoundary {
                jdbcClient.sql("SELECT count(*) FROM taxon t $where").params(params).query(Long::class.javaObjectType).single()
            }
            val ids = workflowBoundary {
                jdbcClient.sql("SELECT t.id FROM taxon t $where ORDER BY lower(t.scientific_name_canonical), t.id LIMIT :size OFFSET :offset")
                    .params(params + mapOf("size" to criteria.page.safeSize, "offset" to criteria.page.offset))
                    .query(Long::class.javaObjectType)
                    .list()
                    .filterNotNull()
            }
            // The SQL only selects and orders the ids: the aggregate (ancestors, vernacular names) is
            // loaded by the repository, which does not keep the order, so the page is reordered here.
            val entities = if (ids.isEmpty()) emptyMap() else workflowBoundary { taxonRepository.findAllById(ids) }.associateBy { it.id }
            val taxa = ids.mapNotNull(entities::get).map { it.toRegisteredTaxon().bind() }
            PagedResult.of(taxa, criteria.page, total)
        }
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun <T : TaxonEvent> handle(event: T): Either<WorkflowError, T> = withContextIO {
        either {
            when (event) {
                is TaxonRegisteredEvent -> {
                    // Natural key (= gbif usage key), not DB-generated: use insert() explicitly.
                    // save() decides insert vs. update by whether the id looks "new", which is
                    // ambiguous once the id is assigned up front instead of auto-incremented.
                    val saved = workflowBoundary { jdbcAggregateOperations.insert(event.taxonDto.toEntity(id = event.taxonId)) }
                    TaxonRegisteredEvent(taxonId = saved.id!!, taxonDto = event.taxonDto) as T
                }
                is TaxonRetrievedEvent -> raise(ServerError("TaxonRetrievedEvent is not a persistable event"))
                is TaxaRetrievedEvent -> raise(ServerError("TaxaRetrievedEvent is not a persistable event"))
                is TaxonVernacularNameRefreshedEvent -> raise(ServerError("TaxonVernacularNameRefreshedEvent is not a persistable event"))
                is TaxonVernacularNameEnrichedEvent -> {
                    val entity = workflowBoundary { taxonRepository.findById(event.taxonId).orElse(null) }
                        ?: raise(ServerError("Taxon ${event.taxonId} not found for vernacular enrichment"))
                    // Never overwrite an existing French name (editorial names included).
                    if (entity.vernacularNames.any { it.language == VernacularName.FRENCH }) {
                        return@either event as T
                    }
                    val updated = entity.copy(
                        vernacularNames = entity.vernacularNames +
                            TaxonVernacularNameRecord(
                                language = VernacularName.FRENCH,
                                name = event.vernacularName,
                                preferred = true,
                            )
                    )
                    workflowBoundary { jdbcAggregateOperations.update(updated) }
                    event as T
                }
            }
        }
    }

    private fun TaxonEntity.toRegisteredTaxon(): Either<WorkflowError, Taxon> =
        either<ValidationErrors, Taxon> {
            val scientificName = ScientificName.of(scientificNameFull, scientificNameCanonical, scientificNameAuthorship)
            val lineage = Lineage.of(ancestors.map { TaxonRef.of(it.key, it.name, TaxonRank.valueOf(it.rank)) })
            val gbifReference = GbifReference.of(id!!, gbifNubKey, gbifParentKey, gbifAcceptedKey)
            // `Set` iteration order is not part of the contract: sort by language so the domain
            // list (and therefore the exposed name) is identical on every read and environment.
            val names = vernacularNames.sortedBy { it.language }
                .map { VernacularName.of(it.name, it.language, it.preferred) }
            RegisteredTaxon.of(id, scientificName, lineage, gbifReference, names)
        }.mapLeft { WorkflowValidationError(it) }

    private fun TaxonDtoIn.toEntity(id: Long): TaxonEntity = TaxonEntity(
        id = id,
        scientificNameFull = scientificName.full,
        scientificNameCanonical = scientificName.canonical,
        scientificNameAuthorship = scientificName.authorship,
        gbifNubKey = gbifReference.nubKey,
        gbifParentKey = gbifReference.parentKey,
        gbifAcceptedKey = gbifReference.acceptedKey,
        ancestors = lineage.map { TaxonAncestorRecord(it.key, it.name, it.rank) }.toSet(),
        // The DTO carries at most one vernacular name, and EXP-01 stores exactly that one: the
        // single French name exposed to clients. Entering it means it is the taxon's chosen name,
        // hence `preferred = true` (GBIF's own flag is resolved upstream, in the ACL, and cannot
        // survive the single-name DTO).
        vernacularNames = vernacularName?.let {
            setOf(TaxonVernacularNameRecord(language = VernacularName.FRENCH, name = it, preferred = true))
        } ?: emptySet(),
    )
}

/**
 * Canonical name OR any French name, case- and accent-insensitive, as a substring. Every French
 * row matches, not only the preferred one, because the exposed name falls back to a non-preferred
 * French name (`preferredFrench()`). The term goes through the same normalization as the columns.
 * `plantaludum_unaccent` is declared by the quiz and user changelogs; the server applies both.
 */
private const val SEARCH_WHERE = """
WHERE (plantaludum_unaccent(lower(t.scientific_name_canonical)) LIKE '%' || plantaludum_unaccent(lower(:term)) || '%' ESCAPE '\'
    OR EXISTS (SELECT 1 FROM taxon_vernacular_name v
               WHERE v.taxon_id = t.id
                 AND v.language = '${VernacularName.FRENCH}'
                 AND plantaludum_unaccent(lower(v.name)) LIKE '%' || plantaludum_unaccent(lower(:term)) || '%' ESCAPE '\'))"""

/** Makes `%`, `_` and the escape character itself match literally in a LIKE pattern. */
private fun String.escapeLikeWildcards(): String =
    replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
