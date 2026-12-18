package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.out.DownloadFailure
import org.plantaludum.base.observation.application.port.out.DownloadProblem
import org.plantaludum.base.observation.application.port.out.SpeciesEstimate
import org.plantaludum.base.observation.domain.EnrichmentReason
import java.time.Duration

class PrepareTaxonObservationsEnrichmentDownloadUseCaseTest {
    private fun species(vararg keys: String) = FakeTaxonResolutionPort(keys.associateWith { it })

    private fun prepare(store: RecordingBatchStore, gbif: ScriptedGbif, taxa: FakeTaxonResolutionPort, max: Long = 3_000_000) =
        PrepareTaxonObservationsEnrichmentDownloadUseCase(store, gbif, QUIZ_FILTER, taxa, max)

    @Test
    fun `nothing waiting means no estimate and no freeze`() = runBlocking {
        val gbif = ScriptedGbif()
        val store = RecordingBatchStore()
        assertThat(prepare(store, gbif, species()).next()).isNull()
        assertThat(gbif.estimates.size).isEqualTo(0)
        assertThat(store.frozen).isNull()
    }

    @Test
    fun `counts are fetched in subsets of at most 50 distinct keys`() = runBlocking {
        val keys = (1..120).map { "K%03d".format(it) }
        val gbif = ScriptedGbif()
        val store = RecordingBatchStore(waitingKeys = keys)
        prepare(store, gbif, species(*keys.toTypedArray())).next()
        assertThat(gbif.estimates.map { it.size }).isEqualTo(listOf(50, 50, 20))
        assertThat(store.frozen!!.keys.toList()).isEqualTo(keys)
    }

    @Test
    fun `a rejected key is isolated by halving and then diagnosed`() = runBlocking {
        val gbif = ScriptedGbif()
        gbif.estimateOf = { keys -> if ("BAD" in keys) Either.Left(DownloadFailure(DownloadProblem.REFUSED, 400)) else Either.Right(5) }
        gbif.diagnoseOf = { Either.Right(false) }
        val store = RecordingBatchStore(waitingKeys = listOf("A", "BAD", "C", "D"))
        prepare(store, gbif, species("A", "BAD", "C", "D")).next()
        assertThat(store.frozen!!.getValue("BAD")).isEqualTo(SpeciesEstimate.Refused(EnrichmentReason.TAXON_NOT_FOUND))
        assertThat(store.frozen!!.filterKeys { it != "BAD" }.values.all { it is SpeciesEstimate.Count }).isEqualTo(true)
    }

    @Test
    fun `an existing taxon with an invalid filter is reported as such and a failed diagnosis is retried later`() = runBlocking {
        val gbif = ScriptedGbif()
        gbif.estimateOf = { Either.Left(DownloadFailure(DownloadProblem.REFUSED, 400)) }
        var existing = true
        gbif.diagnoseOf = { if (existing) Either.Right(true) else Either.Left(DownloadFailure(DownloadProblem.UNAVAILABLE)) }
        val store = RecordingBatchStore(waitingKeys = listOf("ONE"))
        prepare(store, gbif, species("ONE")).next()
        assertThat(store.frozen!!.getValue("ONE")).isEqualTo(SpeciesEstimate.Refused(EnrichmentReason.INVALID_FILTER))
        existing = false
        prepare(store, gbif, species("ONE")).next()
        assertThat(store.frozen!!.getValue("ONE")).isEqualTo(SpeciesEstimate.Retry(Duration.ofMinutes(1)))
    }

    @Test
    fun `a key that is no longer a species is dropped without calling GBIF`() = runBlocking {
        val gbif = ScriptedGbif()
        val store = RecordingBatchStore(waitingKeys = listOf("GENUS"))
        prepare(store, gbif, FakeTaxonResolutionPort(mapOf("GENUS" to null))).next()
        assertThat(store.frozen!!.getValue("GENUS")).isEqualTo(SpeciesEstimate.NoLongerSpecies)
        assertThat(gbif.estimates.size).isEqualTo(0)
    }

    @Test
    fun `when the grouped volume exceeds the cap every species is counted alone`() = runBlocking {
        val gbif = ScriptedGbif()
        val perKey = mapOf("A" to 80L, "B" to 70L)
        gbif.estimateOf = { keys -> Either.Right(keys.sumOf { perKey.getValue(it) }) }
        val store = RecordingBatchStore(waitingKeys = listOf("A", "B"))
        prepare(store, gbif, species("A", "B"), max = 100).next()
        assertThat(gbif.estimates).isEqualTo(listOf(listOf("A", "B"), listOf("A"), listOf("B")))
        assertThat(store.frozen).isEqualTo(mapOf("A" to SpeciesEstimate.Count(80), "B" to SpeciesEstimate.Count(70)))
    }

    @Test
    fun `without an account no estimate is requested`() = runBlocking {
        val gbif = ScriptedGbif(accountAvailable = false)
        val store = RecordingBatchStore(waitingKeys = listOf("A"))
        prepare(store, gbif, species("A")).next()
        assertThat(gbif.estimates.size).isEqualTo(0)
        assertThat(store.frozen).isEqualTo(mapOf("A" to SpeciesEstimate.Count(0)))
    }
}
