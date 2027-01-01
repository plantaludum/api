package org.plantaludum.base.speciesdescription.application.workflows

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.speciesdescription.application.port.`in`.ChosenOptionDtoOut
import org.plantaludum.base.speciesdescription.application.port.`in`.DescribedTaxonNotFoundError
import org.plantaludum.base.speciesdescription.application.port.`in`.DescriptionNodeDtoOut
import org.plantaludum.base.speciesdescription.application.port.`in`.DescriptionSourceDtoOut
import org.plantaludum.base.speciesdescription.application.port.`in`.DescriptionValueDtoOut
import org.plantaludum.base.speciesdescription.application.port.`in`.GetTaxonDescriptionQuery
import org.plantaludum.base.speciesdescription.application.port.`in`.InvalidVerificationFilterError
import org.plantaludum.base.speciesdescription.application.port.`in`.TaxonDescriptionDtoOut
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionFailure
import org.plantaludum.base.speciesdescription.application.port.out.StoredValue
import org.plantaludum.base.speciesdescription.application.service.CurrentDescriptionSchema
import org.plantaludum.base.speciesdescription.domain.DataPath
import org.plantaludum.base.speciesdescription.domain.DescriptionSchema
import org.plantaludum.base.speciesdescription.domain.DescriptionSource
import org.plantaludum.base.speciesdescription.domain.FieldValue
import org.plantaludum.base.speciesdescription.domain.SchemaLabel
import org.plantaludum.base.speciesdescription.domain.SourceKind
import org.plantaludum.base.speciesdescription.domain.TEST_COMMIT
import org.plantaludum.base.speciesdescription.domain.chosen
import org.plantaludum.base.speciesdescription.domain.label
import org.plantaludum.base.speciesdescription.domain.rangeValue
import org.plantaludum.base.speciesdescription.domain.testLabels
import org.plantaludum.base.speciesdescription.domain.testSchema
import org.plantaludum.base.speciesdescription.domain.testSections
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.types.LanguagePreference
import java.math.BigDecimal

class GetTaxonDescriptionUseCaseTest {

    private val milieu = "morphology.life-mode.milieu"
    private val devType = "morphology.life-mode.dev-type"
    private val height = "morphology.outlook.maximal-height"
    private val book = DescriptionSource.of(SourceKind.ISBN, "9782410013184")!!
    private val site = DescriptionSource.of(SourceKind.URL, "https://example.org/")!!

    private val taxa = FakeTaxonLookup(
        acceptedByName = mapOf(
            "Papaver dubium" to listOf("PD1"),
            "Papaver argemone" to listOf("PA1"),
            "Papaver shared" to listOf("PS1", "PS2"),
            "Papaver emptied" to emptyList(),
        ),
        taxonIds = setOf("T1", "T2"),
    )

    private fun value(
        path: String,
        value: FieldValue = chosen("terrestrial" to "1"),
        verified: Boolean = false,
        sources: List<DescriptionSource> = emptyList(),
    ) = StoredValue(DataPath.of(path)!!, value, verified, sources)

    private fun read(
        values: List<StoredValue>,
        taxonId: String = "T1",
        verification: String? = null,
        language: LanguagePreference = LanguagePreference.DEFAULT,
        schema: DescriptionSchema? = testSchema(),
        labels: List<SchemaLabel> = testLabels(),
        valueStore: FakeValueStore = FakeValueStore(mapOf("T1" to values)),
    ) = runBlocking {
        GetTaxonDescriptionUseCase(taxa, CurrentDescriptionSchema(FakeSchemaStore(schema, labels)), valueStore)
            .execute(GetTaxonDescriptionQuery(taxonId, verification, language))
    }

    private fun description(vararg values: StoredValue, verification: String? = null): TaxonDescriptionDtoOut =
        read(values.toList(), verification = verification).getOrNull()!!

    private fun TaxonDescriptionDtoOut.nodes(): List<DescriptionNodeDtoOut> {
        fun flatten(node: DescriptionNodeDtoOut): List<DescriptionNodeDtoOut> = listOf(node) + node.children.flatMap(::flatten)
        return sections.flatMap(::flatten)
    }

    private fun TaxonDescriptionDtoOut.node(path: String): DescriptionNodeDtoOut = nodes().single { it.path == path }

    private fun TaxonDescriptionDtoOut.valuePaths(): List<String> = nodes().filter { it.value != null }.map { it.path }

