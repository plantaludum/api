package org.plantaludum.base.speciesdescription.application.service

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNull
import assertk.assertions.isSameInstanceAs
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.plantaludum.base.speciesdescription.adapter.out.persistence.DescriptionTestDatabase
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionFailure
import org.plantaludum.base.speciesdescription.application.port.out.StoredSchema
import org.plantaludum.base.speciesdescription.application.workflows.FakeSchemaStore
import org.plantaludum.base.speciesdescription.domain.LabelKind
import org.plantaludum.base.speciesdescription.domain.LabelPosition
import org.plantaludum.base.speciesdescription.domain.SchemaPath
import org.plantaludum.base.speciesdescription.domain.TEST_VERSION
import org.plantaludum.base.speciesdescription.domain.testLabels
import org.plantaludum.base.speciesdescription.domain.testSchema

class CurrentDescriptionSchemaTest {

    private val none = emptyMap<String, Any>()
    private val milieu = LabelPosition(SchemaPath("morphology.life-mode.milieu"))
    private val newerVersion = TEST_VERSION.copy(commit = "c".repeat(40))

    // The reader and the loader each have a store on connections of their own, as the API and the
    // ingestion command do.
    private val reader = CurrentDescriptionSchema(DescriptionTestDatabase.schemaStore(DescriptionTestDatabase.newDataSource()))
    private val loader = DescriptionTestDatabase.schemaStore(DescriptionTestDatabase.newDataSource())

    private fun read(): StoredSchema? = runBlocking { reader.get().getOrNull() }

    private fun load(version: org.plantaludum.base.speciesdescription.domain.SchemaVersion = TEST_VERSION) = runBlocking {
        assertThat(loader.replaceCurrent(testSchema(version), testLabels()).isRight()).isEqualTo(true)
    }

    private fun StoredSchema.milieuLabel(language: String = "fra") = labels.text(milieu, LabelKind.LABEL, listOf(language))

    @BeforeEach
    fun clean() = DescriptionTestDatabase.clean()

    @Test
    fun `a read after a first load done through another connection gets the schema`() {
        assertThat(read()).isNull()

        load()

        assertThat(read()!!.schema.version).isEqualTo(TEST_VERSION)
    }

    @Test
    fun `a read after a newer load done through another connection uses the new schema`() {
        load()
        assertThat(read()!!.schema.version).isEqualTo(TEST_VERSION)

        load(newerVersion)

        assertThat(read()!!.schema.version).isEqualTo(newerVersion)
    }

    @Test
    fun `the schema is read once while nothing changes`() {
        load()

        assertThat(read()!!).isSameInstanceAs(read()!!)

        val store = FakeSchemaStore(testSchema(), testLabels())
        val current = CurrentDescriptionSchema(store)
        runBlocking { repeat(5) { current.get() } }
        assertThat(store.contentReads).isEqualTo(1)
    }

    @Test
    fun `a text changed, added or removed by a statement is in the next read`() {
        load()
        assertThat(read()!!.milieuLabel()).isEqualTo("Milieu de vie")

        DescriptionTestDatabase.jdbc.update(
            "UPDATE description_label SET text = 'Milieu' WHERE path = 'morphology.life-mode.milieu' AND kind = 'LABEL' AND option_key = ''",
            none,
        )
        assertThat(read()!!.milieuLabel()).isEqualTo("Milieu")

        DescriptionTestDatabase.jdbc.update(
            "INSERT INTO description_label (path, kind, language, text, origin) VALUES ('morphology.life-mode.milieu', 'LABEL', 'eng', 'Habitat', 'PLANTALUDUM')",
            none,
        )
        assertThat(read()!!.milieuLabel("eng")).isEqualTo("Habitat")

        DescriptionTestDatabase.jdbc.update("DELETE FROM description_label WHERE path = 'morphology.life-mode.milieu' AND language = 'eng'", none)
        assertThat(read()!!.milieuLabel("eng")).isEqualTo("Milieu")
    }

    @Test
    fun `a store that fails is not hidden by the schema read before`() {
        val store = FakeSchemaStore(testSchema(), testLabels())
        val current = CurrentDescriptionSchema(store)
        runBlocking { current.get() }

        store.failure = DescriptionFailure.Unavailable("Reading the description schema revision failed")

        assertThat(runBlocking { current.get() }.leftOrNull()!!).isInstanceOf(DescriptionFailure.Unavailable::class)
    }
}
