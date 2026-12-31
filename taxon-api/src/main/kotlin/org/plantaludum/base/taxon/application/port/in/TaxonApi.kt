package org.plantaludum.base.taxon.application.port.`in`

import arrow.core.Either
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.NotFoundApplicationError
import org.plantaludum.common.types.LanguagePreference
import org.plantaludum.common.usecase.AppEvent
import org.plantaludum.common.usecase.Command
import org.plantaludum.common.usecase.Query

// Inputs
data class GetTaxonWithIdQuery(
    val taxonId: String,
    val language: LanguagePreference = LanguagePreference.DEFAULT,
): Query

/** Batch counterpart of [GetTaxonWithIdQuery]; unknown ids are simply absent from the result. */
data class GetTaxaWithIdsQuery(
    val taxonIds: List<String>,
    val language: LanguagePreference = LanguagePreference.DEFAULT,
): Query

/**
 * Accepted species whose canonical name is one of [names], matched exactly. A name absent from the
 * result is unknown; a name with several taxa is ambiguous and the caller decides what to do.
 */
data class GetTaxaByCanonicalNamesQuery(val names: List<String>): Query

/**
 * Accepted taxa of any rank (family, genus, species, subspecies...) whose canonical name is one
 * of [names], matched exactly. A synonym is never returned. A name with several taxa is ambiguous
 * and the caller decides what to do.
 */
data class GetAcceptedTaxaByCanonicalNamesQuery(val names: List<String>): Query

/**
 * The species of each taxon in [taxonIds]: the taxon itself when it is a species, else its closest
 * species ancestor. Used to attach an observation to its species as well as to its exact taxon.
 */
data class ResolveObservationTaxaQuery(val taxonIds: List<String>): Query

data class EnsureColSubspeciesCommand(
    val taxonId: String,
    val speciesId: String,
    val scientificName: String,
    val authorship: String?,
) : Command

// Events
sealed interface TaxonEvent

data class TaxonRetrievedEvent(
    val taxonDto: TaxonDtoOut
): AppEvent(), TaxonEvent

data class TaxaRetrievedEvent(
    val taxa: Map<String, TaxonDtoOut>
): AppEvent(), TaxonEvent

/** Every requested name is a key; its list is empty when no accepted species has that name. */
data class TaxaByCanonicalNameRetrievedEvent(
    val byName: Map<String, List<TaxonDtoOut>>
): AppEvent(), TaxonEvent

/** Every requested name is a key; its list is empty when no accepted taxon has that name. */
data class AcceptedTaxaByCanonicalNameRetrievedEvent(
    val byName: Map<String, List<TaxonDtoOut>>
): AppEvent(), TaxonEvent

/**
 * Unknown taxon ids are absent from [speciesByTaxon]. The value is null when the taxon is above
 * the species rank, or when no species ancestor is in the referential.
 */
data class ObservationTaxaResolvedEvent(
    val speciesByTaxon: Map<String, String?>
): AppEvent(), TaxonEvent

// Errors
sealed interface TaxonError: ApplicationError

data class TaxonNotFoundError(
    override val message: String
): TaxonError, NotFoundApplicationError {
    override val code = "TAXON_NOT_FOUND"
    override val metadata: Map<String, String> = emptyMap()
}

interface TaxonApi {
    suspend fun ensureColSubspecies(command: EnsureColSubspeciesCommand): Either<ApplicationError, Boolean> =
        Either.Right(false)
    suspend fun getTaxonWithId(query: GetTaxonWithIdQuery): Either<ApplicationError, TaxonRetrievedEvent>
    suspend fun getTaxaWithIds(query: GetTaxaWithIdsQuery): Either<ApplicationError, TaxaRetrievedEvent>
    suspend fun getTaxaByCanonicalNames(query: GetTaxaByCanonicalNamesQuery): Either<ApplicationError, TaxaByCanonicalNameRetrievedEvent>
    suspend fun getAcceptedTaxaByCanonicalNames(query: GetAcceptedTaxaByCanonicalNamesQuery): Either<ApplicationError, AcceptedTaxaByCanonicalNameRetrievedEvent>
    suspend fun resolveObservationTaxa(query: ResolveObservationTaxaQuery): Either<ApplicationError, ObservationTaxaResolvedEvent>
}