    @Test
    fun `the tree holds the nodes that lead to a value, and no other`() {
        val description = description(value(milieu))

        assertThat(description.taxonId).isEqualTo("T1")
        assertThat(description.schemaVersion).isEqualTo(TEST_COMMIT)
        assertThat(description.nodes().map { it.path }).containsExactly("morphology", "morphology.life-mode", milieu)
        assertThat(description.sections.single().children.single().children.single().path).isEqualTo(milieu)
        assertThat(description.node("morphology").type).isEqualTo("GROUP")
        assertThat(description.node("morphology").label).isEqualTo("Morphologie")
        assertThat(description.node("morphology").value).isNull()
        assertThat(description.node("morphology").kind).isNull()
        assertThat(description.node("morphology").sources).isNull()
        assertThat(description.node("morphology").verified).isNull()
        assertThat(description.node("morphology.life-mode").key).isEqualTo("life-mode")
    }

    @Test
    fun `nodes are in the order of the schema whatever the order of the stored values`() {
        val description = description(
            value("not-confuse.confusion-threat", chosen("no" to "1")),
            value("properties.anecdote", FieldValue.Text("Une anecdote")),
            value("ecology.eive.light", rangeValue("6.7")),
            value(height, rangeValue("10", "60")),
            value(devType, chosen("annual" to "1")),
            value(milieu),
        )

        assertThat(description.sections.map { it.key }).containsExactly("morphology", "ecology", "properties", "not-confuse")
        assertThat(description.valuePaths()).containsExactly(
            milieu, devType, height, "ecology.eive.light", "properties.anecdote", "not-confuse.confusion-threat",
        )
    }

    @Test
    fun `a field opened by an option is a child of the choice field and names its option`() {
        val description = description(
            value("$devType.perennial", chosen("long" to "1")),
            value(devType, chosen("perennial" to "1")),
        )

        val choice = description.node(devType)
        assertThat(choice.value).isNotNull()
        assertThat(choice.openedBy).isNull()
        assertThat(choice.children.single().path).isEqualTo("$devType.perennial")
        assertThat(choice.children.single().openedBy).isEqualTo("perennial")
        assertThat(choice.children.single().kind).isEqualTo("SINGLE_CHOICE")
        assertThat(choice.children.single().label).isEqualTo("Durée de vie")
    }

    @Test
    fun `a choice field without value still leads to the field its option opens`() {
        val description = description(value("$devType.perennial", chosen("long" to "1")))

        val choice = description.node(devType)
        assertThat(choice.type).isEqualTo("FIELD")
        assertThat(choice.kind).isEqualTo("WEIGHTED_CHOICE")
        assertThat(choice.value).isNull()
        assertThat(choice.sources).isNull()
        assertThat(choice.verified).isNull()
        assertThat(description.filledCount).isEqualTo(1)
    }

    @Test
    fun `a list holds its items in the order of their index`() {
        val buds = "morphology.vegetative.buds"
        val description = description(
            value("$buds.type10.bud-length", rangeValue("7")),
            value("$buds.type1.shape", chosen("round" to "1", "pointed" to "1")),
            value("$buds.type1.bud-length", rangeValue("2", "5")),
            value("$buds.type0.bud-length", rangeValue("1", "3")),
            value("$buds.type2.bud-length", rangeValue("4")),
        )

        val list = description.node(buds)
        assertThat(list.type).isEqualTo("LIST")
        assertThat(list.label).isEqualTo("Bourgeons")
        assertThat(list.children.map { it.path }).containsExactly("$buds.type0", "$buds.type1", "$buds.type2", "$buds.type10")
        assertThat(list.children.map { it.type }.distinct()).containsExactly("ITEM")
        assertThat(list.children.map { it.key }).containsExactly("type0", "type1", "type2", "type10")
        assertThat(list.children.first().label).isEqualTo("Bourgeon")
        assertThat(list.children[1].children.map { it.key }).containsExactly("bud-length", "shape")
        assertThat(description.node("$buds.type1.bud-length").unit).isEqualTo("mm")
        assertThat(description.node("$buds.type1.bud-length").label).isEqualTo("Longueur du bourgeon")
    }

    @Test
    fun `a list opened by an option holds its items under the choice field`() {
        val threat = "not-confuse.confusion-threat"
        val description = description(
            value(threat, chosen("yes" to "1")),
            value("$threat.yes.type0.name", FieldValue.TaxonName("Bellis sylvestris")),
            value("$threat.yes.type0.description", FieldValue.Text("Plus grande")),
            value("$threat.yes.type1.name", FieldValue.TaxonName("Bellis annua")),
        )

        val list = description.node(threat).children.single()
        assertThat(list.path).isEqualTo("$threat.yes")
        assertThat(list.type).isEqualTo("LIST")
        assertThat(list.openedBy).isEqualTo("yes")
        assertThat(list.label).isNull()
        assertThat(list.children.map { it.label }).containsExactly("Confusion possible avec", "Confusion possible avec")
        assertThat(description.node("$threat.yes.type0.name").value).isEqualTo(DescriptionValueDtoOut(name = "Bellis sylvestris"))
        assertThat(description.node("$threat.yes.type0.name").kind).isEqualTo("TAXON_NAME")
        assertThat(description.node("$threat.yes.type0.description").value).isEqualTo(DescriptionValueDtoOut(text = "Plus grande"))
        assertThat(description.node("$threat.yes.type0.description").kind).isEqualTo("TEXT")
    }

