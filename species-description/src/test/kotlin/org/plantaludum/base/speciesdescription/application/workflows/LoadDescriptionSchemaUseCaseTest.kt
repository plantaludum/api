package org.plantaludum.base.speciesdescription.application.workflows

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isInstanceOf
import assertk.assertions.isTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.speciesdescription.application.port.`in`.DescriptionSchemaLoadReport
import org.plantaludum.base.speciesdescription.application.port.`in`.LoadDescriptionSchemaCommand
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionFailure
import org.plantaludum.base.speciesdescription.application.port.out.SchemaFile
import org.plantaludum.base.speciesdescription.application.port.out.StoredValueGroup
import org.plantaludum.base.speciesdescription.domain.FieldDefinition
import org.plantaludum.base.speciesdescription.domain.FieldValue
import org.plantaludum.base.speciesdescription.domain.SchemaPath
import org.plantaludum.base.speciesdescription.domain.TEST_COMMIT
import org.plantaludum.base.speciesdescription.domain.TEST_VERSION
import org.plantaludum.base.speciesdescription.domain.chosen
import org.plantaludum.base.speciesdescription.domain.field
import org.plantaludum.base.speciesdescription.domain.group
import org.plantaludum.base.speciesdescription.domain.range
import org.plantaludum.base.speciesdescription.domain.rangeValue
import org.plantaludum.base.speciesdescription.domain.testLabels
import org.plantaludum.base.speciesdescription.domain.testSchema
import org.plantaludum.base.speciesdescription.domain.testSections
import org.plantaludum.base.speciesdescription.domain.weighted
import org.plantaludum.common.application.error.ApplicationError

class LoadDescriptionSchemaUseCaseTest {

    private val newerVersion = TEST_VERSION.copy(commit = "b".repeat(40), ref = "main")

    // Three fields more, one option less, one field of another kind, one field less.
    private val newer = testSchema(
        version = newerVersion,
        sections = testSections().map { section ->
            when (section.key) {
                "ecology" -> group(
                    "ecology",
                    group("ecology.eive", field("ecology.eive.light", FieldDefinition.Text(null, false))),
                    field("ecology.soil", range()),
                    field("ecology.wind", range()),
                    field("ecology.rain", range()),
                )
                "properties" -> group("properties", field("properties.human-toxicity", weighted("yes")))
                else -> section
            }
        },
    )

    private val files = FakeSchemaFiles(
        mapOf(
            "first.json" to SchemaFile(testSchema(), testLabels()),
            "newer.json" to SchemaFile(newer, testLabels()),
        ),
    )

    private fun group(path: String, value: FieldValue?, count: Long) = StoredValueGroup(SchemaPath(path), value, count)

    private fun load(
        file: String,
        store: FakeSchemaStore,
        values: FakeValueStore = FakeValueStore(),
        dryRun: Boolean = false,
    ) = runBlocking { LoadDescriptionSchemaUseCase(files, store, values).execute(LoadDescriptionSchemaCommand(file, dryRun)) }

    private fun report(file: String, store: FakeSchemaStore, values: FakeValueStore = FakeValueStore(), dryRun: Boolean = false): DescriptionSchemaLoadReport =
        load(file, store, values, dryRun).getOrNull()!!.report

    @Test
    fun `a first load makes the schema current and reports every field and option as added`() {
        val store = FakeSchemaStore()

        val report = report("first.json", store)

        assertThat(report).isEqualTo(
            DescriptionSchemaLoadReport(
                sourceRepository = TEST_VERSION.repository,
                sourceRef = "production",
                sourceCommit = TEST_COMMIT,
                sourceCommittedAt = TEST_VERSION.committedAt,
                unchanged = false,
                nodes = 24,
                fields = 13,
                options = 14,
                fieldsAdded = 13,
                fieldsRemoved = 0,
                fieldsKindChanged = 0,
                optionsAdded = 14,
                optionsRemoved = 0,
                valuesNotDefined = emptyMap(),
                dryRun = false,
            ),
        )
        assertThat(store.stored?.schema?.version).isEqualTo(TEST_VERSION)
    }

