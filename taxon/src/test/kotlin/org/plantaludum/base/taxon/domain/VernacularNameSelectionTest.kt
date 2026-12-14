package org.plantaludum.base.taxon.domain

import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import org.junit.jupiter.api.Test
import org.plantaludum.common.types.LanguagePreference

class VernacularNameSelectionTest {

    private fun name(name: String, language: String, preferred: Boolean = false): VernacularName =
        either { VernacularName.of(name, language, preferred) }.getOrNull()!!

    private fun List<VernacularName>.displayed(vararg languages: String): String? =
        displayNameIn(LanguagePreference.of(*languages))?.name?.value

    private val names = listOf(
        name("Coquelicot", "fra", preferred = true),
        name("Corn poppy", "eng", preferred = true),
        name("Klatschmohn", "deu", preferred = true),
    )

    @Test
    fun `the first requested language that has a name wins`() {
        assertThat(names.displayed("deu", "fra")).isEqualTo("Klatschmohn")
        assertThat(names.displayed("ita", "fra")).isEqualTo("Coquelicot")
    }

    @Test
    fun `English is used when no requested language has a name`() {
        assertThat(names.displayed("ita")).isEqualTo("Corn poppy")
    }

    @Test
    fun `no name in the requested languages nor in English gives nothing`() {
        assertThat(listOf(name("Klatschmohn", "deu")).displayed("ita")).isNull()
        assertThat(emptyList<VernacularName>().displayed("fra")).isNull()
    }

    @Test
    fun `the preferred name of a language wins over alphabetical order`() {
        val french = listOf(name("Amapola", "fra"), name("Ponceau", "fra", preferred = true))

        assertThat(french.displayed("fra")).isEqualTo("Ponceau")
    }

    @Test
    fun `without a preferred name the first in alphabetical order wins, accents included`() {
        val french = listOf(name("Pavot", "fra"), name("Éclair", "fra"), name("Gravesolle", "fra"))

        assertThat(french.displayed("fra")).isEqualTo("Éclair")
    }

    @Test
    fun `a name of undetermined language is never displayed`() {
        assertThat(listOf(name("Mystery", "und", preferred = true)).displayed("und", "fra")).isNull()
    }
}