    @Test
    fun `a choice value lists its options with their key, label and weight`() {
        val description = description(
            value(milieu, chosen("terrestrial" to "1")),
            value(devType, chosen("biennial" to "0.33", "annual" to "0.67")),
        )

        val field = description.node(milieu)
        assertThat(field.type).isEqualTo("FIELD")
        assertThat(field.key).isEqualTo("milieu")
        assertThat(field.label).isEqualTo("Milieu de vie")
        assertThat(field.kind).isEqualTo("WEIGHTED_CHOICE")
        assertThat(field.unit).isNull()
        assertThat(field.value).isEqualTo(DescriptionValueDtoOut(options = listOf(ChosenOptionDtoOut("terrestrial", "terrestre", BigDecimal("1")))))
        assertThat(description.node(devType).value!!.options).isEqualTo(
            listOf(ChosenOptionDtoOut("annual", "annuelle", BigDecimal("0.67")), ChosenOptionDtoOut("biennial", "bisannuelle", BigDecimal("0.33"))),
        )
    }

    @Test
    fun `a range value holds its bounds and the unit of its field`() {
        val description = description(value(height, rangeValue("10", "60")), value("ecology.eive.light", rangeValue("6.7")))

        assertThat(description.node(height).kind).isEqualTo("RANGE")
        assertThat(description.node(height).unit).isEqualTo("cm")
        assertThat(description.node(height).value).isEqualTo(DescriptionValueDtoOut(min = BigDecimal("10"), max = BigDecimal("60")))
        assertThat(description.node("ecology.eive.light").unit).isNull()
        assertThat(description.node("ecology.eive.light").value).isEqualTo(DescriptionValueDtoOut(min = BigDecimal("6.7"), max = BigDecimal("6.7")))
    }

    @Test
    fun `a value carries its sources in order and its own state`() {
        val description = description(
            value(milieu, verified = true, sources = listOf(book, site)),
            value(devType, chosen("annual" to "1")),
        )

        assertThat(description.node(milieu).verified).isEqualTo(true)
        assertThat(description.node(milieu).sources).isEqualTo(
            listOf(DescriptionSourceDtoOut("ISBN", "9782410013184"), DescriptionSourceDtoOut("URL", "https://example.org/")),
        )
        assertThat(description.node(devType).verified).isEqualTo(false)
        assertThat(description.node(devType).sources).isEqualTo(emptyList<DescriptionSourceDtoOut>())
    }

    private val mixed = arrayOf(
        value(milieu, verified = true),
        value(devType, chosen("perennial" to "1"), verified = false),
        value("$devType.perennial", chosen("long" to "1"), verified = true),
        value(height, rangeValue("10", "60"), verified = false),
        value("ecology.eive.light", rangeValue("6.7"), verified = true),
    )

    @Test
    fun `without a filter and with all, every value is served`() {
        assertThat(description(*mixed).valuePaths()).containsExactly(milieu, devType, "$devType.perennial", height, "ecology.eive.light")
        assertThat(description(*mixed, verification = "all")).isEqualTo(description(*mixed))
    }

    @Test
    fun `the verified filter keeps the verified values and the nodes that lead to them`() {
        val description = description(*mixed, verification = "verified")

        assertThat(description.valuePaths()).containsExactly(milieu, "$devType.perennial", "ecology.eive.light")
        assertThat(description.nodes().map { it.path }).containsExactly(
            "morphology", "morphology.life-mode", milieu, devType, "$devType.perennial", "ecology", "ecology.eive", "ecology.eive.light",
        )
        assertThat(description.node(devType).value).isNull()
    }

    @Test
    fun `the unverified filter keeps the unverified values only`() {
        val description = description(*mixed, verification = "unverified")

        assertThat(description.valuePaths()).containsExactly(devType, height)
        assertThat(description.sections.map { it.key }).containsExactly("morphology")
    }

