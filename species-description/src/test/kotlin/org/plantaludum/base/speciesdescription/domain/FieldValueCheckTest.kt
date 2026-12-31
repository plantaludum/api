package org.plantaludum.base.speciesdescription.domain

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test

class FieldValueCheckTest {

    private val schema = testSchema()

    private fun check(path: String, value: FieldValue) = schema.field(SchemaPath(path))!!.check(value)

    private fun accepted(path: String, value: FieldValue) = assertThat(check(path, value)).isEqualTo(Either.Right(value))

    private fun refused(path: String, value: FieldValue, refusal: ValueRefusal) =
        assertThat(check(path, value)).isEqualTo(Either.Left(refusal))

    private val milieu = "morphology.life-mode.milieu"
    private val shape = "morphology.vegetative.buds[].shape"
    private val lifespan = "morphology.life-mode.dev-type.perennial"
    private val height = "morphology.outlook.maximal-height"
    private val anecdote = "properties.anecdote"
    private val name = "not-confuse.confusion-threat.yes[].name"
    private val photo = "morphology.outlook.illustration.photo"

    @Test
    fun `a weighted choice holds one or more options of the field with their weights`() {
        accepted(milieu, chosen("terrestrial" to "1"))
        accepted(milieu, chosen("terrestrial" to "0.5", "aquatic" to "0.5"))
        accepted(milieu, chosen("terrestrial" to "0.33", "aquatic" to "0.33", "epiphyte" to "0.33"))
    }

    @Test
    fun `a multiple choice holds several options and a single choice exactly one`() {
        accepted(shape, chosen("round" to "1", "pointed" to "1"))
        accepted(lifespan, chosen("short" to "1"))
        refused(lifespan, chosen("short" to "0.5", "long" to "0.5"), ValueRefusal.WRONG_SHAPE)
    }

    @Test
    fun `a choice without option or with an option twice has the wrong shape`() {
        refused(milieu, FieldValue.Choice(emptyList()), ValueRefusal.WRONG_SHAPE)
        refused(milieu, chosen("terrestrial" to "0.5", "terrestrial" to "0.5"), ValueRefusal.WRONG_SHAPE)
    }

    @Test
    fun `an option the field does not have is refused`() {
        refused(milieu, chosen("terrestrial" to "0.5", "lunar" to "0.5"), ValueRefusal.UNKNOWN_OPTION)
        refused(lifespan, chosen("annual" to "1"), ValueRefusal.UNKNOWN_OPTION)
    }

    @Test
    fun `a weight is above 0 and at most 1`() {
        refused(milieu, chosen("terrestrial" to "0"), ValueRefusal.INVALID_WEIGHT)
        refused(milieu, chosen("terrestrial" to "-0.33", "aquatic" to "0.33"), ValueRefusal.INVALID_WEIGHT)
        refused(milieu, chosen("terrestrial" to "1.01"), ValueRefusal.INVALID_WEIGHT)
        accepted(milieu, chosen("terrestrial" to "0.01"))
        accepted(milieu, chosen("terrestrial" to "1.0"))
    }

    @Test
    fun `a range holds a minimum and a maximum, equal for a single number`() {
        accepted(height, rangeValue("10", "60"))
        accepted("ecology.eive.light", rangeValue("6.7"))
    }

    @Test
    fun `the limits of data entry are not applied to a value`() {
        accepted("ecology.eive.light", rangeValue("0", "12"))
        accepted(anecdote, FieldValue.Text("x".repeat(151)))
    }

    @Test
    fun `a text and a taxon name hold a non-empty string`() {
        accepted(anecdote, FieldValue.Text("Une anecdote"))
        accepted(name, FieldValue.TaxonName("Bellis perennis"))
        refused(anecdote, FieldValue.Text("  "), ValueRefusal.WRONG_SHAPE)
        refused(name, FieldValue.TaxonName(""), ValueRefusal.WRONG_SHAPE)
    }

    @Test
    fun `a value of another kind than its field has the wrong shape`() {
        refused(milieu, FieldValue.Text("terrestrial"), ValueRefusal.WRONG_SHAPE)
        refused(height, chosen("terrestrial" to "1"), ValueRefusal.WRONG_SHAPE)
        refused(height, FieldValue.Text("10"), ValueRefusal.WRONG_SHAPE)
        refused(anecdote, rangeValue("1", "2"), ValueRefusal.WRONG_SHAPE)
        refused(anecdote, FieldValue.TaxonName("Bellis perennis"), ValueRefusal.WRONG_SHAPE)
        refused(name, FieldValue.Text("Bellis perennis"), ValueRefusal.WRONG_SHAPE)
    }

    @Test
    fun `a photo field holds no value`() {
        refused(photo, FieldValue.Text("Asteraceae_photo.jpeg"), ValueRefusal.WRONG_SHAPE)
    }
}