    @Test
    fun `a newer schema reports its differences with the one it replaces`() {
        val store = FakeSchemaStore(testSchema(), testLabels())

        val report = report("newer.json", store)

        assertThat(report.sourceCommit).isEqualTo(newerVersion.commit)
        assertThat(report.sourceRef).isEqualTo("main")
        assertThat(report.fieldsAdded).isEqualTo(3)
        assertThat(report.fieldsRemoved).isEqualTo(1)
        assertThat(report.fieldsKindChanged).isEqualTo(1)
        assertThat(report.optionsAdded).isEqualTo(0)
        assertThat(report.optionsRemoved).isEqualTo(1)
        assertThat(store.stored?.schema?.version).isEqualTo(newerVersion)
    }

    @Test
    fun `stored values the new schema no longer defines are counted by reason`() {
        val values = FakeValueStore(
            groups = listOf(
                group("properties.anecdote", FieldValue.Text("a"), 25),
                group("properties.anecdote", FieldValue.Text("b"), 15),
                group("ecology.eive.light", rangeValue("6.7"), 7),
                group("properties.human-toxicity", chosen("no" to "1"), 3),
                group("properties.human-toxicity", chosen("yes" to "1"), 9),
                group("morphology.life-mode.milieu", null, 2),
                group("morphology.life-mode.milieu", chosen("terrestrial" to "1"), 100),
            ),
        )

        val report = report("newer.json", FakeSchemaStore(testSchema(), testLabels()), values)

        assertThat(report.valuesNotDefined).isEqualTo(mapOf("field removed" to 40L, "kind changed" to 9L, "option removed" to 3L))
    }

    @Test
    fun `a schema that defines every stored value reports none`() {
        val values = FakeValueStore(groups = listOf(group("morphology.life-mode.milieu", chosen("terrestrial" to "1"), 100)))

        assertThat(report("newer.json", FakeSchemaStore(testSchema(), testLabels()), values).valuesNotDefined).isEmpty()
    }

    @Test
    fun `a dry run gives the report of a real load and writes nothing`() {
        val values = FakeValueStore(groups = listOf(group("properties.anecdote", FieldValue.Text("a"), 40)))
        val store = FakeSchemaStore(testSchema(), testLabels())

        val dry = report("newer.json", store, values, dryRun = true)

        assertThat(store.replacements).isEqualTo(0)
        assertThat(store.stored?.schema?.version).isEqualTo(TEST_VERSION)
        assertThat(dry.dryRun).isTrue()
        assertThat(dry.copy(dryRun = false)).isEqualTo(report("newer.json", store, values))
    }

    @Test
    fun `the version that is already current is reported unchanged and nothing is written`() {
        val store = FakeSchemaStore(testSchema(), testLabels())

        val report = report("first.json", store)

        assertThat(report.unchanged).isTrue()
        assertThat(report.sourceCommit).isEqualTo(TEST_COMMIT)
        assertThat(report.fieldsAdded).isEqualTo(0)
        assertThat(report.optionsAdded).isEqualTo(0)
        assertThat(report.fields).isEqualTo(13)
        assertThat(store.replacements).isEqualTo(0)
    }

    @Test
    fun `a version loaded earlier and replaced since is loaded again`() {
        val store = FakeSchemaStore(newer, testLabels())

        val report = report("first.json", store)

        assertThat(report.unchanged).isFalse()
        assertThat(report.fieldsRemoved).isEqualTo(3)
        assertThat(store.stored?.schema?.version).isEqualTo(TEST_VERSION)
    }

    @Test
    fun `a file that cannot be read is refused with its problem and the schema stays`() {
        val store = FakeSchemaStore(testSchema(), testLabels())

        val error = load("absent.json", store).leftOrNull()

        assertThat(error!!).isInstanceOf(ApplicationError.Validation::class)
        assertThat(error.message).contains("absent.json")
        assertThat(store.replacements).isEqualTo(0)
    }

    @Test
    fun `a store that fails gives an unexpected error`() {
        val store = FakeSchemaStore().apply { failure = DescriptionFailure.Unavailable("Reading the description schema failed") }

        assertThat(load("first.json", store).leftOrNull()!!).isInstanceOf(ApplicationError.Unexpected::class)

        val values = FakeValueStore().apply { failure = DescriptionFailure.Unavailable("Reading the description values failed") }
        assertThat(load("first.json", FakeSchemaStore(), values).leftOrNull()!!).isInstanceOf(ApplicationError.Unexpected::class)
    }
}