    @Test
    fun `the counters cover the whole description whatever the filter`() {
        listOf(null, "all", "verified", "unverified").forEach { verification ->
            val description = description(*mixed, verification = verification)

            assertThat(description.filledCount).isEqualTo(5)
            assertThat(description.verifiedCount).isEqualTo(3)
        }
    }

    @Test
    fun `another filter value is refused`() {
        listOf("maybe", "VERIFIED", "").forEach { verification ->
            val error = read(mixed.toList(), verification = verification).leftOrNull()

            assertThat(error!!).isInstanceOf(InvalidVerificationFilterError::class)
            assertThat(error.code).isEqualTo("INVALID_VERIFICATION_FILTER")
        }
    }

    @Test
    fun `a taxon without a value has an empty description`() {
        val description = read(emptyList(), taxonId = "T2").getOrNull()!!

        assertThat(description).isEqualTo(TaxonDescriptionDtoOut("T2", TEST_COMMIT, filledCount = 0, verifiedCount = 0, sections = emptyList()))
    }

    @Test
    fun `an id that is no taxon is not found, whatever is stored for it`() {
        val error = read(emptyList(), taxonId = "NOPE", valueStore = FakeValueStore(mapOf("NOPE" to listOf(value(milieu))))).leftOrNull()

        assertThat(error!!).isInstanceOf(DescribedTaxonNotFoundError::class)
        assertThat(error.code).isEqualTo("TAXON_NOT_FOUND")
    }

    @Test
    fun `the filter is checked before the taxon`() {
        assertThat(read(emptyList(), taxonId = "NOPE", verification = "maybe").leftOrNull()!!).isInstanceOf(InvalidVerificationFilterError::class)
    }

    @Test
    fun `a value the current schema does not define is neither served nor counted`() {
        val description = description(
            value(milieu, verified = true),
            value("morphology.removed.field", FieldValue.Text("x"), verified = true),
            value(devType, chosen("centennial" to "1"), verified = true),
            value(height, FieldValue.Text("grand"), verified = true),
            value("$devType.perennial", chosen("short" to "0.5", "long" to "0.5")),
            value("morphology.life-mode", FieldValue.Text("x")),
            value("morphology.outlook.illustration.photo", FieldValue.Text("Fabaceae_photo.jpeg")),
        )

        assertThat(description.valuePaths()).containsExactly(milieu)
        assertThat(description.nodes().map { it.path }).containsExactly("morphology", "morphology.life-mode", milieu)
        assertThat(description.filledCount).isEqualTo(1)
        assertThat(description.verifiedCount).isEqualTo(1)
    }

    @Test
    fun `a value is served again when a later schema has its field again`() {
        val stored = listOf(value(milieu), value("properties.anecdote", FieldValue.Text("Une anecdote")))
        val withoutProperties = testSchema(sections = testSections().filter { it.key != "properties" })

        val without = read(stored, schema = withoutProperties).getOrNull()!!
        val again = read(stored).getOrNull()!!

        assertThat(without.valuePaths()).containsExactly(milieu)
        assertThat(without.filledCount).isEqualTo(1)
        assertThat(again.valuePaths()).containsExactly(milieu, "properties.anecdote")
        assertThat(again.filledCount).isEqualTo(2)
    }

    @Test
    fun `while no schema is loaded a registered taxon has an empty description without version`() {
        val description = read(listOf(value(milieu)), schema = null).getOrNull()!!

        assertThat(description).isEqualTo(TaxonDescriptionDtoOut("T1", schemaVersion = null, filledCount = 0, verifiedCount = 0, sections = emptyList()))
        assertThat(read(emptyList(), taxonId = "NOPE", schema = null).leftOrNull()!!).isInstanceOf(DescribedTaxonNotFoundError::class)
    }

    @Test
    fun `labels are in the first requested language that has them, else in French`() {
        val labels = testLabels() + listOf(
            label(milieu, "Habitat", language = "eng"),
            label(milieu, "Lebensraum", language = "deu"),
            label(milieu, "terrestrial", option = "terrestrial", language = "eng"),
        )

        fun read(vararg languages: String) = read(listOf(value(milieu)), language = LanguagePreference.of(*languages), labels = labels).getOrNull()!!

        assertThat(read("deu").node(milieu).label).isEqualTo("Lebensraum")
        assertThat(read("deu").node(milieu).value!!.options!!.single().label).isEqualTo("terrestrial")
        assertThat(read("deu").node("morphology").label).isEqualTo("Morphologie")
        assertThat(read("spa", "deu").node(milieu).label).isEqualTo("Lebensraum")
        assertThat(read().node(milieu).label).isEqualTo("Habitat")
        assertThat(read("fra").node(milieu).label).isEqualTo("Milieu de vie")
        assertThat(read("fra").node(milieu).value!!.options!!.single().label).isEqualTo("terrestre")
    }

