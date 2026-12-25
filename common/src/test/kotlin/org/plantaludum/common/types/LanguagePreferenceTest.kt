package org.plantaludum.common.types

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import org.junit.jupiter.api.Test
import kotlin.random.Random

class LanguagePreferenceTest {

    private fun languages(header: String?) = LanguagePreference.fromAcceptLanguage(header).languages

    private fun requested(header: String?) = LanguagePreference.fromAcceptLanguage(header).requested

    @Test
    fun `requested codes leave out the English fallback`() {
        assertThat(requested("fr-BE")).containsExactly("fra")
        assertThat(requested("de, fr;q=0.8")).containsExactly("deu", "fra")
        assertThat(requested("nb")).containsExactly("nob", "nor")
        assertThat(requested("no")).containsExactly("nor", "nob")
        assertThat(LanguagePreference.of("deu").requested).containsExactly("deu")
    }

    @Test
    fun `English is requested only when the header names it`() {
        assertThat(requested("en, fr")).containsExactly("eng", "fra")
        assertThat(requested("en-GB")).containsExactly("eng")
        assertThat(requested("fr, de, it, es, en")).containsExactly("fra", "deu", "ita", "eng")
    }

    @Test
    fun `a missing, blank, unreadable or unknown header requests nothing`() {
        listOf(null, "", "   ", "!!!", "fr;q=abc", "fr;q=7", ";;;", "qq", "x-private", "*").forEach { header ->
            assertThat(requested(header), name = "header '$header'").isEmpty()
        }
        assertThat(LanguagePreference.DEFAULT.requested).isEmpty()
    }

    @Test
    fun `requested codes keep the limit of three languages besides English`() {
        assertThat(requested("fr, de, it, es, pt")).containsExactly("fra", "deu", "ita")
        assertThat(requested("en, fr, de, it, es")).containsExactly("eng", "fra", "deu", "ita")
    }

    @Test
    fun `languages are ordered by quality and end with the English fallback`() {
        assertThat(languages("de;q=0.5, fr-CH, it;q=0.8")).containsExactly("fra", "ita", "deu", "eng")
        assertThat(languages("fr-CH, fr;q=0.9, en;q=0.8")).containsExactly("fra", "eng")
    }

    @Test
    fun `English keeps the rank the reader gave it`() {
        assertThat(languages("en-GB, fr;q=0.9")).containsExactly("eng", "fra")
    }

    @Test
    fun `region and script are ignored`() {
        assertThat(languages("de-DE")).containsExactly("deu", "eng")
        assertThat(languages("zh-Hans-CN")).containsExactly("zho", "eng")
        assertThat(languages("sr-Latn-RS")).containsExactly("srp", "eng")
    }

    @Test
    fun `wildcards and zero weights are ignored`() {
        assertThat(languages("*")).containsExactly("eng")
        assertThat(languages("fr;q=0, *, de")).containsExactly("deu", "eng")
    }

    @Test
    fun `a missing, blank, unreadable or unknown header gives English`() {
        listOf(null, "", "   ", "!!!", "fr;q=abc", "fr;q=7", ";;;", "qq", "x-private").forEach { header ->
            assertThat(languages(header), name = "header '$header'").containsExactly("eng")
        }
    }

    @Test
    fun `codes stored differently are translated`() {
        assertThat(languages("nb-NO")).containsExactly("nob", "nor", "eng")
        assertThat(languages("no")).containsExactly("nor", "nob", "eng")
        assertThat(languages("nn")).containsExactly("nno", "nor", "eng")
        assertThat(languages("cmn")).containsExactly("zho", "eng")
        assertThat(languages("yue")).containsExactly("yue", "zho", "eng")
        assertThat(languages("zsm")).containsExactly("zsm", "msa", "eng")
        assertThat(languages("ms-MY")).containsExactly("msa", "zsm", "eng")
    }

    @Test
    fun `old and three letter codes are accepted`() {
        assertThat(languages("he")).containsExactly("heb", "eng")
        assertThat(languages("iw")).containsExactly("heb", "eng")
        assertThat(languages("in")).containsExactly("ind", "eng")
        assertThat(languages("fra")).containsExactly("fra", "eng")
    }

    @Test
    fun `at most three requested languages are kept, plus English`() {
        assertThat(languages("fr, de, it, es, pt")).containsExactly("fra", "deu", "ita", "eng")
        assertThat(languages("fr, de, it, es, en")).containsExactly("fra", "deu", "ita", "eng")
        assertThat(languages("en, fr, de, it, es")).containsExactly("eng", "fra", "deu", "ita")
    }

    @Test
    fun `und is never part of a preference`() {
        assertThat(languages("und, fr")).containsExactly("fra", "eng")
        assertThat(LanguagePreference.of("und", "nope!", "deu").languages).containsExactly("deu", "eng")
        assertThat(LanguagePreference.DEFAULT.languages).containsExactly("eng")
    }

    @Test
    fun `equal preferences are equal values`() {
        assertThat(LanguagePreference.fromAcceptLanguage("de-AT")).isEqualTo(LanguagePreference.of("deu"))
    }

    @Test
    fun `any header gives a well formed preference without throwing`() {
        val alphabet = "abcdefghijklmnopqrstuvwxyzABCZ0123456789-_*;,=. q\t\"'é虞\u0000"
        val fragments = listOf("fr", "en", "zh", "nb", "q=", "0.", "1", ";", ",", "-", "*", " ")
        val random = Random(20261214)
        repeat(20_000) { iteration ->
            val header = if (iteration % 2 == 0) {
                String(CharArray(random.nextInt(0, 40)) { alphabet.random(random) })
            } else {
                (0 until random.nextInt(1, 14)).joinToString("") { fragments.random(random) }
            }

            val result = languages(header)

            check(result.isNotEmpty() && "eng" in result && result.size <= LanguagePreference.MAX_REQUESTED_LANGUAGES + 1) { "$header -> $result" }
            check(result.all { Regex("[a-z]{3}").matches(it) } && "und" !in result && result == result.distinct()) { "$header -> $result" }
            val asked = requested(header)
            check(asked == result || asked == result - "eng") { "$header -> requested $asked, languages $result" }
        }
    }

    @Test
    fun `the preference does not depend on Spring`() {
        noClasses()
            .that()
            .haveNameMatching(".*\\.LanguagePreference(\\$.*)?")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("org.springframework..")
            .check(ClassFileImporter().importPackages("org.plantaludum.common.types"))
    }
}
