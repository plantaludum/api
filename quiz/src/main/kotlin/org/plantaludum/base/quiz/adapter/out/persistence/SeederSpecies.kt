package org.plantaludum.base.quiz.adapter.out.persistence

import org.plantaludum.base.taxon.application.port.`in`.GetTaxaByCanonicalNamesQuery
import org.plantaludum.base.taxon.application.port.`in`.TaxonApi

/**
 * The Catalogue of Life ids of the accepted species named [names], in the order of [names]. The
 * seeders reference species by name because the ids come from the ingested referential; a name
 * that is absent or that matches several species fails the seed, since a quiz would otherwise be
 * created with the wrong or with fewer species.
 *
 * Lives outside the `seeders` package because ArchUnit requires every class there to be a seeder.
 */
internal suspend fun TaxonApi.resolveSpeciesIdsByCanonicalName(names: List<String>): List<String> {
    val byName = getTaxaByCanonicalNames(GetTaxaByCanonicalNamesQuery(names))
        .fold({ error("Could not read the taxon referential: ${it.message}") }, { it.byName })
    val missing = names.filter { byName[it].isNullOrEmpty() }
    val ambiguous = names.filter { (byName[it]?.size ?: 0) > 1 }
    check(missing.isEmpty() && ambiguous.isEmpty()) {
        "Seed species not resolved in the taxon referential (missing: $missing, ambiguous: $ambiguous). " +
            "Run `./ingest coldp` before `./seed up`."
    }
    return names.map { byName.getValue(it).single().id }
}