    @Test
    fun `without an English text the labels of a request without language are in French`() {
        val description = description(value(milieu))

        assertThat(description.node(milieu).label).isEqualTo("Milieu de vie")
        assertThat(description.node(milieu).value!!.options!!.single().label).isEqualTo("terrestre")
    }

    @Test
    fun `a store or a referential that fails gives an unexpected error`() {
        val failingValues = FakeValueStore().apply { failure = DescriptionFailure.Unavailable("Reading the description values failed") }
        assertThat(read(emptyList(), valueStore = failingValues).leftOrNull()!!).isInstanceOf(ApplicationError.Unexpected::class)

        taxa.failure = DescriptionFailure.Unavailable("The taxon referential failed: UNEXPECTED_ERROR")
        assertThat(read(emptyList()).leftOrNull()!!).isInstanceOf(ApplicationError.Unexpected::class)
    }

    private val lookAlikes = "not-confuse.confusion-threat"

    private fun lookAlike(index: Int, name: String, verified: Boolean = false) =
        value("$lookAlikes.yes.type$index.name", FieldValue.TaxonName(name), verified = verified)

    private fun TaxonDescriptionDtoOut.lookAlike(index: Int): DescriptionValueDtoOut = node("$lookAlikes.yes.type$index.name").value!!

    @Test
    fun `a taxon name that exactly one taxon has carries the id of that taxon`() {
        val description = description(lookAlike(0, "Papaver dubium"), lookAlike(1, "Papaver argemone"))

        assertThat(description.lookAlike(0)).isEqualTo(DescriptionValueDtoOut(name = "Papaver dubium", taxonId = "PD1"))
        assertThat(description.lookAlike(1)).isEqualTo(DescriptionValueDtoOut(name = "Papaver argemone", taxonId = "PA1"))
    }

    @Test
    fun `a taxon name that no taxon or several taxa have carries no id`() {
        val description = description(
            lookAlike(0, "Papaver gr. dubium"),
            lookAlike(1, "Papaver shared"),
            lookAlike(2, "Papaver emptied"),
            lookAlike(3, "papaver dubium"),
        )

        assertThat(description.lookAlike(0)).isEqualTo(DescriptionValueDtoOut(name = "Papaver gr. dubium"))
        assertThat(description.lookAlike(1)).isEqualTo(DescriptionValueDtoOut(name = "Papaver shared"))
        assertThat(description.lookAlike(2)).isEqualTo(DescriptionValueDtoOut(name = "Papaver emptied"))
        assertThat(description.lookAlike(3)).isEqualTo(DescriptionValueDtoOut(name = "papaver dubium"))
    }

    @Test
    fun `the names of a description are resolved in one lookup, each name once`() {
        description(lookAlike(0, "Papaver dubium"), lookAlike(1, "Papaver argemone"), lookAlike(2, "Papaver dubium"), value(milieu))

        assertThat(taxa.nameCalls).containsExactly(setOf("Papaver dubium", "Papaver argemone"))
    }

    @Test
    fun `only the names of the served values are looked up`() {
        val description = description(
            lookAlike(0, "Papaver dubium", verified = true),
            lookAlike(1, "Papaver argemone"),
            verification = "verified",
        )

        assertThat(taxa.nameCalls).containsExactly(setOf("Papaver dubium"))
        assertThat(description.lookAlike(0).taxonId).isEqualTo("PD1")
    }

    @Test
    fun `a failing lookup of the names leaves the ids null and the description is served`() {
        taxa.nameFailure = DescriptionFailure.Unavailable("The taxon referential failed: UNEXPECTED_ERROR")

        val description = read(listOf(lookAlike(0, "Papaver dubium"), value(milieu))).getOrNull()!!

        assertThat(description.lookAlike(0)).isEqualTo(DescriptionValueDtoOut(name = "Papaver dubium"))
        assertThat(description.valuePaths()).containsExactly(milieu, "$lookAlikes.yes.type0.name")
        assertThat(description.filledCount).isEqualTo(2)
    }

    @Test
    fun `a description without a taxon name makes no lookup`() {
        description(value(milieu), value("properties.anecdote", FieldValue.Text("Papaver dubium")))
        read(emptyList(), taxonId = "T2")
        read(listOf(lookAlike(0, "Papaver dubium")), schema = null)
        description(lookAlike(0, "Papaver dubium", verified = false), verification = "verified")

        assertThat(taxa.nameCalls).isEmpty()
    }

    @Test
    fun `a description without value has no section`() {
        assertThat(description().sections).isEmpty()
    }
}
