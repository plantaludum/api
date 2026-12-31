package org.plantaludum.base.speciesdescription.domain

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import org.junit.jupiter.api.Test

class SchemaLabelsTest {

    private val milieu = LabelPosition(SchemaPath("morphology.life-mode.milieu"))
    private val labels = SchemaLabels(
        testLabels() + listOf(
            label("morphology.life-mode.milieu", "Habitat", language = "eng"),
            label("morphology.life-mode.milieu", "Lebensraum", language = "deu"),
        ),
    )

    @Test
    fun `a text is served in the first requested language that has it`() {
        assertThat(labels.text(milieu, LabelKind.LABEL, listOf("deu", "eng"))).isEqualTo("Lebensraum")
        assertThat(labels.text(milieu, LabelKind.LABEL, listOf("spa", "eng"))).isEqualTo("Habitat")
    }

    @Test
    fun `a text without the requested languages is served in French`() {
        assertThat(labels.text(milieu, LabelKind.HELP, listOf("deu", "eng"))).isEqualTo("Où vit la plante")
        assertThat(labels.text(milieu, LabelKind.LABEL, emptyList())).isEqualTo("Milieu de vie")
    }

    @Test
    fun `two options with the same key in two fields have their own labels`() {
        val languages = listOf("fra")

        assertThat(labels.text(LabelPosition(SchemaPath("properties.human-toxicity"), "yes"), LabelKind.LABEL, languages)).isEqualTo("oui")
        assertThat(labels.text(LabelPosition(SchemaPath("not-confuse.confusion-threat"), "yes"), LabelKind.LABEL, languages))
            .isEqualTo("confusion possible avec une (ou plusieurs) autre(s) espèce(s)")
    }

    @Test
    fun `a position without the text gives null`() {
        assertThat(labels.text(milieu, LabelKind.PLACEHOLDER, listOf("fra"))).isNull()
        assertThat(labels.text(LabelPosition(SchemaPath("nowhere")), LabelKind.LABEL, listOf("fra"))).isNull()
        assertThat(SchemaLabels.EMPTY.text(milieu, LabelKind.LABEL, listOf("fra"))).isNull()
    }
}
