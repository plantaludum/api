package org.plantaludum.base.taxon.application.port.`in`

import arrow.core.Either
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.ConflictApplicationError
import org.plantaludum.common.application.error.NotFoundApplicationError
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
}
