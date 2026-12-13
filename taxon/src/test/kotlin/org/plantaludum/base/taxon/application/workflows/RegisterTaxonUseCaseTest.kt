package org.plantaludum.base.taxon.application.workflows

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.taxon.application.port.`in`.ClassificationDtoIn
import org.plantaludum.base.taxon.application.port.`in`.RegisterTaxonCommand
import org.plantaludum.base.taxon.application.port.`in`.ScientificNameDtoIn
import org.plantaludum.base.taxon.application.port.`in`.TaxonAlreadyExistError
import org.plantaludum.base.taxon.application.port.`in`.TaxonDtoIn
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.workflow.ServerError

class RegisterTaxonUseCaseTest {

  private fun dtoFixture(
    id: String = "4QHKG",
    rank: String = "species",
    canonical: String = "Papaver rhoeas",
    parentId: String? = null,
    vernacularName: String? = null,
  ) = TaxonDtoIn(
    id = id,
    scientificName = ScientificNameDtoIn(full = "$canonical L.", canonical = canonical, authorship = "L."),
    rank = rank,
    parentId = parentId,
    classification = ClassificationDtoIn(kingdom = "Plantae", family = "Papaveraceae"),
    vernacularName = vernacularName,
  )

  private val eventPort = FakeTaxonEventPort()

  private fun useCase(
    findTaxonPort: FakeFindTaxonPort = FakeFindTaxonPort(),
    observationIngestionPort: FakeObservationIngestionPort = FakeObservationIngestionPort(),
  ) = RegisterTaxonUseCase(findTaxonPort, eventPort, observationIngestionPort)

  @Test
  fun `registers a new taxon under its Catalogue of Life id`(): Unit {
    runBlocking {
      val result = useCase().execute(RegisterTaxonCommand(dtoFixture(id = "4QHKG")))

      assertThat(result.getOrNull()?.taxonId).isEqualTo("4QHKG")
    }
  }

  @Test
  fun `stores the rank in lowercase so that the search finds an uppercase species`(): Unit {
    runBlocking {
      useCase().execute(RegisterTaxonCommand(dtoFixture(rank = " SPECIES ")))

      assertThat(eventPort.registered.single().taxonDto.rank).isEqualTo("species")
    }
  }

  @Test
  fun `completes the classification column of the taxon's own rank`(): Unit {
    runBlocking {
      useCase().execute(RegisterTaxonCommand(dtoFixture(id = "6QK", rank = "genus", canonical = "Papaver")))

      assertThat(eventPort.registered.single().taxonDto.classification?.genus).isEqualTo("Papaver")
    }
  }

  @Test
  fun `rejects a duplicate id`(): Unit {
    runBlocking {
      val findTaxonPort = FakeFindTaxonPort().apply { seed(aTaxon("4QHKG")) }

      val result = useCase(findTaxonPort = findTaxonPort).execute(RegisterTaxonCommand(dtoFixture(id = "4QHKG")))

      assertThat(result.leftOrNull()).isNotNull().isInstanceOf(TaxonAlreadyExistError::class)
    }
  }

  @Test
  fun `rejects an unregistered parent`(): Unit {
    runBlocking {
      val result = useCase().execute(RegisterTaxonCommand(dtoFixture(parentId = "6QK")))

      assertThat(result.leftOrNull()).isNotNull().isInstanceOf(ApplicationError.Validation::class)
    }
  }

  @Test
  fun `triggers an observation pre-warm with the registered taxon id`(): Unit {
    runBlocking {
      val observationIngestionPort = FakeObservationIngestionPort()

      useCase(observationIngestionPort = observationIngestionPort).execute(RegisterTaxonCommand(dtoFixture(id = "4QHKG")))

      assertThat(observationIngestionPort.lastCall).isEqualTo("4QHKG")
    }
  }

  @Test
  fun `still registers the taxon when the observation pre-warm fails`(): Unit {
    runBlocking {
      val prewarmFails = useCase(
        observationIngestionPort = FakeObservationIngestionPort(result = Either.Left(ServerError("gbif unavailable"))),
      )

      val result = prewarmFails.execute(RegisterTaxonCommand(dtoFixture(id = "4QHKG")))

      assertThat(result.getOrNull()?.taxonId).isEqualTo("4QHKG")
    }
  }

  @Test
  fun `rejects a malformed id`(): Unit {
    runBlocking {
      listOf("", "4qhkg", "a_b").forEach { id ->
        val result = useCase().execute(RegisterTaxonCommand(dtoFixture(id = id)))

        assertThat(result.leftOrNull()).isNotNull().isInstanceOf(ApplicationError.Validation::class)
      }
    }
  }

  @Test
  fun `rejects a blank supplied vernacular name`(): Unit {
    runBlocking {
      val result = useCase().execute(RegisterTaxonCommand(dtoFixture(vernacularName = "   ")))

      assertThat(result.leftOrNull()).isNotNull().isInstanceOf(ApplicationError.Validation::class)
    }
  }

  @Test
  fun `keeps a supplied vernacular name`(): Unit {
    runBlocking {
      val result = useCase().execute(RegisterTaxonCommand(dtoFixture(vernacularName = "Coquelicot")))

      assertThat(result.getOrNull()?.taxonDto?.vernacularName).isEqualTo("Coquelicot")
    }
  }

  @Test
  fun `registers without a name when none is supplied`(): Unit {
    runBlocking {
      val result = useCase().execute(RegisterTaxonCommand(dtoFixture()))

      assertThat(result.getOrNull()?.taxonDto?.vernacularName).isNull()
    }
  }
}
