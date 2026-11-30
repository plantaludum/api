package org.plantaludum.base.taxon.application.port.`in`

import arrow.core.Either
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.ConflictApplicationError
import org.plantaludum.common.application.error.NotFoundApplicationError
import org.plantaludum.common.enrichment.RefreshOutcome
import org.plantaludum.common.usecase.AppEvent
import org.plantaludum.common.usecase.Command
import org.plantaludum.common.usecase.Query

// Inputs
data class GetTaxonWithIdQuery(val taxonId: Long): Query

/** Batch counterpart of [GetTaxonWithIdQuery]; unknown ids are simply absent from the result. */
data class GetTaxaWithIdsQuery(val taxonIds: List<Long>): Query

data class RegisterTaxonCommand(
    val taxonDto: TaxonDtoIn
): Command

/**
 * Guarded refresh of one taxon's French vernacular name, by GBIF usage key (= the taxon id).
 * [force] bypasses the anti-retry guard, never the rule that an existing name is never overwritten.
 */
data class RefreshTaxonVernacularNameCommand(
    val taxonId: Long,
    val force: Boolean = false,
): Command

// Events
sealed interface TaxonEvent

data class TaxonRetrievedEvent(
    val taxonDto: TaxonDtoOut
): AppEvent(), TaxonEvent

data class TaxaRetrievedEvent(
    val taxa: Map<Long, TaxonDtoOut>
): AppEvent(), TaxonEvent

data class TaxonRegisteredEvent(
    val taxonId: Long,
    val taxonDto: TaxonDtoIn
): AppEvent(), TaxonEvent

/** Internal write event: persist [vernacularName] as the taxon's preferred French name, if absent. */
data class TaxonVernacularNameEnrichedEvent(
    val taxonId: Long,
    val vernacularName: String,
): AppEvent(), TaxonEvent

data class TaxonVernacularNameRefreshedEvent(
    val taxonId: Long,
    val vernacularName: String?,
    val outcome: RefreshOutcome,
    val detail: String? = null,
): AppEvent(), TaxonEvent

// Errors
sealed interface TaxonError: ApplicationError

data class TaxonNotFoundError(
    override val message: String
): TaxonError, NotFoundApplicationError {
    override val code = "TAXON_NOT_FOUND"
    override val metadata: Map<String, String> = emptyMap()
}
data class TaxonAlreadyExistError(
    override val message: String
): TaxonError, ConflictApplicationError {
    override val code = "TAXON_ALREADY_EXIST"
    override val metadata: Map<String, String> = emptyMap()
}

interface TaxonApi {
    suspend fun getTaxonWithId(query: GetTaxonWithIdQuery): Either<ApplicationError, TaxonRetrievedEvent>
    suspend fun getTaxaWithIds(query: GetTaxaWithIdsQuery): Either<ApplicationError, TaxaRetrievedEvent>
    suspend fun registerTaxon(command: RegisterTaxonCommand): Either<ApplicationError, TaxonRegisteredEvent>

    /**
     * Guarded refresh of one taxon's French vernacular name. An existing name is never replaced,
     * even with [RefreshTaxonVernacularNameCommand.force]; failures are reported as
     * [RefreshOutcome.FAILED] rather than thrown, so a batch caller keeps going.
     */
    suspend fun refreshTaxonVernacularName(command: RefreshTaxonVernacularNameCommand):
        Either<ApplicationError, TaxonVernacularNameRefreshedEvent>
}
