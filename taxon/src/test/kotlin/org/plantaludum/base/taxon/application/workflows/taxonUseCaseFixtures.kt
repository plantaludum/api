package org.plantaludum.base.taxon.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.base.taxon.application.port.out.FindTaxonPort
import org.plantaludum.base.taxon.application.port.out.TaxonSearchCriteria
import org.plantaludum.base.taxon.domain.Classification
import org.plantaludum.base.taxon.domain.Rank
import org.plantaludum.base.taxon.domain.RegisteredTaxon
import org.plantaludum.base.taxon.domain.ScientificName
import org.plantaludum.base.taxon.domain.Taxon
import org.plantaludum.base.taxon.domain.VernacularName
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.types.LanguagePreference
import org.plantaludum.common.workflow.WorkflowError

/** A taxon of rank species with the given id, for workflow tests. */
internal fun aTaxon(
  id: String,
  canonical: String = "Papaver rhoeas",
  vernacularNames: List<VernacularName> = emptyList(),
  rank: String = "species",
  parentId: String? = null,
): Taxon = either {
  RegisteredTaxon.of(
    id = TaxonId.of(id),
    scientificName = ScientificName.of("$canonical L.", canonical, "L."),
    rank = Rank.of(rank),
    classification = Classification(kingdom = "Plantae", family = "Papaveraceae", genus = "Papaver"),
    parentId = parentId?.let { TaxonId.of(it) },
    vernacularNames = vernacularNames,
  )
}.getOrNull()!!

internal fun frenchName(name: String, preferred: Boolean = false): VernacularName =
  either { VernacularName.of(name, VernacularName.FRENCH, preferred) }.getOrNull()!!

internal class FakeFindTaxonPort(
  private val taxa: MutableMap<String, Taxon> = mutableMapOf(),
) : FindTaxonPort {
  fun seed(taxon: Taxon) {
    taxa[taxon.id.value] = taxon
  }

  override suspend fun findById(id: TaxonId, language: LanguagePreference): Either<WorkflowError, Taxon?> =
    Either.Right(taxa[id.value])

  override suspend fun findByIds(ids: List<TaxonId>, language: LanguagePreference): Either<WorkflowError, List<Taxon>> =
    Either.Right(ids.mapNotNull { taxa[it.value] })

  /** The names of the seeded taxon in every language, where the real adapter reads them apart. */
  override suspend fun findVernacularNames(id: TaxonId): Either<WorkflowError, List<VernacularName>> =
    Either.Right(taxa[id.value]?.vernacularNames.orEmpty().filter { it.language != VernacularName.UNDETERMINED })

  override suspend fun findSpeciesByCanonicalNames(names: Collection<String>): Either<WorkflowError, List<Taxon>> =
    Either.Right(taxa.values.filter { it.rank.isSpecies && it.scientificName.canonical.value in names }.sortedBy { it.id.value })

  override suspend fun findAcceptedByCanonicalNames(names: Collection<String>): Either<WorkflowError, List<Taxon>> =
    Either.Right(taxa.values.filter { it.scientificName.canonical.value in names }.sortedBy { it.id.value })

  /** Walks the seeded parents, like the recursive query of the real adapter. */
  override suspend fun resolveSpecies(ids: Collection<TaxonId>): Either<WorkflowError, Map<TaxonId, TaxonId?>> =
    Either.Right(
      ids.filter { taxa.containsKey(it.value) }.associateWith { id ->
        generateSequence(taxa[id.value]) { taxon -> taxon.parentId?.let { taxa[it.value] } }
          .firstOrNull { it.rank.isSpecies }?.id
      },
    )

  val searches = mutableListOf<TaxonSearchCriteria>()

  /** Every seeded taxon not excluded matches: the matching itself is tested on the real adapter. */
  override suspend fun search(criteria: TaxonSearchCriteria): Either<WorkflowError, PagedResult<Taxon>> {
    searches += criteria
    val matching = taxa.values.filter { it.id !in criteria.excludedIds }.sortedBy { it.id.value }
    val page = matching.drop(criteria.page.offset.toInt()).take(criteria.page.safeSize)
    return Either.Right(PagedResult.of(page, criteria.page, matching.size.toLong()))
  }
}
