package org.plantaludum.base.taxon.domain

import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test
import org.plantaludum.common.types.LanguagePreference

class VernacularNameGroupTest {

    private fun name(name: String, language: String, preferred: Boolean = false): VernacularName =
        either { VernacularName.of(name, language, preferred) }.getOrNull()!!

    @Test
    fun `a language is given its two-letter code when it has one`() {
        assertThat(listOf("fra", "eng", "deu", "zho", "nob", "fry").map(::readerLanguageCode))
            .containsExactly("fr", "en", "de", "zh", "nb", "fy")
        assertThat(listOf("nrf", "cmn", "gsw").map(::readerLanguageCode)).containsExactly("nrf", "cmn", "gsw")
    }

    @Test
    fun `a language with a withdrawn two-letter code is given its current one`() {
        assertThat(listOf("heb", "ind", "yid").map(::readerLanguageCode)).containsExactly("he", "id", "yi")
    }

    @Test
    fun `the other languages are ordered by the code given to the reader, not by the stored one`() {
        val groups = listOf(name("Klaproos", "fry"), name("Coquelicot", "fra"), name("Amapola", "spa"))
            .groupedFor(LanguagePreference.DEFAULT)

        assertThat(groups.map { it.language }).containsExactly("es", "fr", "fy")
    }

    @Test
    fun `each requested code keeps its rank, a macrolanguage after its language`() {
        val groups = listOf(name("Valmue", "nor"), name("Kornvalmue", "nob"), name("Poppy", "eng"), name("Coquelicot", "fra"))
            .groupedFor(LanguagePreference.of("nob", "nor"))

        assertThat(groups.map { it.language }).containsExactly("nb", "no", "en", "fr")
        assertThat(groups.first().names.single().name.value).isEqualTo("Kornvalmue")
    }
}
