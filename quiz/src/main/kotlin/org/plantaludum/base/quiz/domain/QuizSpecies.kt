package org.plantaludum.base.quiz.domain

import arrow.core.raise.Raise
import org.plantaludum.base.observation.ObservationId
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.common.types.ValidationErrors

/**
 * A species entry within a quiz. [observations] is the (possibly empty) set of specific
 * observations the author pinned for this species; when empty, the app draws a random
 * media of the taxon at play time. The join entity `QuizSpeciesObservation` from the design
 * carries no data beyond the observation id, so it collapses to a plain [ObservationId] list
 * here — it only re-materializes as a join table in persistence.
 */
internal data class QuizSpecies(
    val taxonId: TaxonId,
    val observations: List<ObservationId>,
) {
    companion object {
        context(_: Raise<ValidationErrors>)
        fun of(taxonId: String, observationIds: List<Long>): QuizSpecies =
            QuizSpecies(TaxonId.of(taxonId), observationIds.map { ObservationId.of(it) })
    }
}
