package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.isEqualTo
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.`in`.TaxonObservationsEnrichmentCommand
import org.plantaludum.base.observation.application.port.out.TaxonObservationsEnrichmentRequestStorePort
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError

class AcceptTaxonObservationsEnrichmentUseCaseTest {
    private class Store(val known: Boolean = false, val failing: Boolean = false) : TaxonObservationsEnrichmentRequestStorePort {
        var accepted: List<String>? = null
        override suspend fun hasReceipt(sourceId: String, triggerType: String): Either<WorkflowError, Boolean> = Either.Right(known)
        override suspend fun accept(sourceId: String, speciesIds: List<String>, observationThreshold: Int, triggerType: String): Either<WorkflowError, Unit> {
            if (failing) return Either.Left(ServerError("database down"))
            accepted = speciesIds
            return Either.Right(Unit)
        }
    }

    private fun accept(store: Store, taxa: FakeTaxonResolutionPort, keys: List<String>) =
        runBlocking { AcceptTaxonObservationsEnrichmentUseCase(store, taxa, 100).accept(TaxonObservationsEnrichmentCommand("quiz", keys)) }

    @Test
    fun `only species whose resolved key is the supplied key are retained, once each`() {
        val taxa = FakeTaxonResolutionPort(mapOf("SP" to "SP", "VAR" to "SP", "GENUS" to null))
        val store = Store()
        assertThat(accept(store, taxa, listOf("SP", "VAR", "GENUS", "UNKNOWN", "SP")).isRight()).isEqualTo(true)
        assertThat(store.accepted).isEqualTo(listOf("SP"))
    }

    @Test
    fun `a technical failure of the taxon module or the store is not acknowledged`() {
        assertThat(accept(Store(), FakeTaxonResolutionPort(failing = true), listOf("SP")).isLeft()).isEqualTo(true)
        assertThat(accept(Store(failing = true), FakeTaxonResolutionPort(mapOf("SP" to "SP")), listOf("SP")).isLeft()).isEqualTo(true)
    }

    @Test
    fun `a receipt already known is acknowledged without resolving or writing`() {
        val taxa = FakeTaxonResolutionPort(mapOf("SP" to "SP"))
        val store = Store(known = true)
        assertThat(accept(store, taxa, listOf("SP")).isRight()).isEqualTo(true)
        assertThat(taxa.calls.size).isEqualTo(0)
        assertThat(store.accepted).isEqualTo(null)
    }
}
