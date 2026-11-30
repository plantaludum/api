package org.plantaludum.base.taxon.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.hasSize
import assertk.assertions.isEqualTo
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.taxon.application.port.`in`.RefreshTaxonVernacularNameCommand
import org.plantaludum.base.taxon.domain.GbifReference
import org.plantaludum.base.taxon.domain.Lineage
import org.plantaludum.base.taxon.domain.RegisteredTaxon
import org.plantaludum.base.taxon.domain.ScientificName
import org.plantaludum.base.taxon.domain.VernacularName
import org.plantaludum.common.enrichment.RefreshAttempt
import org.plantaludum.common.enrichment.RefreshOutcome
import org.plantaludum.common.workflow.ServerError
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class RefreshTaxonVernacularNameUseCaseTest {

  private val now = Instant.parse("2026-11-30T12:00:00Z")
  private val clock = Clock.fixed(now, ZoneOffset.UTC)
  private val guardTtl = Duration.ofDays(7)
  private val failedTtl = Duration.ofHours(1)

  private fun aTaxon(id: Long, vernacularNames: List<VernacularName> = emptyList()) = either {
    RegisteredTaxon.of(
      id = id,
      scientificName = ScientificName.of("Cichorium intybus L.", "Cichorium intybus", "L."),
      lineage = Lineage.of(emptyList()),
      gbifReference = GbifReference.of(id),
      vernacularNames = vernacularNames,
    )
  }.getOrNull()!!

  private fun french(name: String) = either { VernacularName.of(name, preferred = true) }.getOrNull()!!

  private fun useCase(
    find: FakeFindTaxonPort,
    events: FakeTaxonEventPort,
    gbif: FakeGbifVernacularNamePort,
    state: FakeTaxonEnrichmentStatePort,
  ) = RefreshTaxonVernacularNameUseCase(find, events, gbif, state, guardTtl, failedTtl, clock)

  @Test
  fun `an existing name is up to date and never overwritten`() {
    runBlocking {
      val find = FakeFindTaxonPort().apply { seed(aTaxon(1L, listOf(french("Barbe de capucin")))) }
      val events = FakeTaxonEventPort()
      val gbif = FakeGbifVernacularNamePort(Either.Right("Chicorée sauvage"))
      val state = FakeTaxonEnrichmentStatePort()

      val event = useCase(find, events, gbif, state)
        .execute(RefreshTaxonVernacularNameCommand(taxonId = 1L, force = true)).getOrNull()!!

      assertThat(event.outcome).isEqualTo(RefreshOutcome.UP_TO_DATE)
      assertThat(event.vernacularName).isEqualTo("Barbe de capucin")
      assertThat(gbif.calls).hasSize(0)
      assertThat(events.persistedNames).hasSize(0)
    }
  }

  @Test
  fun `persists a name GBIF provides when the taxon had none`() {
    runBlocking {
      val find = FakeFindTaxonPort().apply { seed(aTaxon(1L)) }
      val events = FakeTaxonEventPort()
      val gbif = FakeGbifVernacularNamePort(Either.Right("Barbe de capucin"))
      val state = FakeTaxonEnrichmentStatePort()

      val event = useCase(find, events, gbif, state)
        .execute(RefreshTaxonVernacularNameCommand(taxonId = 1L)).getOrNull()!!

      assertThat(event.outcome).isEqualTo(RefreshOutcome.REFRESHED)
      assertThat(event.vernacularName).isEqualTo("Barbe de capucin")
      assertThat(events.persistedNames.single().vernacularName).isEqualTo("Barbe de capucin")
      assertThat(state.recorded.single().second.outcome).isEqualTo(RefreshOutcome.REFRESHED)
    }
  }

  @Test
  fun `records nothing at source when GBIF has no French name`() {
    runBlocking {
      val find = FakeFindTaxonPort().apply { seed(aTaxon(1L)) }
      val events = FakeTaxonEventPort()
      val gbif = FakeGbifVernacularNamePort(Either.Right(null))
      val state = FakeTaxonEnrichmentStatePort()

      val event = useCase(find, events, gbif, state)
        .execute(RefreshTaxonVernacularNameCommand(taxonId = 1L)).getOrNull()!!

      assertThat(event.outcome).isEqualTo(RefreshOutcome.NOTHING_AT_SOURCE)
      assertThat(events.persistedNames).hasSize(0)
      assertThat(state.recorded.single().second.outcome).isEqualTo(RefreshOutcome.NOTHING_AT_SOURCE)
    }
  }

  @Test
  fun `does not retry an empty answer before seven days`() {
    runBlocking {
      val find = FakeFindTaxonPort().apply { seed(aTaxon(1L)) }
      val gbif = FakeGbifVernacularNamePort(Either.Right("Barbe de capucin"))
      val state = FakeTaxonEnrichmentStatePort().apply {
        set(1L, RefreshAttempt(now.minus(Duration.ofDays(2)), RefreshOutcome.NOTHING_AT_SOURCE))
      }

      val event = useCase(find, FakeTaxonEventPort(), gbif, state)
        .execute(RefreshTaxonVernacularNameCommand(taxonId = 1L)).getOrNull()!!

      assertThat(event.outcome).isEqualTo(RefreshOutcome.SKIPPED_RECENT_ATTEMPT)
      assertThat(gbif.calls).hasSize(0)
    }
  }

  @Test
  fun `retries an empty answer after seven days`() {
    runBlocking {
      val find = FakeFindTaxonPort().apply { seed(aTaxon(1L)) }
      val gbif = FakeGbifVernacularNamePort(Either.Right("Barbe de capucin"))
      val state = FakeTaxonEnrichmentStatePort().apply {
        set(1L, RefreshAttempt(now.minus(Duration.ofDays(8)), RefreshOutcome.NOTHING_AT_SOURCE))
      }

      val event = useCase(find, FakeTaxonEventPort(), gbif, state)
        .execute(RefreshTaxonVernacularNameCommand(taxonId = 1L)).getOrNull()!!

      assertThat(event.outcome).isEqualTo(RefreshOutcome.REFRESHED)
      assertThat(gbif.calls).isEqualTo(listOf(1L))
    }
  }

  @Test
  fun `retries a failure after one hour`() {
    runBlocking {
      val find = FakeFindTaxonPort().apply { seed(aTaxon(1L)) }
      val gbif = FakeGbifVernacularNamePort(Either.Right(null))
      val state = FakeTaxonEnrichmentStatePort().apply {
        set(1L, RefreshAttempt(now.minus(Duration.ofHours(2)), RefreshOutcome.FAILED))
      }

      val event = useCase(find, FakeTaxonEventPort(), gbif, state)
        .execute(RefreshTaxonVernacularNameCommand(taxonId = 1L)).getOrNull()!!

      assertThat(event.outcome).isEqualTo(RefreshOutcome.NOTHING_AT_SOURCE)
      assertThat(gbif.calls.isNotEmpty()).isEqualTo(true)
    }
  }

  @Test
  fun `force bypasses the guard but an existing name still wins`() {
    runBlocking {
      val find = FakeFindTaxonPort().apply { seed(aTaxon(1L)) }
      val gbif = FakeGbifVernacularNamePort(Either.Right("Barbe de capucin"))
      val state = FakeTaxonEnrichmentStatePort().apply {
        set(1L, RefreshAttempt(now.minus(Duration.ofHours(1)), RefreshOutcome.NOTHING_AT_SOURCE))
      }

      val forced = useCase(find, FakeTaxonEventPort(), gbif, state)
        .execute(RefreshTaxonVernacularNameCommand(taxonId = 1L, force = true)).getOrNull()!!
      assertThat(forced.outcome).isEqualTo(RefreshOutcome.REFRESHED)
      assertThat(gbif.calls).isEqualTo(listOf(1L))
    }
  }

  @Test
  fun `reports a GBIF failure as an outcome instead of throwing`() {
    runBlocking {
      val find = FakeFindTaxonPort().apply { seed(aTaxon(1L)) }
      val gbif = FakeGbifVernacularNamePort(Either.Left(ServerError("gbif unavailable")))
      val state = FakeTaxonEnrichmentStatePort()

      val event = useCase(find, FakeTaxonEventPort(), gbif, state)
        .execute(RefreshTaxonVernacularNameCommand(taxonId = 1L)).getOrNull()!!

      assertThat(event.outcome).isEqualTo(RefreshOutcome.FAILED)
      assertThat(state.recorded.single().second.outcome).isEqualTo(RefreshOutcome.FAILED)
    }
  }
}
