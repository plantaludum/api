package org.plantaludum.base.taxon.application.workflows

import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotNull
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.taxon.application.port.`in`.GetTaxonVernacularNamesQuery
import org.plantaludum.base.taxon.application.port.`in`.TaxonNotFoundError
import org.plantaludum.base.taxon.application.port.`in`.TaxonVernacularNamesDtoOut
import org.plantaludum.base.taxon.domain.VernacularName
import org.plantaludum.common.types.LanguagePreference

class GetTaxonVernacularNamesUseCaseTest {

  private fun name(name: String, language: String, preferred: Boolean = false): VernacularName =
    either { VernacularName.of(name, language, preferred) }.getOrNull()!!

  private fun names(
    vararg names: VernacularName,
    language: LanguagePreference = LanguagePreference.DEFAULT,
  ): TaxonVernacularNamesDtoOut = runBlocking {
    val port = FakeFindTaxonPort().apply { seed(aTaxon("4QHKG", vernacularNames = names.toList())) }
    GetTaxonVernacularNamesUseCase(port).getVernacularNames(GetTaxonVernacularNamesQuery("4QHKG", language))
  }.fold({ throw AssertionError("expected names, got error $it") }, { it.result })

  private fun TaxonVernacularNamesDtoOut.languages(): List<String> = groups.map { it.language }

  private fun TaxonVernacularNamesDtoOut.namesIn(language: String): List<String> =
    groups.single { it.language == language }.names.map { it.name }

  @Test
  fun `names are grouped by language, with the preferred flag and two-letter codes`() {
    val result = names(
      name("Ponceau", "fra"),
      name("Coquelicot", "fra", preferred = true),
      name("Common poppy", "eng"),
      language = LanguagePreference.of("fra"),
    )

    assertThat(result.taxonId).isEqualTo("4QHKG")
    assertThat(result.languages()).containsExactly("fr", "en")
    assertThat(result.groups[0].names.map { it.name to it.preferred }).containsExactly("Coquelicot" to true, "Ponceau" to false)
    assertThat(result.groups[1].names.map { it.name to it.preferred }).containsExactly("Common poppy" to false)
  }

  @Test
  fun `a name of undetermined language is not served`() {
    val result = names(name("Klatschmohn", "deu"), name("Mystery", "und"))

    assertThat(result.languages()).containsExactly("de")
  }

  @Test
  fun `a taxon without any name has no group`() {
    assertThat(names().groups).isEmpty()
  }

  @Test
  fun `a reader in German gets German, then English, then the other languages by code`() {
    val result = names(
      name("Coquelicot", "fra"),
      name("Common poppy", "eng"),
      name("Klatschmohn", "deu"),
      name("Amapola", "spa"),
      language = LanguagePreference.of("deu"),
    )

    assertThat(result.languages()).containsExactly("de", "en", "es", "fr")
  }

  @Test
  fun `requested languages keep the order of the request, English included when it is requested`() {
    val all = arrayOf(name("Coquelicot", "fra"), name("Common poppy", "eng"), name("Klatschmohn", "deu"), name("Amapola", "spa"))

    assertThat(names(*all, language = LanguagePreference.of("fra", "deu")).languages()).containsExactly("fr", "de", "en", "es")
    assertThat(names(*all, language = LanguagePreference.of("eng", "fra")).languages()).containsExactly("en", "fr", "de", "es")
  }

  @Test
  fun `in a language the preferred name comes first, then alphabetical order with accents folded`() {
    val result = names(name("Pavot", "fra"), name("Éclair", "fra"), name("Coquelicot", "fra", preferred = true))

    assertThat(result.namesIn("fr")).containsExactly("Coquelicot", "Éclair", "Pavot")
  }

  @Test
  fun `without a requested language the groups start with English`() {
    val result = names(name("Coquelicot", "fra"), name("Common poppy", "eng"), name("Amapola", "spa"))

    assertThat(result.languages()).containsExactly("en", "es", "fr")
  }

  @Test
  fun `a language without a two-letter code keeps its three-letter code`() {
    val result = names(name("Pavot sauvage", "fra"), name("Roselle", "nrf"), name("虞美人", "zho"))

    assertThat(result.languages()).containsExactly("fr", "nrf", "zh")
  }

  @Test
  fun `an unknown or malformed id is TAXON_NOT_FOUND`() {
    runBlocking {
      listOf("ZZZZZ", "not_an_id", "not an id").forEach { id ->
        val result = GetTaxonVernacularNamesUseCase(FakeFindTaxonPort()).getVernacularNames(GetTaxonVernacularNamesQuery(id))

        assertThat(result.leftOrNull(), name = "id $id").isNotNull().isInstanceOf(TaxonNotFoundError::class)
      }
    }
  }
}
