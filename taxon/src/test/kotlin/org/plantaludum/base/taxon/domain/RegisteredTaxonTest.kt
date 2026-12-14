package org.plantaludum.base.taxon.domain

import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.common.types.LanguagePreference

class RegisteredTaxonTest {

  private fun newName(name: String, language: String = VernacularName.FRENCH, preferred: Boolean = false) = either {
    VernacularName.of(name, language, preferred)
  }.getOrNull()!!

  private fun build(
    rank: String = "species",
    canonical: String = "Papaver rhoeas",
    classification: Classification = Classification(kingdom = "Plantae", family = "Papaveraceae", genus = "Papaver"),
    names: List<VernacularName> = emptyList(),
  ) = either {
    RegisteredTaxon.of(
      id = TaxonId.of("4QHKG"),
      scientificName = ScientificName.of("$canonical L.", canonical, "L."),
      rank = Rank.of(rank),
      classification = classification,
      vernacularNames = names,
    )
  }

  @Test
  fun `builds successfully from valid value objects`() {
    val taxon = build().getOrNull()!!

    assertThat(taxon.status).isEqualTo(Taxon.ACCEPTED)
    assertThat(taxon.parentId).isNull()
    assertThat(taxon.classification.genus).isEqualTo("Papaver")
  }

  @Test
  fun `normalizes the rank to lowercase`() {
    assertThat(build(rank = " SPECIES ").getOrNull()!!.rank.value).isEqualTo("species")
    assertThat(build(rank = "Section Botany").getOrNull()!!.rank.value).isEqualTo("section botany")
  }

  @Test
  fun `refuses a blank rank`() {
    assertThat(build(rank = "  ").isLeft()).isTrue()
  }

  @Test
  fun `a genus carries its own name in the genus column`() {
    val genus = build(rank = "genus", canonical = "Papaver", classification = Classification(family = "Papaveraceae")).getOrNull()!!

    assertThat(genus.classification.genus).isEqualTo("Papaver")
    assertThat(genus.classification.family).isEqualTo("Papaveraceae")
  }

  @Test
  fun `a rank outside the six keeps the classification as given`() {
    val variety = build(rank = "variety", canonical = "Papaver rhoeas var. strigosum").getOrNull()!!

    assertThat(variety.classification.genus).isEqualTo("Papaver")
  }

  @Test
  fun `defaults to no vernacular name`() {
    val taxon = build().getOrNull()!!

    assertThat(taxon.vernacularNames).isEmpty()
    assertThat(taxon.vernacularNames.displayNameIn(LanguagePreference.of("fra"))).isNull()
  }

  @Test
  fun `keeps several names per language and picks the preferred French one`() {
    val english = newName("Common poppy", language = "eng")
    val french = newName("Coquelicot")
    val preferredFrench = newName("Grand coquelicot", preferred = true)

    val taxon = build(names = listOf(english, french, preferredFrench)).getOrNull()!!

    assertThat(taxon.vernacularNames).containsExactly(english, french, preferredFrench)
    assertThat(taxon.vernacularNames.displayNameIn(LanguagePreference.of("fra"))?.name?.value).isEqualTo("Grand coquelicot")
  }

  @Test
  fun `falls back to the first French name when none is preferred`() {
    val taxon = build(names = listOf(newName("Coquelicot"), newName("Pavot"))).getOrNull()!!

    assertThat(taxon.vernacularNames.displayNameIn(LanguagePreference.of("fra"))?.name?.value).isEqualTo("Coquelicot")
  }

  @Test
  fun `refuses two preferred names in the same language`() {
    val result = build(names = listOf(newName("Coquelicot", preferred = true), newName("Pavot", preferred = true)))

    assertThat(result.isLeft()).isTrue()
  }
}
